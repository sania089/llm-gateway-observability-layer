import { createContext, useCallback, useContext, useState, type ReactNode } from 'react'

type Tone = 'good' | 'bad'
interface Toast {
  id: number
  tone: Tone
  text: string
}

const TOAST_MS = 4000
const Ctx = createContext<((text: string, tone?: Tone) => void) | null>(null)

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([])
  const push = useCallback((text: string, tone: Tone = 'good') => {
    const id = Date.now() + Math.random()
    setToasts((all) => [...all, { id, tone, text }])
    setTimeout(() => setToasts((all) => all.filter((t) => t.id !== id)), TOAST_MS)
  }, [])
  return (
    <Ctx.Provider value={push}>
      {children}
      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`toast ${t.tone}`}>
            <span className="toast-dot" /> {t.text}
          </div>
        ))}
      </div>
    </Ctx.Provider>
  )
}

export function useToast() {
  const v = useContext(Ctx)
  if (!v) throw new Error('useToast outside ToastProvider')
  return v
}
