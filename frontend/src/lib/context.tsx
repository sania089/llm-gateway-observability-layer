import { createContext, useContext, useEffect, useState, type ReactNode } from 'react'
import type { RangeId } from './range'

interface Ui {
  range: RangeId
  setRange: (r: RangeId) => void
  theme: 'light' | 'dark'
  toggleTheme: () => void
}

const Ctx = createContext<Ui | null>(null)

function initialTheme(): 'light' | 'dark' {
  const saved = localStorage.getItem('gateway.theme')
  if (saved === 'light' || saved === 'dark') return saved
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

export function UiProvider({ children }: { children: ReactNode }) {
  const [range, setRange] = useState<RangeId>('24h')
  const [theme, setTheme] = useState(initialTheme)

  useEffect(() => {
    document.documentElement.dataset.theme = theme
    localStorage.setItem('gateway.theme', theme)
  }, [theme])

  return (
    <Ctx.Provider value={{ range, setRange, theme, toggleTheme: () => setTheme((t) => (t === 'dark' ? 'light' : 'dark')) }}>
      {children}
    </Ctx.Provider>
  )
}

/** False for guests. Only hides controls; the gateway is what refuses their writes. */
export const CanEdit = createContext(false)

export function useUi() {
  const v = useContext(Ctx)
  if (!v) throw new Error('useUi outside UiProvider')
  return v
}
