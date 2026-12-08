import { useQueryClient } from '@tanstack/react-query'
import { lazy, Suspense, useEffect, useState } from 'react'
import { Route, Routes } from 'react-router-dom'
import { ApiError, session, type Role } from './api/client'
import { Layout } from './components/Layout'
import { Login } from './components/Login'
import { Loading } from './components/States'
import { CanEdit } from './lib/context'

const Overview = lazy(() => import('./pages/Overview'))
const Requests = lazy(() => import('./pages/Requests'))
const Models = lazy(() => import('./pages/Models'))
const Keys = lazy(() => import('./pages/Keys'))
const Prompts = lazy(() => import('./pages/Prompts'))
const Settings = lazy(() => import('./pages/Settings'))

export default function App() {
  const qc = useQueryClient()
  const [role, setRole] = useState(session.role)
  const [message, setMessage] = useState<string>()

  // A 401/403 from any query means the key is wrong or revoked: go back to the sign-in form.
  useEffect(() => {
    const rejectKey = (e: { type: string; action?: { type: string; error?: unknown } }) => {
      const err = e.type === 'updated' && e.action?.type === 'error' ? e.action.error : null
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        setMessage(session.role() === 'guest'
          ? 'Guest viewing is turned off. Sign in with the admin key.'
          : 'The admin key was rejected. Check GATEWAY_ADMIN_KEY and try again.')
        session.clear()
        setRole(null)
      }
    }
    const stopQueries = qc.getQueryCache().subscribe(rejectKey)
    const stopMutations = qc.getMutationCache().subscribe(rejectKey)
    return () => {
      stopQueries()
      stopMutations()
    }
  }, [qc])

  const enter = (next: Role | null) => {
    setMessage(undefined)
    qc.clear()
    setRole(next)
  }

  if (!role) return <Login message={message} onLogin={() => enter(session.role())} />

  return (
    <CanEdit.Provider value={role === 'admin'}>
      <Suspense fallback={<Loading />}>
        <Routes>
          <Route element={<Layout role={role} onLogout={() => { session.clear(); enter(null) }} />}>
            <Route index element={<Overview />} />
            <Route path="requests" element={<Requests />} />
            <Route path="models" element={<Models />} />
            <Route path="keys" element={<Keys />} />
            <Route path="prompts" element={<Prompts />} />
            <Route path="settings" element={<Settings />} />
            <Route path="*" element={<Overview />} />
          </Route>
        </Routes>
      </Suspense>
    </CanEdit.Provider>
  )
}
