import { describe, expect, it } from 'vitest'
import type { ApiKey } from '../api/types'
import { diffLines, promptLines } from './diff'
import { EMPTY_KEY_FORM, cacheTtlFromForm, formFromKey, limitLabels, limitsFromForm } from './keyLimits'
import { fmtPrice, microsToUsdText, parseCount, parseUsdToMicros } from './money'

describe('money', () => {
  it('converts dollars to integer micro-dollars and back', () => {
    expect(parseUsdToMicros('5')).toBe(5_000_000)
    expect(parseUsdToMicros('0.0001')).toBe(100)
    expect(microsToUsdText(2_500_000)).toBe('2.5')
  })
  it('shows prices with at least cents and keeps extra precision', () => {
    expect(fmtPrice(100_000)).toBe('$0.10')
    expect(fmtPrice(3_000_000)).toBe('$3.00')
    expect(fmtPrice(325_000)).toBe('$0.325')
  })
  it('treats empty, negative and invalid input as not set', () => {
    expect(parseUsdToMicros('')).toBeNull()
    expect(parseUsdToMicros('-1')).toBeNull()
    expect(parseUsdToMicros('abc')).toBeNull()
    expect(parseCount('0')).toBeNull()
    expect(parseCount('1.5')).toBeNull()
    expect(parseCount(' 60 ')).toBe(60)
  })
})

describe('key limits form', () => {
  const key: ApiKey = {
    id: '1', owner: 'billing', key_prefix: 'gw-abcde', status: 'active', cache_ttl_seconds: 0, store_payloads: false,
    created_at: '2026-01-01T00:00:00Z',
    limits: { requests_per_minute: 60, tokens_per_minute: null, daily_budget_micros: null, monthly_budget_micros: 5_000_000,
      daily_token_budget: null, monthly_token_budget: null, provider_share_percent: 25 },
  }
  it('round-trips a key through the form', () => {
    const form = formFromKey(key)
    expect(form.monthlyBudgetUsd).toBe('5')
    expect(limitsFromForm(form)).toEqual(key.limits)
    expect(cacheTtlFromForm(form)).toBe(0)
    expect(form.storePayloads).toBe(false)
  })
  it('sends no limits for an empty form', () => {
    expect(Object.values(limitsFromForm(EMPTY_KEY_FORM)).every((v) => v === null)).toBe(true)
    expect(cacheTtlFromForm(EMPTY_KEY_FORM)).toBeNull()
  })
  it('summarizes the limits a key has', () => {
    expect(limitLabels(key.limits)).toEqual(['60 req/min', '$5.00/mo', '25% quota'])
  })
})

describe('prompt diff', () => {
  it('marks added, removed and unchanged lines', () => {
    expect(diffLines(['a', 'b', 'c'], ['a', 'x', 'c'])).toEqual([
      { kind: 'same', text: 'a' },
      { kind: 'removed', text: 'b' },
      { kind: 'added', text: 'x' },
      { kind: 'same', text: 'c' },
    ])
  })
  it('handles an empty side', () => {
    expect(diffLines([], ['a'])).toEqual([{ kind: 'added', text: 'a' }])
    expect(diffLines(['a'], [])).toEqual([{ kind: 'removed', text: 'a' }])
  })
  it('lays messages out as role headers and content lines', () => {
    expect(promptLines([{ role: 'system', content: 'Be brief.\nBe kind.' }])).toEqual(['[system]', 'Be brief.', 'Be kind.'])
  })
})
