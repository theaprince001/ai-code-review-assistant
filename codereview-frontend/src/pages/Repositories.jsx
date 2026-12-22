import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { EmptyState, ErrorState, InlineAlert, LoadingState } from '../components/AsyncState.jsx'
import SensitiveValueDisclosure from '../components/SensitiveValueDisclosure.jsx'
import { formatDate } from '../utils/format.js'

export default function Repositories() {
  const [page, setPage] = useState(0)
  const [fullName, setFullName] = useState('')
  const [busy, setBusy] = useState(false)
  const [busyId, setBusyId] = useState(null)
  const [error, setError] = useState(null)
  const [disclosure, setDisclosure] = useState(null)
  const queryClient = useQueryClient()
  const repositories = useQuery({
    queryKey: queryKeys.repositories(page),
    queryFn: ({ signal }) => api.get(`/api/repositories?page=${page}&size=20&sort=createdAt,desc`, signal),
    placeholderData: (previous) => previous,
  })

  async function register(event) {
    event.preventDefault()
    setBusy(true)
    setError(null)
    setDisclosure(null)
    try {
      const response = await api.post('/api/repositories', { fullName: fullName.trim() })
      setFullName('')
      setDisclosure({ secret: response.webhookSecret, repositoryName: response.fullName })
      setPage(0)
      await queryClient.invalidateQueries({ queryKey: ['repositories'] })
      await queryClient.invalidateQueries({ queryKey: queryKeys.dashboard })
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusy(false)
    }
  }

  async function setActive(repository) {
    const next = !repository.active
    if (!next && !window.confirm(`Deactivate ${repository.fullName}? New review jobs will not be claimed until it is active again.`)) return
    setBusyId(repository.id)
    setError(null)
    try {
      await api.put(`/api/repositories/${repository.id}/activation`, { active: next })
      await queryClient.invalidateQueries({ queryKey: ['repositories'] })
      await queryClient.invalidateQueries({ queryKey: queryKeys.repository(repository.id) })
      await queryClient.invalidateQueries({ queryKey: queryKeys.dashboard })
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusyId(null)
    }
  }

  return <div className="page-stack">
    <header className="page-heading"><div><div className="eyebrow">Repository management</div><h1>Repositories</h1><p>Register repositories you own and manage review processing.</p></div></header>
    <section className="panel register-panel"><div className="panel-heading"><div><div className="eyebrow">GitHub repository</div><h2>Register a repository</h2></div><span className="quiet-tag">Manual webhook setup</span></div>
      <form className="register-form" onSubmit={register}><div className="register-input"><label className="field-label" htmlFor="repository-full-name">Repository name</label><input id="repository-full-name" value={fullName} onChange={(event) => setFullName(event.target.value)} placeholder="owner/repository" autoComplete="off" pattern="[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+" maxLength={255} required /><span className="helper-text">Use the GitHub owner/name format. Access is checked using your connected GitHub token.</span></div><button className="button button-primary" type="submit" disabled={busy || !fullName.trim()}>{busy ? 'Verifying…' : 'Register repository'}</button></form>
      {!repositories.data?.items?.length && <p className="helper-text register-hint">Connecting GitHub is required before registration. Use Settings if no account is connected.</p>}
      <InlineAlert>{error}</InlineAlert>
    </section>
    {disclosure && <SensitiveValueDisclosure value={disclosure.secret} heading="Save the webhook secret" description={<>Copy this secret into the GitHub webhook settings for <strong>{disclosure.repositoryName}</strong>. It cannot be retrieved again; rotating it creates a new value.</>} onClose={() => setDisclosure(null)} />}
    <section className="panel repository-list-panel"><div className="panel-heading"><div><div className="eyebrow">Owned repositories</div><h2>Registered repositories</h2></div><span className="quiet-tag">{repositories.data?.totalItems ?? '—'} total</span></div>
      {repositories.isPending ? <LoadingState label="Loading repositories" /> : repositories.isError ? <ErrorState error={repositories.error} onRetry={() => repositories.refetch()} title="Repositories unavailable" /> : repositories.data.items.length === 0 ? <EmptyState title="No repositories registered" action={<Link className="text-link" to="/settings">Check GitHub connection <span aria-hidden="true">→</span></Link>}>Register a repository above after connecting a GitHub account. Registration does not create a webhook on GitHub.</EmptyState> : <>
        <div className="table-wrap"><table><thead><tr><th>Repository</th><th>Status</th><th>Created</th><th>Actions</th></tr></thead><tbody>{repositories.data.items.map((repository) => <tr key={repository.id}><td><Link className="table-primary mono" to={`/repositories/${repository.id}`}>{repository.fullName}</Link><span className="table-sub">GitHub ID {repository.githubRepositoryId}</span></td><td><span className={`status-badge ${repository.active ? 'status-published' : 'status-failed'}`}>{repository.active ? 'Active' : 'Inactive'}</span></td><td>{formatDate(repository.createdAt)}</td><td><div className="row-actions"><Link className="text-link" to={`/repositories/${repository.id}`}>Details <span aria-hidden="true">→</span></Link><button className="button button-quiet" type="button" disabled={busyId === repository.id} onClick={() => setActive(repository)}>{busyId === repository.id ? 'Saving…' : repository.active ? 'Deactivate' : 'Activate'}</button></div></td></tr>)}</tbody></table></div>
        <div className="pagination"><span>Page {repositories.data.page + 1} of {Math.max(1, repositories.data.totalPages)}</span><div><button className="button button-secondary" type="button" disabled={page === 0 || repositories.isFetching} onClick={() => setPage((current) => current - 1)}>Previous</button><button className="button button-secondary" type="button" disabled={page + 1 >= repositories.data.totalPages || repositories.isFetching} onClick={() => setPage((current) => current + 1)}>Next</button></div></div>
      </>}
    </section>
  </div>
}
