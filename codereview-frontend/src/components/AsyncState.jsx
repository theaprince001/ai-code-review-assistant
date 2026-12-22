import { ApiError } from '../api/client.js'

export function LoadingState({ label = 'Loading information' }) {
  return <div className="loading-panel" role="status"><span className="spinner" aria-hidden="true" />{label}</div>
}

export function ErrorState({ error, onRetry, title = 'Could not load this information' }) {
  const retryAfter = error instanceof ApiError ? error.retryAfterSeconds : null
  return (
    <section className="state-panel state-panel-error" role="alert">
      <div className="state-kicker">Request failed</div>
      <h2>{title}</h2>
      <p>{error?.message || 'The service could not complete the request.'}</p>
      {retryAfter !== null && <p className="muted">Try again in about {retryAfter} seconds.</p>}
      {onRetry && <button className="button button-secondary" type="button" onClick={onRetry}>Try again</button>}
    </section>
  )
}

export function EmptyState({ title, children, action }) {
  return (
    <section className="state-panel">
      <div className="empty-mark" aria-hidden="true">/</div>
      <h2>{title}</h2>
      {children && <p>{children}</p>}
      {action}
    </section>
  )
}

export function InlineAlert({ children, tone = 'error' }) {
  if (!children) return null
  return <p className={`inline-alert inline-alert-${tone}`} role={tone === 'success' ? 'status' : 'alert'}>{children}</p>
}
