# Roadmap (deliverable D)

Date: 2026-12-29. Order reflects dependencies, not calendar estimates. This roadmap was written as research output; no implementation has started under it.

Each phase has an exit condition. A phase is closed only when its acceptance criteria in `REQUIREMENTS.md` are met with evidence (CI run, test output, or device check). Items without evidence stay open.

## Phase 0 — Evidence and documentation (no product behaviour change)

- Run the four outstanding unit tests in CI: REQ-VER-01 (P0).
- Correct the three stale documentation claims (done in this assignment; see `RESEARCH.md` §7).
- Add a grep-based CI check for REQ-SEC-01 (no unconditional `setWebContentsDebuggingEnabled`) and for REQ-SEC-04 (one bridge). `BridgeExposureAuditTest` already covers the bridge.
- **Exit:** CI green on the four tests and the new check.

## Phase 1 — P0 correctness and honesty

- REQ-PRIV-05: add the `MetricsOptOut` manifest entry.
- REQ-PRIV-01: align private-tab wording with the real isolation level.
- REQ-UI-05: remove the illustrative privacy number; show real session counts or a zero state.
- REQ-PRIV-07: add a content-blocking test corpus; confirm counts come from real decisions.
- REQ-SEC-07: confirm `shouldOverrideUrlLoading` blocks `intent:` and `file:` in tabs.
- Confirm REQ-SEC-02 and REQ-SEC-05 with instrumented tests.
- **Exit:** all P0 items are Met with evidence, or are explicitly listed as Open in the assessment.

## Phase 2 — Platform upgrade (dependency gate)

- REQ-SEC-06: move `androidx.webkit` from 1.12.1 to a verified version. 1.13.0 is the minimum for Phase 3; 1.18.0 is the latest stable in S1. Keep minSdk 26.
- Build, lint, and instrumented tests on CI. Re-verify the uBO path and the bridge after the upgrade, since WebView behaviour changes between versions.
- **Exit:** CI green on the upgraded version. Rollback is a version revert.

## Phase 3 — Storage and private isolation

- REQ-PRIV-04: switch clear-data to `WebStorageCompat`.
- REQ-PRIV-02: private tabs on a dedicated `Profile`, gated by `MULTI_PROFILE`, with a visible fallback. Include the pending-delete marker for profiles that cannot be deleted while loaded.
- Measure memory cost of a second renderer on a low-memory device before enabling by default.
- **Exit:** cookie and storage leakage test passes; fallback message verified on a WebView without `MULTI_PROFILE`; memory numbers recorded.

## Phase 4 — Permissions

- REQ-PERM-01: per-origin permission store, prompt, revoke, and tests.
- REQ-PERM-02: user-facing message for non-HTTPS location requests.
- **Exit:** camera, microphone, and location behave per origin on device. Default remains deny.

## Phase 5 — Privacy signals

- REQ-PRIV-06 (GPC): implement the document-start route first (cheap, no profile required). Add the header route once Phase 3 provides profiles. Label the coverage honestly.
- REQ-PRIV-03: evaluate partitioned cookies on device before enabling.
- REQ-PRIV-08 and REQ-PRIV-09: run the existing tests on CI and record results.
- **Exit:** each signal has a test page result recorded.

## Phase 6 — User interface

- REQ-UI-02: group the overflow menu; remove unimplemented entries.
- REQ-UI-03: bottom-toolbar setting.
- REQ-UI-04: tab switcher with private distinction.
- REQ-UI-06: per-site protection panel.
- REQ-UI-07 and REQ-UI-08: theme and accessibility checks.
- REQ-VER-04: capture emulator screenshots and compare with the supplied current screenshots.
- **Exit:** screenshots reviewed; no decorative cards, gradients, or oversized radii; developer diagnostics stay separate from consumer UI.

## Phase 7 — Performance and reliability

- REQ-PERF-01: renderer priority, after measuring memory from Phase 3.
- REQ-PERF-02: bounded state saving.
- REQ-VER-02: find the root cause of the uBO post-readiness busy period.
- REQ-VER-03: resolve the FingerprintShield instrumented test ambiguity.
- REQ-PERF-03 and REQ-PERF-05: experiments only if measurements justify them.
- **Exit:** crash-recovery and busy-period tests pass repeatedly on CI.

## Phase 8 — Extensions and uploads

- REQ-EXT-02: honest extension catalogue.
- REQ-EXT-03: evaluate origin-checked messaging; replace only if uBO still works.
- REQ-UPL-02: WebP, PDF, DOCX, MP3, MP4 remain unsupported until separately scoped. Each format needs its own parser risk review before work starts.
- **Exit:** catalogue matches installed capabilities; unsupported formats are rejected with a clear message.

## Phase 9 — Final verification

- Full CI run on the release candidate; instrumented tests on at least one emulator API level.
- Re-run the network audit (`NETWORK_AUDIT.md`) and the privacy claims check.
- Release or PR creation requires explicit authorization.
- **Exit:** the final assessment (`ASSESSMENT.md`) is updated with evidence for each row.

## Dependency summary

- Phase 2 gates Phase 3 (WebStorageCompat, profile APIs).
- Phase 3 gates the header route of REQ-PRIV-06 and the private-tab label of REQ-PRIV-01 at its strongest form.
- Phase 4 is independent of Phase 3 but needs Phase 0 CI.
- Phase 0 and Phase 1 do not depend on the upgrade and should go first.
