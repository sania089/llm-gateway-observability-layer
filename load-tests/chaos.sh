#!/usr/bin/env bash
# Breaks one dependency at a time and checks the gateway degrades instead of failing. Uses the fake providers.
# Run from the repository root (stops anything else on port 8080 first): bash load-tests/chaos.sh
set -u
cd "$(dirname "$0")/.." || exit 1

COMPOSE="docker compose -p gw-chaos -f deploy/docker-compose.yml -f load-tests/docker-compose.yml"
GATEWAY=http://127.0.0.1:8080
ADMIN=loadtest-admin-key
FAILURES=0
trap '$COMPOSE down -v >/dev/null 2>&1' EXIT

check() { # description, actual, expected regex
  if [[ "$2" =~ ^($3)$ ]]; then echo "PASS  $1 ($2)"; else echo "FAIL  $1: got '$2', wanted '$3'"; FAILURES=$((FAILURES + 1)); fi
}
status() { curl -s -o /dev/null -w '%{http_code}' --max-time 30 "$@"; }
chat() { # prints "<status> <seconds> <error code or fallback header>"
  local out headers body
  headers=$(mktemp) body=$(mktemp)
  out=$(curl -s -D "$headers" -o "$body" -w '%{http_code} %{time_total}' --max-time 30 "$GATEWAY/v1/chat/completions" \
    -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' -H 'Cache-Control: no-store' \
    -d '{"model": "gemini-3.5-flash-lite", "max_tokens": 32, "messages": [{"role": "user", "content": "hi"}]}')
  echo "$out $(grep -io '^x-gateway-fallback: [^[:space:]]*' "$headers" | cut -d' ' -f2)$(grep -o '"code":"[a-z_]*"' "$body" | cut -d'"' -f4)"
  rm -f "$headers" "$body"
}
start_gateway() { $COMPOSE up -d --wait gateway >/dev/null 2>&1 || { echo "FAIL  the stack did not start"; exit 1; }; }

$COMPOSE up -d --build --wait gateway >/dev/null 2>&1 || { echo "FAIL  the stack did not start"; exit 1; }
KEY=$(curl -s -X POST "$GATEWAY/admin/v1/api-keys" -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
  -d '{"owner": "chaos", "limits": {"requests_per_minute": 10000}}' | grep -o '"key":"[^"]*"' | cut -d'"' -f4)

read -r code _ _ <<<"$(chat)"; check "baseline request succeeds" "$code" 200

echo "--- one provider down"
$COMPOSE stop fake-gemini >/dev/null 2>&1
for _ in 1 2 3 4 5 6; do read -r code _ detail <<<"$(chat)"; done
check "the fallback answers" "$code" 200
check "the response names the fallback" "$detail" 'gemini-3.5-flash-lite->openai/gpt-oss-120b'

echo "--- both providers down"
$COMPOSE stop fake-groq >/dev/null 2>&1
read -r code _ detail <<<"$(chat)"
check "the error is a clean upstream failure" "$code" '502|503|504'
check "it has an error code" "$detail" '.*(upstream_error|upstream_timeout|provider_circuit_open)'
check "the gateway stays healthy" "$(status "$GATEWAY/actuator/health")" 200

echo "--- providers back"
$COMPOSE start fake-gemini fake-groq >/dev/null 2>&1
sleep 12 # WireMock starts, and the circuits' 5s open time passes
read -r code _ _ <<<"$(chat)"; check "traffic recovers" "$code" 200

echo "--- Redis down, policy reject (default)"
$COMPOSE stop redis >/dev/null 2>&1
read -r code seconds detail <<<"$(chat)"
check "requests fail safe" "$code" 503
check "with a clear reason" "$detail" rate_limiter_unavailable
check "quickly (${seconds}s)" "${seconds%.*}" '[0-2]'
check "the gateway stays healthy" "$(status "$GATEWAY/actuator/health")" 200
$COMPOSE start redis >/dev/null 2>&1; sleep 5
read -r code _ _ <<<"$(chat)"; check "requests recover" "$code" 200

echo "--- Redis down, policy allow"
export CHAOS_ON_REDIS_ERROR=allow
start_gateway
$COMPOSE stop redis >/dev/null 2>&1
read -r code seconds _ <<<"$(chat)"
check "requests are served without limits or cache (${seconds}s)" "$code" 200
$COMPOSE start redis >/dev/null 2>&1; sleep 5

echo "--- Postgres slow to write"
$COMPOSE exec -T postgres psql -q -U gateway -d gateway \
  -c 'BEGIN; LOCK TABLE request_logs IN EXCLUSIVE MODE; SELECT pg_sleep(7); COMMIT;' >/dev/null &
sleep 1
read -r code seconds _ <<<"$(chat)"
check "requests are not held up by request logging (${seconds}s)" "$code ${seconds%.*}" '200 0'
wait $!
sleep 2
lost=$(curl -s "$GATEWAY/actuator/prometheus" | grep '^gateway_usage_logs_failed_total' | awk '{print int($2)}')
check "no request log was lost" "$lost" 0

echo "--- Postgres not responding"
$COMPOSE pause postgres >/dev/null 2>&1
read -r code seconds detail <<<"$(chat)"
check "authentication fails closed (${seconds}s)" "$code" 503
check "with a clear reason" "$detail" database_unavailable
$COMPOSE unpause postgres >/dev/null 2>&1; sleep 5
read -r code _ _ <<<"$(chat)"; check "requests recover" "$code" 200

echo
[ "$FAILURES" -eq 0 ] && echo "All chaos checks passed." || echo "$FAILURES chaos check(s) failed."
exit "$((FAILURES > 0))"
