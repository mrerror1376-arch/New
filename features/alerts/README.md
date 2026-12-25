# Alerts feature boundary

**Status:** planned scaffold; no runtime implementation.

Reserved for user-defined price/indicator conditions and notification orchestration. Alert evaluation consumes timestamped normalized data; it must not fetch providers directly or treat stale data as a fresh trigger.

Initial tests when implemented: threshold crossings, duplicate suppression, stale-data suppression, and delivery retry/idempotency.
