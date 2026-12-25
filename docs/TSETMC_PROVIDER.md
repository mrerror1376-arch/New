# TSETMC provider integration

## Scope

The current adapter slice includes endpoint construction, a guarded raw HTTP
boundary, and strict parsers for instrument search, instrument fundamentals/metadata, current closing-price information, and dated client-type history.
It does not claim that the upstream service is live.

## Routes under evaluation

Base URL: `https://cdn.tsetmc.com/api/`

| Capability | Route |
|---|---|
| Symbol search | `Instrument/GetInstrumentSearch/{query}` |
| Instrument metadata and fundamentals | `Instrument/GetInstrumentInfo/{insCode}` |
| Instrument identity and sector | `Instrument/GetInstrumentIdentity/{insCode}` |
| Latest closing/last price and trading state | `ClosingPrice/GetClosingPriceInfo/{insCode}` |
| Daily chart history | `ClosingPrice/GetChartData/{insCode}/D` |
| Daily closing history fallback | `ClosingPrice/GetClosingPriceDailyList/{insCode}/0` |
| Real/legal client snapshot | `ClientType/GetClientType/{insCode}/1/0` |
| Real/legal client history | `ClientType/GetClientTypeHistory/{insCode}` |
| Best limits / order-book updates | `BestLimits/{insCode}` |
| Historical best-limits updates | `BestLimits/{insCode}/{yyyyMMdd}` |
| Instrument state by day | `MarketData/GetInstrumentState/{insCode}/{yyyyMMdd}` |

The route catalog is based on publicly available community-maintained endpoint
references and must be treated as provisional. Some routes may return empty
payloads, change behavior, or be unavailable outside market hours.

## Data interpretation rules

- In the client-type history schema, `I` denotes حقیقی and `N` denotes حقوقی.
  Net value is computed as buy value minus sell value; it is signed and must
  never be clamped to zero.
- The instrument-info parser validates the requested instrument code, requires symbol/name, and preserves optional EPS, sector, share count, base volume, and price limits as null when absent.
- The closing-price parser checks the requested instrument code, keeps absent price/activity fields null, validates the daily low/high range, and requires at least one actual price field. Instrument status is carried separately from price data.
- The best-limits parser emits individual provider updates, not a reconstructed order-book snapshot. The parsed `number` field identifies the book level; it is **not** a verified event sequence. The current adapter does not establish a sequence number, snapshot marker, or replay cursor. Consequently, raw TSETMC best-limits updates must not be fed into the sequence-aware reducer by treating level number, array position, receive time, or a guessed counter as sequence. The order-book domain contract accepts only an independently verified monotonic sequence and an explicit baseline snapshot. Until the provider schema supplies those guarantees, production reconstruction remains unsupported and visible depth must remain unavailable/incomplete.
- The sequence-aware order-book reducer invalidates depth on duplicate/out-of-order events, sequence gaps, backwards event time, duplicate prices, or crossed/locked books. It exposes no bid/ask depth after invalidation and requires a new baseline snapshot to recover. Decimal prices are compared numerically, not by scale-sensitive textual representation. This reducer is deterministic and network-independent; it does not prove that the current TSETMC feed supports reconstruction.
- Missing order volumes remain null; they are never coerced to zero.
- The history parser requires all fields used by the calculation. Missing or
  malformed numeric fields invalidate the record instead of becoming zero.
- Daily OHLCV candles are parsed from `closingPriceDaily` rows returned by `GetClosingPriceDailyList/{insCode}/0`: `dEven` is the Gregorian trading date, `priceFirst` is open, `priceMax`/`priceMin` are high/low, `pClosing` is close, and `qTotTran5J` is volume. The parser validates instrument identity, date uniqueness, integer volume and OHLC invariants, then sorts chronologically. It does not infer a ChartData schema.
- Daily price history is reported as unadjusted by the community reference.
  Trading-halt placeholder rows may carry zero volume and placeholder prices.
  Do not calculate returns from those rows until halt filtering and corporate
  action adjustment have been implemented and tested.

## Connectivity and deployment caveat

A community-maintained TSETMC integration reference reports that the CDN API
has returned geo-block responses from outside Iran since July 2026. Treat this
as an operational risk that must be rechecked from the actual deployment
network; it is not an official TSETMC service-level guarantee.

If direct requests are geo-blocked, the app must not pretend that the data is
live. Production connectivity may require a controlled Iran-based server-side
relay. Keep relay credentials on the server, never in the Android APK. The
transport abstraction is deliberately injectable so the direct and relay
implementations can be tested separately.

The concrete transport must send a browser-like `User-Agent` and an
`Accept: application/json` header; some endpoints are reported to return
empty data without a User-Agent. Network calls must execute off the UI thread.

References:
- https://github.com/amirziveh/tsetmc-skill/blob/master/references/tsetmc-api-endpoints.md
- https://github.com/amirziveh/tsetmc-skill/blob/master/references/data-schemas.md
- https://github.com/Glyphack/pytse-client/blob/master/pytse_client/tse_settings.py
- https://github.com/amirziveh/tsetmc-skill/blob/master/SKILL.md

## Integration gates before production use

1. Verify each route with a dated live smoke test from the intended deployment
   network and record HTTP status, content type, payload size, and capture time.
2. Save sanitized response fixtures; never make unit tests depend on the network.
3. Validate the JSON envelope and required fields before mapping to domain types.
4. Preserve source event time and local receive time separately.
5. Treat empty arrays, missing keys, nulls, stale values, and numeric zero as
   different states.
6. Add rate limiting, bounded retries for transient failures, and cache policy
   only after the endpoint behavior is measured.
7. Do not use a route for ranking or signals until its schema and freshness
   behavior have passed contract tests.
