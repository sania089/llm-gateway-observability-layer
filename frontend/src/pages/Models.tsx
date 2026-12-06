import { useBreakdown, useProviders } from '../api/hooks'
import type { BreakdownRow, ProviderHealth } from '../api/types'
import { PageHeader } from '../components/PageHeader'
import { QueryBoundary } from '../components/States'
import { useUi } from '../lib/context'
import { fmtCompact, fmtInt, fmtMs, fmtPct, fmtUsd } from '../lib/format'

const circuitTone = (s: string) => (s === 'CLOSED' ? 'good' : s === 'OPEN' ? 'bad' : 'warn')

function ProviderCard({ p }: { p: ProviderHealth }) {
  return (
    <section className="card rise">
      <h3 className="prov-title">
        <span className={`status-dot ${circuitTone(p.circuit_state)}`} /> {p.name}{' '}
        <span className={`pill ${circuitTone(p.circuit_state)}`}>{p.circuit_state}</span>
      </h3>
      {!p.configured && <p className="error-text">API key not configured</p>}
      <dl className="facts">
        <dt>Requests</dt>
        <dd>{fmtInt(p.traffic.requests)}</dd>
        <dt>Error rate</dt>
        <dd>{fmtPct(p.traffic.error_rate)}</dd>
        <dt>p95 latency</dt>
        <dd>{fmtMs(p.traffic.p95_latency_ms)}</dd>
        <dt>Fallbacks</dt>
        <dd>{fmtInt(p.traffic.fallbacks)}</dd>
        <dt>Breaker failure rate</dt>
        <dd>{p.failure_rate == null ? '–' : `${p.failure_rate.toFixed(1)}%`}</dd>
      </dl>
      {p.quotas.length > 0 && (
        <>
          <h4>Free-tier quota left</h4>
          {p.quotas.map((q) => {
            const pct = q.remaining == null ? 0 : Math.max(0, Math.min(100, (q.remaining / q.limit) * 100))
            return (
              <div key={`${q.resource}-${q.window}`} className="quota">
                <div>
                  {q.resource} / {q.window}: {q.remaining == null ? 'unknown' : fmtCompact(q.remaining)} of {fmtCompact(q.limit)}
                </div>
                <div className="bar" role="progressbar" aria-valuenow={Math.round(pct)} aria-valuemin={0} aria-valuemax={100}>
                  <div style={{ width: `${pct}%` }} />
                </div>
              </div>
            )
          })}
        </>
      )}
    </section>
  )
}

function ModelTable({ rows }: { rows: BreakdownRow[] }) {
  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            <th>Model</th>
            <th className="num">Requests</th>
            <th className="num">Cost</th>
            <th className="num">Tokens</th>
            <th className="num">p50</th>
            <th className="num">p95</th>
            <th className="num">Errors</th>
            <th className="num">Fallbacks</th>
            <th className="num">Cache hit</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.key}>
              <td>{r.label}</td>
              <td className="num">{fmtInt(r.requests)}</td>
              <td className="num">{fmtUsd(r.notional_cost_micros)}</td>
              <td className="num">{fmtCompact(r.total_tokens)}</td>
              <td className="num">{fmtMs(r.p50_latency_ms)}</td>
              <td className="num">{fmtMs(r.p95_latency_ms)}</td>
              <td className="num">{fmtPct(r.error_rate)}</td>
              <td className="num">{fmtInt(r.fallbacks)}</td>
              <td className="num">{fmtPct(r.cache_hit_rate)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

export default function Models() {
  const { range } = useUi()
  const providers = useProviders(range)
  const models = useBreakdown('model', range)
  return (
    <>
      <PageHeader title="Models & providers" sub="Circuit state, free-tier quota and per-model performance" />
      <QueryBoundary query={providers} isEmpty={(d) => d.length === 0} emptyText="No providers configured.">
        {(list) => (
          <div className="grid two">
            {list.map((p) => (
              <ProviderCard key={p.name} p={p} />
            ))}
          </div>
        )}
      </QueryBoundary>
      <h2 className="section-title">By model</h2>
      <QueryBoundary query={models} isEmpty={(d) => d.rows.length === 0} emptyText="No model traffic in this range.">
        {(d) => <ModelTable rows={d.rows} />}
      </QueryBoundary>
    </>
  )
}
