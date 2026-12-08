import { useContext, type ReactNode } from 'react'
import { CanEdit } from '../lib/context'

/** Renders its children only for a signed-in admin, not for a read-only guest. */
export const AdminOnly = ({ children }: { children: ReactNode }) => (useContext(CanEdit) ? children : null)
