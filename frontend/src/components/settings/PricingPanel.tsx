import { useState } from 'react'
import { usePricing } from '../../api/management'
import type { PriceEntry } from '../../api/types'
import { fmtDateTime } from '../../lib/format'
import { fmtPrice } from '../../lib/money'
import { AdminOnly } from '../AdminOnly'
import { IconEdit, IconPlus } from '../Icons'
import { QueryBoundary } from '../States'
import { PriceDialog } from './PriceDialog'

type Standing = 'current' | 'scheduled' | 'superseded'

/** Rows arrive newest first per model: the first one already in force is current, later-dated ones are scheduled. */
function standings(rows: PriceEntry[], now = Date.now()): Standing[] {
  const seen = new Set<string>()
  return rows.map((r) => {
    if (Date.parse(r.effective_from) > now) return 'scheduled'
    const id = `${r.provider}/${r.model}`
    if (seen.has(id)) return 'superseded'
    seen.add(id)
    return 'current'
  })
}

const TONE: Record<Standing, string> = { current: 'good', scheduled: 'warn', superseded: '' }

export function PricingPanel({ providers, models }: { providers: string[]; models: string[] }) {
  const pricing = usePricing()
  const [editing, setEditing] = useState<PriceEntry | null | 'new'>(null)

  return (
    <>
      <div className="panel-head">
        <p className="muted">Reference list prices behind notional cost. Real spend on the free tiers is always $0. A change applies from its effective date and never rewrites past requests.</p>
        <AdminOnly><button className="btn primary with-icon" onClick={() => setEditing('new')}><IconPlus /> Add price</button></AdminOnly>
      </div>
      <QueryBoundary query={pricing} isEmpty={(p) => p.length === 0} emptyText="No prices yet; requests are logged with an unknown cost.">
        {(rows) => {
          const state = standings(rows)
          return (
            <div className="table-wrap">
              <table>
                <thead><tr><th>Model</th><th className="num">Input / 1M</th><th className="num">Output / 1M</th><th>Effective from</th><th>Status</th><AdminOnly><th aria-label="Actions" /></AdminOnly></tr></thead>
                <tbody>
                  {rows.map((r, i) => (
                    <tr key={`${r.provider}/${r.model}/${r.effective_from}`} className={state[i] === 'superseded' ? 'dim' : ''}>
                      <td><code>{r.model}</code> <span className="muted small">{r.provider}</span>{r.free_tier && <span className="pill good tier">free tier</span>}</td>
                      <td className="num">{fmtPrice(r.input_micros_per_million)}</td>
                      <td className="num">{fmtPrice(r.output_micros_per_million)}</td>
                      <td className="muted">{fmtDateTime(r.effective_from)}</td>
                      <td><span className={`pill ${TONE[state[i]]}`}>{state[i]}</span></td>
                      <AdminOnly><td className="actions">{state[i] === 'current' && <button className="icon-btn small" onClick={() => setEditing(r)} aria-label={`Change price of ${r.model}`} title="Set a new price"><IconEdit /></button>}</td></AdminOnly>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )
        }}
      </QueryBoundary>
      {editing && <PriceDialog entry={editing === 'new' ? null : editing} providers={providers} models={models} onClose={() => setEditing(null)} />}
    </>
  )
}
