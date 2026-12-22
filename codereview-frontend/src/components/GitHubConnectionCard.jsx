import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { useAuth } from '../auth/AuthContext.jsx'
import { ErrorState, InlineAlert, LoadingState } from './AsyncState.jsx'

export default function GitHubConnectionCard() {
  const queryClient = useQueryClient()
  const { refreshUser } = useAuth()
  const [token, setToken] = useState('')
  const [showToken, setShowToken] = useState(false)
  const [replacing, setReplacing] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState(null)
  const [error, setError] = useState(null)
  const connection = useQuery({
    queryKey: queryKeys.githubConnection,
    queryFn: ({ signal }) => api.get('/api/github/connection', signal),
  })

  async function connect(event) {
    event.preventDefault()
    const suppliedToken = token
    setToken('')
    setShowToken(false)
    setBusy(true)
    setError(null)
    setMessage(null)
    try {
      await api.put('/api/github/connection', { token: suppliedToken })
      await queryClient.invalidateQueries({ queryKey: queryKeys.githubConnection })
      await queryClient.invalidateQueries({ queryKey: queryKeys.dashboard })
      await refreshUser()
      setReplacing(false)
      setMessage('GitHub is connected to this account.')
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusy(false)
    }
  }

  async function disconnect() {
    if (!window.confirm('Disconnect GitHub? Existing review history remains available. Pending jobs will wait until a token is connected again.')) return
    setBusy(true)
    setError(null)
    setMessage(null)
    try {
      await api.delete('/api/github/connection')
      await queryClient.invalidateQueries({ queryKey: queryKeys.githubConnection })
      await queryClient.invalidateQueries({ queryKey: queryKeys.dashboard })
      await refreshUser()
      setToken('')
      setReplacing(false)
      setMessage('GitHub was disconnected. Existing reviews are still available.')
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusy(false)
    }
  }

  if (connection.isPending) return <LoadingState label="Checking GitHub connection" />
  if (connection.isError) return <ErrorState error={connection.error} onRetry={() => connection.refetch()} title="GitHub connection unavailable" />

  const connected = connection.data.connected
  return (
    <section className="panel connection-card">
      <div className="panel-heading">
        <div><div className="eyebrow">GitHub account</div><h2>Connection</h2></div>
        <span className={`connection-indicator ${connected ? 'is-connected' : ''}`}><i aria-hidden="true" />{connected ? 'Connected' : 'Not connected'}</span>
      </div>
      {connected && !replacing ? (
        <div className="connection-current">
          <div className="identity-mark" aria-hidden="true">GH</div>
          <div className="identity-copy"><strong>{connection.data.githubUsername || 'GitHub account'}</strong><span>Identity ID {connection.data.githubUserId}</span></div>
          <button className="button button-secondary" type="button" disabled={busy} onClick={() => { setMessage(null); setError(null); setReplacing(true) }}>Replace token</button>
          <button className="button button-quiet" type="button" disabled={busy} onClick={disconnect}>Disconnect</button>
        </div>
      ) : (
        <form className="stack-form" onSubmit={connect}>
          <p className="muted">{replacing ? 'The replacement token must belong to the same GitHub account.' : 'Connect a fine-grained GitHub token to register repositories and review their pull requests.'}</p>
          <label className="field-label" htmlFor="github-token">Personal access token</label>
          <div className="input-with-action"><input id="github-token" autoComplete="off" spellCheck="false" type={showToken ? 'text' : 'password'} value={token} onChange={(event) => setToken(event.target.value)} required maxLength={512} placeholder="github_pat_…" /><button className="input-action" type="button" aria-label={showToken ? 'Hide token' : 'Show token'} onClick={() => setShowToken((value) => !value)}>{showToken ? 'Hide' : 'Show'}</button></div>
          <p className="helper-text">The token is sent to Patchvane, encrypted before storage, and cleared from the form on submit.</p>
          <div className="permission-note"><strong>Required permissions</strong><span>Contents: read · Pull requests: read and write · Issues: write for review summaries</span></div>
          <div className="connection-form-actions"><button className="button button-primary" type="submit" disabled={busy || !token.trim()}>{busy ? 'Connecting…' : replacing ? 'Replace token' : 'Connect GitHub'}</button>{replacing && <button className="button button-quiet" type="button" disabled={busy} onClick={() => { setToken(''); setReplacing(false) }}>Cancel</button>}</div>
        </form>
      )}
      <InlineAlert>{error}</InlineAlert>
      <InlineAlert tone="success">{message}</InlineAlert>
    </section>
  )
}
