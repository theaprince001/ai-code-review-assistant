import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { ErrorState, InlineAlert, LoadingState } from '../components/AsyncState.jsx'
import SensitiveValueDisclosure from '../components/SensitiveValueDisclosure.jsx'
import StatusBadge from '../components/StatusBadge.jsx'
import { formatDate, githubPullRequestUrl, scoreText } from '../utils/format.js'

export default function RepositoryDetail() {
  const { repositoryId: rawId } = useParams()
  const repositoryId = Number(rawId)
  const validId = Number.isSafeInteger(repositoryId) && repositoryId > 0
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const [secret, setSecret] = useState(null)
  const queryClient = useQueryClient()
  const repository = useQuery({
    queryKey: queryKeys.repository(repositoryId),
    queryFn: ({ signal }) => api.get(`/api/repositories/${repositoryId}`, signal),
    enabled: validId,
  })
  const setup = useQuery({
    queryKey: queryKeys.webhookSetup(repositoryId),
    queryFn: ({ signal }) => api.get(`/api/repositories/${repositoryId}/webhook-setup`, signal),
    enabled: validId,
  })
  const reviews = useQuery({
    queryKey: queryKeys.repositoryReviews(repositoryId),
    queryFn: ({ signal }) => api.get(`/api/repositories/${repositoryId}/reviews?page=0&size=10&sort=createdAt,desc`, signal),
    enabled: validId,
  })
  const pullRequests = useQuery({
    queryKey: queryKeys.pullRequests(repositoryId),
    queryFn: ({ signal }) => api.get(`/api/repositories/${repositoryId}/pull-requests?page=0&size=10&sort=createdAt,desc`, signal),
    enabled: validId,
  })

  async function toggleActive() {
    const next = !repository.data.active
    if (!next && !window.confirm(`Deactivate ${repository.data.fullName}? New review jobs will stop being claimed until it is activated again.`)) return
    setBusy(true)
    setError(null)
    try {
      await api.put(`/api/repositories/${repositoryId}/activation`, { active: next })
      await queryClient.invalidateQueries({ queryKey: queryKeys.repository(repositoryId) })
      await queryClient.invalidateQueries({ queryKey: ['repositories'] })
      await queryClient.invalidateQueries({ queryKey: queryKeys.dashboard })
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusy(false)
    }
  }

  async function rotateSecret() {
    if (!window.confirm('Rotate the webhook secret? GitHub will reject deliveries until you update the existing webhook configuration with the new secret.')) return
    setBusy(true)
    setSecret(null)
    setError(null)
    try {
      const response = await api.post(`/api/repositories/${repositoryId}/webhook-secret`)
      setSecret(response.secret)
      await queryClient.invalidateQueries({ queryKey: queryKeys.webhookSetup(repositoryId) })
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusy(false)
    }
  }

  async function copyUrl() {
    try { await navigator.clipboard.writeText(setup.data.url) } catch { setError('The webhook URL could not be copied. Select and copy it manually.') }
  }

  if (!validId) return <div className="page-stack"><ErrorState error={new Error('The repository identifier is invalid.')} title="Repository not found" /></div>
  if (repository.isPending) return <div className="page-stack"><LoadingState label="Loading repository" /></div>
  if (repository.isError) return <div className="page-stack"><ErrorState error={repository.error} onRetry={() => repository.refetch()} title="Repository unavailable" /></div>
  const item = repository.data

  return <div className="page-stack">
    <div className="back-link"><Link to="/repositories">← All repositories</Link></div>
    <header className="page-heading repository-heading"><div><div className="eyebrow">Repository detail · GitHub ID {item.githubRepositoryId}</div><h1 className="mono repository-title">{item.fullName}</h1><p>Registered {formatDate(item.createdAt)} · {item.pullRequestCount} pull requests · {item.reviewCount} completed reviews</p></div><div className="heading-actions"><span className={`status-badge ${item.active ? 'status-published' : 'status-failed'}`}>{item.active ? 'Active' : 'Inactive'}</span><button className="button button-secondary" type="button" disabled={busy} onClick={toggleActive}>{busy ? 'Saving…' : item.active ? 'Deactivate' : 'Activate'}</button></div></header>
    <InlineAlert>{error}</InlineAlert>
    {secret && <SensitiveValueDisclosure value={secret} heading="Save the new webhook secret" description="Update the Secret field on the existing GitHub webhook before the next delivery. The previous secret is no longer accepted." onClose={() => setSecret(null)} />}
    <section className="panel webhook-panel"><div className="panel-heading"><div><div className="eyebrow">Manual GitHub configuration</div><h2>Webhook setup</h2></div><span className={`status-badge ${setup.data?.secretConfigured ? 'status-published' : 'status-failed'}`}>{setup.data?.secretConfigured ? 'Secret configured' : 'Secret unavailable'}</span></div>
      {setup.isPending ? <LoadingState label="Loading webhook instructions" /> : setup.isError ? <ErrorState error={setup.error} onRetry={() => setup.refetch()} title="Webhook instructions unavailable" /> : <>
        <div className="webhook-url"><div><span className="field-label">Payload URL</span><code>{setup.data.url}</code></div><button className="button button-secondary" type="button" onClick={copyUrl}>Copy URL</button></div>
        <div className="webhook-settings-grid"><div><span className="field-label">Content type</span><strong>application/json</strong></div><div><span className="field-label">Events</span><strong>{setup.data.events.join(', ')}</strong></div><div><span className="field-label">Actions</span><strong>{setup.data.actions.join(', ')}</strong></div></div>
        <p className="helper-text webhook-help">In GitHub, open Settings → Webhooks → Add webhook, paste the URL, select JSON, subscribe to the events above, then enter the secret shown when this repository was registered. GitHub setup is manual; delivery has not been verified here.</p>
        <div className="webhook-footer"><span>Can’t find the original secret? Rotate it to issue a new value.</span><button className="button button-quiet" type="button" disabled={busy} onClick={rotateSecret}>{busy ? 'Rotating…' : 'Rotate webhook secret'}</button></div>
      </>}
    </section>
    <div className="dashboard-panels repository-panels">
      <section className="panel"><div className="panel-heading"><div><div className="eyebrow">Most recent activity</div><h2>Review history</h2></div><Link className="text-link" to={`/reviews?repositoryId=${repositoryId}`}>All reviews →</Link></div>
        {reviews.isPending ? <LoadingState label="Loading review history" /> : reviews.isError ? <ErrorState error={reviews.error} onRetry={() => reviews.refetch()} /> : reviews.data.items.length === 0 ? <div className="subtle-empty">No review jobs for this repository yet.</div> : <div className="compact-list">{reviews.data.items.map((review) => <Link className="compact-row" key={review.jobId} to={review.reviewId ? `/reviews/${review.reviewId}` : `/reviews?repositoryId=${repositoryId}`}><span className="compact-title">{review.pullRequestTitle || `Pull request #${review.pullRequestNumber}`}</span><span className="mono compact-meta">{review.overallScore === null ? '—' : scoreText(review.overallScore)} · {formatDate(review.createdAt)}</span><StatusBadge status={review.processingStatus} /></Link>)}</div>}
      </section>
      <section className="panel"><div className="panel-heading"><div><div className="eyebrow">GitHub pull requests</div><h2>Recent pull requests</h2></div><span className="quiet-tag">Latest 10</span></div>
        {pullRequests.isPending ? <LoadingState label="Loading pull requests" /> : pullRequests.isError ? <ErrorState error={pullRequests.error} onRetry={() => pullRequests.refetch()} /> : pullRequests.data.items.length === 0 ? <div className="subtle-empty">Pull requests appear after supported webhook events are received.</div> : <div className="compact-list">{pullRequests.data.items.map((pullRequest) => { const href = githubPullRequestUrl(item.fullName, pullRequest.number); return <div className="compact-row" key={pullRequest.id}><div><span className="compact-title">{href ? <a href={href} target="_blank" rel="noreferrer">{pullRequest.title || `Pull request #${pullRequest.number}`}</a> : (pullRequest.title || `Pull request #${pullRequest.number}`)}</span><span className="mono compact-meta">#{pullRequest.number} · {pullRequest.branch}</span></div><span className="quiet-tag">{pullRequest.status || 'Status unavailable'}</span></div> })}</div>}
      </section>
    </div>
  </div>
}
