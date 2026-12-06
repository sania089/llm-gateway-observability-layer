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
