import type { ApiKey, KeyLimits } from '../api/types'
import { fmtCompact, fmtUsd } from './format'
import { microsToUsdText, parseCount, parseUsdToMicros } from './money'

/** The key form keeps every field as text, so an empty box means "no limit" rather than 0. */
export interface KeyFormValues {
  owner: string
  requestsPerMinute: string
  tokensPerMinute: string
  dailyBudgetUsd: string
  monthlyBudgetUsd: string
  dailyTokenBudget: string
  monthlyTokenBudget: string
  providerSharePercent: string
  cacheTtlSeconds: string
  storePayloads: boolean
}

export const EMPTY_KEY_FORM: KeyFormValues = {
  owner: '',
  requestsPerMinute: '',
  tokensPerMinute: '',
  dailyBudgetUsd: '',
  monthlyBudgetUsd: '',
  dailyTokenBudget: '',
  monthlyTokenBudget: '',
  providerSharePercent: '',
  cacheTtlSeconds: '',
  storePayloads: true,
}

const text = (n: number | null) => (n == null ? '' : String(n))

export function formFromKey(key: ApiKey): KeyFormValues {
  const l = key.limits
  return {
    owner: key.owner,
    requestsPerMinute: text(l.requests_per_minute),
    tokensPerMinute: text(l.tokens_per_minute),
    dailyBudgetUsd: microsToUsdText(l.daily_budget_micros),
    monthlyBudgetUsd: microsToUsdText(l.monthly_budget_micros),
    dailyTokenBudget: text(l.daily_token_budget),
    monthlyTokenBudget: text(l.monthly_token_budget),
    providerSharePercent: text(l.provider_share_percent),
    cacheTtlSeconds: text(key.cache_ttl_seconds),
    storePayloads: key.store_payloads,
  }
}

export function limitsFromForm(f: KeyFormValues): KeyLimits {
  return {
    requests_per_minute: parseCount(f.requestsPerMinute),
    tokens_per_minute: parseCount(f.tokensPerMinute),
    daily_budget_micros: parseUsdToMicros(f.dailyBudgetUsd),
    monthly_budget_micros: parseUsdToMicros(f.monthlyBudgetUsd),
    daily_token_budget: parseCount(f.dailyTokenBudget),
    monthly_token_budget: parseCount(f.monthlyTokenBudget),
    provider_share_percent: parseCount(f.providerSharePercent),
  }
}

/** Blank = the gateway default; 0 turns the key's response caching off. */
export function cacheTtlFromForm(f: KeyFormValues): number | null {
  const n = Number(f.cacheTtlSeconds.trim())
  return f.cacheTtlSeconds.trim() === '' || !Number.isInteger(n) || n < 0 ? null : n
}

/** Short labels for the limits a key has, for the keys table. */
export function limitLabels(l: KeyLimits): string[] {
  const labels: string[] = []
  if (l.requests_per_minute != null) labels.push(`${l.requests_per_minute} req/min`)
  if (l.tokens_per_minute != null) labels.push(`${fmtCompact(l.tokens_per_minute)} tok/min`)
  if (l.daily_budget_micros != null) labels.push(`${fmtUsd(l.daily_budget_micros)}/day`)
  if (l.monthly_budget_micros != null) labels.push(`${fmtUsd(l.monthly_budget_micros)}/mo`)
  if (l.daily_token_budget != null) labels.push(`${fmtCompact(l.daily_token_budget)} tok/day`)
  if (l.monthly_token_budget != null) labels.push(`${fmtCompact(l.monthly_token_budget)} tok/mo`)
  if (l.provider_share_percent != null) labels.push(`${l.provider_share_percent}% quota`)
  return labels
}
