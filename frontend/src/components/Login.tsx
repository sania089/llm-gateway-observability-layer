import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { getJson, session } from '../api/client'
import { IconLogo } from './Icons'

export function Login({ onLogin, message }: { onLogin: () => void; message?: string }) {
  const [value, setValue] = useState('')
  // Asked without a key, the gateway answers only if guest view is on. A refusal is an answer, not an error.
  const guestAllowed = useQuery({
    queryKey: ['guest-allowed'],
    queryFn: ({ signal }) => getJson('/admin/v1/session', {}, signal).then(() => true, () => false),
  })
  return (
    <div className="login">
      <form
        className="card login-card rise"
        onSubmit={(e) => {
          e.preventDefault()
          session.signIn(value.trim())
          onLogin()
        }}
      >
        <IconLogo />
        <h1>Welcome back</h1>
        <p className="muted">Sign in with your gateway admin key. It stays in this tab only.</p>
        {message && <p className="error-text">{message}</p>}
        <input type="password" autoFocus placeholder="Admin key" value={value} onChange={(e) => setValue(e.target.value)} aria-label="Admin key" />
        <button className="btn primary" disabled={!value.trim()}>
          Sign in
        </button>
        {guestAllowed.data && (
          <>
            <div className="or">or</div>
            <button type="button" className="btn guest-btn" onClick={() => { session.signInAsGuest(); onLogin() }}>
              Explore as guest
            </button>
            <p className="muted small center">Read-only: see every chart and table, change nothing.</p>
          </>
        )}
      </form>
    </div>
  )
}
