import { Area, AreaChart, CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis, type TooltipContentProps } from 'recharts'
import type { TimeSeries } from '../api/types'
import { fmtBucket, fmtCompact, fmtInt, fmtMs, fmtUsd, fmtUsdTick } from '../lib/format'

const axis = { stroke: 'var(--muted)', fontSize: 12, tickLine: false, axisLine: false }
/** Room for the last time label, which is centred on the right edge. */
const margin = { top: 5, right: 28, bottom: 5, left: 5 }

type Fmt = (n: number) => string

function makeTip(fmt: Fmt) {
  return function Tip({ active, payload, label }: TooltipContentProps) {
    if (!active || !payload?.length) return null
    return (
      <div className="tip">
        <div className="tip-title">{label}</div>
        {payload.map((p) => (
          <div key={String(p.dataKey)} className="tip-row">
            <span className="dot" style={{ background: p.color }} />
            <span>{p.name}</span>
            <strong>{p.value == null ? '–' : fmt(Number(p.value))}</strong>
          </div>
        ))}
      </div>
    )
  }
}

function Panel({ title, sub, children, index = 0 }: { title: string; sub?: string; children: React.ReactNode; index?: number }) {
  return (
    <section className="card chart rise" style={{ animationDelay: `${200 + index * 70}ms` }}>
      <div className="card-head">
        <h3>{title}</h3>
        {sub && <span className="muted small">{sub}</span>}
      </div>
      <div className="chart-box">
        <ResponsiveContainer width="100%" height="100%">
          {children as React.ReactElement}
        </ResponsiveContainer>
      </div>
    </section>
  )
}

const Grad = ({ id, color }: { id: string; color: string }) => (
  <linearGradient id={id} x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stopColor={color} stopOpacity={0.4} />
    <stop offset="1" stopColor={color} stopOpacity={0} />
  </linearGradient>
)

export function TimeSeriesCharts({ data }: { data: TimeSeries }) {
  const pts = data.points.map((p) => ({ ...p, label: fmtBucket(p.time, data.interval) }))
  const x = <XAxis dataKey="label" {...axis} minTickGap={28} />
  const grid = <CartesianGrid stroke="var(--grid)" vertical={false} />
  const cursor = { stroke: 'var(--muted)', strokeDasharray: '3 3' }
  return (
    <div className="grid two">
      <Panel index={0} title="Requests" sub="total vs errors">
        <AreaChart data={pts} margin={margin}>
          <defs>
            <Grad id="g-req" color="var(--c1)" />
            <Grad id="g-err" color="var(--c-bad)" />
          </defs>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={fmtCompact} width={44} />
          <Tooltip content={makeTip(fmtInt)} cursor={cursor} />
          <Legend iconType="circle" iconSize={8} />
          <Area type="monotone" dataKey="requests" name="Requests" stroke="var(--c1)" strokeWidth={2} fill="url(#g-req)" />
          <Area type="monotone" dataKey="errors" name="Errors" stroke="var(--c-bad)" strokeWidth={2} fill="url(#g-err)" />
        </AreaChart>
      </Panel>
      <Panel index={1} title="Notional cost" sub="what paid tiers would charge">
        <AreaChart data={pts} margin={margin}>
          <defs>
            <Grad id="g-cost" color="var(--c2)" />
          </defs>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={fmtUsdTick} width={64} />
          <Tooltip content={makeTip(fmtUsd)} cursor={cursor} />
          <Area type="monotone" dataKey="notional_cost_micros" name="Cost" stroke="var(--c2)" strokeWidth={2} fill="url(#g-cost)" />
        </AreaChart>
      </Panel>
      <Panel index={2} title="Latency" sub="p50 / p95 / p99">
        <LineChart data={pts} margin={margin}>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={(v) => fmtMs(v)} width={64} />
          <Tooltip content={makeTip(fmtMs)} cursor={cursor} />
          <Legend iconType="circle" iconSize={8} />
          <Line type="monotone" dataKey="p50_latency_ms" name="p50" stroke="var(--c1)" strokeWidth={2} dot={false} connectNulls />
          <Line type="monotone" dataKey="p95_latency_ms" name="p95" stroke="var(--c2)" strokeWidth={2} dot={false} connectNulls />
          <Line type="monotone" dataKey="p99_latency_ms" name="p99" stroke="var(--c3)" strokeWidth={2} dot={false} connectNulls />
        </LineChart>
      </Panel>
      <Panel index={3} title="Tokens" sub="prompt + completion">
        <AreaChart data={pts} margin={margin}>
          <defs>
            <Grad id="g-pt" color="var(--c1)" />
            <Grad id="g-ct" color="var(--c3)" />
          </defs>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={fmtCompact} width={44} />
          <Tooltip content={makeTip(fmtInt)} cursor={cursor} />
          <Legend iconType="circle" iconSize={8} />
          <Area type="monotone" stackId="t" dataKey="prompt_tokens" name="Prompt" stroke="var(--c1)" strokeWidth={2} fill="url(#g-pt)" />
          <Area type="monotone" stackId="t" dataKey="completion_tokens" name="Completion" stroke="var(--c3)" strokeWidth={2} fill="url(#g-ct)" />
        </AreaChart>
      </Panel>
    </div>
  )
}
