import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { Route, Routes } from 'react-router-dom'
import { adminKey, ApiError } from './api/client'
import { Layout } from './components/Layout'
import { Login } from './components/Login'
import Models from './pages/Models'
import Overview from './pages/Overview'
import Requests from './pages/Requests'

export default function App() {
  const qc = useQueryClient()
  const [authed, setAuthed] = useState(() => adminKey.get() !== '')
  const [message, setMessage] = useState<string>()

  // A 401/403 from any query means the key is wrong or revoked: go back to the sign-in form.
  useEffect(() => {
    return qc.getQueryCache().subscribe((e) => {
      const err = e.type === 'updated' && e.action.type === 'error' ? e.action.error : null
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        adminKey.clear()
        setMessage('The admin key was rejected. Check GATEWAY_ADMIN_KEY and try again.')
        setAuthed(false)
      }
    })
  }, [qc])

  if (!authed) return <Login message={message} onLogin={() => { setMessage(undefined); qc.clear(); setAuthed(true) }} />

  return (
    <Routes>
      <Route element={<Layout onLogout={() => { adminKey.clear(); qc.clear(); setAuthed(false) }} />}>
        <Route index element={<Overview />} />
        <Route path="requests" element={<Requests />} />
        <Route path="models" element={<Models />} />
        <Route path="*" element={<Overview />} />
      </Route>
    </Routes>
  )
}
