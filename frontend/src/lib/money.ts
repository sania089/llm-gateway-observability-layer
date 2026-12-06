/** Budgets and prices are stored as integer micro-dollars; people type dollars. */

const MICROS_PER_USD = 1_000_000

/** Empty or invalid input is "not set". */
export function parseUsdToMicros(text: string): number | null {
  const usd = Number(text.trim())
  return text.trim() === '' || !Number.isFinite(usd) || usd < 0 ? null : Math.round(usd * MICROS_PER_USD)
}

export function microsToUsdText(micros: number | null | undefined): string {
  return micros == null ? '' : String(micros / MICROS_PER_USD)
}

/** A whole-number field: empty or invalid input is "not set". */
export function parseCount(text: string): number | null {
  const n = Number(text.trim())
  return text.trim() === '' || !Number.isInteger(n) || n < 1 ? null : n
}

/** A per-million-token price in dollars, with at least cents: 100000 -> $0.10, 325000 -> $0.325. */
export function fmtPrice(microsPerMillion: number): string {
  const usd = microsPerMillion / MICROS_PER_USD
  const decimals = String(usd).split('.')[1]?.length ?? 0
  return `$${usd.toFixed(Math.max(2, decimals))}`
}
