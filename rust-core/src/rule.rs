//! A single parsed network rule plus the EasyList pattern matcher.
//!
//! Pattern syntax (Adblock Plus filter syntax):
//! - `*`      wildcard (any number of any characters)
//! - `^`      separator: one separator character, or end of string.
//!            A separator is any character except alphanumerics and `_ % - .`
//! - `|text`  left anchor: match must start at the beginning of the URL
//! - `||dom`  domain anchor: match must start at the host or after a `.` in the host
//! - `text|`  right anchor: match must end at the end of the URL
//!
//! Matching is case-insensitive unless the rule carries `$match-case`.
//! The host part of a URL is always matched case-insensitively (DNS semantics).

use regex::Regex;

use crate::url_utils::{host_of, host_range, is_third_party};

/// Request/resource types. The integer codes are the JNI contract with Kotlin
/// (`ResourceType.kt`); keep both sides in sync.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ResourceType {
    Document = 0,
    Stylesheet = 1,
    Image = 2,
    Media = 3,
    Font = 4,
    Script = 5,
    Object = 6,
    XmlHttpRequest = 7,
    Ping = 8,
    WebSocket = 9,
    Subdocument = 10,
    Other = 11,
}

impl ResourceType {
    pub fn from_code(code: i32) -> Self {
        match code {
            0 => Self::Document,
            1 => Self::Stylesheet,
            2 => Self::Image,
            3 => Self::Media,
            4 => Self::Font,
            5 => Self::Script,
            6 => Self::Object,
            7 => Self::XmlHttpRequest,
            8 => Self::Ping,
            9 => Self::WebSocket,
            10 => Self::Subdocument,
            _ => Self::Other,
        }
    }

