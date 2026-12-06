import { change } from '../lib/format'
import { Sparkline } from './Sparkline'

/** `delta` compares with the previous window; for cost/latency/errors, up is bad (`upIsBad`). */
export function KpiCard({
  label,
  value,
  current,
  previous,
  upIsBad = false,
  hint,
  trend,
  color,
  index = 0,
}: {
  label: string
  value: string
  current?: number | null
  previous?: number | null
  upIsBad?: boolean
  hint?: string
  trend?: number[]
  color?: string
  index?: number
}) {
  const d = current != null && previous != null ? change(current, previous) : null
  const tone = d == null || d === 0 ? '' : (d > 0) === upIsBad ? 'bad' : 'good'
  return (
    <div className="card kpi rise" style={{ animationDelay: `${index * 60}ms` }}>
      <div className="kpi-label">{label}</div>
      <div className="kpi-value">{value}</div>
      <div className={`kpi-delta ${tone}`}>
        {d == null ? (
          (hint ?? 'no prior data')
        ) : (
          <>
            <span className="chip">{d > 0 ? '▲' : d < 0 ? '▼' : '■'} {Math.abs(d * 100).toFixed(1)}%</span> vs previous
          </>
        )}
      </div>
      {trend && <Sparkline values={trend} color={color} />}
    </div>
  )
}
