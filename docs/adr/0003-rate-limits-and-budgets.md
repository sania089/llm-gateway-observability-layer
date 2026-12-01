# 3. Rate limits and budgets

Status: accepted (2026-12-02)

## Context

One API key must not starve the others or spend the shared free-tier quota. Limits have to hold when many requests
arrive at once, on any number of gateway instances. How many tokens a request uses is only known after it ends.

## Decision

- **Per-minute limits** (requests and tokens) are Bucket4j token buckets in Redis. They refill continuously, not
  at the start of each minute.
- **Day and month limits** (cost budgets, token budgets, provider share) are Redis counters. One Lua script
  checks and increments all of a request's counters, so it takes from all of them or from none.
- **Reserve, then settle.** Before the provider call the gateway holds the worst case: the estimated prompt
  tokens plus `max_tokens`. Afterwards it replaces that with the real usage. Parallel requests therefore cannot
  all pass a check against the same stale total.
- **Order:** the requests-per-minute check runs before the cache lookup, everything else only after a miss. A
  cache hit counts as a request, but uses no tokens, budget or provider share.
- **Provider share:** a key may use at most a percentage (default 50) of each provider's daily request and token
  quota, with the day starting at midnight in the provider's reset zone.
- **Cost budgets** use notional cost. A model with no price is refused (403 `model_not_priced`) for a key with a
  cost budget, because the budget could not be enforced.
- **Lost budget counters are rebuilt** from `request_logs`. Redis evicts keys with a TTL under cache memory
  pressure, and a budget must not silently reset.
- **Redis down:** `on-redis-error` is `reject` (503) by default, or `allow`.

## Consequences

- A limit is never exceeded by admission, but actual usage can pass it when the prompt estimate (4 characters per
  token) is low or reasoning tokens go beyond `max_tokens`.
- A key close to a limit can be refused although the real usage would have fitted, and concurrent requests hold
  each other's headroom until they settle. A tokens-per-minute limit below `max_tokens` (default 2048) only
  works if clients send a smaller `max_tokens`.
- A rebuilt budget misses requests still running or not yet written by the async log writer, and any log entry
  that was dropped. Provider-share and per-minute counters are not rebuilt, so losing them resets them.
- The share counts gateway requests, not retries. The share is per provider, while Groq limits each model.
- A request rejected by a later limit has still used one of the key's requests per minute.
- If the gateway stops mid-request, or Redis fails during settlement, the worst case stays held until its window
  ends.
- With the default `reject` policy and provider share, a Redis outage stops all uncached traffic.
- A changed per-minute limit starts a new, full bucket.
- The local provider throttle from Day 3 is still in memory and per instance.
