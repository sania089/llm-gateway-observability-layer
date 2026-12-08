import { useState } from 'react'
import { useRemoveRoute, useRoutes } from '../../api/management'
import type { Route } from '../../api/types'
import { useToast } from '../../lib/toast'
import { AdminOnly } from '../AdminOnly'
import { ConfirmDialog } from '../ConfirmDialog'
import { IconEdit, IconPlus } from '../Icons'
import { QueryBoundary } from '../States'
import { RouteDialog } from './RouteDialog'

function Chain({ route }: { route: Route }) {
  if (route.fallbacks.length === 0) return <span className="muted">No fallback</span>
  return (
    <div className="chain-inline">
      {route.fallbacks.map((m, i) => <span key={m}>{i > 0 && <span className="arrow">→</span>}<code className="tag">{m}</code></span>)}
    </div>
  )
}

export function RoutesPanel({ models }: { models: string[] }) {
  const routes = useRoutes()
  const remove = useRemoveRoute()
  const toast = useToast()
  const [editing, setEditing] = useState<Route | null | 'new'>(null)
  const [resetting, setResetting] = useState<Route | null>(null)

  return (
    <>
      <div className="panel-head">
        <p className="muted">When a model fails or its free quota is used up, the gateway tries these models in order. An override replaces the configured chain without a deploy.</p>
        <AdminOnly><button className="btn primary with-icon" onClick={() => setEditing('new')}><IconPlus /> Add override</button></AdminOnly>
      </div>
      <QueryBoundary query={routes} isEmpty={(r) => r.length === 0} emptyText="No fallback chains configured.">
        {(list) => (
          <div className="table-wrap">
            <table>
              <thead><tr><th>Model</th><th>Fallback chain</th><th>Source</th><AdminOnly><th aria-label="Actions" /></AdminOnly></tr></thead>
              <tbody>
                {list.map((r) => (
                  <tr key={r.model}>
                    <td><code>{r.model}</code></td>
                    <td><Chain route={r} /></td>
                    <td><span className={`pill ${r.overridden ? 'warn' : 'good'}`}>{r.overridden ? 'override' : 'config'}</span></td>
                    <AdminOnly>
                      <td className="actions">
                        <button className="icon-btn small" onClick={() => setEditing(r)} aria-label={`Edit ${r.model}`} title="Edit chain"><IconEdit /></button>
                        {r.overridden && <button className="btn" onClick={() => setResetting(r)}>Reset</button>}
                      </td>
                    </AdminOnly>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </QueryBoundary>
      {editing && <RouteDialog route={editing === 'new' ? null : editing} models={models} onClose={() => setEditing(null)} />}
      {resetting && (
        <ConfirmDialog title={`Reset ${resetting.model}?`} confirmLabel="Reset to config" busy={remove.isPending} error={remove.error}
          onCancel={() => { remove.reset(); setResetting(null) }}
          onConfirm={() => remove.mutate(resetting.model, { onSuccess: () => { toast('Back to the configured chain'); setResetting(null) } })}>
          <p>The override is deleted and <code>{resetting.model}</code> uses the chain from the gateway configuration again.</p>
        </ConfirmDialog>
      )}
    </>
  )
}
