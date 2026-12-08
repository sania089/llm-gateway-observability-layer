import { AdminOnly } from '../AdminOnly'
import type { PromptAlias, PromptVersion } from '../../api/types'
import { fmtDateTime } from '../../lib/format'

export function VersionList({ versions, aliases, viewing, comparing, onView, onCompare, onPromote }: {
  versions: PromptVersion[]
  aliases: PromptAlias[]
  viewing: number
  comparing: number | null
  onView: (v: number) => void
  onCompare: (v: number | null) => void
  onPromote: (v: number) => void
}) {
  return (
    <ol className="timeline">
      {versions.map((v) => (
        <li key={v.version} className={v.version === viewing ? 'on' : ''}>
          <button className="timeline-main" onClick={() => onView(v.version)}>
            <span className="timeline-v">v{v.version}</span>
            <span className="muted small">{v.created_by} · {fmtDateTime(v.created_at)}</span>
            <span className="chips">
              {aliases.filter((a) => a.version === v.version).map((a) => <span key={a.alias} className="pill good">{a.alias}</span>)}
              {v.variables.map((name) => <span key={name} className="tag mono">{`{{${name}}}`}</span>)}
            </span>
          </button>
          <div className="timeline-actions">
            {v.version !== viewing && (
              <button className="btn" onClick={() => onCompare(comparing === v.version ? null : v.version)}>{comparing === v.version ? 'Stop diff' : 'Diff with viewed'}</button>
            )}
            <AdminOnly><button className="btn" onClick={() => onPromote(v.version)}>Promote</button></AdminOnly>
          </div>
        </li>
      ))}
    </ol>
  )
}
