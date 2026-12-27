# ADR-0002: adblock-rust evaluation — defer integration, mirror its API

Status: Accepted (0.1.0) — revisit when Android cross-builds are exercised in CI

## Evaluation (performed against brave/adblock-rust v0.14.0, upstream commit e164df5)

- **API:** `FilterSet::add_filters(texts, ParseOptions)`, `Engine::new_with_filter_set[_no_optimize](set)`, `Engine::check_network_request(&Request) -> BlockerResult`, `Request::new(url, source_url, RequestType)`, plus `serialize()/deserialize()` for fast startup, cosmetic resources, uBO syntax extensions, hosts syntax, PSL-based domain handling via the `addr` crate.
- **Licence:** MPL-2.0. MPL-2.0 §3.3 permits secondary-licensing distribution alongside GPLv3 only with care (file-level copyleft obligations for the MPL files; any modifications to adblock-rust sources must stay MPL). Compatible **if** used as an unmodified library dependency; vendoring/forking it as the project licence base would not be. Not a blocker, but a constraint to design around.
- **Dependencies/build weight:** regex, serde/serde_json, bitflags, itertools, idna, addr (PSL), percent-encoding, seahash/rustc-hash, memchr, base64, arrayvec, flatbuffers (internal serialization), optional cssparser/selectors. Edition 2024 (Rust ≥1.85). Cross-compiling this graph for three Android ABIs is routine for Brave but was unverifiable in the 0.1.0 authoring environment and is disproportionate before the JNI surface itself is proven on-device.
- **Fit:** Functionally superior (indexed matching, PSL correctness, cosmetic engine, serialization). Cosmetic matching still cannot be *applied* on WebView (extension_css injection needs JS), so much of its headline surface would be unused in milestone 1.

## Decision
Milestone 1 ships a dependency-light built-in engine (`jni` + `regex` only) behind a Kotlin contract that deliberately mirrors adblock-rust's shape:

| adblock-rust | LWMade 0.1.0 |
|---|---|
| `FilterSet` (holds list texts) | `FilterListStore` + engine raw lists |
| `Engine::check_network_request(&Request)` | `FilterEngine.check(url, sourceUrl, ResourceType)` |
| `RequestType` | `ResourceType` (integer codes shared with JNI) |
| `BlockerResult { blocked, exception }` | `Decision { ALLOW, BLOCK, EXCEPTION }` |
| `Engine::serialize()` | length-prefixed raw-list persistence (re-parse on load) |

## Migration path (when taken)
Replace `RustFilterEngine` internals with the `adblock` crate: map `ResourceType`→`RequestType`, `Decision`↔`BlockerResult`, store `FilterSet` texts exactly as today, optionally adopt `serialize()` for startup. Kotlin/UI/tests above `FilterEngine` do not change. Revisit triggers: PSL-correct third-party decisions become a requirement, rule counts outgrow linear scan, or uBO syntax support is prioritised. The MPL-2.0 boundary must be re-checked at that time (unmodified crate dependency, licence notices shipped).
