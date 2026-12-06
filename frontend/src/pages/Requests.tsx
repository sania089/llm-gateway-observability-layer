import { useState } from 'react'
import { useRequests } from '../api/hooks'
import type { RequestFilters, RequestRecord } from '../api/types'
import { Drawer } from '../components/Drawer'
import { PageHeader } from '../components/PageHeader'
import { QueryBoundary } from '../components/States'
import { useUi } from '../lib/context'
import { fmtDateTime, fmtInt, fmtMs, fmtUsd } from '../lib/format'

const PAGE = 25

const statusTone = (s: number) => (s >= 500 ? 'bad' : s >= 400 ? 'warn' : 'good')

function Detail({ r }: { r: RequestRecord }) {
  const rows: [string, React.ReactNode][] = [
    ['Time', fmtDateTime(r.created_at)],
    ['Status', r.status],
    ['Error code', r.error_code ?? '–'],
    ['Requested model', r.requested_model ?? '–'],
    ['Served by', `${r.provider ?? '–'} / ${r.model ?? '–'}`],
    ['Fallback used', r.fallback_used ? 'yes' : 'no'],
    ['Cache hit', r.cache_hit ? 'yes' : 'no'],
    ['Latency', fmtMs(r.latency_ms)],
    ['Prompt tokens', fmtInt(r.prompt_tokens)],
    ['Completion tokens', fmtInt(r.completion_tokens)],
    ['Total tokens', `${fmtInt(r.total_tokens)}${r.tokens_estimated ? ' (estimated)' : ''}`],
    ['Notional cost', fmtUsd(r.notional_cost_micros)],
    ['Saved by cache', fmtUsd(r.saved_cost_micros)],
    ['Prompt', r.prompt_name ? `${r.prompt_name} v${r.prompt_version}` : '–'],
    ['API key', r.key_owner ? `${r.key_owner} (${r.key_prefix ?? ''})` : '–'],
    ['Request log id', r.id],
  ]
  return (
    <dl className="facts wide">
      {rows.map(([k, v]) => (
        <div key={k} className="fact-row">
          <dt>{k}</dt>
          <dd>{v}</dd>
        </div>
      ))}
      <p className="muted">Prompt and completion text are never stored.</p>
    </dl>
  )
}

export default function Requests() {
  const { range } = useUi()
  const [filters, setFilters] = useState<RequestFilters>({})
  const [offset, setOffset] = useState(0)
  const [selected, setSelected] = useState<RequestRecord | null>(null)
  const query = useRequests(range, filters, PAGE, offset)

  const update = (patch: RequestFilters) => {
    setFilters((f) => ({ ...f, ...patch }))
    setOffset(0)
  }

  return (
    <>
      <PageHeader title="Requests" sub="Every call through the gateway. Prompt and completion text are never stored." />
      <div className="filters">
        <input placeholder="Model" value={filters.model ?? ''} onChange={(e) => update({ model: e.target.value })} aria-label="Model" />
        <input placeholder="Provider" value={filters.provider ?? ''} onChange={(e) => update({ provider: e.target.value })} aria-label="Provider" />
        <input placeholder="Prompt name" value={filters.prompt ?? ''} onChange={(e) => update({ prompt: e.target.value })} aria-label="Prompt" />
        <input placeholder="Status" inputMode="numeric" value={filters.status ?? ''} onChange={(e) => update({ status: e.target.value.replace(/\D/g, '') })} aria-label="Status" />
        <select value={filters.cache_hit ?? ''} onChange={(e) => update({ cache_hit: e.target.value })} aria-label="Cache">
          <option value="">Cache: any</option>
          <option value="true">Hits only</option>
          <option value="false">Misses only</option>
        </select>
        <select value={filters.fallback_used ?? ''} onChange={(e) => update({ fallback_used: e.target.value })} aria-label="Fallback">
          <option value="">Fallback: any</option>
          <option value="true">Fallback used</option>
          <option value="false">No fallback</option>
        </select>
        <label className="check">
          <input type="checkbox" checked={!!filters.errors_only} onChange={(e) => update({ errors_only: e.target.checked || undefined })} /> Errors only
        </label>
        <button className="btn" onClick={() => { setFilters({}); setOffset(0) }}>
          Clear
        </button>
      </div>

      <QueryBoundary query={query} isEmpty={(p) => p.items.length === 0} emptyText="No requests match these filters.">
        {(page) => (
          <>
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Time</th>
                    <th>Model</th>
                    <th>Provider</th>
                    <th>Status</th>
                    <th className="num">Latency</th>
                    <th className="num">Tokens</th>
                    <th className="num">Cost</th>
                    <th>Flags</th>
                  </tr>
                </thead>
                <tbody>
                  {page.items.map((r) => (
                    <tr key={r.id} tabIndex={0} className="click" onClick={() => setSelected(r)} onKeyDown={(e) => e.key === 'Enter' && setSelected(r)}>
                      <td>{fmtDateTime(r.created_at)}</td>
                      <td>{r.model ?? r.requested_model ?? '–'}</td>
                      <td>{r.provider ?? '–'}</td>
                      <td>
                        <span className={`pill ${statusTone(r.status)}`}>{r.status}</span>
                      </td>
                      <td className="num">{fmtMs(r.latency_ms)}</td>
                      <td className="num">{fmtInt(r.total_tokens)}</td>
                      <td className="num">{fmtUsd(r.notional_cost_micros)}</td>
                      <td>
                        {r.cache_hit && <span className="pill good">cache</span>} {r.fallback_used && <span className="pill warn">fallback</span>}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className="pager">
              <button className="btn" disabled={offset === 0} onClick={() => setOffset(Math.max(0, offset - PAGE))}>
                ← Newer
              </button>
              <span className="muted">
                {offset + 1}–{offset + page.items.length}
              </span>
              <button className="btn" disabled={!page.has_more} onClick={() => setOffset(offset + PAGE)}>
                Older →
              </button>
            </div>
          </>
        )}
      </QueryBoundary>

      {selected && (
        <Drawer title={`Request #${selected.id}`} onClose={() => setSelected(null)}>
          <Detail r={selected} />
        </Drawer>
      )}
    </>
  )
}
