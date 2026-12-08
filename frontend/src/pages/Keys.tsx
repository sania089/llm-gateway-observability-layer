import { useState } from 'react'
import { useBreakdown } from '../api/hooks'
import { useApiKeys, useRevokeKey } from '../api/management'
import type { ApiKey, IssuedKey } from '../api/types'
import { AdminOnly } from '../components/AdminOnly'
import { ConfirmDialog } from '../components/ConfirmDialog'
import { IconPlus } from '../components/Icons'
import { KeyDialog } from '../components/keys/KeyDialog'
import { KeyTable } from '../components/keys/KeyTable'
import { NewKeyDialog } from '../components/keys/NewKeyDialog'
import { PageHeader } from '../components/PageHeader'
import { QueryBoundary } from '../components/States'
import { useUi } from '../lib/context'
import { fmtUsd } from '../lib/format'
import { useToast } from '../lib/toast'

const USAGE_ROWS = 100

function Summary({ keys, spend }: { keys: ApiKey[]; spend: number }) {
  const active = keys.filter((k) => k.status === 'active').length
  const stats: [string, string][] = [
    ['Active keys', String(active)],
    ['Revoked', String(keys.length - active)],
    ['With budgets', String(keys.filter((k) => k.limits.daily_budget_micros != null || k.limits.monthly_budget_micros != null).length)],
    ['Spend in range', fmtUsd(spend)],
  ]
  return (
    <div className="grid kpis">
      {stats.map(([label, value], i) => (
        <div key={label} className="card kpi rise" style={{ animationDelay: `${i * 60}ms` }}>
          <div className="kpi-label">{label}</div>
          <div className="kpi-value">{value}</div>
        </div>
      ))}
    </div>
  )
}

export default function Keys() {
  const { range } = useUi()
  const keys = useApiKeys()
  const usage = useBreakdown('key', range, USAGE_ROWS)
  const revoke = useRevokeKey()
  const toast = useToast()
  const [editing, setEditing] = useState<ApiKey | null>(null)
  const [creating, setCreating] = useState(false)
  const [issued, setIssued] = useState<IssuedKey | null>(null)
  const [revoking, setRevoking] = useState<ApiKey | null>(null)
  const byKey = new Map((usage.data?.rows ?? []).map((r) => [r.key, r]))
  const spend = [...byKey.values()].reduce((sum, r) => sum + r.notional_cost_micros, 0)

  return (
    <>
      <PageHeader title="API keys" sub="Gateway-issued keys. Provider keys stay on the server.">
        <AdminOnly><button className="btn primary with-icon" onClick={() => setCreating(true)}><IconPlus /> Create key</button></AdminOnly>
      </PageHeader>
      <QueryBoundary query={keys} isEmpty={(k) => k.length === 0} emptyText="No API keys yet. Create one to start sending traffic.">
        {(list) => (
          <>
            <Summary keys={list} spend={spend} />
            <KeyTable keys={list} usage={byKey} onEdit={setEditing} onRevoke={setRevoking} />
          </>
        )}
      </QueryBoundary>

      {(creating || editing) && (
        <KeyDialog editing={editing} onClose={() => { setCreating(false); setEditing(null) }} onCreated={(k) => { setCreating(false); setIssued(k) }} />
      )}
      {issued && <NewKeyDialog issued={issued} onClose={() => setIssued(null)} />}
      {revoking && (
        <ConfirmDialog
          title={`Revoke ${revoking.owner}?`}
          confirmLabel="Revoke key"
          busy={revoke.isPending}
          error={revoke.error}
          onCancel={() => { revoke.reset(); setRevoking(null) }}
          onConfirm={() => revoke.mutate(revoking.id, { onSuccess: () => { toast('Key revoked'); setRevoking(null) } })}
        >
          <p>
            Requests using <code>{revoking.key_prefix}…</code> stop working immediately. This cannot be undone; create a new key instead.
          </p>
        </ConfirmDialog>
      )}
    </>
  )
}
