//! EasyList-style filter-list parsing.
//!
//! Supported:
//! - Network rules, optionally anchored / wildcarded (`rule.rs`).
//! - Exception rules (`@@...`).
//! - Options: resource types (positive and `~negated`), `third-party`,
//!   `~third-party`, `domain=a|~b`, `match-case`.
//! - Regex rules (`/.../`) via the `regex` crate; look-around syntax is
//!   rejected and counted as unsupported.
//! - Hosts-file syntax (`0.0.0.0 ads.example.com`) as `||ads.example.com^`.
//!
//! Counted but not turned into network rules:
//! - Cosmetic rules (`##`, `#@#`, `#\$#`, `#?#`, …) — WebView cannot apply
//!   author stylesheets without JavaScript injection; see docs/PRIVACY.md.
//! - Rules using options this engine cannot honour (`$redirect`, `$rewrite`,
//!   `$csp`, `$removeparam`, `$elemhide`-only rules, unknown `$options`, …).
//!   They are counted in `unsupported_rules` and excluded, never half-applied.
//!
//! Comments (`!`, `#`) and `[Adblock …]` headers are skipped.

use crate::rule::{DomainOption, NetworkRule, ResourceType, RuleOptions};

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ParseStats {
    pub lines: usize,
    /// Supported blocking network rules inserted into the engine.
    pub network_rules: usize,
    /// Supported exception rules inserted into the engine.
    pub exception_rules: usize,
    /// Cosmetic rules seen (counted, not applied).
    pub cosmetic_rules: usize,
    /// Rules excluded because of unsupported syntax/options.
    pub unsupported_rules: usize,
    /// Lines that looked like rules but could not be parsed.
    pub invalid_lines: usize,
}

pub struct ParsedList {
    pub rules: Vec<NetworkRule>,
    pub stats: ParseStats,
}

/// Options that would change semantics if ignored, so the rule is excluded.
const HARD_UNSUPPORTED_OPTIONS: &[&str] = &[
    "redirect",
    "redirect-rule",
    "rewrite",
    "csp",
    "removeparam",
    "jsonprune",
    "replace",
    "denyallow",
    "elemhide",
    "generichide",
    "genericblock",
    "important",
    "collapse",
    "inline-script",
    "patch",
];

/// Parse a whole filter list (may contain many lists concatenated).
pub fn parse_filter_list(text: &str) -> ParsedList {
    let mut stats = ParseStats::default();
    let mut rules = Vec::new();

    for raw_line in text.lines() {
        stats.lines += 1;
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        // Cosmetic rules anywhere in the line (also catches domain rules).
        if line.contains("##") || line.contains("#@#") || line.contains("#$#") || line.contains("#?#") {
            stats.cosmetic_rules += 1;
            continue;
        }
        if line.starts_with('!') || line.starts_with('#') {
            continue; // comment
        }
        if line.starts_with('[') && line.contains(']') {
            continue; // [Adblock Plus 2.0] header
        }
        // Hosts syntax: "<ip> <domain>".
        if let Some(rule) = parse_hosts_line(line) {
            stats.network_rules += 1;
            rules.push(rule);
            continue;
        }

        let (is_exception, rest) = match line.strip_prefix("@@") {
            Some(r) => (true, r),
            None => (false, line),
        };

        if rest.is_empty() {
            stats.invalid_lines += 1;
            continue;
        }

        let (pattern, options) = split_pattern_options(rest);

        if pattern.is_empty() || pattern.chars().any(|c| c.is_whitespace()) {
            stats.invalid_lines += 1;
            continue;
        }
        if pattern.contains('#') {
            // Fragment in a network pattern: not a real WebView request target.
            stats.cosmetic_rules += 1;
            continue;
        }

        let (options, unsupported) = parse_options(&options);
        if unsupported {
            stats.unsupported_rules += 1;
            continue;
        }

        match NetworkRule::new(pattern.to_string(), is_exception, options) {
            Some(rule) => {
                if is_exception {
                    stats.exception_rules += 1;
                } else {
                    stats.network_rules += 1;
                }
                rules.push(rule);
            }
            None => stats.unsupported_rules += 1, // e.g. regex with look-around
        }
    }

    ParsedList { rules, stats }
}

fn parse_hosts_line(line: &str) -> Option<NetworkRule> {
    let mut parts = line.split_whitespace();
    let ip = parts.next()?;
    let domain = parts.next()?;
    if parts.next().is_some() {
        return None;
    }
    if !matches!(ip, "0.0.0.0" | "127.0.0.1" | "::1" | "255.255.255.255") {
        return None;
    }
    let domain = domain.trim_end_matches('.').to_lowercase();
    if domain.is_empty()
        || domain == "localhost"
        || !domain.contains('.')
        || !domain.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '.'))
    {
        return None;
    }
    NetworkRule::new(format!("||{domain}^"), false, RuleOptions::default())
}

