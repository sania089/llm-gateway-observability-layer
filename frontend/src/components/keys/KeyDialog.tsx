import { useState } from 'react'
import { useCreateKey, useUpdateKey } from '../../api/management'
import type { ApiKey, IssuedKey } from '../../api/types'
import { EMPTY_KEY_FORM, cacheTtlFromForm, formFromKey, limitsFromForm, type KeyFormValues } from '../../lib/keyLimits'
import { useToast } from '../../lib/toast'
import { FormError } from '../Form'
import { Modal } from '../Modal'
import { KeyForm } from './KeyForm'

/** Creates a key, or edits the limits and settings of an existing one. */
export function KeyDialog({ editing, onClose, onCreated }: { editing: ApiKey | null; onClose: () => void; onCreated: (key: IssuedKey) => void }) {
  const [values, setValues] = useState<KeyFormValues>(editing ? formFromKey(editing) : EMPTY_KEY_FORM)
  const create = useCreateKey()
  const update = useUpdateKey()
  const toast = useToast()
  const action = editing ? update : create
  const canSave = editing !== null || values.owner.trim() !== ''

  const save = () => {
    const limits = limitsFromForm(values)
    const settings = { cache_ttl_seconds: cacheTtlFromForm(values), store_payloads: values.storePayloads }
    if (editing) {
      update.mutate({ id: editing.id, limits, settings }, { onSuccess: () => { toast('Key updated'); onClose() } })
    } else {
      create.mutate({ owner: values.owner.trim(), limits, ...settings }, { onSuccess: onCreated })
    }
  }

  return (
    <Modal
      title={editing ? `Edit ${editing.owner}` : 'Create API key'}
      onClose={onClose}
      wide
      footer={
        <>
          <button className="btn" onClick={onClose}>
            Cancel
          </button>
          <button className="btn primary" disabled={!canSave || action.isPending} onClick={save}>
            {action.isPending ? 'Saving…' : editing ? 'Save changes' : 'Create key'}
          </button>
        </>
      }
    >
      <KeyForm values={values} onChange={(patch) => setValues((v) => ({ ...v, ...patch }))} isNew={!editing} />
      <FormError error={action.error} />
    </Modal>
  )
}
