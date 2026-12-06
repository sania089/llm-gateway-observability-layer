import { useCache, useSummary, useTimeSeries } from '../api/hooks'
import { TimeSeriesCharts } from '../components/Charts'
import { KpiCard } from '../components/KpiCard'
import { QueryBoundary } from '../components/States'
import { fmtCompact, fmtInt, fmtMs, fmtPct, fmtUsd } from '../lib/format'
import { useUi } from '../lib/context'

export default function Overview() {
  const { range } = useUi()
  const summary = useSummary(range)
  const series = useTimeSeries(range)
  const cache = useCache(range)

  return (
    <>
      <h1>Overview</h1>
      <QueryBoundary query={summary} emptyText="No requests yet in this range." isEmpty={(s) => s.current.requests === 0 && s.previous.requests === 0}>
        {({ current: c, previous: p }) => (
          <div className="grid kpis">
            <KpiCard label="Requests" value={fmtInt(c.requests)} current={c.requests} previous={p.requests} />
            <KpiCard label="Notional spend" value={fmtUsd(c.notional_cost_micros)} current={c.notional_cost_micros} previous={p.notional_cost_micros} upIsBad hint="real spend is $0 on free tiers" />
            <KpiCard label="p95 latency" value={fmtMs(c.p95_latency_ms)} current={c.p95_latency_ms} previous={p.p95_latency_ms} upIsBad />
            <KpiCard label="Cache hit rate" value={fmtPct(c.cache_hit_rate)} current={c.cache_hit_rate} previous={p.cache_hit_rate} />
            <KpiCard label="Error rate" value={fmtPct(c.error_rate)} current={c.error_rate} previous={p.error_rate} upIsBad />
          </div>
        )}
      </QueryBoundary>

      <QueryBoundary query={series} emptyText="No traffic to chart in this range." isEmpty={(s) => s.points.every((x) => x.requests === 0)}>
        {(data) => <TimeSeriesCharts data={data} />}
      </QueryBoundary>

      <QueryBoundary query={cache}>
        {(c) => (
          <section className="card">
            <h3>Cache savings</h3>
            {c.enabled ? (
              <p>
                {fmtInt(c.hits)} of {fmtInt(c.requests)} requests served from cache ({fmtPct(c.hit_rate)}), saving{' '}
                {fmtCompact(c.saved_tokens)} tokens of provider quota and {fmtUsd(c.saved_cost_micros)} notional cost.
              </p>
            ) : (
              <p className="muted">The response cache is disabled.</p>
            )}
          </section>
        )}
      </QueryBoundary>
    </>
  )
}
