# Codal integration boundary

## Status

This document defines the first provider-neutral contract only. There is no
Codal network adapter, live connectivity guarantee, financial-statement parser,
or production data cache in this repository yet.

Codal does not publish a stable, documented public developer API. Public
implementations report using the website's search endpoints and report pages;
those are undocumented interfaces and may change. Availability can also vary
by network location and anti-automation/rate-limit policy. Therefore no
undocumented URL or response schema is treated as a stable contract here.

## First implementation boundary

- `CodalDisclosureSearchQuery` represents user intent without exposing
  provider-specific query parameter names.
- `CodalDisclosureSummary` is a normalized result. An adapter must validate
  every required upstream field before constructing it.
- `CodalJalaliDate` retains the source calendar and exact zero-padded text.
  Conversion to Gregorian is intentionally not implemented until a tested
  Jalali calendar dependency and exchange-calendar policy are selected.
- `ProviderResult.Failure` remains distinct from a successful empty result.
- `CodalProviderCapabilities` exposes unavailable capability state explicitly.

## Operational requirements before a live adapter

1. Verify the current search request and response against Codal itself from a
   supported Iranian network. Record sanitized fixtures and retrieval date.
2. Verify the letter detail page and statement sheet structure separately;
   do not infer statement table columns from search results.
3. Use a single serialized request queue, conservative pacing, bounded
   exponential backoff, and a circuit breaker for HTTP 429/captcha responses.
4. Cache successful responses with source timestamp and retrieval timestamp.
   Never refresh a cache entry by replacing it with an empty or malformed
   response.
5. Do not retry authentication, malformed payload, or policy-block responses
   as if they were transient network errors.
6. Add offline fixture tests for missing fields, Persian/Arabic digits,
   negative accounting values, units, duplicate rows, partial statements,
   and changed upstream markup.
7. Keep financial statement parsing separate from ratio calculations.
   Preserve the original label, unit, period, audit status and source filing.
8. Do not calculate EPS, margins or growth when required statement lines,
   comparative periods or unit metadata are missing.
9. Keep all Codal-derived fundamental analytics independent from Hunter/Aper
   weights and ranking until separately reviewed and explicitly approved.

## Planned sequence

- C0: provider-neutral contracts and validation (implemented in this change).
- C1: verified search adapter and sanitized offline fixtures.
- C2: filing detail and statement-sheet extraction.
- C3: normalized financial statement model with unit/period provenance.
- C4: fundamental ratios and period-over-period comparisons.
- C5: UI integration after reliability and data-quality acceptance.

## Scope and licensing

Only independently authored contracts and tests belong in this repository.
Do not copy code, fixtures or implementation from third-party Codal clients
without reviewing their license and compatibility with the intended product.
