# ADR 6: Metrics, alerts and structured logging

Status: accepted (Day 10)

## Context
Operators need to see traffic, latency, tokens, cost and provider health, and to follow one request through the logs.
Model names are supplied by clients and API keys grow over time, so both can multiply time series without limit.

## Decision
- Traffic meters live in `metrics/GatewayMetrics` and are recorded where a call's outcome is known. Cost is recorded by
  the async log writer, which is where requests are priced.
- A model is a tag value only if it is in the routing configuration or a provider has answered for it; otherwise it is
  `other`. API keys are tagged by id, never by owner. Both sets are capped (`gateway.metrics`).
- The `key` tag is on counters only. The latency histogram has none and uses ten fixed buckets, to keep series low.
- Circuit state comes from Resilience4j's own meter.
- Dashboards and alert rules are files in `deploy/`, provisioned on start. Alert rules have `promtool` tests in CI.
- Console logs use Spring Boot's ECS JSON format in every environment. A filter that runs before authentication puts
  `request_id` in the MDC; the client's `x-request-id` is accepted only if short and free of spaces and quotes.

## Consequences
- Percentiles are interpolated between buckets, so they are approximate.
- Meters are per process and reset on restart; exact history and billing figures come from `request_logs`.
- After a restart, an unconfigured model shows as `other` until it has been answered once.
- There is no Alertmanager, so alerts are visible in Prometheus but not delivered anywhere.
- Logs written outside a request (startup, the log writer) have no `request_id`.
