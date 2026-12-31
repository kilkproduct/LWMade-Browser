//! The filter engine: rule storage, request classification, persistence.
//!
//! Semantics follow Adblock Plus:
//! 1. If any exception rule (`@@`) matches, the request is allowed
//!    (`Decision::Exception`), regardless of blocking rules.
//! 2. Else if any blocking rule matches, the request is blocked.
//! 3. Else the request is allowed.
//!
//! Milestone 1 scans rules linearly (no index). Rule counts for typical
//! lists are in the tens of thousands and WebView intercepts one request
//! at a time on the calling thread; the `adblock-rust` migration documented
//! in ADR-0002 replaces this with an indexed engine behind the same API.
//!
//! Persistence: raw list texts are stored verbatim (length-prefixed blocks)
//! so rules can be re-parsed after restart without re-downloading. Kotlin
//! owns file placement; the engine owns the on-disk format version (`!lwmade-list 1`).

use std::fs::File;
use std::io::{BufRead, BufReader, Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};

use crate::parser::{parse_filter_list, ParseStats};
use crate::rule::{NetworkRule, ResourceType, RuleCategory};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    Allow = 0,
    Block = 1,
    /// Matched an exception rule: the request proceeds, but the fact is counted.
    Exception = 2,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct EngineStats {
    pub checked: u64,
    /// Total blocked: always the sum of the three category counters below.
    pub blocked: u64,
    pub blocked_ads: u64,
    pub blocked_trackers: u64,
    pub blocked_other: u64,
    pub exceptions: u64,
    pub blocking_rules: usize,
    pub exception_rules: usize,
    pub cosmetic_rules_seen: usize,
    pub unsupported_rules_seen: usize,
}

pub struct FilterEngine {
    rules: Vec<NetworkRule>,
    /// Cached counts so `stats()` does not rescan `rules` on every call.
    /// Only `load_filter_list_classified` and `clear` change `rules`, and both
    /// keep these in sync.
    blocking_rule_total: usize,
    exception_rule_total: usize,
    raw_lists: Vec<String>,
    checked: AtomicU64,
    blocked: AtomicU64,
    blocked_ads: AtomicU64,
    blocked_trackers: AtomicU64,
    blocked_other: AtomicU64,
    exceptions: AtomicU64,
    cosmetic_seen: AtomicU64,
    unsupported_seen: AtomicU64,
}

impl Default for FilterEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl FilterEngine {
    pub fn new() -> Self {
        Self {
            rules: Vec::new(),
            blocking_rule_total: 0,
            exception_rule_total: 0,
            raw_lists: Vec::new(),
            checked: AtomicU64::new(0),
            blocked: AtomicU64::new(0),
            blocked_ads: AtomicU64::new(0),
            blocked_trackers: AtomicU64::new(0),
            blocked_other: AtomicU64::new(0),
            exceptions: AtomicU64::new(0),
            cosmetic_seen: AtomicU64::new(0),
            unsupported_seen: AtomicU64::new(0),
        }
    }

    /// Parse and add a filter list (unclassified: every rule counts as
    /// "other"). Returns per-list parse statistics.
    pub fn load_filter_list(&mut self, text: &str) -> ParseStats {
        self.load_filter_list_classified(text, RuleCategory::Other)
    }

    /// Parse and add a filter list whose rules belong to `category`.
    /// Category is stamped onto each rule so blocked requests can be
    /// attributed to ads vs trackers vs other honestly.
    pub fn load_filter_list_classified(&mut self, text: &str, category: RuleCategory) -> ParseStats {
        let mut parsed = parse_filter_list(text);
        for rule in parsed.rules.iter_mut() {
            rule.category = category;
        }
        self.cosmetic_seen.fetch_add(parsed.stats.cosmetic_rules as u64, Ordering::Relaxed);
        self.unsupported_seen.fetch_add(parsed.stats.unsupported_rules as u64, Ordering::Relaxed);
        for rule in &parsed.rules {
            if rule.is_exception {
                self.exception_rule_total += 1;
            } else {
                self.blocking_rule_total += 1;
            }
        }
        self.rules.extend(parsed.rules);
        self.raw_lists.push(text.to_string());
        parsed.stats
    }

