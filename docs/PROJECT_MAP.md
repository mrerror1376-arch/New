# Sarmayehyar NEW — Project Map

> Purpose: a shared, low-cost navigation index for the maintainer and AI collaborators.
> Repository: `mrerror1376-arch/New`
> Active branch: `rebuild/bourse-only`
> Last tree inventory: 2027-01-01
> This map describes the repository tree at the inventory commit. If a change adds, removes, or moves files, update this document in the same change.

## 1. Product boundary

This repository is the Kotlin/Android Native rebuild of the Bourse surface only. Keyhan and unrelated legacy pages are out of scope. The product includes market overview, TSETMC market data, Codal disclosures/fundamentals, Stock Hunter, Aper, technical/domain analytics, and a Persian RTL Android interface.

## 2. Gradle modules and dependency direction

```text
:androidApp  ->  :core:data  ->  :core:domain
      |                |
      +----------------+
```

- **`:androidApp`** — Android entry point, Compose UI, screen state/controllers, Android-facing provider gateways, app packaging and app-level tests.
- **`:core:data`** — provider-neutral contracts plus TSETMC/Codal transport, endpoints, parsing, adapters and data validation. Depends on domain types.
- **`:core:domain`** — market entities/value objects, trading-state rules, technical indicators, Hunter scoring, Aper peak scanning, profitability analysis and backtest engine. Keep it deterministic and independent of Android/network code.

