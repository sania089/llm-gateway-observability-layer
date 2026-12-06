import type { PromptMessage } from '../../api/types'
import { IconPlus } from '../Icons'

const ROLES: PromptMessage['role'][] = ['system', 'user', 'assistant']

export function MessagesEditor({ messages, onChange }: { messages: PromptMessage[]; onChange: (m: PromptMessage[]) => void }) {
  const set = (i: number, patch: Partial<PromptMessage>) => onChange(messages.map((m, j) => (j === i ? { ...m, ...patch } : m)))
  return (
    <div className="messages">
      {messages.map((m, i) => (
        <div key={i} className="message">
          <div className="message-head">
            <select value={m.role} onChange={(e) => set(i, { role: e.target.value as PromptMessage['role'] })} aria-label={`Role of message ${i + 1}`}>
              {ROLES.map((r) => <option key={r}>{r}</option>)}
            </select>
            {messages.length > 1 && (
              <button className="btn" onClick={() => onChange(messages.filter((_, j) => j !== i))}>Remove</button>
            )}
          </div>
          <textarea rows={4} value={m.content} onChange={(e) => set(i, { content: e.target.value })} aria-label={`Content of message ${i + 1}`} placeholder="Use {{variable}} for values filled in per request" />
        </div>
      ))}
      <button className="btn with-icon" onClick={() => onChange([...messages, { role: 'user', content: '' }])}><IconPlus /> Add message</button>
    </div>
  )
}
