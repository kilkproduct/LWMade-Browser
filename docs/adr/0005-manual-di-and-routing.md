# ADR-0005: Manual dependency graph and manual screen routing

Status: Accepted (0.1.0)

## Context
A browser app conventionally reaches for Hilt + Navigation Component. Spec §2.2/§2.3 demand minimal dependencies and warn against unnecessary abstraction.

## Decision
- **Manual DI:** `AppGraph` (app module) constructs the eight collaborators once; `AppDependencies` passes them to `BrowserViewModel`. No Hilt/Dagger/Koin.
- **Manual routing:** `BrowserApp` holds a `Destination` enum state (9 destinations) with `BackHandler`. No navigation-compose, no deep-link graph (none needed in 0.1.0).
- **ViewModel retained** via the standard `viewModels` delegate with a tiny factory capturing the graph.

## Rationale
The object graph fits in one screen of code; a DI framework would add KSP/KAPT processing, generated code and test complexity disproportionate to eight singletons. Nine top-level destinations with no arguments/deep links do not need a navigation runtime; when deep links or per-destination arguments arrive, revisit (the `Destination` enum is the seam).

## Consequences
Everything is greppable and constructible in previews/tests by hand; the cost is discipline (new collaborators must be threaded through `AppGraph`/`AppDependencies` explicitly — which is the point).