Root Gradle files: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`; wrapper: `gradlew`, `gradlew.bat`, `gradle/wrapper/`.

## 3. Source tree

```text
.
├── .github/workflows/
│   ├── ci.yml
│   ├── ktlint-format.yml
│   └── provider-smoke.yml
├── androidApp/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── res/drawable/ic_launcher.xml
│       │   └── kotlin/ir/sarmayehyar/app/
│       │       ├── NativeBourseActivity.kt
│       │       ├── NativeAppShell.kt
│       │       ├── NativeHunterScreen.kt
│       │       ├── NativeIndustryIndicesCard.kt
│       │       ├── NativeSuggestScreen.kt
│       │       ├── NativeWatchlistScreen.kt
│       │       ├── NativeAperScreen.kt
│       │       ├── NativeCombinedScreen.kt
│       │       ├── HunterScanController.kt
│       │       ├── CodalSearchController.kt
│       │       ├── TsetmcAndroidGateway.kt
│       │       └── CodalAndroidGateway.kt
│       └── test/kotlin/ir/sarmayehyar/app/
│           ├── HunterScanControllerTest.kt
│           ├── CodalSearchControllerTest.kt
│           ├── AperScanControllerTest.kt
│           ├── TsetmcAndroidGatewayTest.kt
│           └── CodalAndroidGatewayTest.kt
├── core/
│   ├── domain/
│   │   ├── build.gradle.kts
│   │   └── src/
│   │       ├── main/kotlin/ir/sarmayehyar/domain/
│   │       │   ├── AperPeakScanner.kt
│   │       │   ├── BacktestEngine.kt
│   │       │   ├── InstrumentTradingCondition.kt
│   │       │   ├── MarketCandle.kt
│   │       │   ├── MarketObservation.kt
│   │       │   ├── MarketSnapshot.kt
│   │       │   ├── PeakRadar.kt
│   │       │   ├── PortfolioValuation.kt
│   │       │   ├── OrderBook.kt
│   │       │   ├── FinancialHealthScoring.kt
│   │       │   ├── QuarterlyProfitabilityAnalyzer.kt
│   │       │   ├── StockHunterScoring.kt
│   │       │   ├── SuggestionScoring.kt
│   │       │   ├── TechnicalIndicators.kt
│   │       │   └── TradingDay.kt
│   │       └── test/kotlin/ir/sarmayehyar/domain/
│   │           ├── AperPeakScannerTest.kt
│   │           ├── BacktestEngineTest.kt
│   │           ├── InstrumentTradingClassifierTest.kt
│   │           ├── MarketCandleTest.kt
│   │           ├── MarketObservationTest.kt
│   │           ├── MarketSnapshotTest.kt
│   │           ├── PeakRadarTest.kt
│   │           ├── OrderBookReconstructorTest.kt
│   │           ├── FinancialHealthScoringTest.kt
│   │           ├── QuarterlyProfitabilityAnalyzerTest.kt
│   │           ├── StockHunterScoringTest.kt
│   │           ├── TechnicalIndicatorsTest.kt
│   │           └── TradingDayTest.kt
│   └── data/
│       ├── build.gradle.kts
│       └── src/
│           ├── main/kotlin/ir/sarmayehyar/data/
│           │   ├── provider/
│           │   │   ├── MarketSnapshotAssembler.kt
│           │   │   ├── ProviderContracts.kt
│           │   │   └── IndustryIndexContracts.kt
│           │   ├── tsetmc/
│           │   │   ├── TsetmcBestLimitsParser.kt
│           │   │   ├── TsetmcBestLimitsProvider.kt
│           │   │   ├── TsetmcCandleHistoryProvider.kt
│           │   │   ├── TsetmcClientTypeHistoryParser.kt
│           │   │   ├── TsetmcClientTypeHistoryProvider.kt
│           │   │   ├── TsetmcClientTypeSnapshotParser.kt
│           │   │   ├── TsetmcClosingPriceInfoParser.kt
│           │   │   ├── TsetmcCurrentClientTypeProvider.kt
│           │   │   ├── TsetmcDailyCandlesParser.kt
│           │   │   ├── TsetmcEndpoints.kt
│           │   │   ├── TsetmcInstrumentDetailsProvider.kt
│           │   │   ├── TsetmcInstrumentInfoParser.kt
│           │   │   ├── TsetmcInstrumentSearchParser.kt
│           │   │   ├── TsetmcInstrumentSearchProvider.kt
│           │   │   ├── TsetmcInstrumentStatusMapper.kt
│           │   │   ├── TsetmcIntradayCandleHistoryProvider.kt
│           │   │   ├── TsetmcMarketSnapshotProvider.kt
│           │   │   ├── TsetmcMarketWatchParser.kt
│           │   │   ├── TsetmcMarketWatchProvider.kt
│           │   │   ├── TsetmcRawClient.kt
│           │   │   ├── TsetmcTradeHistoryParser.kt
│           │   │   ├── TsetmcTradingStatusProvider.kt
│           │   │   ├── TsetmcIndustryIndexParser.kt
│           │   │   ├── TsetmcIndustryIndexProvider.kt
│           │   │   └── TsetmcUrlConnectionTransport.kt
│           │   └── codal/
│           │       ├── CodalContracts.kt
│           │       ├── CodalDisclosureSearchAdapter.kt
│           │       ├── CodalDisclosureSearchParser.kt
│           │       ├── CodalDocumentClient.kt
│           │       ├── CodalDocumentUrl.kt
│           │       ├── CodalQuarterlyFinancialsClient.kt
│           │       ├── CodalRawClient.kt
│           │       ├── CodalReferenceData.kt
│           │       ├── CodalSearchUrl.kt
│           │       ├── CodalStatementSheetClient.kt
│           │       └── CodalStatementSheetParser.kt
│           └── test/kotlin/ir/sarmayehyar/data/
│               ├── provider/
│               │   ├── MarketSnapshotAssemblerTest.kt
│               │   └── ProviderContractsTest.kt
│               ├── tsetmc/ (one focused test per parser/provider/transport; includes TsetmcIndustryIndexParserTest.kt)
│               └── codal/ (contract, parser, client and URL tests; see directory)
├── docs/
│   ├── ARCHITECTURE.md
│   ├── BACKTESTING.md
│   ├── CODAL_API.md
│   ├── CODAL_INTEGRATION.md
│   ├── CODAL_QUARTERLY_PROFITABILITY.md
│   ├── CODAL_SERVICE_INVENTORY.md
│   ├── ENGINEERING_STANDARD.md
│   ├── INSTRUMENT_TRADING_STATE.md
│   ├── PROJECT_MAP.md  (this file)
│   ├── PROVIDER_LIVE_VALIDATION.md
│   ├── QUALITY_GATES.md
│   ├── TECHNICAL_INDICATORS.md
│   ├── TSETMC_PROVIDER.md
│   └── UNIFIED_MARKET_DATA.md
├── build.gradle.kts
├── gradle.properties
├── gradle/wrapper/
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties
├── gradlew
├── gradlew.bat
├── settings.gradle.kts
├── .editorconfig
├── .gitignore
└── README.md
```

The tree above groups the repetitive test inventory by package. The authoritative exact file list is the repository tree at the inventory commit; use a targeted tree refresh only when the map may be stale.

## 4. Responsibility map — where to work

| Work area | Primary files | Boundary |
|---|---|---|
| Android app lifecycle / root screen | `NativeBourseActivity.kt` | Compose entry and gateway lifecycle |
| Navigation / app shell | `NativeAppShell.kt` | Bourse-only screen composition |
| Combined symbol analysis | `NativeCombinedScreen.kt` | Codal quarterly fundamentals plus peak radar |
| Suggestions / watchlist | `NativeSuggestScreen.kt`, `NativeWatchlistScreen.kt` | Bourse suggestions and persisted price alerts |
| Market overview / symbol detail | `NativeBourseActivity.kt`, `TsetmcAndroidGateway.kt` | UI calls gateway; parsing stays in data |
| TSETMC transport and endpoints | `TsetmcUrlConnectionTransport.kt`, `TsetmcEndpoints.kt`, `TsetmcRawClient.kt` | HTTP, timeout/size policy, endpoint access |
| TSETMC parsing/providers | `core/data/.../tsetmc/` | Convert provider payloads to validated domain/data contracts, including industry-index catalog and history |
| Codal transport and URLs | `CodalRawClient.kt`, `CodalDocumentClient.kt`, `CodalDocumentUrl.kt`, `CodalSearchUrl.kt` | URL validation, pacing, bounded document retrieval |
| Codal financials/disclosures | `core/data/.../codal/` | Parse disclosures, statements and quarterly data |
| Android Codal integration | `CodalAndroidGateway.kt`, `CodalSearchController.kt` | Android threading and UI orchestration |
| Stock Hunter orchestration | `HunterScanController.kt`, `NativeHunterScreen.kt` | Scan stages, request lifecycle, display state; includes the TSETMC industry-index card |
| Hunter algorithm | `StockHunterScoring.kt` | Domain scoring; do not change without explicit approval |
| Peak radar / suggestions | `PeakRadar.kt`, `SuggestionScoring.kt` | Deterministic domain analytics and weighted suggestion score |
| Aper algorithm | `AperPeakScanner.kt`, `NativeAperScreen.kt` | Peak/breakout rules and presentation; preserve baseline |
| Indicators | `TechnicalIndicators.kt` | Deterministic calculations |
| Backtesting | `BacktestEngine.kt`, `docs/BACKTESTING.md` | Point-in-time execution simulation and validation |
| Shared market contracts | `ProviderContracts.kt`, domain market models | Provider-neutral data boundary |
| CI / provider smoke | `.github/workflows/ci.yml`, `.github/workflows/provider-smoke.yml` | Fast CI vs manually invoked live checks |

## 5. Main data-flow model

```text
TSETMC / Codal
      |
      v
