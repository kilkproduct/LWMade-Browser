# ADR-0004: Storage — framework SQLite, DataStore, files (no Room)

Status: Accepted (0.1.0)

## Context
Spec §10 suggests SQLite (bookmarks/history/metadata), DataStore (preferences), local files (filter lists, extension packages).

## Decision
- **SQLite via framework `SQLiteOpenHelper`** with hand-written, parameterised SQL behind repository interfaces (`BrowserDatabase` + `Sqlite*Repository`). No Room/KSP.
- **DataStore Preferences** for settings and restorable-tab URLs.
- **Files** for filter lists (`files/filter-lists/`, JSON metadata + raw text) and extensions (`files/extensions/<id>/`, isolated `storage.json` per extension via `chrome.storage.local`).

## Rationale
Three small tables do not justify Room's codegen/annotation-processing and its version coupling; framework SQLite is auditable line-by-line (important for a privacy-sensitive schema) and has zero build-time code generation. Repositories keep call-sites IO-dispatched and testable. If schema complexity grows (FTS search, migrations chains), revisit Room deliberately.

## Privacy consequences
App-private storage + `allowBackup=false`/extraction exclusions keep browsing data off cloud backup. History is capped (10,000 rows) to bound footprint on low-end devices. Private-tab data never reaches these stores (enforced at call sites, documented in `../PRIVACY.md` limits).
