# Feature area scaffolding

This directory reserves isolated boundaries for the future Sarmayehyar application features.

**Current status:** documentation scaffolding only. These directories are not Gradle modules, do not contain runtime code, and do not imply that an Android UI or live service is implemented.

## Boundaries

- `portfolio/`: user-owned assets, transactions, positions, and portfolio valuation.
- `markets/`: non-equity market quotes such as gold, currency, and fund data. TSETMC equity ingestion remains in the existing `core/data` boundary.
- `analytics/`: derived indicators, screeners, and ranking workflows consuming normalized domain data.
- `watchlist/`: user-curated instrument lists and their ordering.
- `alerts/`: user-defined conditions and notification orchestration.

## Dependency rules

1. Feature areas must not depend on one another's implementation details.
2. Shared types belong in `core/domain`; provider-specific parsing and I/O belong in `core/data`.
3. Features consume normalized, timestamped data and must preserve missing, invalid, stale, and zero as distinct states.
4. No feature may create a second market-data ingestion path by calling another feature's internals.
5. Keep the equity/TSETMC work isolated until its integration audit is complete.
6. Add executable modules only with explicit Gradle wiring, tests, and CI coverage; these placeholders intentionally do not alter the build.
