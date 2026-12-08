# LLM Gateway & Observability Layer

A Spring Boot proxy in front of LLM providers with caching, rate limiting, cost tracking, model fallback, prompt versioning, and a metrics dashboard. It exposes an OpenAI-compatible endpoint, so existing SDKs work by changing the base URL, and it uses only the free tiers of Google Gemini and Groq.

![Dashboard overview](docs/screenshots/overview-dark.png)

| | |
|---|---|
| ![API keys](docs/screenshots/keys.png) | ![Prompt versions](docs/screenshots/prompts.png) |
| ![Requests](docs/screenshots/requests.png) | |

Screenshots show seeded demo data.

## Architecture

```mermaid
flowchart LR
  client[Client app] --> auth[API key auth] --> limit[Rate limits and budgets] --> cache{Cache hit?}
  cache -- yes --> response[Response]
  cache -- miss --> prompt[Routing and fallback chain] --> guard[Throttle, retries, circuit breaker]
  guard --> gemini[Gemini] & groq[Groq]
  gemini & groq --> response
  response -. async .-> logs[(Postgres: request logs and cost)]
  limit & cache -.- redis[(Redis)]
  logs --> admin[Admin API] --> dashboard[React dashboard]
  guard -. metrics .-> prom[Prometheus] --> grafana[Grafana]
```

A prompt named by the request is rendered before limits and the cache see it.

## Quickstart

Requires only Docker.

**1. Get free provider keys** (no card needed). One is enough to try it; both give you fallback.

