# 9. Redis for state shared between instances

Status: accepted (2026-12-08; in use since day 5)

## Context

Rate limits, budgets, quota counters and cached responses must be the same whichever instance serves a request, and
they are read on the request path.

## Decision

- Redis holds them all, with atomic operations: Bucket4j token buckets and scripted day and month counters.
- Every entry has a TTL. Postgres stays the record of what happened; lost budget counters are rebuilt from it.
- Commands time out after 250 ms. What happens then depends on what is lost: the cache and quota tracking fail
  open, rate limiting follows `gateway.rate-limit.on-redis-error` (`reject` by default).
- Concurrent updates of one bucket are batched into a single round trip. Without this, 300 concurrent callers on
  one key made most requests fail with `503 rate_limiter_unavailable` while Redis itself was idle.

## Consequences

- With Redis down and the policy `allow`, each request waits out several timeouts, about 1.5 s extra.
- The per-provider requests-per-minute throttle is **not** in Redis; it is per instance
  ([ADR 1](0001-notional-cost-and-quota-tracking.md)). Running several instances multiplies it.
