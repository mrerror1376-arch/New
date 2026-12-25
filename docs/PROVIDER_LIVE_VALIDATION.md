# Provider live validation runbook

## Order of operations

Run the provider checks in this order. Do not start Hunter acceptance until both providers have passed.

1. **TSETMC first** — run the `Provider live smoke tests` workflow and require the `tsetmc-live` job to pass.
2. **Codal second** — the workflow starts `codal-live` only after `tsetmc-live` succeeds. Require the Codal job to pass independently.
3. **Hunter third** — validate the Android app against the same session after both provider checks pass. A provider smoke pass alone does not prove that the app's complete Hunter path is correct.

## TSETMC checks

The live smoke job resolves the exact `فولاد` instrument code and checks:

- instrument search and exact symbol identity;
- bulk market-watch quote fields;
- closing/last price and exchange event timestamp;
- instrument metadata and daily history;
- client-type snapshot and history;
- best-limits response envelope (raw feed only; not trusted queue depth);
- detailed trade history for the latest reported trading date, including valid non-cancelled trades.

Record the workflow URL, UTC check time, HTTP/content-type failures, and the reported exchange event time. A successful HTTP response is not enough: symbol identity, required fields, and non-empty valid history must also pass.

## Codal checks

After TSETMC passes, the Codal job checks the live disclosure-search response for `فولاد`, JSON content type, the `Letters` envelope, and parser-required disclosure fields. Record the workflow URL, check time, returned row counts, and any HTTP or schema failure.

This smoke check covers disclosure search only. It does **not** certify report-document downloads, statement-sheet parsing, quarterly financial history, or financial calculations. Those require a separate in-app validation against an actual report and its sheet data.

## Hunter acceptance after both providers pass

Use the same instrument and trading session where possible. Verify that:

- the app's displayed symbol and instrument identity match TSETMC;
- quote values and timestamps are current for the exchange session, with stale/closed-market data clearly distinguishable;
- daily candles, independently aggregated 3-hour / 1-hour / 5-minute candles, and client-type history load without silent substitution or fabricated zero values;
- source failures and missing fields remain visible as unavailable data, not valid zeroes;
- the Hunter scan completes and its existing scoring/ranking behavior is unchanged by provider validation work.

Capture sanitized evidence (symbol, source, event/receipt timestamps, field presence, and result status); do not store credentials or personal data in fixtures.

## Environment limitation

The GitHub-hosted smoke runner is an external connectivity probe, not the Android app's deployment network. TSETMC or Codal may behave differently by region, network, or time. If a hosted runner is blocked, record that as an environment/connectivity result; do not interpret it as proof that the provider parser is broken or that the app is production-ready. Final acceptance must include the Android app on the intended user network.

## Current acceptance rule

Do not label either provider as live/complete, and do not accept Hunter as validated, solely because code builds or offline unit tests pass. Keep live provider checks separate from the fast deterministic CI workflow.
