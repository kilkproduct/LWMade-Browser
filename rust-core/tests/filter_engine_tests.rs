//! Integration tests through the public API — the same surface Kotlin calls
//! via JNI (minus the string marshalling). These mirror the vectors in
//! `tools/verify_filter_logic.py`, which exists because some development
//! environments have no Rust toolchain; `cargo test` here is authoritative.

use lwmade_core::{Decision, FilterEngine, ResourceType};

fn engine_with(list: &str) -> FilterEngine {
    let mut e = FilterEngine::new();
    e.load_filter_list(list);
    e
}

const EASYLIST_SNIPPET: &str = "\
! Title: Test snippet (not a real list)
||doubleclick.net^
||ads.example.com^$script
@@||ads.example.com^$script,domain=video.example.com
/tracker.js$third-party
||beacon.example.org^$ping
example.com##.sponsored
";

#[test]
fn easylist_snippet_blocks_expected_requests() {
    let e = engine_with(EASYLIST_SNIPPET);
    // Domain rule, any type:
    assert_eq!(
        e.check("https://doubleclick.net/ad.js", "https://news.example/", ResourceType::Script),
        Decision::Block
    );
    // Script-only rule does not block images:
    assert_eq!(
        e.check("https://ads.example.com/banner.png", "https://news.example/", ResourceType::Image),
        Decision::Allow
    );
    // Exception scoped to video.example.com pages:
    assert_eq!(
        e.check("https://ads.example.com/player.js", "https://video.example.com/watch", ResourceType::Script),
        Decision::Exception
    );
    assert_eq!(
        e.check("https://ads.example.com/player.js", "https://news.example/", ResourceType::Script),
        Decision::Block
    );
    // Third-party path rule:
    assert_eq!(
        e.check("https://cdn.other.example/tracker.js", "https://news.example/", ResourceType::Script),
        Decision::Block
    );
    // Ping-only rule does not block scripts:
    assert_eq!(
        e.check("https://beacon.example.org/p.gif", "https://news.example/", ResourceType::Script),
        Decision::Allow
    );
    assert_eq!(
        e.check("https://beacon.example.org/p.gif", "https://news.example/", ResourceType::Ping),
        Decision::Block
    );
}

#[test]
fn stats_reflect_snippet() {
    let e = engine_with(EASYLIST_SNIPPET);
    let s = e.stats();
    assert_eq!(s.blocking_rules, 4);
    assert_eq!(s.exception_rules, 1);
    assert_eq!(s.cosmetic_rules_seen, 1);
}

#[test]
fn empty_engine_allows_everything() {
    let e = FilterEngine::new();
    assert_eq!(e.check("https://ads.example.com/x.js", "https://a/", ResourceType::Script), Decision::Allow);
    assert!(e.is_empty());
}

#[test]
fn multiple_lists_accumulate_and_clear() {
    let mut e = FilterEngine::new();
    e.load_filter_list("||a.example.com^\n");
    e.load_filter_list("||b.example.com^\n");
    assert_eq!(e.rule_count(), 2);
    assert_eq!(e.check("https://b.example.com/", "", ResourceType::Other), Decision::Block);
    e.clear();
    assert_eq!(e.rule_count(), 0);
    assert_eq!(e.check("https://b.example.com/", "", ResourceType::Other), Decision::Allow);
}

#[test]
fn websocket_scheme_is_classified_by_type() {
    let e = engine_with("||socket.example.com^$websocket\n");
    assert_eq!(
        e.check("wss://socket.example.com/live", "https://app.example/", ResourceType::WebSocket),
        Decision::Block
    );
    assert_eq!(
        e.check("https://socket.example.com/live", "https://app.example/", ResourceType::XmlHttpRequest),
        Decision::Allow
    );
}

#[test]
fn cached_rule_counts_track_loads_and_clear() {
    let mut e = FilterEngine::new();
    e.load_filter_list("||a.example.com^\n@@||ok.example.com^\n");
    e.load_filter_list("||b.example.com^\n||c.example.com^\n@@||d.example.com^\n");
    let s = e.stats();
    assert_eq!(s.blocking_rules, 3);
    assert_eq!(s.exception_rules, 2);
    assert_eq!(e.blocking_rule_count(), 3);
    assert_eq!(e.exception_rule_count(), 2);
    e.clear();
    let s = e.stats();
    assert_eq!(s.blocking_rules, 0);
    assert_eq!(s.exception_rules, 0);
    e.load_filter_list("||z.example.com^\n");
    assert_eq!(e.stats().blocking_rules, 1);
    assert_eq!(e.stats().exception_rules, 0);
}
