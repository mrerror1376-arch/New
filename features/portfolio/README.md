# Portfolio feature boundary

**Status:** planned scaffold; no runtime implementation.

Owns user-entered assets, transactions, positions, cost basis, realized/unrealized P&L, and portfolio aggregation.

Consumes normalized quotes through domain-facing contracts. It must not scrape providers, parse TSETMC payloads, or own provider credentials. Missing or stale quotes must remain visible as such and must never be silently replaced with zero.

Initial tests when implemented: transaction arithmetic, partial disposals, average cost, valuation with missing/stale prices, and total reconciliation.
