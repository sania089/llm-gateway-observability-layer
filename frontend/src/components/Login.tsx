import { useState } from 'react'
import { adminKey } from '../api/client'

export function Login({ onLogin, message }: { onLogin: () => void; message?: string }) {
  const [value, setValue] = useState('')
  return (
    <div className="login">
      <form
        className="card"
        onSubmit={(e) => {
          e.preventDefault()
          adminKey.set(value.trim())
          onLogin()
        }}
      >
        <h1>LLM Gateway</h1>
        <p className="muted">Enter the admin key (GATEWAY_ADMIN_KEY). It is kept in this tab only.</p>
        {message && <p className="error-text">{message}</p>}
        <input
          type="password"
          autoFocus
          placeholder="Admin key"
          value={value}
          onChange={(e) => setValue(e.target.value)}
          aria-label="Admin key"
        />
        <button className="btn primary" disabled={!value.trim()}>
          Sign in
        </button>
      </form>
    </div>
  )
}