    pub fn clear(&mut self) {
        self.rules.clear();
        self.blocking_rule_total = 0;
        self.exception_rule_total = 0;
        self.raw_lists.clear();
    }

    pub fn rule_count(&self) -> usize {
        self.rules.len()
    }

    pub fn exception_rule_count(&self) -> usize {
        self.exception_rule_total
    }

    pub fn blocking_rule_count(&self) -> usize {
        self.blocking_rule_total
    }

    pub fn is_empty(&self) -> bool {
        self.rules.is_empty()
    }

    /// Classify one network request.
    pub fn check(&self, url: &str, source_url: &str, request_type: ResourceType) -> Decision {
        if url.is_empty() {
            return Decision::Allow;
        }
        self.checked.fetch_add(1, Ordering::Relaxed);
        for rule in self.rules.iter().filter(|r| r.is_exception) {
            if rule.matches(url, source_url, request_type) {
                self.exceptions.fetch_add(1, Ordering::Relaxed);
                return Decision::Exception;
            }
        }
        for rule in self.rules.iter().filter(|r| !r.is_exception) {
            if rule.matches(url, source_url, request_type) {
                self.blocked.fetch_add(1, Ordering::Relaxed);
                let counter = match rule.category {
                    RuleCategory::Ads => &self.blocked_ads,
                    RuleCategory::Trackers => &self.blocked_trackers,
                    RuleCategory::Other => &self.blocked_other,
                };
                counter.fetch_add(1, Ordering::Relaxed);
                return Decision::Block;
            }
        }
        Decision::Allow
    }

    pub fn stats(&self) -> EngineStats {
        EngineStats {
            checked: self.checked.load(Ordering::Relaxed),
            blocked: self.blocked.load(Ordering::Relaxed),
            blocked_ads: self.blocked_ads.load(Ordering::Relaxed),
            blocked_trackers: self.blocked_trackers.load(Ordering::Relaxed),
            blocked_other: self.blocked_other.load(Ordering::Relaxed),
            exceptions: self.exceptions.load(Ordering::Relaxed),
            blocking_rules: self.blocking_rule_count(),
            exception_rules: self.exception_rule_count(),
            cosmetic_rules_seen: self.cosmetic_seen.load(Ordering::Relaxed) as usize,
            unsupported_rules_seen: self.unsupported_seen.load(Ordering::Relaxed) as usize,
        }
    }

    pub fn reset_stats(&self) {
        self.checked.store(0, Ordering::Relaxed);
        self.blocked.store(0, Ordering::Relaxed);
        self.blocked_ads.store(0, Ordering::Relaxed);
        self.blocked_trackers.store(0, Ordering::Relaxed);
        self.blocked_other.store(0, Ordering::Relaxed);
        self.exceptions.store(0, Ordering::Relaxed);
    }

    /// Write all loaded list texts to `path` in the versioned block format.
    pub fn save_lists<P: AsRef<Path>>(&self, path: P) -> std::io::Result<()> {
        let mut file = File::create(path)?;
        for list in &self.raw_lists {
            writeln!(file, "!lwmade-list 1 {}", list.len())?;
            file.write_all(list.as_bytes())?;
            // Exactly one separator newline after every list (save/load are a matched pair).
            writeln!(file)?;
        }
        Ok(())
    }

