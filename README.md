# LLM Gateway & Observability Layer

A Spring Boot proxy in front of LLM providers with caching, rate limiting, cost tracking, model fallback, prompt versioning, and a metrics dashboard.

See [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) for the roadmap and [DEV_STANDARDS.md](DEV_STANDARDS.md) for coding standards.

## Quickstart

Requires JDK 25, Maven, and Docker.

```bash
# 1. Start infrastructure (Postgres :5433, Redis :6379, Prometheus :9090, Grafana :3000)
cd deploy && docker compose up -d

# 2. Run the gateway (http://localhost:8080). It does not read .env itself, so export it first.
set -a; source ../.env; set +a
cd ../backend && mvn spring-boot:run
```

On Windows PowerShell, from `backend/`, load `.env` like this:

```powershell
Get-Content ../.env | Where-Object { $_ -match '^\s*[^#\s][^=]*=' } |
  ForEach-Object { $name, $value = $_ -split '=', 2; Set-Item "env:$($name.Trim())" $value.Trim() }
mvn spring-boot:run
```

By default the gateway connects to the Compose Postgres on port 5433, so `POSTGRES_USER` and `POSTGRES_PASSWORD`
must be that database's credentials. Postgres applies them only when the data volume is first created. To use
another database, set `DB_URL` as well.

Check it works:

- Health: http://localhost:8080/actuator/health
- Metrics: http://localhost:8080/actuator/prometheus
- Grafana: http://localhost:3000 (user `admin`, password from `GRAFANA_ADMIN_PASSWORD`, default `change-me`)

## API keys

Every `/v1/**` call needs a gateway key (`Authorization: Bearer gw-...`). Start the gateway with `GATEWAY_ADMIN_KEY` set, then create a key. The raw key is shown **once**; only its SHA-256 hash is stored.

```bash
curl -X POST http://localhost:8080/admin/v1/api-keys \
  -H "Authorization: Bearer $GATEWAY_ADMIN_KEY" -H "Content-Type: application/json" \
  -d '{"owner": "my-app"}'
```

Each request is recorded in the `request_logs` table (model, provider, latency, status, tokens; never prompt text).

## Cost and quota

Real spend on the free tiers is always zero. Each request stores a **notional cost** (`notional_cost_micros`,
millionths of a dollar): what the same tokens would cost at the paid list price. Prices are rows in `model_pricing`,
in micro-dollars per 1M tokens. To change one, insert a row with a later `effective_from`:

```sql
INSERT INTO model_pricing (provider, model, input_micros_per_million, output_micros_per_million, effective_from, free_tier)
VALUES ('groq', 'openai/gpt-oss-20b', 170000, 360000, now(), true);
```

A model with no price row gets a null cost and increments `gateway_cost_unpriced_total`.

