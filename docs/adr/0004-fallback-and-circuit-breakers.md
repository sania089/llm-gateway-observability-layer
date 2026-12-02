# 4. Fallback and circuit breakers

Status: accepted (2026-12-03)

## Context

A free-tier provider can be down, slow or out of quota at any time. Clients should still get an answer when the
other provider can give one, without retries multiplying the wait or the quota spent.

## Decision

- **Chains are per model**, configured in `gateway.routing.models`. A row in `model_routes`, set through
  `/admin/v1/routes`, replaces a model's chain without a deploy. The default chains cross providers.
- **Retry, then fall back.** Retries stay on one model (in the provider layer); the chain moves on only when that
  model still fails.
- **Fallback triggers** are failures another target might not have: upstream 5xx, timeout or 429, the local
  throttle, an open circuit, a missing provider key and a used-up provider share. A rejected request (4xx) or a
  used-up key budget is returned as it is.
- **One circuit breaker per provider** (Resilience4j). Only 5xx, timeouts and upstream 429s count as failures. It
  is checked before the local throttle, so calls to a broken provider do not queue.
- **One time budget per request** (`request-budget`): no retry or fallback starts after it.
- **Unfit targets are skipped up front:** a request larger than a model's context window, or than its provider's
  tokens-per-minute quota, is never sent there.
- **Streams fall back only before the first chunk**, so a client never sees two answers spliced together.
- **Reservations follow the target.** What was held for a failed target is settled before the next one is reserved.
- **Fallbacks are visible:** the `x-gateway-fallback` header (ASCII `->`, as header values cannot carry an arrow),
  `gateway.routing.fallbacks`, and `requested_model` next to `model` in `request_logs`.
- **A fallback answer is not cached**, or the requested model's cache would keep serving another model's answer
  after it recovered.

## Consequences

- The time budget does not cut off a call already running, so a request can overrun it by up to one provider read
  timeout.
- Breaker state is in memory and per instance: each instance discovers an outage on its own.
- The breaker is per provider although Groq limits each model, so 429s from one Groq model can open the circuit
  for all of them.
- A fallback model may answer differently. Clients that care can check the header or the response's `model`.
- Planning a request reads the model's override from Postgres, one more query on the request path.
- The token estimate behind the fit check is rough (4 characters per token), so a borderline request can still be
  refused upstream, which does not trigger a fallback.
