import { useQueryClient } from '@tanstack/react-query'
import { lazy, Suspense, useEffect, useState } from 'react'
import { Route, Routes } from 'react-router-dom'
import { adminKey, ApiError } from './api/client'
import { Layout } from './components/Layout'
import { Login } from './components/Login'
import { Loading } from './components/States'

const Overview = lazy(() => import('./pages/Overview'))
const Requests = lazy(() => import('./pages/Requests'))
const Models = lazy(() => import('./pages/Models'))
const Keys = lazy(() => import('./pages/Keys'))
const Prompts = lazy(() => import('./pages/Prompts'))
const Settings = lazy(() => import('./pages/Settings'))

export default function App() {
  const qc = useQueryClient()
  const [authed, setAuthed] = useState(() => adminKey.get() !== '')
  const [message, setMessage] = useState<string>()

  // A 401/403 from any query means the key is wrong or revoked: go back to the sign-in form.
  useEffect(() => {
    const rejectKey = (e: { type: string; action?: { type: string; error?: unknown } }) => {
      const err = e.type === 'updated' && e.action?.type === 'error' ? e.action.error : null
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        adminKey.clear()
        setMessage('The admin key was rejected. Check GATEWAY_ADMIN_KEY and try again.')
        setAuthed(false)
      }
    }
    const stopQueries = qc.getQueryCache().subscribe(rejectKey)
    const stopMutations = qc.getMutationCache().subscribe(rejectKey)
    return () => {
      stopQueries()
      stopMutations()
    }
  }, [qc])

  if (!authed) return <Login message={message} onLogin={() => { setMessage(undefined); qc.clear(); setAuthed(true) }} />

  return (
    <Suspense fallback={<Loading />}>
      <Routes>
        <Route element={<Layout onLogout={() => { adminKey.clear(); qc.clear(); setAuthed(false) }} />}>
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
  )
}