Free-tier usage is counted in Redis, and `gateway_provider_quota_remaining{provider,resource,window}` shows what is
left for each limit you configure (`*_RPM`, `*_RPD`, `*_TPM`, `*_TPD`; see `.env.example`). If Redis is down,
quota tracking is skipped and the gauge reads `NaN` (whether requests are still served is set by
[rate limiting](#rate-limits-and-budgets)). Background: [ADR 1](docs/adr/0001-notional-cost-and-quota-tracking.md).

## Response cache

A repeated request is answered from Redis. It uses no provider quota, costs nothing, and the response carries
`x-gateway-cache: HIT` (otherwise `MISS`). Requests match when the model, messages, `temperature`, `top_p` and
`max_tokens` are identical; `stream` can differ. Each API key has its own entries.

| To | Do |
|---|---|
| Get a fresh answer and cache it | Send `Cache-Control: no-cache` |
| Keep an answer out of the cache | Send `Cache-Control: no-store` |
| Set one key's TTL (0 = off, max 604800) | Create it with `{"owner": "my-app", "cache_ttl_seconds": 300}` |
| Change the default TTL (1h) or turn caching off | `GATEWAY_CACHE_TTL`, `GATEWAY_CACHE_ENABLED=false` |

Hit rate in Prometheus:

```promql
sum(rate(gateway_cache_requests_total{result="hit"}[5m]))
  / sum(rate(gateway_cache_requests_total{result=~"hit|miss"}[5m]))
```

Quota and notional cost saved, from the request log:

```sql
SELECT provider, count(*) AS requests_saved, sum(total_tokens) AS tokens_saved,
       sum(saved_cost_micros) AS saved_micros
FROM request_logs WHERE cache_hit AND status = 200 GROUP BY provider;
```

Background: [ADR 2](docs/adr/0002-exact-match-response-cache.md).

## Rate limits and budgets

Each API key can have its own limits. A limit that is not set does not apply.

| Field | Limits |
|---|---|
| `requests_per_minute` | Requests, cache hits included |
| `tokens_per_minute` | Prompt and completion tokens |
| `daily_budget_micros`, `monthly_budget_micros` | Notional cost in millionths of a dollar, per UTC day and month |
| `daily_token_budget`, `monthly_token_budget` | Tokens per UTC day and month |
| `provider_share_percent` | Share (1-100) of each provider's daily quota; unset = `GATEWAY_PROVIDER_SHARE_PERCENT` (50) |

Set them when creating a key (`{"owner": "my-app", "limits": {...}}`) or later. `PUT` replaces **all** limits, so
send every one you want to keep. Changes apply from the next request.

```bash
curl -X PUT http://localhost:8080/admin/v1/api-keys/$KEY_ID/limits   -H "Authorization: Bearer $GATEWAY_ADMIN_KEY" -H "Content-Type: application/json"   -d '{"requests_per_minute": 20, "tokens_per_minute": 8000, "monthly_budget_micros": 5000000}'

curl http://localhost:8080/admin/v1/api-keys/$KEY_ID/limits -H "Authorization: Bearer $GATEWAY_ADMIN_KEY"
```

Before calling a provider the gateway holds the estimated prompt tokens plus `max_tokens`, then settles to the
real usage. Send a small `max_tokens` when a token limit is tight. Cache hits count only against
`requests_per_minute`.

A refused request gets `429` with an error code, and `Retry-After` when waiting will help:

| Code | Meaning |
|---|---|
| `rate_limit_exceeded` | Requests or tokens per minute |
| `request_exceeds_token_limit` | The request alone is over `tokens_per_minute` |
| `budget_exceeded` | A daily or monthly budget |
| `provider_share_exceeded` | The key's share of the provider's daily quota |

Keys with per-minute limits get `x-ratelimit-limit-*`, `x-ratelimit-remaining-*` and `x-ratelimit-reset-*`
headers (`-requests` and `-tokens`). A key with a cost budget gets `403 model_not_priced` for a model without a
price. If Redis is down the gateway answers `503 rate_limiter_unavailable`; set
`GATEWAY_RATE_LIMIT_ON_REDIS_ERROR=allow` to serve without limits instead.

Metrics: `gateway_ratelimit_rejections_total{key,limit}` and `gateway_ratelimit_errors_total`.
Background: [ADR 3](docs/adr/0003-rate-limits-and-budgets.md).

## Fallback and circuit breakers

Each model can have an ordered fallback chain. The defaults cross providers (`gemini-3.5-flash-lite` and
`openai/gpt-oss-120b` back each other up), so one provider's outage or used-up quota is absorbed by the other.
Retries stay on the same model. The gateway moves to the next model when one still fails with a 5xx, a timeout or
an upstream 429, is throttled locally, has an open circuit, has no API key, or the key has used its share of that
provider. A bad request (4xx) or a used-up budget does not fall back.

A fallback answer carries `x-gateway-fallback: gemini-3.5-flash-lite->openai/gpt-oss-120b` and is not cached.
Streams fall back only before the first chunk. Models that cannot take the request (over their `context-window`, or
over the provider's tokens-per-minute quota) are skipped up front; if none can, the answer is
`413 context_length_exceeded`. No retry or fallback starts after `GATEWAY_REQUEST_BUDGET` (90s).

Chains live in `gateway.routing.models` in `application.yml`. Override one without a deploy (`[]` turns fallback
off for that model), check it, or go back to the configured chain:

```bash
curl -X PUT http://localhost:8080/admin/v1/routes -H "Authorization: Bearer $GATEWAY_ADMIN_KEY" -H "Content-Type: application/json"   -d '{"model": "gemini-3.5-flash-lite", "fallbacks": ["openai/gpt-oss-20b"]}'

curl "http://localhost:8080/admin/v1/routes?model=gemini-3.5-flash-lite" -H "Authorization: Bearer $GATEWAY_ADMIN_KEY"

curl -X DELETE "http://localhost:8080/admin/v1/routes?model=gemini-3.5-flash-lite" -H "Authorization: Bearer $GATEWAY_ADMIN_KEY"
```

Each provider has a circuit breaker (`gateway.circuit-breaker`): it opens when half of the last 10 calls failed,
sends nothing for 30s (`GATEWAY_CIRCUIT_OPEN_DURATION`), then lets 2 probe calls through. While it is open, calls fail
at once with `503 provider_circuit_open` and fall back.

`request_logs.model` and `provider` are what served the request; `requested_model` is what the client asked for.
Metrics: `gateway_routing_fallbacks_total{model,provider,key,reason}` and `resilience4j_circuitbreaker_state{name,state}`.
Background: [ADR 4](docs/adr/0004-fallback-and-circuit-breakers.md).

## Prompt versions

Prompts live in the gateway as numbered, immutable versions. An alias such as `prod` points at one of them, so
changing behaviour is an API call, not a deploy. Templates are chat messages with `{{variable}}` placeholders.

```bash
ADMIN="Authorization: Bearer $GATEWAY_ADMIN_KEY"; JSON="Content-Type: application/json"
P=http://localhost:8080/admin/v1/prompts

# Create (version 1), add version 2, and point prod at version 1
curl -X POST $P -H "$ADMIN" -H "$JSON" -d '{"name": "support-bot", "created_by": "me",
  "messages": [{"role": "system", "content": "You support {{product}}."}]}'
curl -X POST $P/support-bot/versions -H "$ADMIN" -H "$JSON" -d '{"created_by": "me",
  "messages": [{"role": "system", "content": "You support {{product}}. Answer in two sentences."}]}'
curl -X PUT $P/support-bot/aliases/prod -H "$ADMIN" -H "$JSON" -d '{"version": 1}'

# Promote version 2, then undo it
curl -X PUT $P/support-bot/aliases/prod -H "$ADMIN" -H "$JSON" -d '{"version": 2}'
curl -X POST $P/support-bot/aliases/prod/rollback -H "$ADMIN"
```

Use it by naming the prompt as `name@alias` or `name@version`. The rendered messages go first, followed by any
`messages` in the request:

```bash
curl http://localhost:8080/v1/chat/completions -H "Authorization: Bearer $GATEWAY_KEY" -H "Content-Type: application/json" \
  -d '{"model": "gemini-3.5-flash-lite", "prompt": "support-bot@prod", "variables": {"product": "billing"},
       "messages": [{"role": "user", "content": "Why was I charged twice?"}]}'
```

The response carries `x-gateway-prompt: support-bot@1`, and the request log records the name and version. Every
variable the version uses must be given (`400 missing_prompt_variables`); extra ones are ignored. Rollback returns
an alias to where it was before its last move, once. Versions are never edited or deleted, and any gateway key can
use any prompt.

Also: `GET $P`, `GET $P/{name}`, `GET $P/{name}/versions` and `GET $P/{name}/versions/{version}`. To compare
versions, `GET $P/{name}/stats?from=2026-12-01T00:00:00Z&to=2026-12-08T00:00:00Z` (default: the last 7 days)
returns requests, error rate, cache hits, and average latency, notional cost and tokens for each version.
Background: [ADR 5](docs/adr/0005-prompt-versioning.md).

## Observability

`docker compose up` provisions Grafana (http://localhost:3000, folder **LLM Gateway**) with two dashboards, **Gateway
overview** and **Providers and reliability**; the JSON is in `deploy/grafana/dashboards`. Prometheus scrapes the
gateway on host port 8080, so panels fill once it is running and has served requests.

| Metric | Tags |
|---|---|
| `gateway_requests_total` | `model`, `provider`, `key`, `status`, `cache` |
| `gateway_request_latency_seconds` (histogram) | `model`, `provider`, `cache`, `outcome` |
| `gateway_tokens_total` | `model`, `provider`, `key`, `type` (`prompt`, `completion`) |
| `gateway_cost_micros_total` (notional) | `model`, `provider`, `key`, `kind` (`spent`, `saved`) |
| `gateway_routing_fallbacks_total` | `model`, `provider`, `key`, `reason` |
| `gateway_ratelimit_rejections_total` | `key`, `limit` |
| `resilience4j_circuitbreaker_state` | `name` (provider), `state` |

`key` is the API key's id. `model` is `other` until a provider has answered for it (configured models are always
named), and both tags are capped (`gateway.metrics`).

Alert rules are in `deploy/alerts.yml`: gateway down, more than 5% 5xx, p95 latency over 10s, and an open circuit.
They show at http://localhost:9090/alerts; no notifications are sent. Test them with:

```bash
docker run --rm -v "$PWD/deploy:/deploy:ro" -w /deploy --entrypoint promtool prom/prometheus:v2.55.1 test rules alerts.test.yml
```

Logs are one JSON object per line. Every response carries `x-request-id` (yours, if you send one of up to 64
letters, digits, `.`, `_` or `-`), and every log line written for that request has it as `request_id`.
Background: [ADR 6](docs/adr/0006-metrics-and-logging.md).

## Dashboard API

Read-only endpoints under `/admin/v1/dashboard` (same admin key) feed the dashboard: `summary` (KPIs plus the
previous equal-length range), `timeseries` (hour or day, no gaps, p50/p95/p99), `breakdown?dimension=model|key|provider|prompt`,
`requests` (filterable, paginated with `limit`/`offset`), `cache` and `providers` (key configured, circuit state,
free-tier quota left, traffic). Ranges are `from`/`to` in ISO-8601, default the last 24 hours, at most 90 days.

Aggregates come from an hourly rollup table that a scheduled job refreshes every minute (`GATEWAY_ROLLUP_INTERVAL`),
so they trail live traffic by about that long and have hour granularity. Latency percentiles are estimated from a
fixed histogram, accurate to the width of its bucket. `requests` and the per-prompt breakdown read the raw logs.

```bash
curl "http://localhost:8080/admin/v1/dashboard/summary?from=2026-12-01T00:00:00Z" -H "Authorization: Bearer $GATEWAY_ADMIN_KEY"
```

The OpenAPI spec is at http://localhost:8080/v3/api-docs and a browsable UI at http://localhost:8080/swagger-ui.html
(use "Authorize" with the admin key). Set `GATEWAY_SWAGGER_UI_ENABLED=false` to turn the UI off.

## Frontend dashboard

A React + Vite + TypeScript app in `frontend/` (TanStack Query, Recharts) reads the dashboard API: Overview (KPI cards
with trend vs the previous range, request/cost/latency/token charts, cache savings), Requests (filters, paging, detail
drawer) and Models & providers (circuit state, free-tier quota left, per-model cost and latency). It has a light/dark
theme and refreshes every 30 seconds.

```bash
cd frontend && npm install && npm run dev     # http://localhost:5173
```

Run the gateway first (`GATEWAY_ADMIN_KEY` set); the dev server proxies `/admin` to `http://localhost:8080`
(override with `GATEWAY_URL`). Sign in with the admin key; it is kept in the tab's session storage only.
`npm test` runs the unit tests and `npm run build` type-checks and bundles.

## Tests

```bash
cd backend && mvn verify
```

Postgres and Redis tests use Testcontainers and are **skipped** without Docker, so check that the summary says
`Skipped: 0`. If they are skipped while Docker Engine 29+ is running, use `mvn verify -DargLine="-Dapi.version=1.44"`.

Copy `.env.example` to `.env` to override default credentials. Never commit `.env`.
