/** Thin fetch layer: one place that adds the admin key and turns error bodies into ApiError. */

const KEY = 'gateway.adminKey'

export const adminKey = {
  get: () => sessionStorage.getItem(KEY) ?? '',
  set: (v: string) => sessionStorage.setItem(KEY, v),
  clear: () => sessionStorage.removeItem(KEY),
}

export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
  ) {
    super(message)
  }
}

type Params = Record<string, string | number | boolean | undefined | null>

export function buildQuery(params: Params): string {
  const q = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && v !== '') q.set(k, String(v))
  }
  const s = q.toString()
  return s ? `?${s}` : ''
}

export async function getJson<T>(path: string, params: Params = {}, signal?: AbortSignal): Promise<T> {
  const res = await fetch(`${path}${buildQuery(params)}`, {
    headers: { Authorization: `Bearer ${adminKey.get()}`, Accept: 'application/json' },
    signal,
  })
  if (!res.ok) {
    let message = res.statusText || `HTTP ${res.status}`
    try {
      const body = await res.json()
      message = body?.error?.message ?? message
    } catch {
      /* not JSON; keep the status text */
    }
    throw new ApiError(res.status, message)
  }
  return res.json() as Promise<T>
}
