import { useState } from 'react'
import { useSaveRoute } from '../../api/management'
import type { Route } from '../../api/types'
import { useToast } from '../../lib/toast'
import { Field, FormError } from '../Form'
import { Modal } from '../Modal'

const MAX_FALLBACKS = 5

/** Sets the ordered fallback chain of a model; the first fallback is tried first. An empty chain turns fallback off. */
export function RouteDialog({ route, models, onClose }: { route: Route | null; models: string[]; onClose: () => void }) {
  const [model, setModel] = useState(route?.model ?? '')
  const [chain, setChain] = useState(route?.fallbacks ?? [])
  const [next, setNext] = useState('')
  const save = useSaveRoute()
  const toast = useToast()
  const candidate = next.trim()
  const canAdd = candidate !== '' && candidate !== model && !chain.includes(candidate) && chain.length < MAX_FALLBACKS
  const move = (i: number, by: number) => setChain((c) => c.map((m, j) => (j === i ? c[i + by] : j === i + by ? c[i] : m)))
  const add = () => { setChain([...chain, candidate]); setNext('') }

  return (
    <Modal
      title={route ? `Fallbacks for ${route.model}` : 'Add fallback override'}
      onClose={onClose}
      footer={
        <>
          <button className="btn" onClick={onClose}>Cancel</button>
          <button className="btn primary" disabled={model.trim() === '' || save.isPending}
            onClick={() => save.mutate({ model: model.trim(), fallbacks: chain }, { onSuccess: () => { toast('Fallback chain saved'); onClose() } })}>
            {save.isPending ? 'Saving…' : 'Save chain'}
          </button>
        </>
      }
    >
      <datalist id="known-models">{models.map((m) => <option key={m} value={m} />)}</datalist>
      {!route && <Field label="Model"><input list="known-models" value={model} onChange={(e) => setModel(e.target.value)} placeholder="gemini-3.5-flash-lite" /></Field>}
      <h4>Try next, in order</h4>
      {chain.length === 0 && <p className="muted small">No fallback: a failure of {model || 'this model'} goes straight back to the caller.</p>}
      <ol className="chain">
        {chain.map((m, i) => (
          <li key={m}>
            <span className="chain-n">{i + 1}</span><code>{m}</code>
            <span className="chain-actions">
              <button className="icon-btn small" disabled={i === 0} onClick={() => move(i, -1)} aria-label={`Move ${m} up`}>↑</button>
              <button className="icon-btn small" disabled={i === chain.length - 1} onClick={() => move(i, 1)} aria-label={`Move ${m} down`}>↓</button>
              <button className="icon-btn small danger" onClick={() => setChain(chain.filter((x) => x !== m))} aria-label={`Remove ${m}`}>✕</button>
            </span>
          </li>
        ))}
      </ol>
      <div className="inline-add">
        <input list="known-models" value={next} onChange={(e) => setNext(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && canAdd && add()} placeholder="Add a fallback model" aria-label="Fallback model" />
        <button className="btn" disabled={!canAdd} onClick={add}>Add</button>
      </div>
      <FormError error={save.error} />
    </Modal>
  )
}
