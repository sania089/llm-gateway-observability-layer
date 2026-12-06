import { useState } from 'react'
import { usePromote } from '../../api/management'
import type { PromptAlias } from '../../api/types'
import { useToast } from '../../lib/toast'
import { Field, FormError } from '../Form'
import { Modal } from '../Modal'

const ALIAS_PATTERN = /^[a-z][a-z0-9_-]{0,31}$/

/** Points an alias at a version. Callers that send `name@alias` get the new version from their next request. */
export function PromoteDialog({ name, version, aliases, onClose }: { name: string; version: number; aliases: PromptAlias[]; onClose: () => void }) {
  const [alias, setAlias] = useState(aliases[0]?.alias ?? 'prod')
  const promote = usePromote()
  const toast = useToast()
  const current = aliases.find((a) => a.alias === alias)
  return (
    <Modal
      title={`Promote v${version}`}
      onClose={onClose}
      footer={
        <>
          <button className="btn" onClick={onClose}>Cancel</button>
          <button className="btn primary" disabled={!ALIAS_PATTERN.test(alias) || promote.isPending || current?.version === version}
            onClick={() => promote.mutate({ name, alias, version }, { onSuccess: () => { toast(`${name}@${alias} now serves v${version}`); onClose() } })}>
            {promote.isPending ? 'Promoting…' : 'Promote'}
          </button>
        </>
      }
    >
      <Field label="Alias" hint={current ? `${alias} currently serves v${current.version}.` : 'A new alias is created.'}>
        <input list="aliases" value={alias} onChange={(e) => setAlias(e.target.value.toLowerCase())} />
        <datalist id="aliases">{aliases.map((a) => <option key={a.alias} value={a.alias} />)}</datalist>
      </Field>
      <FormError error={promote.error} />
    </Modal>
  )
}
