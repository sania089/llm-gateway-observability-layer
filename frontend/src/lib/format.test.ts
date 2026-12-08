import { describe, expect, it } from 'vitest'
import { buildQuery } from '../api/client'
import { change, fmtMs, fmtPct, fmtUsd, fmtUsdTick } from './format'
import { resolveRange } from './range'

describe('format', () => {
  it('formats micro-dollars', () => {
    expect(fmtUsd(0)).toBe('$0.00')
    expect(fmtUsd(1_500)).toBe('$0.0015')
    expect(fmtUsd(12_345_678)).toBe('$12.35')
    expect(fmtUsd(null)).toBe('–')
  })
  it('gives neighbouring cost ticks different labels', () => {
    expect([0, 5_000, 10_000, 15_000, 20_000].map(fmtUsdTick)).toEqual(['$0.00', '$0.005', '$0.01', '$0.015', '$0.02'])
  })
  it('formats latency and rates', () => {
    expect(fmtMs(250)).toBe('250 ms')
    expect(fmtMs(1500)).toBe('1.50 s')
    expect(fmtMs(null)).toBe('–')
    expect(fmtPct(0.1234)).toBe('12.3%')
  })
  it('computes change against a baseline', () => {
    expect(change(150, 100)).toBe(0.5)
    expect(change(0, 0)).toBe(0)
    expect(change(5, 0)).toBeNull()
  })
})

describe('query and range', () => {
  it('drops empty params', () => {
    expect(buildQuery({ a: 1, b: '', c: undefined, d: false })).toBe('?a=1&d=false')
    expect(buildQuery({})).toBe('')
  })
  it('resolves a range ending now', () => {
    const r = resolveRange('1h', Date.parse('2026-01-01T01:00:00Z'))
    expect(r.from).toBe('2026-01-01T00:00:00.000Z')
    expect(r.to).toBe('2026-01-01T01:00:00.000Z')
    expect(r.interval).toBe('hour')
  })
})
