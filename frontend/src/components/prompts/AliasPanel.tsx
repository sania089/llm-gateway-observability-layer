import { useRollback } from '../../api/management'
import type { PromptAlias } from '../../api/types'
import { AdminOnly } from '../AdminOnly'
import { useToast } from '../../lib/toast'

export function AliasPanel({ name, aliases }: { name: string; aliases: PromptAlias[] }) {
  const rollback = useRollback()
  const toast = useToast()
  if (aliases.length === 0) return <p className="muted">No alias yet. Promote a version to give callers a stable <code>{name}@prod</code>.</p>
  return (
    <div className="aliases">
      {aliases.map((a) => (
        <div key={a.alias} className="alias card">
          <div>
            <div className="alias-name">{name}@{a.alias}</div>
            <div className="muted small">serves <strong>v{a.version}</strong>{a.previous_version != null && <> · previous v{a.previous_version}</>}</div>
          </div>
          <AdminOnly>
            <button className="btn" disabled={a.previous_version == null || rollback.isPending}
              onClick={() => rollback.mutate({ name, alias: a.alias }, { onSuccess: () => toast(`${a.alias} rolled back to v${a.previous_version}`), onError: (e) => toast(e.message, 'bad') })}>
              Roll back
            </button>
          </AdminOnly>
        </div>
      ))}
    </div>
  )
}
