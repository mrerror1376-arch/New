# Analytics feature

**Status:** executable Kotlin/JVM calculations with unit tests; not yet connected to live market data or an Android UI.

Current indicators:
- Simple moving average (SMA), with null warm-up values.
- Exponential moving average (EMA), seeded by a complete SMA window.
- Wilder relative strength index (RSI).
- Bollinger bands using population standard deviation.

All calculations are deterministic and consume caller-supplied values. They do not fetch prices, infer missing candles, or silently replace missing data with zero. Callers remain responsible for supplying ordered, valid observations and checking freshness before calculation.

Analytics must avoid look-ahead bias. Independent metrics must remain independent: exit suitability and natural-shareholder percentage must not affect Hunter score, weights, ranking, or selection. No profitability claim without out-of-sample or walk-forward validation.
