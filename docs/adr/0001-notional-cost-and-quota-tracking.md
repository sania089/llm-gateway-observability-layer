# 1. Notional cost and quota tracking

Status: accepted (2026-12-01)

## Context

Both providers are used on free tiers, so real spend is zero. Budgets, dashboards and cache savings still need a
meaningful cost, and the free-tier quota is the resource that can actually run out.

## Decision

- **Notional cost** is tokens × paid list price, stored per request as integer micro-dollars. `actual_cost_micros`
  is a separate column that is always 0.
- Prices live in `model_pricing` with an `effective_from` date. A price change is a new row, so history is not rewritten.
- Cost is calculated on the **async log-writer thread**, which keeps pricing off the request path. A new price row
  applies from the next flush.
- An unknown price gives a **null** cost, not 0, plus the `gateway.cost.unpriced` counter.
- Cost is rounded half up once per request, so each row is within 1 micro-dollar. Very cheap requests can round to 0.
- If the provider reports no usage, tokens are estimated at about 4 characters each and flagged `tokens_estimated`.
- **Quota counters live in Redis** so all instances share them. Every upstream attempt is counted, retries included.
  Tracking fails open: with Redis down, requests continue and the remaining-quota gauges read NaN.

## Consequences

- Quota windows are fixed calendar minutes and days, so they only approximate the providers' accounting.
- Quota is tracked per provider, while Groq enforces it per model, so the remaining figure is conservative when
  several models are in use.
- Usage that is never reported (for example a call that times out before any output) cannot be counted.
- With Redis down, each call can wait up to the 250 ms Redis timeout twice.
- Enforcement is unchanged: the requests-per-minute throttle is still in memory and per instance.
