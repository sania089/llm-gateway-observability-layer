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
requests still work and the gauge reads `NaN`. Background: [ADR 1](docs/adr/0001-notional-cost-and-quota-tracking.md).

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

## Tests

```bash
cd backend && mvn verify
```

Postgres and Redis tests use Testcontainers and are **skipped** without Docker, so check that the summary says
`Skipped: 0`. If they are skipped while Docker Engine 29+ is running, use `mvn verify -DargLine="-Dapi.version=1.44"`.

Copy `.env.example` to `.env` to override default credentials. Never commit `.env`.
