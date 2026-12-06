import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { resolveRange, type RangeId } from '../lib/range'
import { getJson, sendJson } from './client'
import type {
  ApiKey,
  IssuedKey,
  KeyLimits,
  KeySettings,
  PriceEntry,
  PromptAlias,
  PromptDetails,
  PromptMessage,
  PromptStats,
  PromptSummary,
  PromptVersion,
  Route,
} from './types'

const KEYS = '/admin/v1/api-keys'
const PROMPTS = '/admin/v1/prompts'
const ROUTES = '/admin/v1/routes'
const PRICING = '/admin/v1/pricing'
const PAGE = 100

/** A write that refreshes the lists it may have changed. */
function useAction<V, R = unknown>(run: (v: V) => Promise<R>, refresh: string[]) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => Promise.all(refresh.map((key) => qc.invalidateQueries({ queryKey: [key] }))),
  })
}

export const useApiKeys = () =>
  useQuery({ queryKey: ['api-keys'], queryFn: ({ signal }) => getJson<ApiKey[]>(KEYS, { limit: 200 }, signal) })

export interface NewKey extends KeySettings {
  owner: string
  limits: KeyLimits
}

export const useCreateKey = () => useAction((key: NewKey) => sendJson<IssuedKey>('POST', KEYS, key), ['api-keys'])

export const useUpdateKey = () =>
  useAction(async ({ id, limits, settings }: { id: string; limits: KeyLimits; settings: KeySettings }) => {
    await sendJson('PUT', `${KEYS}/${id}/limits`, limits)
    await sendJson('PUT', `${KEYS}/${id}/settings`, settings)
  }, ['api-keys'])

export const useRevokeKey = () => useAction((id: string) => sendJson('POST', `${KEYS}/${id}/revoke`), ['api-keys'])

export const usePrompts = () =>
  useQuery({ queryKey: ['prompts'], queryFn: ({ signal }) => getJson<PromptSummary[]>(PROMPTS, { limit: PAGE }, signal) })

export const usePrompt = (name: string) =>
  useQuery({ queryKey: ['prompt', name], queryFn: ({ signal }) => getJson<PromptDetails>(`${PROMPTS}/${name}`, {}, signal) })

export const usePromptVersions = (name: string) =>
  useQuery({
    queryKey: ['prompt-versions', name],
    queryFn: ({ signal }) => getJson<PromptVersion[]>(`${PROMPTS}/${name}/versions`, { limit: PAGE }, signal),
  })

export const usePromptStats = (name: string, range: RangeId) =>
  useQuery({
    queryKey: ['prompt-stats', name, range],
    queryFn: ({ signal }) => {
      const { from, to } = resolveRange(range)
      return getJson<PromptStats>(`${PROMPTS}/${name}/stats`, { from, to }, signal)
    },
  })

const promptViews = ['prompts', 'prompt', 'prompt-versions', 'prompt-stats']
interface Authored {
  messages: PromptMessage[]
  created_by: string
}

export const useCreatePrompt = () =>
  useAction((p: Authored & { name: string }) => sendJson<PromptVersion>('POST', PROMPTS, p), promptViews)

export const useAddVersion = () =>
  useAction(({ name, ...body }: Authored & { name: string }) => sendJson<PromptVersion>('POST', `${PROMPTS}/${name}/versions`, body), promptViews)

export const usePromote = () =>
  useAction(
    ({ name, alias, version }: { name: string; alias: string; version: number }) =>
      sendJson<PromptAlias>('PUT', `${PROMPTS}/${name}/aliases/${alias}`, { version }),
    promptViews,
  )

export const useRollback = () =>
  useAction(({ name, alias }: { name: string; alias: string }) => sendJson<PromptAlias>('POST', `${PROMPTS}/${name}/aliases/${alias}/rollback`), promptViews)

export const useRoutes = () =>
  useQuery({ queryKey: ['routes'], queryFn: ({ signal }) => getJson<Route[]>(ROUTES, { limit: PAGE }, signal) })

export const useSaveRoute = () =>
  useAction((r: { model: string; fallbacks: string[] }) => sendJson<Route>('PUT', ROUTES, r), ['routes'])

export const useRemoveRoute = () => useAction((model: string) => sendJson('DELETE', ROUTES, undefined, { model }), ['routes'])

export const usePricing = () =>
  useQuery({ queryKey: ['pricing'], queryFn: ({ signal }) => getJson<PriceEntry[]>(PRICING, { limit: 500 }, signal) })

export interface NewPrice {
  provider: string
  model: string
  input_micros_per_million: number
  output_micros_per_million: number
  effective_from?: string
}

export const useSavePrice = () => useAction((p: NewPrice) => sendJson('PUT', PRICING, p), ['pricing'])
