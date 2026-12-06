import {
  Area,
  AreaChart,
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import type { TimeSeries } from '../api/types'
import { fmtBucket, fmtCompact, fmtMs, fmtUsd } from '../lib/format'

const axis = { stroke: 'var(--muted)', fontSize: 12 }
const tip = { contentStyle: { background: 'var(--card)', border: '1px solid var(--border)', borderRadius: 6 } }

function Panel({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="card chart">
      <h3>{title}</h3>
      <div className="chart-box">
        <ResponsiveContainer width="100%" height="100%">
          {children as React.ReactElement}
        </ResponsiveContainer>
      </div>
    </section>
  )
}

export function TimeSeriesCharts({ data }: { data: TimeSeries }) {
  const pts = data.points.map((p) => ({ ...p, label: fmtBucket(p.time, data.interval) }))
  const x = <XAxis dataKey="label" {...axis} minTickGap={24} />
  const grid = <CartesianGrid stroke="var(--border)" strokeDasharray="3 3" />
  return (
    <div className="grid two">
      <Panel title="Requests">
        <AreaChart data={pts}>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={fmtCompact} width={48} />
          <Tooltip {...tip} />
          <Area type="monotone" dataKey="requests" stroke="var(--c1)" fill="var(--c1)" fillOpacity={0.2} />
          <Area type="monotone" dataKey="errors" stroke="var(--c-bad)" fill="var(--c-bad)" fillOpacity={0.25} />
        </AreaChart>
      </Panel>
      <Panel title="Notional cost">
        <AreaChart data={pts}>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={(v) => fmtUsd(v)} width={64} />
          <Tooltip {...tip} formatter={(v) => fmtUsd(Number(v))} />
          <Area type="monotone" dataKey="notional_cost_micros" name="cost" stroke="var(--c2)" fill="var(--c2)" fillOpacity={0.2} />
        </AreaChart>
      </Panel>
      <Panel title="Latency percentiles">
        <LineChart data={pts}>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={(v) => fmtMs(v)} width={64} />
          <Tooltip {...tip} formatter={(v) => fmtMs(Number(v))} />
          <Legend />
          <Line type="monotone" dataKey="p50_latency_ms" name="p50" stroke="var(--c1)" dot={false} connectNulls />
          <Line type="monotone" dataKey="p95_latency_ms" name="p95" stroke="var(--c2)" dot={false} connectNulls />
          <Line type="monotone" dataKey="p99_latency_ms" name="p99" stroke="var(--c3)" dot={false} connectNulls />
        </LineChart>
      </Panel>
      <Panel title="Tokens">
        <AreaChart data={pts}>
          {grid}
          {x}
          <YAxis {...axis} tickFormatter={fmtCompact} width={48} />
          <Tooltip {...tip} />
          <Legend />
          <Area type="monotone" stackId="t" dataKey="prompt_tokens" name="prompt" stroke="var(--c1)" fill="var(--c1)" fillOpacity={0.25} />
          <Area type="monotone" stackId="t" dataKey="completion_tokens" name="completion" stroke="var(--c3)" fill="var(--c3)" fillOpacity={0.25} />
        </AreaChart>
      </Panel>
    </div>
  )
}
