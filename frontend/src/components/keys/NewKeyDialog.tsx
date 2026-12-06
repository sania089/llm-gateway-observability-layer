import { useState } from 'react'
import type { IssuedKey } from '../../api/types'
import { IconCopy } from '../Icons'
import { Modal } from '../Modal'

/** The raw key is returned once; this is the only place it is ever shown. */
export function NewKeyDialog({ issued, onClose }: { issued: IssuedKey; onClose: () => void }) {
  const [copied, setCopied] = useState(false)
  const copy = async () => {
    await navigator.clipboard.writeText(issued.key)
    setCopied(true)
  }
  return (
    <Modal title="Key created" onClose={onClose} footer={<button className="btn primary" onClick={onClose}>I have saved it</button>}>
      <p>
        Copy the key for <strong>{issued.owner}</strong> now. Only its hash is stored, so it cannot be shown again.
      </p>
      <div className="secret">
        <code>{issued.key}</code>
        <button className="btn" onClick={copy}>
          <IconCopy /> {copied ? 'Copied' : 'Copy'}
        </button>
      </div>
      <p className="muted small">
        Use it as <code>Authorization: Bearer {issued.key_prefix}…</code> against <code>/v1/chat/completions</code>.
      </p>
    </Modal>
  )
}
