import { useState } from 'react'
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom'
import { api } from '../api/client.js'
import { InlineAlert } from '../components/AsyncState.jsx'
import { BrandLockup, BrandMark } from '../components/Brand.jsx'
import { useAuth } from '../auth/AuthContext.jsx'

function returnPath(location) {
  const value = location.state?.from
  const path = typeof value === 'string' ? value : value?.pathname
  return typeof path === 'string' && path.startsWith('/') && !path.startsWith('//') ? path : '/'
}

export default function Login({ mode = 'login' }) {
  const { user, acceptSession } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [githubPat, setGithubPat] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [showPat, setShowPat] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const register = mode === 'register'
  const claim = mode === 'claim'

  if (user) return <Navigate to="/" replace />

  async function submit(event) {
    event.preventDefault()
    setBusy(true)
    setError(null)
    const route = claim ? '/api/auth/legacy-claim' : register ? '/api/auth/register' : '/api/auth/login'
    const body = claim ? { email: email.trim(), password, githubPat } : { email: email.trim(), password }
    setPassword('')
    setGithubPat('')
    try {
      const response = await api.post(route, body)
      acceptSession(response)
      navigate(returnPath(location), { replace: true })
    } catch (requestError) {
      setError(requestError.message)
    } finally {
      setBusy(false)
    }
  }

  const title = claim ? 'Claim your existing account' : register ? 'Create your account' : 'Sign in to your workspace'
  const description = claim ? 'Verify the GitHub identity linked to your existing account.' : null

  return (
    <main className="auth-layout">
      <section className="auth-intro">
        <BrandLockup to="/login" />
        <div className="auth-intro-copy"><h1>Better code starts with<br />{' '}<span>a better review.</span></h1><p>Review pull requests, identify potential issues, and track code quality.</p></div>
      </section>
      <section className="auth-panel-wrap">
        <div className="auth-panel">
          <div className="mobile-brand"><BrandMark /><span>Patchvane</span></div>
          <h2>{title}</h2>
          {description && <p className="auth-description">{description}</p>}
          <form className="stack-form auth-form" onSubmit={submit}>
            <label className="field-label" htmlFor="account-email">Email</label>
            <input id="account-email" name="email" type="email" autoComplete="email" value={email} onChange={(event) => setEmail(event.target.value)} required maxLength={255} />
            <label className="field-label" htmlFor="account-password">Password</label>
            <div className="input-with-action"><input id="account-password" name="password" type={showPassword ? 'text' : 'password'} autoComplete={register || claim ? 'new-password' : 'current-password'} value={password} onChange={(event) => setPassword(event.target.value)} required minLength={register || claim ? 12 : 1} maxLength={72} /><button className="input-action" type="button" aria-label={showPassword ? 'Hide password' : 'Show password'} onClick={() => setShowPassword((visible) => !visible)}>{showPassword ? 'Hide' : 'Show'}</button></div>
            {(register || claim) && <p className="helper-text">Use 12–72 characters.</p>}
            {claim && <>
              <label className="field-label" htmlFor="legacy-github-pat">GitHub personal access token</label>
              <div className="input-with-action"><input id="legacy-github-pat" autoComplete="off" spellCheck="false" type={showPat ? 'text' : 'password'} value={githubPat} onChange={(event) => setGithubPat(event.target.value)} required maxLength={512} /><button className="input-action" type="button" aria-label={showPat ? 'Hide GitHub token' : 'Show GitHub token'} onClick={() => setShowPat((visible) => !visible)}>{showPat ? 'Hide' : 'Show'}</button></div>
              <p className="helper-text">Use a token for the GitHub identity linked to this account.</p>
            </>}
            <InlineAlert>{error}</InlineAlert>
            <button className="button button-primary auth-submit" type="submit" disabled={busy}>{busy ? 'Please wait…' : claim ? 'Verify and claim account' : register ? 'Create account' : 'Sign in'}</button>
          </form>
          <div className="auth-links">
            {register ? <span>Already registered? <Link to="/login">Sign in</Link></span> : !claim && <span>New to Patchvane? <Link to="/register">Create an account</Link></span>}
            {!claim && !register && <Link className="quiet-link" to="/claim-legacy">Claim an existing account</Link>}
            {claim && <Link className="quiet-link" to="/login">Back to sign in</Link>}
          </div>
          <p className="auth-session-note">Sign in again after reloading the page or closing this tab.</p>
        </div>
      </section>
    </main>
  )
}
