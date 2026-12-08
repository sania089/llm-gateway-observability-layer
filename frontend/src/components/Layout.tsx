import { useIsFetching } from '@tanstack/react-query'
import { NavLink, Outlet } from 'react-router-dom'
import type { Role } from '../api/client'
import { useUi } from '../lib/context'
import { RANGES, type RangeId } from '../lib/range'
import { IconKey, IconLogo, IconLogout, IconModels, IconMoon, IconOverview, IconPrompt, IconRequests, IconSettings, IconSun } from './Icons'

export function Layout({ role, onLogout }: { role: Role; onLogout: () => void }) {
  const exitLabel = role === 'guest' ? 'Sign in as admin' : 'Sign out'
  const { range, setRange, theme, toggleTheme } = useUi()
  const fetching = useIsFetching() > 0
  return (
    <div className="shell">
      <nav className="sidebar" aria-label="Main">
        <div className="brand">
          <IconLogo />
          <div>
            <div className="brand-name">Gateway</div>
            <div className="brand-sub">Observability</div>
          </div>
        </div>
        <NavLink to="/" end>
          <IconOverview /> Overview
        </NavLink>
        <NavLink to="/requests">
          <IconRequests /> Requests
        </NavLink>
        <NavLink to="/models">
          <IconModels /> Models &amp; providers
        </NavLink>
        <div className="nav-label">Manage</div>
        <NavLink to="/keys">
          <IconKey /> API keys
        </NavLink>
        <NavLink to="/prompts">
          <IconPrompt /> Prompts
        </NavLink>
        <NavLink to="/settings">
          <IconSettings /> Settings
        </NavLink>
        <div className="sidebar-foot">
          <span className={`live ${fetching ? 'busy' : ''}`} /> {fetching ? 'Updating…' : 'Live · refreshes every 30s'}
        </div>
      </nav>
      <div className="main">
        <header className="topbar">
          <div className="seg" role="tablist" aria-label="Time range">
            {RANGES.map((r) => (
              <button key={r.id} role="tab" aria-selected={r.id === range} className={r.id === range ? 'on' : ''} onClick={() => setRange(r.id as RangeId)}>
                {r.id}
              </button>
            ))}
          </div>
          <span className="spacer" />
          {role === 'guest' && <span className="pill warn guest-pill" title="You can look at everything but change nothing">Guest · read-only</span>}
          <button className="icon-btn" onClick={toggleTheme} aria-label="Toggle theme" title="Toggle theme">
            {theme === 'dark' ? <IconSun /> : <IconMoon />}
          </button>
          <button className="icon-btn" onClick={onLogout} aria-label={exitLabel} title={exitLabel}>
            <IconLogout />
          </button>
        </header>
        <main className="content">
          <Outlet />
        </main>
      </div>
    </div>
  )
}
