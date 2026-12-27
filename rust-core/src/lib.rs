//! LWMade Core: native filter engine used by the Android app through JNI.
//!
//! Responsibilities (see `docs/ARCHITECTURE.md`):
//! - Parse EasyList-style filter lists (network rules, exception rules, hosts syntax).
//! - Classify network requests as allow / block / exception.
//! - Persist the raw loaded filter lists so they survive app restarts.
//!
//! The public surface deliberately mirrors the shape of Brave's `adblock-rust`
//! (`FilterSet` + `Engine::check_network_request` + `RequestType`) so the engine
//! can be replaced by `adblock-rust` behind the same Kotlin contract with minimal
//! churn. See `docs/adr/0002-adblock-rust-evaluation.md`.
//!
//! Cosmetic rules (`##`, `#@#`, …) are parsed and counted but **not** applied:
//! Android WebView has no supported API to inject author stylesheets per-site
//! without JavaScript injection, which this project rejects (spec §7).
//! Regex rules using look-around are counted as unsupported, never silently
//! mis-compiled.

pub mod engine;
pub mod jni_bridge;
pub mod parser;
pub mod rule;
pub mod url_utils;

pub use engine::{Decision, EngineStats, FilterEngine};
pub use parser::ParseStats;
pub use rule::{NetworkRule, ResourceType};
