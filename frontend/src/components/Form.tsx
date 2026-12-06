import type { ReactNode } from 'react'

export const Field = ({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) => (
  <label className="field">
    <span className="field-label">{label}</span>
    {children}
    {hint && <span className="field-hint">{hint}</span>}
  </label>
)

export const Toggle = ({ checked, onChange, label, hint }: { checked: boolean; onChange: (v: boolean) => void; label: string; hint?: string }) => (
  <label className="toggle">
    <input type="checkbox" role="switch" checked={checked} onChange={(e) => onChange(e.target.checked)} />
    <span className="toggle-track" aria-hidden />
    <span>
      <span className="field-label">{label}</span>
      {hint && <span className="field-hint">{hint}</span>}
    </span>
  </label>
)

export const FormError = ({ error }: { error: Error | null }) =>
  error ? (
    <p className="form-error" role="alert">
      {error.message}
    </p>
  ) : null
