// Measures what the gateway adds to a provider call: the same load is sent straight to the fake provider and
// then through the gateway, and the two latency distributions are compared. Every prompt is unique, so each
// request takes the whole path (auth, limits, cache lookup and store, routing, logging).
import { check } from 'k6'
import exec from 'k6/execution'
import http from 'k6/http'
import { Trend } from 'k6/metrics'

const GATEWAY = 'http://gateway:8080'
const PROVIDER = 'http://fake-gemini:8080'
const ADMIN_KEY = 'loadtest-admin-key'
const RATE = Number(__ENV.RATE || 200)
const STREAMS = Number(__ENV.STREAMS || 200)
const THROUGHPUT_VUS = Number(__ENV.THROUGHPUT_VUS || 300)
const OVERHEAD_BUDGET_MS = 20

const latency = {
  direct: new Trend('direct_ms', true),
  gateway: new Trend('gateway_ms', true),
  direct_stream: new Trend('direct_stream_ms', true),
  gateway_stream: new Trend('gateway_stream_ms', true),
  throughput: new Trend('throughput_ms', true),
}

const arrival = (target, startTime) => ({
  executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: '30s',
  preAllocatedVUs: 100, maxVUs: 400, startTime, exec: target,
})
const concurrent = (target, vus, startTime) => ({ executor: 'constant-vus', vus, duration: '30s', startTime, exec: target })

export const options = {
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max', 'count'],
  scenarios: {
    // A cold JVM is several times slower than a warm one, so the first minute is not measured.
    warmup: { ...concurrent('warmup', 50, '0s'), duration: '60s' },
    direct: arrival('direct', '65s'),
    gateway: arrival('gateway', '100s'),
    direct_stream: concurrent('direct_stream', STREAMS, '135s'),
    gateway_stream: concurrent('gateway_stream', STREAMS, '170s'),
    throughput: concurrent('throughput', THROUGHPUT_VUS, '205s'),
  },
  thresholds: { checks: ['rate>0.999'], http_req_failed: ['rate<0.001'] },
}

export function setup() {
  const response = http.post(`${GATEWAY}/admin/v1/api-keys`, JSON.stringify({
    owner: 'load-test',
    limits: { requests_per_minute: 1000000, tokens_per_minute: 1000000000 },
  }), { headers: { Authorization: `Bearer ${ADMIN_KEY}`, 'Content-Type': 'application/json' } })
  if (response.status !== 201 && response.status !== 200) {
    throw new Error(`Could not create an API key: ${response.status} ${response.body}`)
  }
  return { key: response.json('key') }
}

function chat(url, key, stream) {
  const body = JSON.stringify({
    model: 'gemini-3.5-flash-lite',
    stream,
    max_tokens: 64,
    messages: [{ role: 'user', content: `Request ${exec.scenario.name}-${exec.vu.idInTest}-${exec.vu.iterationInScenario}` }],
  })
  const response = http.post(url, body, { headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/json' } })
  check(response, {
    'status is 200': (r) => r.status === 200,
    'stream is complete': (r) => !stream || String(r.body).includes('[DONE]'),
  })
  return response.timings.duration
}

const throughGateway = (data, stream) => chat(`${GATEWAY}/v1/chat/completions`, data.key, stream)
const toProvider = (stream) => chat(`${PROVIDER}/chat/completions`, 'fake', stream)

export const warmup = (data) => { throughGateway(data, false); throughGateway(data, true) }
export const direct = () => latency.direct.add(toProvider(false))
export const gateway = (data) => latency.gateway.add(throughGateway(data, false))
export const direct_stream = () => latency.direct_stream.add(toProvider(true))
export const gateway_stream = (data) => latency.gateway_stream.add(throughGateway(data, true))
export const throughput = (data) => latency.throughput.add(throughGateway(data, false))

export function handleSummary(data) {
  const stats = (name) => data.metrics[`${name}_ms`].values
  const row = (name) => {
    const v = stats(name)
    return `${name.padEnd(16)} n=${String(v.count).padStart(6)}  p50=${v.med.toFixed(1)}ms  p95=${v['p(95)'].toFixed(1)}ms  p99=${v['p(99)'].toFixed(1)}ms`
  }
  const overhead = (suffix) => (stats(`gateway${suffix}`)['p(95)'] - stats(`direct${suffix}`)['p(95)'])
  const added = overhead('')
  const report = [
    ...Object.keys(latency).map(row),
    `p95 overhead, non-streaming at ${RATE} req/s: ${added.toFixed(1)}ms (budget ${OVERHEAD_BUDGET_MS}ms: ${added < OVERHEAD_BUDGET_MS ? 'PASS' : 'FAIL'})`,
    `p95 overhead, ${STREAMS} concurrent streams: ${overhead('_stream').toFixed(1)}ms`,
    `throughput with ${THROUGHPUT_VUS} concurrent callers: ${(stats('throughput').count / 30).toFixed(0)} req/s`,
    `failed requests: ${(data.metrics.http_req_failed.values.rate * 100).toFixed(3)}%`,
  ]
  return { stdout: `\n${report.join('\n')}\n` }
}