/// Split `pattern$opt1,opt2` without breaking a regex pattern `/.+/ $opt`.
/// A `$` inside a `/regex/` is preserved; options start at the first `$`
/// after the closing slash, or the first `$` for glob patterns.
fn split_pattern_options(rest: &str) -> (&str, String) {
    if let Some(stripped) = rest.strip_prefix('/') {
        if let Some(close) = stripped.find('/') {
            let abs_close = close + 1; // index of closing '/' in `rest`
            let after = &rest[abs_close + 1..];
            if let Some(opts) = after.strip_prefix('$') {
                return (&rest[..=abs_close], opts.to_string());
            }
            if after.is_empty() {
                return (rest, String::new());
            }
            return (rest, "\u{1}unsupported-trailing".to_string());
        }
    }
    match rest.find('$') {
        Some(idx) => (&rest[..idx], rest[idx + 1..].to_string()),
        None => (rest, String::new()),
    }
}

fn parse_options(opts: &str) -> (RuleOptions, bool) {
    let mut options = RuleOptions::default();
    let mut unsupported = false;
    if opts.is_empty() {
        return (options, false);
    }
    for raw_token in opts.split(',') {
        let token = raw_token.trim().to_lowercase();
        if token.is_empty() {
            continue;
        }
        if token == "\u{1}unsupported-trailing" || HARD_UNSUPPORTED_OPTIONS.contains(&token.as_str()) {
            unsupported = true;
            continue;
        }
        if token == "match-case" {
            options.match_case = true;
            continue;
        }
        if token == "third-party" {
            options.third_party = Some(true);
            continue;
        }
        if token == "~third-party" {
            options.third_party = Some(false);
            continue;
        }
        if let Some(domain_list) = token.strip_prefix("domain=") {
            for value in domain_list.split('|') {
                let value = value.trim();
                if value.is_empty() {
                    unsupported = true;
                    continue;
                }
                if let Some(neg) = value.strip_prefix('~') {
                    options.domains.push(DomainOption { negated: true, domain: neg.to_string() });
                } else {
                    options.domains.push(DomainOption { negated: false, domain: value.to_string() });
                }
            }
            continue;
        }
        // Resource types, possibly negated ("~script").
        let (negated, name) = match token.strip_prefix('~') {
            Some(n) => (true, n),
            None => (false, token.as_str()),
        };
        match ResourceType::from_option_name(name) {
            Some(rt) => {
                if negated {
                    options.negative_types.push(rt);
                } else {
                    options.positive_types.push(rt);
                }
            }
            None => unsupported = true, // unknown $option: do not guess semantics
        }
    }
    (options, unsupported)
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = "\
! Comment line
[Adblock Plus 2.0]
||ads.example.com^
||tracker.example.net^$third-party
@@||video.example.com^$media
/ads.js$script
example.com##.ad-banner
example.com#@#.ad-banner
||blocked.example.com^$domain=good.example|~bad.example
||old.example.com^$redirect=noop.js
/res(?=lookahead)/
0.0.0.0 hosts.example.com
not a valid rule line
";

    #[test]
    fn parses_sample_list() {
        let parsed = parse_filter_list(SAMPLE);
        let s = &parsed.stats;
        assert_eq!(s.network_rules, 5, "3 plain + script regex-glob + hosts");
        assert_eq!(s.exception_rules, 1);
        assert_eq!(s.cosmetic_rules, 2);
        assert_eq!(s.unsupported_rules, 2, "redirect + lookahead regex");
        assert_eq!(s.invalid_lines, 1);
        assert_eq!(parsed.rules.len(), 6);
    }

    #[test]
    fn exception_flag_and_options() {
        let parsed = parse_filter_list("@@||video.example.com^$media,third-party,match-case");
        let rule = &parsed.rules[0];
        assert!(rule.is_exception);
        assert_eq!(rule.options.positive_types, vec![ResourceType::Media]);
        assert_eq!(rule.options.third_party, Some(true));
        assert!(rule.options.match_case);
    }

    #[test]
    fn domain_option_parsing() {
        let parsed = parse_filter_list("||x.com^$domain=Good.Example|~bad.example");
        let domains = &parsed.rules[0].options.domains;
        assert_eq!(domains.len(), 2);
        assert!(!domains[0].negated && domains[0].domain == "good.example");
        assert!(domains[1].negated && domains[1].domain == "bad.example");
    }

    #[test]
    fn unknown_option_is_unsupported() {
        let parsed = parse_filter_list("||x.com^$frobulicate");
        assert_eq!(parsed.stats.unsupported_rules, 1);
        assert!(parsed.rules.is_empty());
    }

    #[test]
    fn regex_rule_options_after_slash() {
        let parsed = parse_filter_list(r"/track(\d+)/$script");
        assert_eq!(parsed.stats.network_rules, 1);
        let rule = &parsed.rules[0];
        assert_eq!(rule.options.positive_types, vec![ResourceType::Script]);
    }

    #[test]
    fn hosts_line_becomes_domain_rule() {
        let parsed = parse_filter_list("127.0.0.1 ads.example.com");
        assert_eq!(parsed.rules[0].pattern, "||ads.example.com^");
    }

    #[test]
    fn regex_compile_supported() {
        let parsed = parse_filter_list(r"/tracker-\d+\.js/");
        assert_eq!(parsed.stats.network_rules, 1);
        let rule = &parsed.rules[0];
        assert!(rule.matches("https://x.com/tracker-42.js", "https://x.com/", ResourceType::Script));
        assert!(!rule.matches("https://x.com/other.js", "https://x.com/", ResourceType::Script));
    }
}
