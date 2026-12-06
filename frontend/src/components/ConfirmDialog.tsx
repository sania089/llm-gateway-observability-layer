import type { ReactNode } from 'react'
import { FormError } from './Form'
import { Modal } from './Modal'

export function ConfirmDialog({
  title,
  confirmLabel,
  busy,
  error,
  onConfirm,
  onCancel,
  children,
}: {
  title: string
  confirmLabel: string
  busy: boolean
  error: Error | null
  onConfirm: () => void
  onCancel: () => void
  children: ReactNode
}) {
  return (
    <Modal
      title={title}
      onClose={onCancel}
      footer={
        <>
          <button className="btn" onClick={onCancel}>
            Cancel
          </button>
          <button className="btn danger" disabled={busy} onClick={onConfirm}>
            {busy ? 'Working…' : confirmLabel}
          </button>
        </>
      }
    >
      {children}
      <FormError error={error} />
    </Modal>
  )
}
