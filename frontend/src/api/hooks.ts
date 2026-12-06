import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { resolveRange, type RangeId } from '../lib/range'
import { getJson } from './client'
import type {
  Breakdown,
  CacheStats,
  ProviderHealth,
  RequestFilters,
  RequestPage,
  Summary,
  TimeSeries,
} from './types'

const BASE = '/admin/v1/dashboard'
const REFRESH_MS = 30_000

const live = { refetchInterval: REFRESH_MS, placeholderData: keepPreviousData }

export const useSummary = (range: RangeId) =>
  useQuery({
    queryKey: ['summary', range],
    queryFn: ({ signal }) => {
      const { from, to } = resolveRange(range)
      return getJson<Summary>(`${BASE}/summary`, { from, to }, signal)
    },
    ...live,
  })

export const useTimeSeries = (range: RangeId) =>
  useQuery({
    queryKey: ['timeseries', range],
    queryFn: ({ signal }) => {
      const { from, to, interval } = resolveRange(range)
      return getJson<TimeSeries>(`${BASE}/timeseries`, { from, to, interval }, signal)
    },
    ...live,
  })

export const useBreakdown = (dimension: string, range: RangeId, limit = 50) =>
  useQuery({
    queryKey: ['breakdown', dimension, range, limit],
    queryFn: ({ signal }) => {
      const { from, to } = resolveRange(range)
      return getJson<Breakdown>(`${BASE}/breakdown`, { dimension, from, to, limit }, signal)
    },
    ...live,
  })

export const useCache = (range: RangeId) =>
  useQuery({
    queryKey: ['cache', range],
    queryFn: ({ signal }) => {
      const { from, to } = resolveRange(range)
      return getJson<CacheStats>(`${BASE}/cache`, { from, to }, signal)
    },
    ...live,
  })

export const useProviders = (range: RangeId) =>
  useQuery({
    queryKey: ['providers', range],
    queryFn: ({ signal }) => {
      const { from, to } = resolveRange(range)
      return getJson<ProviderHealth[]>(`${BASE}/providers`, { from, to }, signal)
    },
    ...live,
  })

export const useRequests = (range: RangeId, filters: RequestFilters, limit: number, offset: number) =>
  useQuery({
    queryKey: ['requests', range, filters, limit, offset],
    queryFn: ({ signal }) => {
      const { from, to } = resolveRange(range)
      return getJson<RequestPage>(`${BASE}/requests`, { from, to, ...filters, limit, offset }, signal)
    },
    ...live,
  })
