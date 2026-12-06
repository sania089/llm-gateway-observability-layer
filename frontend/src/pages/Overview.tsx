import { useCache, useSummary, useTimeSeries } from '../api/hooks'
import { TimeSeriesCharts } from '../components/Charts'
import { KpiCard } from '../components/KpiCard'
import { PageHeader } from '../components/PageHeader'
import { QueryBoundary } from '../components/States'
import { useUi } from '../lib/context'
import { fmtCompact, fmtInt, fmtMs, fmtPct, fmtUsd } from '../lib/format'

export default function Overview() {
  const { range } = useUi()
  const summary = useSummary(range)
  const series = useTimeSeries(range)
  const cache = useCache(range)
  const pts = series.data?.points ?? []
  const trend = (f: (p: (typeof pts)[number]) => number | null) => pts.map((p) => f(p) ?? 0)

  return (
    <>
      <PageHeader title="Overview" sub="Traffic, spend and health across every provider" />
      <QueryBoundary query={summary} emptyText="No requests yet in this range. Send a few through the gateway and they will show up here." isEmpty={(s) => s.current.requests === 0 && s.previous.requests === 0}>
        {({ current: c, previous: p }) => (
          <div className="grid kpis">
            <KpiCard index={0} label="Requests" value={fmtInt(c.requests)} current={c.requests} previous={p.requests} trend={trend((x) => x.requests)} color="var(--c1)" />
            <KpiCard index={1} label="Notional spend" value={fmtUsd(c.notional_cost_micros)} current={c.notional_cost_micros} previous={p.notional_cost_micros} upIsBad hint="real spend is $0 on free tiers" trend={trend((x) => x.notional_cost_micros)} color="var(--c2)" />
            <KpiCard index={2} label="p95 latency" value={fmtMs(c.p95_latency_ms)} current={c.p95_latency_ms} previous={p.p95_latency_ms} upIsBad trend={trend((x) => x.p95_latency_ms)} color="var(--c3)" />
            <KpiCard index={3} label="Cache hit rate" value={fmtPct(c.cache_hit_rate)} current={c.cache_hit_rate} previous={p.cache_hit_rate} trend={trend((x) => x.cache_hit_rate)} color="var(--c2)" />
            <KpiCard index={4} label="Error rate" value={fmtPct(c.error_rate)} current={c.error_rate} previous={p.error_rate} upIsBad trend={trend((x) => x.error_rate)} color="var(--c-bad)" />
          </div>
        )}
      </QueryBoundary>

      <QueryBoundary query={series} emptyText="No traffic to chart in this range." isEmpty={(s) => s.points.every((x) => x.requests === 0)}>
        {(data) => <TimeSeriesCharts data={data} />}
      </QueryBoundary>

      <QueryBoundary query={cache}>
        {(c) => (
          <section className="card savings rise" style={{ animationDelay: '500ms' }}>
            <div className="savings-glow" aria-hidden />
            <h3>Cache savings</h3>
            {c.enabled ? (
              <div className="savings-row">
                <div><div className="big">{fmtPct(c.hit_rate)}</div><div className="muted small">hit rate · {fmtInt(c.hits)} of {fmtInt(c.requests)}</div></div>
                <div><div className="big">{fmtCompact(c.saved_tokens)}</div><div className="muted small">tokens of provider quota saved</div></div>
                <div><div className="big">{fmtUsd(c.saved_cost_micros)}</div><div className="muted small">notional cost avoided</div></div>
              </div>
            ) : (
              <p className="muted">The response cache is disabled.</p>
            )}
          </section>
        )}
      </QueryBoundary>
    </>
  )
}
