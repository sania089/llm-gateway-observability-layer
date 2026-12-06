import { useState } from 'react'
import { adminKey } from '../api/client'
import { IconLogo } from './Icons'

export function Login({ onLogin, message }: { onLogin: () => void; message?: string }) {
  const [value, setValue] = useState('')
  return (
    <div className="login">
      <form
        className="card login-card rise"
        onSubmit={(e) => {
          e.preventDefault()
          adminKey.set(value.trim())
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
      </form>
    </div>
  )
}
