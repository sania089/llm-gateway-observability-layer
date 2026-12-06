/** JSON shapes of /admin/v1/dashboard (snake_case, as the gateway sends them). */

export interface Kpis {
  requests: number
  errors: number
  error_rate: number
  cache_hits: number
  cache_hit_rate: number
  fallbacks: number
  prompt_tokens: number
  completion_tokens: number
  total_tokens: number
  notional_cost_micros: number
  saved_tokens: number
  saved_cost_micros: number
  avg_latency_ms: number | null
  p50_latency_ms: number | null
  p95_latency_ms: number | null
  p99_latency_ms: number | null
}

export interface Summary {
  from: string
  to: string
  current: Kpis
  previous: Kpis
}

export type TimePoint = Kpis & { time: string }

export interface TimeSeries {
  from: string
  to: string
  interval: string
  points: TimePoint[]
}

export type BreakdownRow = Kpis & { key: string; label: string }

export interface Breakdown {
  dimension: string
  rows: BreakdownRow[]
}

export interface QuotaStatus {
  resource: string
  window: string
  limit: number
  remaining: number | null
}

export interface ProviderHealth {
  name: string
  configured: boolean
  circuit_state: string
  failure_rate: number | null
  quotas: QuotaStatus[]
  traffic: Kpis
}

export interface RequestRecord {
  id: number
  created_at: string
  api_key_id: string | null
  key_owner: string | null
  key_prefix: string | null
  requested_model: string | null
  model: string | null
  provider: string | null
  status: number
  latency_ms: number
  prompt_tokens: number | null
  completion_tokens: number | null
  total_tokens: number | null
  tokens_estimated: boolean
  cache_hit: boolean
  fallback_used: boolean
  error_code: string | null
  prompt_name: string | null
  prompt_version: number | null
  notional_cost_micros: number | null
  saved_cost_micros: number | null
}

export interface RequestPage {
  items: RequestRecord[]
  limit: number
  offset: number
  has_more: boolean
}

export interface CacheStats {
  enabled: boolean
  default_ttl_seconds: number
  requests: number
  hits: number
  hit_rate: number
  saved_tokens: number
  saved_cost_micros: number
}

export interface RequestFilters {
  model?: string
  provider?: string
  status?: string
  errors_only?: boolean
  cache_hit?: string
  fallback_used?: string
  prompt?: string
}

/** JSON shapes of the management API (/admin/v1/api-keys, prompts, routes, pricing). */

export interface KeyLimits {
  requests_per_minute: number | null
  tokens_per_minute: number | null
  daily_budget_micros: number | null
  monthly_budget_micros: number | null
  daily_token_budget: number | null
  monthly_token_budget: number | null
  provider_share_percent: number | null
}

export interface ApiKey {
  id: string
  owner: string
  key_prefix: string
  status: 'active' | 'revoked'
  cache_ttl_seconds: number | null
  store_payloads: boolean
  limits: KeyLimits
  created_at: string
}

/** The one response that carries the raw key. */
export type IssuedKey = Omit<ApiKey, 'status'> & { key: string }

export interface KeySettings {
  cache_ttl_seconds: number | null
  store_payloads: boolean
}

export interface PromptSummary {
  name: string
  latest_version: number
  created_at: string
}

export interface PromptMessage {
  role: 'system' | 'user' | 'assistant'
  content: string
}

export interface PromptVersion {
  version: number
  messages: PromptMessage[]
  variables: string[]
  created_by: string
  created_at: string
}

export interface PromptAlias {
  alias: string
  version: number
  previous_version: number | null
  updated_at: string
}

export interface PromptDetails {
  prompt: PromptSummary
  aliases: PromptAlias[]
}

export interface PromptVersionStats {
  version: number
  requests: number
  errors: number
  error_rate: number
  cache_hits: number
  avg_latency_ms: number | null
  avg_cost_micros: number | null
  avg_total_tokens: number | null
}

export interface PromptStats {
  name: string
  versions: PromptVersionStats[]
}

export interface PriceEntry {
  provider: string
  model: string
  input_micros_per_million: number
  output_micros_per_million: number
  effective_from: string
  free_tier: boolean
}

export interface Route {
  model: string
  fallbacks: string[]
  overridden: boolean
}
