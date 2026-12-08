import type { ApiKey, BreakdownRow } from '../../api/types'
import { fmtCompact, fmtInt, fmtUsd } from '../../lib/format'
import { limitLabels } from '../../lib/keyLimits'
import { AdminOnly } from '../AdminOnly'
import { IconBan, IconEdit } from '../Icons'

const SHOWN_LIMITS = 3

function Limits({ labels }: { labels: string[] }) {
  if (labels.length === 0) return <span className="muted">Unlimited</span>
  return (
    <div className="chips">
      {labels.slice(0, SHOWN_LIMITS).map((l) => (
        <span key={l} className="tag">{l}</span>
      ))}
      {labels.length > SHOWN_LIMITS && <span className="tag muted" title={labels.slice(SHOWN_LIMITS).join(', ')}>+{labels.length - SHOWN_LIMITS}</span>}
    </div>
  )
}

export function KeyTable({ keys, usage, onEdit, onRevoke }: { keys: ApiKey[]; usage: Map<string, BreakdownRow>; onEdit: (k: ApiKey) => void; onRevoke: (k: ApiKey) => void }) {
  const topSpend = Math.max(1, ...[...usage.values()].map((u) => u.notional_cost_micros))
  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            <th>Key</th>
            <th>Status</th>
            <th className="num">Requests</th>
            <th className="num">Tokens</th>
            <th>Notional spend</th>
            <th>Limits</th>
            <th>Created</th>
            <AdminOnly><th aria-label="Actions" /></AdminOnly>
          </tr>
        </thead>
        <tbody>
          {keys.map((k) => {
            const u = usage.get(k.id)
            const revoked = k.status === 'revoked'
            return (
              <tr key={k.id} className={revoked ? 'dim' : ''}>
                <td>
                  <div className="key-name">{k.owner}</div>
                  <code className="muted small">{k.key_prefix}…</code> {!k.store_payloads && <span className="pill warn" title="Nothing from this key is cached">no payloads kept</span>}
                </td>
                <td><span className={`pill ${revoked ? 'bad' : 'good'}`}>{k.status}</span></td>
                <td className="num">{fmtInt(u?.requests ?? 0)}</td>
                <td className="num">{fmtCompact(u?.total_tokens ?? 0)}</td>
                <td className="spend">
                  {fmtUsd(u?.notional_cost_micros ?? 0)}
                  <div className="bar"><div style={{ width: `${((u?.notional_cost_micros ?? 0) / topSpend) * 100}%` }} /></div>
                </td>
                <td><Limits labels={limitLabels(k.limits)} /></td>
                <td className="muted">{new Date(k.created_at).toLocaleDateString()}</td>
                <AdminOnly>
                  <td className="actions">
                    {!revoked && (
                      <>
                        <button className="icon-btn small" onClick={() => onEdit(k)} aria-label={`Edit ${k.owner}`} title="Edit limits"><IconEdit /></button>
                        <button className="icon-btn small danger" onClick={() => onRevoke(k)} aria-label={`Revoke ${k.owner}`} title="Revoke"><IconBan /></button>
                      </>
                    )}
                  </td>
                </AdminOnly>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}
