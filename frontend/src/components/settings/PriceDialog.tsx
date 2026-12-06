import { useState } from 'react'
import { useSavePrice } from '../../api/management'
import type { PriceEntry } from '../../api/types'
import { microsToUsdText, parseUsdToMicros } from '../../lib/money'
import { useToast } from '../../lib/toast'
import { Field, FormError } from '../Form'
import { Modal } from '../Modal'

/** Prices are shown per million tokens in dollars and stored as micro-dollars. */
export function PriceDialog({ entry, providers, models, onClose }: { entry: PriceEntry | null; providers: string[]; models: string[]; onClose: () => void }) {
  const [provider, setProvider] = useState(entry?.provider ?? providers[0] ?? '')
  const [model, setModel] = useState(entry?.model ?? '')
  const [input, setInput] = useState(microsToUsdText(entry?.input_micros_per_million))
  const [output, setOutput] = useState(microsToUsdText(entry?.output_micros_per_million))
  const [from, setFrom] = useState('')
  const save = useSavePrice()
  const toast = useToast()
  const inputMicros = parseUsdToMicros(input)
  const outputMicros = parseUsdToMicros(output)
  const valid = provider.trim() !== '' && model.trim() !== '' && inputMicros != null && outputMicros != null

  const submit = () =>
    save.mutate(
      { provider: provider.trim(), model: model.trim(), input_micros_per_million: inputMicros ?? 0, output_micros_per_million: outputMicros ?? 0,
        effective_from: from ? new Date(from).toISOString() : undefined },
      { onSuccess: () => { toast('Price saved. Past requests keep their old cost.'); onClose() } },
    )

  return (
    <Modal title={entry ? `New price for ${entry.model}` : 'Add model price'} onClose={onClose}
      footer={<><button className="btn" onClick={onClose}>Cancel</button><button className="btn primary" disabled={!valid || save.isPending} onClick={submit}>{save.isPending ? 'Saving…' : 'Save price'}</button></>}>
      <datalist id="price-models">{models.map((m) => <option key={m} value={m} />)}</datalist>
      <div className="form-grid">
        <Field label="Provider">
          <select value={provider} disabled={entry !== null} onChange={(e) => setProvider(e.target.value)}>{providers.map((p) => <option key={p}>{p}</option>)}</select>
        </Field>
        <Field label="Model"><input list="price-models" value={model} disabled={entry !== null} onChange={(e) => setModel(e.target.value)} /></Field>
        <Field label="Input, USD per 1M tokens"><input inputMode="decimal" value={input} onChange={(e) => setInput(e.target.value)} placeholder="0.30" /></Field>
        <Field label="Output, USD per 1M tokens"><input inputMode="decimal" value={output} onChange={(e) => setOutput(e.target.value)} placeholder="2.50" /></Field>
        <div className="span-2">
          <Field label="Effective from" hint="Blank means now. Requests before this moment keep their earlier price.">
            <input type="datetime-local" value={from} onChange={(e) => setFrom(e.target.value)} />
          </Field>
        </div>
      </div>
      <FormError error={save.error} />
    </Modal>
  )
}
