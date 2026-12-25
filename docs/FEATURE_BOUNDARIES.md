# Sarmayehyar feature boundaries

This document defines the first isolated feature areas so they can be developed in parallel without coupling them to the TSETMC implementation.

## Current repository reality

The repository currently contains Kotlin/JVM core modules (`core/domain` and `core/data`). It is not yet an Android application module. The new `features/` directories are README-only planning scaffolds, not executable modules or completed product features.

## Parallel work policy

- Keep TSETMC provider and parser changes on `rebuild/bourse-only` until its integration audit is complete.
- Prepare other feature boundaries on `architecture/parallel-sections`.
- Do not change Gradle settings or shared core contracts from the scaffolding branch without reviewing the impact on the TSETMC branch.
- When executable feature modules are introduced, give each module focused unit tests and add all modules to CI.
- Merge through a reviewed integration point after both branches are green.

## First feature areas

| Area | Owns | Must not own |
|---|---|---|
| Portfolio | Assets, transactions, positions, valuation | Provider parsing or quote fetching |
| Markets | Gold, currency, fund quotes | TSETMC equity ingestion |
| Analytics | Indicators, screeners, comparisons | Portfolio persistence or provider I/O |
| Watchlist | User lists and ordering | Instrument master or live quote ingestion |
| Alerts | Conditions and notification orchestration | Direct provider access |

## Shared data rules

All features must preserve zero, missing, invalid, and stale as separate states. Timestamps must distinguish source event time from local receipt/observation time. Any shared domain contract belongs in `core/domain`; provider-specific code belongs in `core/data`.

The feature scaffolds intentionally do not add dependencies, alter build configuration, or claim runtime functionality.
