import { useState } from 'react'
import { useAddVersion, useCreatePrompt } from '../../api/management'
import type { PromptMessage } from '../../api/types'
import { useToast } from '../../lib/toast'
import { Field, FormError } from '../Form'
import { Modal } from '../Modal'
import { MessagesEditor } from './MessagesEditor'

const AUTHOR_KEY = 'gateway.author'
const NAME_PATTERN = /^[a-z0-9][a-z0-9._-]{0,63}$/

/** A new prompt (when `name` is null) or a new version of one, starting from `initial`. Versions are immutable. */
export function PromptEditorDialog({ name, initial, onClose, onSaved }: { name: string | null; initial: PromptMessage[]; onClose: () => void; onSaved: (name: string) => void }) {
  const [newName, setNewName] = useState('')
  const [messages, setMessages] = useState<PromptMessage[]>(initial)
  const [author, setAuthor] = useState(() => localStorage.getItem(AUTHOR_KEY) ?? '')
  const create = useCreatePrompt()
  const addVersion = useAddVersion()
  const toast = useToast()
  const action = name ? addVersion : create
  const target = name ?? newName
  const valid = (name !== null || NAME_PATTERN.test(newName)) && author.trim() !== '' && messages.every((m) => m.content.trim() !== '')

  const save = () => {
    localStorage.setItem(AUTHOR_KEY, author.trim())
    action.mutate({ name: target, messages, created_by: author.trim() }, { onSuccess: (v) => { toast(`${target} v${v.version} saved`); onSaved(target) } })
  }

  return (
    <Modal
      title={name ? `New version of ${name}` : 'New prompt'}
      onClose={onClose}
      wide
      footer={
        <>
          <button className="btn" onClick={onClose}>Cancel</button>
          <button className="btn primary" disabled={!valid || action.isPending} onClick={save}>{action.isPending ? 'Saving…' : 'Save version'}</button>
        </>
      }
    >
      <div className="form-grid">
        {!name && (
          <Field label="Name" hint="Lowercase letters, digits, dots, dashes and underscores.">
            <input value={newName} onChange={(e) => setNewName(e.target.value)} placeholder="support-bot" />
          </Field>
        )}
        <Field label="Author"><input value={author} maxLength={100} onChange={(e) => setAuthor(e.target.value)} placeholder="Your name" /></Field>
      </div>
      <MessagesEditor messages={messages} onChange={setMessages} />
      <FormError error={action.error} />
    </Modal>
  )
}
