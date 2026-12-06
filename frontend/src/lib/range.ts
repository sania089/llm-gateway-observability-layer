export type RangeId = '1h' | '24h' | '7d' | '30d'

export const RANGES: { id: RangeId; label: string; ms: number; interval: 'hour' | 'day' }[] = [
  { id: '1h', label: 'Last hour', ms: 3_600_000, interval: 'hour' },
  { id: '24h', label: 'Last 24 hours', ms: 86_400_000, interval: 'hour' },
  { id: '7d', label: 'Last 7 days', ms: 7 * 86_400_000, interval: 'day' },
  { id: '30d', label: 'Last 30 days', ms: 30 * 86_400_000, interval: 'day' },
]

/** Resolved when a request is made, so a refetch always covers "up to now". */
export function resolveRange(id: RangeId, now = Date.now()) {
  const r = RANGES.find((x) => x.id === id) ?? RANGES[1]
  return { from: new Date(now - r.ms).toISOString(), to: new Date(now).toISOString(), interval: r.interval }
}