core:data — transport -> raw client -> parser/provider -> validated contracts
      |
      v
core:domain — market models -> indicators / fundamental analysis / Hunter / Aper / backtest
      |
      v
androidApp — gateways/controllers -> Compose Bourse screens
```

This is the intended and observed high-level boundary, not a claim that every feature is already fully wired end-to-end. Confirm actual call sites before changing a flow. Do not move provider parsing into Compose/UI.

## 6. Current development priorities and protected behavior

1. TSETMC connectivity, correctness, freshness and coverage across the Bourse workflows.
2. Codal connectivity, disclosure/statement parsing and trustworthy fundamental data.
3. Stock Hunter integration and data quality.
4. Aper after the first three priorities.

Preserve these rules:
- Missing, stale, malformed and genuine zero values are different states; never coerce unavailable data to zero.
- Market observations must retain source, event/receive timestamps and freshness/quality context.
- Hunter scoring/ranking/weights/selection and baseline strategy behavior are protected; do not alter them without explicit user approval.
- Exit assessment and natural-person ownership analytics remain independent of Hunter score.
- Keep experimental strategy changes in shadow mode until validated and approved.
- No look-ahead bias; backtests must account for fees, slippage, suspensions, price limits and realistic execution.
- Keyhan and legacy pages remain excluded.

## 7. Low-GitHub-usage working protocol

This document is the first navigation stop. To reduce API calls, tokens, latency and unnecessary repository traffic:

1. **Do not request a recursive repository tree on every turn.** Use this map. Refresh the tree only after structural changes, when a path is missing, or when the map is suspected stale.
2. **Read only the target file(s).** Use raw-file fetch by exact path and branch. Avoid fetching README, architecture, whole folders or large source files when the relevant symbol can be located with repository code search or a narrow line range.
3. **Batch independent reads.** Fetch the small set of files needed for one task together; do not repeatedly fetch the same file within a task.
4. **Prefer targeted search over broad search.** Search exact class/function names and paths; limit results. Never search the entire account when the destination repository is known.
5. **Use diffs before full-file rereads.** After edits, inspect the changed-file diff and run only relevant fast tests. Do not reread unrelated files.
6. **Keep CI economical.** Fast deterministic unit tests belong in normal CI. Live-provider/network tests and expensive scans remain separate/manual or scheduled. Do not trigger repeated workflows just to poll status.
7. **Do not poll or enumerate workflows unless a run was actually requested or triggered.** A commit without a workflow run is not a successful CI result.
8. **Avoid redundant commits.** Combine independent, non-conflicting edits into one reviewed change. Do not create documentation-only commits for trivial wording updates unless the map becomes materially inaccurate.
9. **Track repository state.** At the start of a work session, check the branch head once. If unchanged from the last known SHA, reuse the map and prior verified context; if changed, inspect the commit diff rather than rescanning the entire tree.
10. **Protect reference repositories.** `Sarmayehyar-NEW` and `Sarmayehyar-Accuracy` remain read-only sources. All implementation changes belong only in `mrerror1376-arch/New`, branch `rebuild/bourse-only`.

## 8. Minimal task workflow for future sessions

- Identify the feature and exact entry point from Sections 3–4.
- Check current branch HEAD once.
- Read only the relevant implementation, its contract/model, and the directly related test.
- Make all independent, non-conflicting changes together.
- Review the complete diff; run the smallest sufficient deterministic tests.
- Commit only after review. Verify the commit and any actually-triggered workflow.
- Update this map only if paths, module boundaries, responsibility assignments or development invariants change.

## 9. Known boundaries / not yet certified

The presence of a class or test file in this map does not prove a feature is complete, live-connected, production-ready or fully covered. Live TSETMC/Codal behavior, end-to-end wiring, full-market scan coverage, release APK security and predictive performance require separate evidence and validation. Treat the code and tests—not this index—as the source of truth for implementation details.
