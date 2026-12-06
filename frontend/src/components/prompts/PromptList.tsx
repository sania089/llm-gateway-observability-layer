import { useState } from 'react'
import type { PromptSummary } from '../../api/types'

export function PromptList({ prompts, selected, onSelect }: { prompts: PromptSummary[]; selected: string | null; onSelect: (name: string) => void }) {
  const [search, setSearch] = useState('')
  const shown = prompts.filter((p) => p.name.includes(search.trim().toLowerCase()))
  return (
    <div className="card prompt-list">
      <input placeholder="Search prompts" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search prompts" />
      <ul>
        {shown.map((p) => (
          <li key={p.name}>
            <button className={p.name === selected ? 'on' : ''} onClick={() => onSelect(p.name)}>
              <span className="prompt-name">{p.name}</span>
              <span className="tag">v{p.latest_version}</span>
            </button>
          </li>
        ))}
        {shown.length === 0 && <li className="muted small pad">No prompt matches.</li>}
      </ul>
    </div>
  )
}
