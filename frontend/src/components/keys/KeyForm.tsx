import type { KeyFormValues } from '../../lib/keyLimits'
import { Field, Toggle } from '../Form'

type Patch = (patch: Partial<KeyFormValues>) => void

const num = (value: string, onChange: (v: string) => void, placeholder = 'No limit') => (
  <input inputMode="decimal" value={value} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} />
)

export function KeyForm({ values, onChange, isNew }: { values: KeyFormValues; onChange: Patch; isNew: boolean }) {
  return (
    <div className="form-grid">
      {isNew && (
        <div className="span-2">
          <Field label="Owner" hint="A team or service name, shown in the dashboard.">
            <input value={values.owner} maxLength={100} required onChange={(e) => onChange({ owner: e.target.value })} placeholder="billing-service" />
          </Field>
        </div>
      )}
      <h4 className="span-2">Rate limits</h4>
      <Field label="Requests per minute">{num(values.requestsPerMinute, (v) => onChange({ requestsPerMinute: v }))}</Field>
      <Field label="Tokens per minute">{num(values.tokensPerMinute, (v) => onChange({ tokensPerMinute: v }))}</Field>
      <h4 className="span-2">Budgets</h4>
      <Field label="Daily budget (USD)" hint="Notional cost, resets at 00:00 UTC.">{num(values.dailyBudgetUsd, (v) => onChange({ dailyBudgetUsd: v }))}</Field>
      <Field label="Monthly budget (USD)">{num(values.monthlyBudgetUsd, (v) => onChange({ monthlyBudgetUsd: v }))}</Field>
      <Field label="Daily token budget">{num(values.dailyTokenBudget, (v) => onChange({ dailyTokenBudget: v }))}</Field>
      <Field label="Monthly token budget">{num(values.monthlyTokenBudget, (v) => onChange({ monthlyTokenBudget: v }))}</Field>
      <Field label="Provider quota share (%)" hint="Most of each provider's free daily quota this key may use.">
        {num(values.providerSharePercent, (v) => onChange({ providerSharePercent: v }), 'Gateway default')}
      </Field>
      <Field label="Cache TTL (seconds)" hint="Blank uses the gateway default; 0 turns caching off.">
        {num(values.cacheTtlSeconds, (v) => onChange({ cacheTtlSeconds: v }), 'Gateway default')}
      </Field>
      <div className="span-2">
        <Toggle
          checked={values.storePayloads}
          onChange={(storePayloads) => onChange({ storePayloads })}
          label="Keep prompts and answers in the response cache"
          hint="Turn off for sensitive traffic: nothing from this key is cached, exact or semantic. Logs never hold payloads."
        />
      </div>
    </div>
  )
}