    /// Maps an EasyList `$option` name to a resource type, if it is one.
    pub fn from_option_name(name: &str) -> Option<Self> {
        Some(match name {
            "document" => Self::Document,
            "stylesheet" => Self::Stylesheet,
            "image" => Self::Image,
            "media" => Self::Media,
            "font" => Self::Font,
            "script" => Self::Script,
            "object" => Self::Object,
            "xmlhttprequest" => Self::XmlHttpRequest,
            "ping" => Self::Ping,
            "websocket" => Self::WebSocket,
            "subdocument" => Self::Subdocument,
            "other" => Self::Other,
            _ => return None,
        })
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DomainOption {
    pub negated: bool,
    pub domain: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct RuleOptions {
    pub domains: Vec<DomainOption>,
    pub third_party: Option<bool>,
    pub positive_types: Vec<ResourceType>,
    pub negative_types: Vec<ResourceType>,
    pub match_case: bool,
}

/// Which kind of list a rule came from. Drives the ads/trackers split in
/// the privacy dashboard: rules from a dedicated ads list count as ads,
/// rules from a dedicated privacy list count as trackers, and everything
/// else (mixed or user-added lists) is "other" and is never guessed into
/// either bucket. The integer codes are the JNI contract with Kotlin
/// (`ListCategory`); keep both sides in sync.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RuleCategory {
    Ads = 0,
    Trackers = 1,
    Other = 2,
}

impl RuleCategory {
    pub fn from_code(code: i32) -> Self {
        match code {
            0 => Self::Ads,
            1 => Self::Trackers,
            _ => Self::Other,
        }
    }
}

#[derive(Debug, Clone)]
pub struct NetworkRule {
    /// Pattern as written (without `@@` and without `$options`).
    pub pattern: String,
    pub is_exception: bool,
    pub options: RuleOptions,
    /// Category of the list this rule was loaded from (stamped by the engine).
    pub category: RuleCategory,
    /// Compiled form for regex rules (`/.../` patterns); `None` for glob patterns.
    regex: Option<Regex>,
}

impl NetworkRule {
    pub fn new(pattern: String, is_exception: bool, options: RuleOptions) -> Option<Self> {
        let regex = if is_regex_pattern(&pattern) {
            let inner = pattern
                .strip_prefix('/')
                .and_then(|p| p.strip_suffix('/'))
                .unwrap_or(&pattern);
            let expr = if options.match_case {
                inner.to_string()
            } else {
                format!("(?i){inner}")
            };
            match Regex::new(&expr) {
                Ok(re) => Some(re),
                Err(_) => return None, // unsupported regex syntax (e.g. look-around)
            }
        } else {
            None
        };
        Some(Self { pattern, is_exception, options, category: RuleCategory::Other, regex })
    }

    /// Whether this rule applies to a request with the given parameters.
    pub fn matches(&self, url: &str, source_url: &str, request_type: ResourceType) -> bool {
        if !self.options.positive_types.is_empty()
            && !self.options.positive_types.contains(&request_type)
        {
            return false;
        }
        if self.options.negative_types.contains(&request_type) {
            return false;
        }
        if let Some(want_third_party) = self.options.third_party {
            if is_third_party(url, source_url) != want_third_party {
                return false;
            }
        }
        if !self.domain_applies(source_url) {
            return false;
        }
        match &self.regex {
            Some(re) => re.is_match(url),
            None => pattern_matches(&self.pattern, url, self.options.match_case),
        }
    }

    fn domain_applies(&self, source_url: &str) -> bool {
        if self.options.domains.is_empty() {
            return true;
        }
        let source_host = host_of(source_url).unwrap_or_default();
        let mut has_positive = false;
        let mut positive_match = false;
        for opt in &self.options.domains {
            let hit = !source_host.is_empty()
                && (source_host == opt.domain || source_host.ends_with(&format!(".{}", opt.domain)));
            if opt.negated {
                if hit {
                    return false;
                }
            } else {
                has_positive = true;
                if hit {
                    positive_match = true;
                }
            }
        }
        !has_positive || positive_match
    }
}

pub fn is_regex_pattern(pattern: &str) -> bool {
    pattern.len() >= 2 && pattern.starts_with('/') && pattern.ends_with('/')
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Token {
    Lit(char),
    Star,
    Sep,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum LeftAnchor {
    None,
    Start,
    Host,
}

fn is_separator(c: char) -> bool {
    !(c.is_ascii_alphanumeric() || matches!(c, '_' | '%' | '-' | '.'))
}

/// Lower-case only the host portion of `chars` (used with `$match-case`).
fn lowercase_host(chars: &mut [char], url: &str) {
    if let Some((s, e)) = host_range(url) {
        let end = e.min(chars.len());
        for c in &mut chars[s..end] {
            *c = c.to_ascii_lowercase();
        }
    }
}

/// Lower-case the host portion of a pattern (the part after `||` or `scheme://`).
fn lowercase_pattern_host(chars: &mut [char]) {
    let text: String = chars.iter().collect();
    let mut start = 0usize;
    if text.starts_with("||") {
        start = 2;
    } else if let Some(pos) = text.find("://") {
        start = pos + 3;
    } else if let Some(pos) = text.find('|') {
        start = pos + 1;
    }
    for c in &mut chars[start..] {
        if matches!(*c, '/' | '^' | '*' | '|') {
            break;
        }
        *c = c.to_ascii_lowercase();
    }
}

/// Greedy wildcard match of `tokens` against `text` starting at `start`.
/// `*` remembers a backtrack point; `^` consumes one separator char, or
/// matches the empty string at end of input.
fn match_at(tokens: &[Token], text: &[char], start: usize, require_end: bool) -> bool {
    let mut ti = 0usize;
    let mut si = start;
    let mut star: Option<(usize, usize)> = None; // (token index, text index to retry from)

    while si < text.len() {
        if ti < tokens.len() {
            match tokens[ti] {
                Token::Lit(c) if c == text[si] => {
                    ti += 1;
                    si += 1;
                    continue;
                }
                Token::Sep if is_separator(text[si]) => {
                    ti += 1;
                    si += 1;
                    continue;
                }
                Token::Star => {
                    star = Some((ti, si));
                    ti += 1;
                    continue;
                }
                _ => {}
            }
        } else if !require_end {
            return true; // pattern exhausted, no right anchor required
        }
        // Mismatch: backtrack into the last '*' if possible.
        match star {
            Some((sti, ssi)) => {
                ti = sti + 1;
                si = ssi + 1;
                star = Some((sti, ssi + 1));
            }
            None => return false,
        }
    }
    // End of text: remaining tokens must be only '*' (matches empty)
    // and at most one trailing separator sequence.
    while ti < tokens.len() {
        match tokens[ti] {
            Token::Star | Token::Sep => ti += 1,
            Token::Lit(_) => return false,
        }
    }
    true
}

/// Does `pattern` match `url` under EasyList semantics?
pub fn pattern_matches(pattern: &str, url: &str, match_case: bool) -> bool {
    let (pattern_chars, url_chars): (Vec<char>, Vec<char>) = if match_case {
        let mut p: Vec<char> = pattern.chars().collect();
        let mut u: Vec<char> = url.chars().collect();
        lowercase_pattern_host(&mut p);
        lowercase_host(&mut u, url);
        (p, u)
    } else {
        (
            pattern.to_lowercase().chars().collect(),
            url.to_lowercase().chars().collect(),
        )
    };

    // Parse anchors.
    let mut body_start = 0usize;
    let left = if pattern_chars.len() >= 2 && pattern_chars[0] == '|' && pattern_chars[1] == '|' {
        body_start = 2;
        LeftAnchor::Host
    } else if pattern_chars.first() == Some(&'|') {
        body_start = 1;
        LeftAnchor::Start
    } else {
        LeftAnchor::None
    };
    let mut body_end = pattern_chars.len();
    let require_end = body_end > body_start && pattern_chars[body_end - 1] == '|';
    if require_end {
        body_end -= 1;
    }

    let tokens: Vec<Token> = pattern_chars[body_start..body_end]
        .iter()
        .map(|&c| match c {
            '*' => Token::Star,
            '^' => Token::Sep,
            other => Token::Lit(other),
        })
        .collect();

    let candidates: Vec<usize> = match left {
        LeftAnchor::Start => vec![0],
        LeftAnchor::Host => {
            let mut v = Vec::new();
            if let Some((hs, he)) = host_range(url) {
                v.push(hs);
                for i in hs..he.min(url_chars.len()) {
                    if url_chars[i] == '.' {
                        v.push(i + 1);
                    }
                }
            }
            v
        }
        LeftAnchor::None => (0..=url_chars.len()).collect(),
    };

    candidates.iter().any(|&start| match_at(&tokens, &url_chars, start, require_end))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn m(pattern: &str, url: &str) -> bool {
        pattern_matches(pattern, url, false)
    }

    #[test]
    fn domain_anchor() {
        assert!(m("||ads.example.com^", "https://ads.example.com/banner.js"));
        assert!(m("||ads.example.com^", "https://sub.ads.example.com/x.js"));
        assert!(m("||ads.example.com^", "https://ads.example.com")); // separator = end of string
        assert!(m("||ads.example.com^", "https://ads.example.com:8443/x"));
        assert!(!m("||ads.example.com^", "https://example.com/?u=ads.example.com"));
        assert!(!m("||ads.example.com^", "https://ads.example.com.evil.com/x"));
        assert!(!m("||ads.example.com^", "https://notads.example.com/x"));
    }

    #[test]
    fn wildcards_and_substring() {
        assert!(m("banner*.gif", "http://x.com/a/banner123.gif"));
        assert!(m("banner*.gif", "http://x.com/banner.gif"));
        assert!(!m("banner*.gif", "http://x.com/banner.png"));
        assert!(m("*tracking*", "https://a.com/pixel/tracking-now.gif"));
        assert!(m("/ads/", "https://a.com/foo/ads/bar"));
        assert!(!m("/ads/", "https://a.com/foo/ad/bar"));
    }

    #[test]
    fn anchors() {
        assert!(m("|http://example.com/", "http://example.com/page"));
        assert!(!m("|http://example.com/", "https://example.com/page"));
        assert!(!m("|http://example.com/", "http://other.com/http://example.com/"));
        assert!(m("example.com/|\n".trim_end(), "http://example.com/"));
        assert!(!m("example.com/|", "http://example.com/page"));
        assert!(m("||example.com^", "http://example.com"));
    }

    #[test]
    fn separator_semantics() {
        assert!(m("example.com^", "http://example.com/"));
        assert!(m("example.com^", "http://example.com?x=1"));
        assert!(m("example.com^", "http://example.com"));
        // '.' is not a separator:
        assert!(!m("adserv^", "http://x.com/adserv.html"));
        // '_' and '-' are not separators either:
        assert!(!m("adserv^", "http://x.com/adserv_2.js"));
        assert!(!m("adserv^", "http://x.com/adserv-2.js"));
    }

    #[test]
    fn star_at_edges() {
        assert!(m("*advertising*", "https://news.site/a/advertising-b"));
        assert!(m("ads^", "https://x.com/ads"));
        assert!(m("ads^", "https://x.com/ads/"));
        assert!(m("*", "https://anything.example/"));
        assert!(m("a*c*e", "https://x.com/abcde"));
        assert!(!m("a*c*e", "https://x.com/abd"));
    }

    #[test]
    fn case_handling() {
        assert!(m("/Ads.js", "https://x.com/ads.js"));
        assert!(!pattern_matches("/Ads.js", "https://x.com/ads.js", true));
        assert!(pattern_matches("/Ads.js", "https://x.com/Ads.js", true));
        // Host stays case-insensitive even with match-case:
        assert!(pattern_matches("||ADS.EXAMPLE.COM^", "https://ads.example.com/x", true));
    }

    #[test]
    fn resource_type_codes() {
        assert_eq!(ResourceType::from_code(5), ResourceType::Script);
        assert_eq!(ResourceType::from_code(9), ResourceType::WebSocket);
        assert_eq!(ResourceType::from_code(999), ResourceType::Other);
        assert_eq!(ResourceType::from_option_name("xmlhttprequest"), Some(ResourceType::XmlHttpRequest));
        assert_eq!(ResourceType::from_option_name("bogus"), None);
    }
}
