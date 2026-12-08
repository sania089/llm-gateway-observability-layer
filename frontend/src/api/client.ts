/** Thin fetch layer: one place that adds the admin key and turns error bodies into ApiError. */

const KEY = 'gateway.adminKey'
const GUEST = 'gateway.guest'

export type Role = 'admin' | 'guest'

/** Who this tab is signed in as: the admin (holds the key) or a read-only guest (sends none). */
export const session = {
  role: (): Role | null => (sessionStorage.getItem(KEY) ? 'admin' : sessionStorage.getItem(GUEST) ? 'guest' : null),
  signIn: (adminKey: string) => {
    session.clear()
    sessionStorage.setItem(KEY, adminKey)
  },
  signInAsGuest: () => {
    session.clear()
    sessionStorage.setItem(GUEST, 'true')
  },
  clear: () => {
    sessionStorage.removeItem(KEY)
    sessionStorage.removeItem(GUEST)
  },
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

async function request<T>(method: string, path: string, body?: unknown, signal?: AbortSignal): Promise<T> {
  const adminKey = sessionStorage.getItem(KEY)
  const res = await fetch(path, {
    method,
    headers: {
      ...(adminKey ? { Authorization: `Bearer ${adminKey}` } : {}),
      Accept: 'application/json',
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal,
  })
  if (!res.ok) {
    let message = res.statusText || `HTTP ${res.status}`
    try {
      const parsed = await res.json()
      message = parsed?.error?.message ?? message
    } catch {
      /* not JSON; keep the status text */
    }
    throw new ApiError(res.status, message)
  }
  return res.status === 204 ? (undefined as T) : (res.json() as Promise<T>)
}

export const getJson = <T>(path: string, params: Params = {}, signal?: AbortSignal) =>
  request<T>('GET', `${path}${buildQuery(params)}`, undefined, signal)

export const sendJson = <T>(method: 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown, params: Params = {}) =>
  request<T>(method, `${path}${buildQuery(params)}`, body)
