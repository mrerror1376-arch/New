# Non-equity markets feature boundary

**Status:** planned scaffold; no runtime implementation.

Reserved for gold, currency, and investment-fund market data. Provider adapters belong in the data layer; feature logic consumes normalized domain values.

This area must not duplicate or move the existing TSETMC equity integration. Each quote must retain source, observation time, currency/unit, and freshness. Provider outages and stale values must not be presented as live prices.

Initial tests when implemented: unit conversion, quote freshness, source disagreement, and missing/invalid data handling.
