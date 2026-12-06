import type { PromptVersion } from '../../api/types'
import { diffLines, promptLines } from '../../lib/diff'

const MARK = { same: ' ', added: '+', removed: '−' } as const

/** One version's messages, or the line diff from `base` to `shown` when comparing. */
export function VersionView({ shown, base }: { shown: PromptVersion; base: PromptVersion | null }) {
  if (base) {
    const lines = diffLines(promptLines(base.messages), promptLines(shown.messages))
    return (
      <div className="diff" role="region" aria-label={`Changes from v${base.version} to v${shown.version}`}>
        <div className="diff-head">v{base.version} → v{shown.version}</div>
        {lines.map((l, i) => <div key={i} className={`diff-line ${l.kind}`}><span aria-hidden>{MARK[l.kind]}</span>{l.text || ' '}</div>)}
      </div>
    )
  }
  return (
    <div className="messages-view">
      {shown.messages.map((m, i) => (
        <div key={i} className={`bubble ${m.role}`}>
          <div className="bubble-role">{m.role}</div>
          <pre>{m.content}</pre>
        </div>
      ))}
    </div>
  )
}
