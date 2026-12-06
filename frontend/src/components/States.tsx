import type { ReactNode } from 'react'
import type { UseQueryResult } from '@tanstack/react-query'

export const Loading = ({ rows = 3 }: { rows?: number }) => (
  <div className="skeleton-group" role="status" aria-label="Loading">
    {Array.from({ length: rows }, (_, i) => (
      <div key={i} className="skeleton" style={{ width: `${100 - i * 12}%` }} />
    ))}
  </div>
)

export const Empty = ({ children = 'No data in this range.' }: { children?: ReactNode }) => (
  <div className="state">
    <div className="state-icon">◌</div>
    <div>{children}</div>
  </div>
)

export const ErrorState = ({ error, onRetry }: { error: Error; onRetry?: () => void }) => (
  <div className="state error" role="alert">
    <div className="state-icon">!</div>
    <div>
      <strong>Could not load data.</strong>
      <div className="muted">{error.message}</div>
    </div>
    {onRetry && (
      <button className="btn" onClick={onRetry}>
        Retry
      </button>
    )}
  </div>
)

/** Renders loading / error / empty / content for a query, so every view handles all four states. */
export function QueryBoundary<T>({
  query,
  isEmpty,
  emptyText,
  children,
}: {
  query: UseQueryResult<T>
  isEmpty?: (data: T) => boolean
  emptyText?: ReactNode
  children: (data: T) => ReactNode
}) {
  if (query.isPending) return <Loading />
  if (query.isError) return <ErrorState error={query.error as Error} onRetry={() => query.refetch()} />
  if (isEmpty?.(query.data)) return <Empty>{emptyText}</Empty>
  return <>{children(query.data)}</>
}
