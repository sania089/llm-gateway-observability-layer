export const fmtInt = (n: number | null | undefined) => (n == null ? '–' : Math.round(n).toLocaleString('en-US'))

export function fmtCompact(n: number | null | undefined) {
  if (n == null) return '–'
  return Intl.NumberFormat('en-US', { notation: 'compact', maximumFractionDigits: 1 }).format(n)
}

/** Costs arrive as notional micro-dollars. Tiny amounts keep enough digits to be non-zero. */
export function fmtUsd(micros: number | null | undefined) {
  if (micros == null) return '–'
  const usd = micros / 1_000_000
  if (usd === 0) return '$0.00'
  if (Math.abs(usd) < 0.01) return `$${usd.toFixed(4)}`
  return `$${usd.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}

/** Axis ticks keep every digit they need, so neighbouring ticks never read the same. */
export const fmtUsdTick = (micros: number) =>
  `$${(micros / 1_000_000).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 6 })}`

export function fmtMs(ms: number | null | undefined) {
  if (ms == null) return '–'
  return ms >= 1000 ? `${(ms / 1000).toFixed(2)} s` : `${Math.round(ms)} ms`
}

/** Rates come as 0..1 fractions. */
export const fmtPct = (r: number | null | undefined) => (r == null ? '–' : `${(r * 100).toFixed(1)}%`)

export function fmtDateTime(iso: string) {
  return new Date(iso).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'medium' })
}

export function fmtBucket(iso: string, interval: string) {
  const d = new Date(iso)
  return interval === 'day'
    ? d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' })
    : d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' })
}

/** Relative change vs the previous window; null when there is no baseline. */
export function change(current: number, previous: number): number | null {
  if (previous === 0) return current === 0 ? 0 : null
  return (current - previous) / previous
}
