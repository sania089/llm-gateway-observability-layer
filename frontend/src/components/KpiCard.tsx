import { change } from '../lib/format'

/** `delta` compares with the previous window; for cost/latency/errors, up is bad (`upIsBad`). */
export function KpiCard({
  label,
  value,
  current,
  previous,
  upIsBad = false,
  hint,
}: {
  label: string
  value: string
  current?: number | null
  previous?: number | null
  upIsBad?: boolean
  hint?: string
}) {
  const d = current != null && previous != null ? change(current, previous) : null
  const tone = d == null || d === 0 ? '' : (d > 0) === upIsBad ? 'bad' : 'good'
  return (
    <div className="card kpi">
      <div className="kpi-label">{label}</div>
      <div className="kpi-value">{value}</div>
      <div className={`kpi-delta ${tone}`}>
        {d == null ? (hint ?? 'no prior data') : `${d > 0 ? '▲' : d < 0 ? '▼' : '■'} ${Math.abs(d * 100).toFixed(1)}% vs previous`}
      </div>
    </div>
  )
}
