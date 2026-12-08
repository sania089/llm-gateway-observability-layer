import { useState } from 'react'
import { usePrompt, usePromptVersions } from '../../api/management'
import { AdminOnly } from '../AdminOnly'
import { QueryBoundary } from '../States'
import { AliasPanel } from './AliasPanel'
import { PromoteDialog } from './PromoteDialog'
import { PromptEditorDialog } from './PromptEditorDialog'
import { VersionList } from './VersionList'
import { VersionStats } from './VersionStats'
import { VersionView } from './VersionView'

export function PromptDetail({ name }: { name: string }) {
  const details = usePrompt(name)
  const versions = usePromptVersions(name)
  const [viewing, setViewing] = useState<number | null>(null)
  const [comparing, setComparing] = useState<number | null>(null)
  const [promoting, setPromoting] = useState<number | null>(null)
  const [editing, setEditing] = useState(false)

  return (
    <QueryBoundary query={details}>
      {({ prompt, aliases }) => (
        <QueryBoundary query={versions}>
          {(list) => {
            const shown = list.find((v) => v.version === (viewing ?? prompt.latest_version)) ?? list[0]
            const base = list.find((v) => v.version === comparing) ?? null
            return (
              <>
                <div className="detail-head rise">
                  <div>
                    <h2>{prompt.name}</h2>
                    <span className="muted">{list.length} versions · latest v{prompt.latest_version}</span>
                  </div>
                  <AdminOnly><button className="btn primary" onClick={() => setEditing(true)}>New version</button></AdminOnly>
                </div>
                <h4>Aliases</h4>
                <AliasPanel name={name} aliases={aliases} />
                <h4>Versions</h4>
                <VersionList versions={list} aliases={aliases} viewing={shown.version} comparing={comparing} onView={(v) => { setViewing(v); setComparing(null) }} onCompare={setComparing} onPromote={setPromoting} />
                <h4>{base ? 'Changes' : `Version ${shown.version}`}</h4>
                <VersionView shown={shown} base={base} />
                <h4>Version comparison</h4>
                <VersionStats name={name} />
                {promoting != null && <PromoteDialog name={name} version={promoting} aliases={aliases} onClose={() => setPromoting(null)} />}
                {editing && <PromptEditorDialog name={name} initial={shown.messages} onClose={() => setEditing(false)} onSaved={() => { setEditing(false); setViewing(null) }} />}
              </>
            )
          }}
        </QueryBoundary>
      )}
    </QueryBoundary>
  )
}