- Gemini: sign in at [Google AI Studio](https://aistudio.google.com/apikey) and choose **Create API key**.
- Groq: sign in at the [Groq console](https://console.groq.com/keys) and choose **Create API Key**.

**2. Configure and start**

```bash
cp .env.example .env        # paste GEMINI_API_KEY and GROQ_API_KEY, and set GATEWAY_ADMIN_KEY
docker compose up -d --build
```

| What | Where |
|---|---|
| Dashboard (sign in with the admin key) | http://localhost:5173 |
| Gateway API | http://localhost:8080 |
| Grafana (user `admin`, password `GRAFANA_ADMIN_PASSWORD` or `change-me`) | http://localhost:3000 |
| Prometheus | http://localhost:9090 |

If `GATEWAY_ADMIN_KEY` is unset or blank, the local stack uses `local-admin-key`. Ports are published on this
machine only.

**3. Send a request**: create a key on the dashboard's **API keys** page (or see [API keys](#api-keys)), then:

```bash
curl http://localhost:8080/v1/chat/completions -H "Authorization: Bearer $GATEWAY_KEY" -H "Content-Type: application/json" \
  -d '{"model": "gemini-3.5-flash-lite", "messages": [{"role": "user", "content": "Hello"}]}'
```

## Developing

Requires JDK 25, Maven, Node 22 and Docker.

```bash
# Infrastructure only (Postgres :5433, Redis :6379, Prometheus :9090, Grafana :3000)
docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.host.yml up -d postgres redis prometheus grafana

# Gateway on the host. It does not read .env itself, so export it first.
set -a; source .env; set +a
cd backend && mvn spring-boot:run
```

On Windows PowerShell, from `backend/`, load `.env` like this:

```powershell
Get-Content ../.env | Where-Object { $_ -match '^\s*[^#\s][^=]*=' } |
  ForEach-Object { $name, $value = $_ -split '=', 2; Set-Item "env:$($name.Trim())" $value.Trim() }
mvn spring-boot:run
```

The gateway on the host connects to the Compose Postgres on port 5433 as `gateway` / `change-me`. To use another
database, set `DB_URL`, `POSTGRES_USER` and `POSTGRES_PASSWORD`. The Compose stack ignores those three and keeps its
own database (password `LOCAL_DB_PASSWORD`).

Check it works:

- Health: http://localhost:8080/actuator/health
- Metrics: http://localhost:8080/actuator/prometheus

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
overview** and **Providers and reliability**; the JSON is in `deploy/grafana/dashboards`. Panels fill once the gateway
has served requests.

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
`npm run lint` lints, `npm test` runs the unit tests and `npm run build` type-checks and bundles.

## Guest view

Set `GATEWAY_GUEST_VIEW=true` to let visitors open the dashboard without the admin key. The sign-in page then offers
**Explore as guest**. Guests see every page but cannot change anything: the gateway still answers every write with
`401` unless it carries the admin key, and guests get no gateway key, so they cannot spend your provider quota.

It is off by default. Anyone with the URL can then read key owner names, usage, prices, routes and **prompt
templates**, so turn it on only where that is fine to publish. Background:
[ADR 13](docs/adr/0013-read-only-guest-view.md).

## Tests

```bash
cd backend && mvn verify
cd frontend && npm run lint && npm test && npm run build
```

Postgres and Redis tests use Testcontainers and are **skipped** without Docker, so check that the summary says
`Skipped: 0`. If they are skipped while Docker Engine 29+ is running, use `mvn verify -DargLine="-Dapi.version=1.44"`.
If tests fail with "Unresolved compilation problem", an IDE compiled into `target/`; run `mvn clean verify`.

## Benchmarks

k6 against a fake provider that answers in 100 ms (500 ms for a stream), measured on 2026-12-08 on a 16-thread
Windows laptop with Docker Desktop. The gateway had 4 CPUs and 1 GB; every prompt was unique, so each request took
the whole path with rate limiting on. Overhead is p95 through the gateway minus p95 straight to the fake provider.
The load generator, Postgres and Redis ran on the same machine.

| Measure | Warm | First run after start |
|---|---|---|
| p95 overhead at 200 req/s (target under 20 ms) | **15.4 ms** | 23.1 ms |
| p95 overhead with 200 concurrent streams | 77 ms | 165 ms |
| Throughput with 300 concurrent callers | 948 req/s | 906 req/s |
| Failed requests | 0 | 0 |

The target is met once the JVM has warmed up, not straight after a start.

```bash
LOAD="docker compose -p gw-loadtest -f deploy/docker-compose.yml -f load-tests/docker-compose.yml"
$LOAD up -d --build --wait gateway     # stop the normal stack first; both use port 8080
$LOAD run --rm k6                      # about 4 minutes; run twice for the warm figures
$LOAD down -v
```

On Git Bash for Windows, prefix the `run` command with `MSYS_NO_PATHCONV=1`.

## Failure behaviour

`bash load-tests/chaos.sh` breaks one dependency at a time against the fake providers and checks the result:

| Failure | What callers see |
|---|---|
| One provider down | The fallback answers, with `x-gateway-fallback` |
| Both providers down | `502`, `503` or `504` with an error code; the gateway stays healthy |
| Redis down, policy `reject` | `503 rate_limiter_unavailable` in under 1 s, for keys with limits |
| Redis down, policy `allow` | Served without limits or cache, about 1.5 s slower |
| Postgres slow to write | Nothing: request logs queue (a write stalled over 10 s is dropped and counted) |
| Postgres not responding | `503 database_unavailable` within about 10 s (authentication fails closed) |

## Smoke test with the real providers

Run on 2026-12-08, five requests in total. All returned `200`:

| Request | Result |
|---|---|
| `gemini-3.5-flash-lite` | 1.9 s, `x-gateway-cache: MISS` |
| The same again | 23 ms, `x-gateway-cache: HIT`, notional cost 0 |
| `openai/gpt-oss-120b` (Groq) | 0.5 s |
| `gemini-3.1-flash-lite`, streaming | 2.7 s, ends with `[DONE]` |
| `openai/gpt-oss-20b`, streaming | 0.6 s, ends with `[DONE]` |

Neither the provider keys, the admin key, the gateway key nor the prompt text appeared in the gateway's logs.

## Security

- Gateway keys are stored only as SHA-256 hashes; provider keys stay in the server's environment.
- Prompts, completions and keys are never logged or stored in the request log.
- Bodies over 1 MB (`GATEWAY_MAX_REQUEST_SIZE`) and prompts over `GATEWAY_MAX_INPUT_CHARS` are refused with `413`.
- No CORS origins are allowed: the dashboard reaches the API through its own origin.
- `/actuator/health` and `/actuator/prometheus` need no authentication. Do not expose port 8080 to the internet
  without a proxy that limits what is reachable.
- CI audits npm packages and scans both images for fixable high and critical vulnerabilities. Accepted findings,
  with reasons, are in [.trivyignore](.trivyignore): two in Spring Framework 6.2 that need Spring Boot 4 to fix and
  that the gateway cannot reach.

## Deploying to Vercel

`vercel.json` deploys the dashboard and the gateway container as one project. Read the limits in
[ADR 12](docs/adr/0012-deploying-on-vercel.md) first.

1. Create a Postgres database (for example Neon) and a Redis database (for example Upstash).
   Put both in one region and set `regions` in `vercel.json` to match (`sin1`, Singapore, as committed).
2. Import the repository in Vercel, keeping the root directory at the repository root.
3. Add these environment variables to the project:

| Variable | Value |
|---|---|
| `PORT` | `8080` |
| `DB_URL` | `jdbc:postgresql://<host>/<database>?sslmode=require` |
| `POSTGRES_USER`, `POSTGRES_PASSWORD` | The database's credentials |
| `SPRING_DATA_REDIS_URL` | `rediss://default:<password>@<host>:6379` |
| `GEMINI_API_KEY`, `GROQ_API_KEY` | Your free provider keys |
| `GATEWAY_ADMIN_KEY` | A long random string, for example from `openssl rand -hex 32` |
| `GATEWAY_GUEST_VIEW` | `true` if visitors may view the dashboard [read-only](#guest-view) |

4. Deploy, then open the project URL and sign in with the admin key.

## Design decisions

| Decision | Record |
|---|---|
| Spring MVC with virtual threads | [ADR 8](docs/adr/0008-spring-mvc-with-virtual-threads.md) |
| Redis for shared state | [ADR 9](docs/adr/0009-redis-for-shared-state.md) |
| Notional cost in integer micro-dollars | [ADR 1](docs/adr/0001-notional-cost-and-quota-tracking.md) |
| Hashed API keys | [ADR 10](docs/adr/0010-hashed-gateway-api-keys.md) |
| Free-tier providers with local guards | [ADR 11](docs/adr/0011-free-tier-providers-with-local-guards.md) |
| Caching, limits, fallback, prompts, metrics, semantic cache | [ADRs 2-7](docs/adr/) |
| Demo on Vercel | [ADR 12](docs/adr/0012-deploying-on-vercel.md) |
| Read-only guest view | [ADR 13](docs/adr/0013-read-only-guest-view.md) |

Never commit `.env`.