    /// Replace current rules with the lists stored at `path`.
    /// A missing file yields an empty engine (first run), not an error.
    pub fn load_lists_from_file<P: AsRef<Path>>(&mut self, path: P) -> std::io::Result<ParseStats> {
        self.clear();
        if !path.as_ref().exists() {
            return Ok(ParseStats::default());
        }
        let file = File::open(path)?;
        let mut reader = BufReader::new(file);
        let mut total = ParseStats::default();
        loop {
            let mut header = String::new();
            if reader.read_line(&mut header)? == 0 {
                break;
            }
            let len: usize = header
                .strip_prefix("!lwmade-list 1 ")
                .and_then(|v| v.trim().parse().ok())
                .ok_or_else(|| std::io::Error::new(std::io::ErrorKind::InvalidData, "bad lwmade-list header"))?;
            let mut buf = vec![0u8; len];
            reader.read_exact(&mut buf)?;
            // Consume the single trailing newline we may have appended.
            let mut nl = [0u8; 1];
            if reader.read(&mut nl)? == 1 && nl[0] != b'\n' {
                // Not the separator we expected (list already ended with \n):
                // rewind is not possible on BufReader<File> generically, so
                // treat this byte as the start of the next header. To keep the
                // format unambiguous we always write exactly one '\n' AND
                // require it here; save/load are a matched pair.
                return Err(std::io::Error::new(
                    std::io::ErrorKind::InvalidData,
                    "missing list separator newline",
                ));
            }
            let text = String::from_utf8(buf)
                .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))?;
            let stats = self.load_filter_list(&text);
            total.lines += stats.lines;
            total.network_rules += stats.network_rules;
            total.exception_rules += stats.exception_rules;
            total.cosmetic_rules += stats.cosmetic_rules;
            total.unsupported_rules += stats.unsupported_rules;
            total.invalid_lines += stats.invalid_lines;
        }
        Ok(total)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::url_utils::registrable_domain;

    fn engine_with(list: &str) -> FilterEngine {
        let mut e = FilterEngine::new();
        e.load_filter_list(list);
        e
    }

    #[test]
    fn blocks_and_allows() {
        let e = engine_with("||ads.example.com^\n||tracker.example.net^$third-party\n");
        assert_eq!(
            e.check("https://ads.example.com/b.js", "https://news.site/", ResourceType::Script),
            Decision::Block
        );
        assert_eq!(
            e.check("https://cdn.news.site/lib.js", "https://news.site/", ResourceType::Script),
            Decision::Allow
        );
    }

    #[test]
    fn exception_wins_over_block() {
        let e = engine_with("||ads.example.com^\n@@||ads.example.com^$document\n");
        // Main-frame document load to the ad domain is excepted...
        assert_eq!(
            e.check("https://ads.example.com/", "https://news.site/", ResourceType::Document),
            Decision::Exception
        );
        // ...but a script from the same host is still blocked.
        assert_eq!(
            e.check("https://ads.example.com/b.js", "https://news.site/", ResourceType::Script),
            Decision::Block
        );
    }

    #[test]
    fn third_party_option() {
        let e = engine_with("||tracker.example.com^$third-party\n");
        assert_eq!(
            e.check("https://tracker.example.com/p.js", "https://other.site/", ResourceType::Script),
            Decision::Block
        );
        assert_eq!(
            e.check("https://tracker.example.com/p.js", "https://sub.tracker.example.com/", ResourceType::Script),
            Decision::Allow
        );
    }

    #[test]
    fn domain_option() {
        let e = engine_with("||ads.example.com^$domain=news.example|~sports.example\n");
        let url = "https://ads.example.com/b.js";
        assert_eq!(e.check(url, "https://news.example/story", ResourceType::Script), Decision::Block);
        assert_eq!(e.check(url, "https://m.news.example/story", ResourceType::Script), Decision::Block);
        assert_eq!(e.check(url, "https://sports.example/", ResourceType::Script), Decision::Allow);
        assert_eq!(e.check(url, "https://elsewhere.example/", ResourceType::Script), Decision::Allow);
        assert_eq!(e.check(url, "", ResourceType::Script), Decision::Allow);
    }

    #[test]
    fn resource_type_option() {
        let e = engine_with("||ads.example.com^$script\n||img.example.com^$image\n");
        assert_eq!(e.check("https://ads.example.com/a.js", "https://n.site/", ResourceType::Script), Decision::Block);
        assert_eq!(e.check("https://ads.example.com/a.js", "https://n.site/", ResourceType::Image), Decision::Allow);
        assert_eq!(e.check("https://img.example.com/a.png", "https://n.site/", ResourceType::Image), Decision::Block);
        assert_eq!(e.check("https://img.example.com/a.png", "https://n.site/", ResourceType::Script), Decision::Allow);
    }

    #[test]
    fn negated_type_and_first_party() {
        let e = engine_with("||x.example.com^$~script\n||y.example.com^$~third-party\n");
        assert_eq!(e.check("https://x.example.com/a.png", "https://site.example/", ResourceType::Image), Decision::Block);
        assert_eq!(e.check("https://x.example.com/a.js", "https://site.example/", ResourceType::Script), Decision::Allow);
        assert_eq!(e.check("https://y.example.com/a.js", "https://a.y.example.com/", ResourceType::Script), Decision::Block);
        assert_eq!(e.check("https://y.example.com/a.js", "https://other.example/", ResourceType::Script), Decision::Allow);
    }

    #[test]
    fn invalid_input_is_allowed_not_panicked() {
        let e = engine_with("||ads.example.com^\n");
        assert_eq!(e.check("", "https://x/", ResourceType::Other), Decision::Allow);
        assert_eq!(e.check("about:blank", "https://x/", ResourceType::Document), Decision::Allow);
        assert_eq!(e.check("https://[bad", "", ResourceType::Other), Decision::Allow);
    }

    #[test]
    fn stats_are_counted() {
        let e = engine_with("||ads.example.com^\n@@||ok.example.com^\nexample.com##.x\n||y.com^$redirect=z\n");
        e.check("https://ads.example.com/a", "https://s/", ResourceType::Other);
        e.check("https://ok.example.com/a", "https://s/", ResourceType::Other);
        e.check("https://clean.example/a", "https://s/", ResourceType::Other);
        let s = e.stats();
        assert_eq!(s.checked, 3);
        assert_eq!(s.blocked, 1);
        assert_eq!(s.exceptions, 1);
        assert_eq!(s.blocking_rules, 1);
        assert_eq!(s.exception_rules, 1);
        assert_eq!(s.cosmetic_rules_seen, 1);
        assert_eq!(s.unsupported_rules_seen, 1);
        e.reset_stats();
        assert_eq!(e.stats().blocked, 0);
    }

    #[test]
    fn classified_blocking_is_counted_by_category() {
        let mut e = FilterEngine::new();
        e.load_filter_list_classified("||ads.example.com^\n", RuleCategory::Ads);
        e.load_filter_list_classified("||tracker.example.com^\n", RuleCategory::Trackers);
        // Unclassified load: must land in "other", never in ads/trackers.
        e.load_filter_list("||misc.example.com^\n");
        assert_eq!(
            e.check("https://ads.example.com/a.js", "https://s/", ResourceType::Script),
            Decision::Block
        );
        assert_eq!(
            e.check("https://tracker.example.com/p.gif", "https://s/", ResourceType::Image),
            Decision::Block
        );
        assert_eq!(
            e.check("https://misc.example.com/x.js", "https://s/", ResourceType::Script),
            Decision::Block
        );
        let s = e.stats();
        assert_eq!(s.checked, 3);
        assert_eq!(s.blocked, 3);
        assert_eq!(s.blocked_ads, 1);
        assert_eq!(s.blocked_trackers, 1);
        assert_eq!(s.blocked_other, 1);
    }

    #[test]
    fn persistence_round_trip() {
        let mut e = FilterEngine::new();
        e.load_filter_list("||ads.example.com^");
        e.load_filter_list("@@||ok.example.com^\n||no-newline.example.com^");
        let path = std::env::temp_dir().join("lwmade-engine-roundtrip-test.txt");
        e.save_lists(&path).unwrap();
        let mut e2 = FilterEngine::new();
        let stats = e2.load_lists_from_file(&path).unwrap();
        assert_eq!(stats.network_rules, 2);
        assert_eq!(stats.exception_rules, 1);
        assert_eq!(
            e2.check("https://ads.example.com/x", "https://s/", ResourceType::Other),
            Decision::Block
        );
        std::fs::remove_file(&path).ok();
    }

    #[test]
    fn missing_persistence_file_is_empty_engine() {
        let mut e = FilterEngine::new();
        let stats = e.load_lists_from_file("/nonexistent/lwmade/lists.txt").unwrap();
        assert_eq!(stats.network_rules, 0);
        assert!(e.is_empty());
    }

    #[test]
    fn registrable_domain_sanity() {
        assert_eq!(registrable_domain("www.example.co.uk"), "example.co.uk");
    }
}
