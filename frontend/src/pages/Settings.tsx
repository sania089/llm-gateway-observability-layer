import { useState } from 'react'
import { usePricing, useRoutes } from '../api/management'
import { PageHeader } from '../components/PageHeader'
import { PricingPanel } from '../components/settings/PricingPanel'
import { RoutesPanel } from '../components/settings/RoutesPanel'

const TABS = [
  { id: 'routing', label: 'Routing & fallback' },
  { id: 'pricing', label: 'Pricing' },
] as const

export default function Settings() {
  const [tab, setTab] = useState<(typeof TABS)[number]['id']>('routing')
  const pricing = usePricing()
  const routes = useRoutes()
  const rows = pricing.data ?? []
  const providers = [...new Set(rows.map((r) => r.provider))].sort()
  const models = [...new Set([...rows.map((r) => r.model), ...(routes.data ?? []).flatMap((r) => [r.model, ...r.fallbacks])])].sort()

  return (
    <>
      <PageHeader title="Settings" sub="Routing and pricing, editable without a deploy.">
        <div className="seg" role="tablist" aria-label="Settings sections">
          {TABS.map((t) => (
            <button key={t.id} role="tab" aria-selected={t.id === tab} className={t.id === tab ? 'on' : ''} onClick={() => setTab(t.id)}>{t.label}</button>
          ))}
        </div>
      </PageHeader>
      {tab === 'routing' ? <RoutesPanel models={models} /> : <PricingPanel providers={providers} models={models} />}
    </>
  )
}
