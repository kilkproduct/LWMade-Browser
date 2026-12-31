//! Timing probe for `FilterEngine::check` on a synthetic list.
//!
//! Informational only: it prints wall-clock numbers from whichever machine
//! runs it (CI runs it on every push) and asserts nothing, because shared CI
//! runners make absolute timing thresholds flaky. The rules and URLs are
//! generated, not a real filter list, so the numbers are not a claim about
//! EasyList or uBlock Origin performance.
//!
//! Run: `cargo run --release --example check_bench`

use lwmade_core::{FilterEngine, ResourceType};
use std::time::Instant;

fn main() {
    for &rule_count in &[1_000usize, 10_000, 50_000] {
        let mut list = String::with_capacity(rule_count * 32);
        for i in 0..rule_count {
            list.push_str(&format!("||tracker{i}.example.net^\n"));
        }
        list.push_str("@@||allowed.example.net^\n");

        let mut engine = FilterEngine::new();
        let parse_start = Instant::now();
        engine.load_filter_list(&list);
        let parse_ms = parse_start.elapsed().as_secs_f64() * 1000.0;

        // Half the URLs hit a rule (worst case: near the end of the list),
        // half miss every rule, so both paths are measured.
        let urls: Vec<String> = (0..2_000)
            .map(|i| {
                if i % 2 == 0 {
                    format!("https://tracker{}.example.net/p.js", rule_count - 1 - (i % 100))
                } else {
                    format!("https://site{i}.example.org/app.js")
                }
            })
            .collect();

        let start = Instant::now();
        let mut blocked = 0usize;
        for url in &urls {
            if engine.check(url, "https://news.example/", ResourceType::Script)
                == lwmade_core::Decision::Block
            {
                blocked += 1;
            }
        }
        let total_ms = start.elapsed().as_secs_f64() * 1000.0;
        let per_check_us = total_ms * 1000.0 / urls.len() as f64;

        let stats_start = Instant::now();
        for _ in 0..1_000 {
            std::hint::black_box(engine.stats());
        }
        let stats_us = stats_start.elapsed().as_secs_f64() * 1_000_000.0 / 1_000.0;

        println!(
            "rules={rule_count} parse_ms={parse_ms:.2} checks={} blocked={blocked} \
             check_avg_us={per_check_us:.2} stats_avg_us={stats_us:.3}",
            urls.len()
        );
    }
}
