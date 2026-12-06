import { NavLink, Outlet } from 'react-router-dom'
import { useUi } from '../lib/context'
import { RANGES, type RangeId } from '../lib/range'

export function Layout({ onLogout }: { onLogout: () => void }) {
  const { range, setRange, theme, toggleTheme } = useUi()
  return (
    <div className="shell">
      <nav className="sidebar" aria-label="Main">
        <div className="brand">⬡ LLM Gateway</div>
        <NavLink to="/" end>
          Overview
        </NavLink>
        <NavLink to="/requests">Requests</NavLink>
        <NavLink to="/models">Models &amp; providers</NavLink>
      </nav>
      <div className="main">
        <header className="topbar">
          <select value={range} onChange={(e) => setRange(e.target.value as RangeId)} aria-label="Time range">
            {RANGES.map((r) => (
              <option key={r.id} value={r.id}>
                {r.label}
              </option>
            ))}
          </select>
          <span className="spacer" />
          <button className="btn" onClick={toggleTheme} aria-label="Toggle theme">
            {theme === 'dark' ? '☀ Light' : '☾ Dark'}
          </button>
          <button className="btn" onClick={onLogout}>
            Sign out
          </button>
        </header>
        <main className="content">
          <Outlet />
        </main>
      </div>
    </div>
  )
}
