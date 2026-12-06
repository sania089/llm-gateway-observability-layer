import { usePromptStats } from '../../api/management'
import type { PromptVersionStats } from '../../api/types'
import { useUi } from '../../lib/context'
import { fmtCompact, fmtInt, fmtMs, fmtPct, fmtUsd } from '../../lib/format'
import { QueryBoundary } from '../States'

/** The lowest value among versions that have one: the best on cost, latency and errors. */
const best = (rows: PromptVersionStats[], pick: (r: PromptVersionStats) => number | null) => {
  const values = rows.map(pick).filter((v): v is number => v != null)
  return values.length > 1 ? Math.min(...values) : null
}

export function VersionStats({ name }: { name: string }) {
  const { range } = useUi()
  const query = usePromptStats(name, range)
  return (
    <QueryBoundary query={query} isEmpty={(s) => s.versions.length === 0} emptyText="No traffic used this prompt in the selected range.">
      {(stats) => {
        const rows = [...stats.versions].sort((a, b) => b.version - a.version)
        const cells: [string, (r: PromptVersionStats) => number | null, (r: PromptVersionStats) => string][] = [
          ['Error rate', (r) => r.error_rate, (r) => fmtPct(r.error_rate)],
          ['Avg latency', (r) => r.avg_latency_ms, (r) => fmtMs(r.avg_latency_ms)],
          ['Avg cost', (r) => r.avg_cost_micros, (r) => fmtUsd(r.avg_cost_micros)],
        ]
        return (
          <div className="table-wrap">
            <table>
              <thead>
                <tr><th>Version</th><th className="num">Requests</th>{cells.map(([h]) => <th key={h} className="num">{h}</th>)}<th className="num">Avg tokens</th><th className="num">Cache hits</th></tr>
              </thead>
              <tbody>
                {rows.map((r) => (
                  <tr key={r.version}>
                    <td><span className="tag">v{r.version}</span></td>
                    <td className="num">{fmtInt(r.requests)}</td>
                    {cells.map(([h, pick, show]) => <td key={h} className={`num ${pick(r) != null && pick(r) === best(rows, pick) ? 'best' : ''}`}>{show(r)}</td>)}
                    <td className="num">{fmtCompact(r.avg_total_tokens)}</td>
                    <td className="num">{fmtInt(r.cache_hits)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )
      }}
    </QueryBoundary>
  )
}
