import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import { renderApp, jsonResponse } from '../test/helpers.jsx'
import { setAccessToken, setUnauthorizedHandler } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'

const profile = { id: 4, email: 'reviewer@example.test', createdAt: '2026-01-02T10:00:00', githubConnected: false, githubUsername: null }
const authResponse = { accessToken: 'synthetic-test-access-token', tokenType: 'Bearer', expiresInSeconds: 3600, user: profile }

describe('authentication flow', () => {
  beforeEach(() => {
    vi.stubGlobal('fetch', vi.fn())
    setAccessToken(null)
    setUnauthorizedHandler(null)
  })

  it.each([
    ['/login', 'Sign in', /sign in to your workspace/i],
    ['/register', 'Create an account', 'Create your account'],
    ['/claim-legacy', 'Claim an existing account', 'Claim your existing account'],
  ])('shows Patchvane branding and the page title on %s', async (path, title, heading) => {
    renderApp([path])
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Better code starts with a better review.' })).toBeInTheDocument()
    expect(screen.getByText('Review pull requests, identify potential issues, and track code quality.')).toBeInTheDocument()
    expect(screen.queryByText(/review workspace \/ v1|claim a legacy account|access tokens remain in memory/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/welcome back|pick up where your code reviews left off/i)).not.toBeInTheDocument()
    if (path === '/claim-legacy') {
      expect(screen.queryByText(/new to patchvane/i)).not.toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'Back to sign in' })).toBeInTheDocument()
    }
    expect(screen.getByRole('link', { name: 'Patchvane home' })).toBeInTheDocument()
    await waitFor(() => expect(document.title).toBe(`${title} | Patchvane`))
  })

  it('protects dashboard routes until a user signs in', async () => {
    renderApp(['/settings'])
    expect(await screen.findByRole('heading', { name: /sign in to your workspace/i })).toBeInTheDocument()
    expect(screen.getByLabelText('Email')).toHaveAttribute('autocomplete', 'email')
  })

  it('registers with the backend and opens the authenticated dashboard', async () => {
    fetch.mockImplementation(async (url) => {
      if (String(url).endsWith('/api/auth/register')) return jsonResponse(authResponse, 201)
      if (String(url).endsWith('/api/github/connection')) return jsonResponse({ connected: false, githubUserId: null, githubUsername: null })
      if (String(url).endsWith('/api/dashboard/overview')) return jsonResponse({ connectedRepositories: 0, activeRepositories: 0, inactiveRepositories: 0, completedReviews: 0, pendingReviews: 0, processingReviews: 0, failedReviews: 0, findingsBySeverity: {}, scoreStatistics: { averageOverall: 0, averageQuality: 0, averageSecurity: 0, averageMaintainability: 0 }, scoreTrend: [], recentActivity: [] })
      throw new Error(`Unexpected request ${url}`)
    })
    renderApp(['/register'])
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: profile.email } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'correct-horse-82' } })
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
    expect(await screen.findByRole('heading', { name: 'Overview' })).toBeInTheDocument()
    await waitFor(() => expect(document.title).toBe('Overview | Patchvane'))
    const registerRequest = fetch.mock.calls.find(([url]) => String(url).endsWith('/api/auth/register'))
    expect(String(registerRequest[0])).toBe('http://localhost:8080/api/auth/register')
    expect(JSON.parse(registerRequest[1].body)).toEqual({ email: profile.email, password: 'correct-horse-82' })
    expect(await screen.findAllByText('No completed reviews')).toHaveLength(4)
  })

  it('claims a legacy account by sending the supplied GitHub token only to the backend', async () => {
    const syntheticPat = 'synthetic-legacy-pat-for-test-only'
    fetch.mockImplementation(async (url, options = {}) => {
      const path = new URL(url).pathname
      if (path === '/api/auth/legacy-claim') return jsonResponse(authResponse)
      if (path === '/api/github/connection') return jsonResponse({ connected: true, githubUserId: 9, githubUsername: 'reviewer' })
      if (path === '/api/dashboard/overview') return jsonResponse({ connectedRepositories: 0, activeRepositories: 0, inactiveRepositories: 0, completedReviews: 0, pendingReviews: 0, processingReviews: 0, failedReviews: 0, findingsBySeverity: {}, scoreStatistics: {}, scoreTrend: [], recentActivity: [] })
      throw new Error(`Unexpected request ${path} ${options.method || 'GET'}`)
    })
    renderApp(['/claim-legacy'])
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: profile.email } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'valid-legacy-password' } })
    fireEvent.change(screen.getByLabelText('GitHub personal access token'), { target: { value: syntheticPat } })
    fireEvent.click(screen.getByRole('button', { name: 'Verify and claim account' }))

    expect(await screen.findByRole('heading', { name: 'Overview' })).toBeInTheDocument()
    const claimRequest = fetch.mock.calls.find(([url]) => new URL(url).pathname === '/api/auth/legacy-claim')
    expect(JSON.parse(claimRequest[1].body)).toEqual({ email: profile.email, password: 'valid-legacy-password', githubPat: syntheticPat })
    expect(localStorage.length).toBe(0)
  })

  it('shows backend authentication errors and clears the password input', async () => {
    fetch.mockResolvedValue(jsonResponse({ code: 'invalid_credentials', message: 'Email or password is incorrect' }, 401))
    renderApp(['/login'])
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: profile.email } })
    const password = screen.getByLabelText('Password')
    fireEvent.change(password, { target: { value: 'wrong-password' } })
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect')
    await waitFor(() => expect(password).toHaveValue(''))
  })

  it('clears legacy credentials from the form while the request is still pending', async () => {
    let rejectRequest
    fetch.mockImplementation(() => new Promise((resolve, reject) => { rejectRequest = reject }))
    const { queryClient } = renderApp(['/claim-legacy'])
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: profile.email } })
    const password = screen.getByLabelText('Password')
    const pat = screen.getByLabelText('GitHub personal access token')
    fireEvent.change(password, { target: { value: 'synthetic-pending-password' } })
    fireEvent.change(pat, { target: { value: 'synthetic-pending-github-token' } })
    fireEvent.click(screen.getByRole('button', { name: 'Verify and claim account' }))

    await waitFor(() => expect(fetch).toHaveBeenCalledOnce())
    expect(password).toHaveValue('')
    expect(pat).toHaveValue('')
    expect(queryClient.getMutationCache().getAll()).toHaveLength(0)

    rejectRequest(new TypeError('synthetic network failure'))
    expect(await screen.findByRole('alert')).toHaveTextContent(/service is unavailable/i)
  })

  it('does not let a delayed user A response repopulate user B dashboard cache', async () => {
    const userB = { ...profile, id: 5, email: 'second-reviewer@example.test' }
    const responseB = { ...authResponse, user: userB }
    const dashboardB = {
      connectedRepositories: 0,
      activeRepositories: 0,
      inactiveRepositories: 0,
      completedReviews: 42,
      pendingReviews: 0,
      processingReviews: 0,
      failedReviews: 0,
      findingsBySeverity: {},
      scoreStatistics: { averageOverall: 90, averageQuality: 90, averageSecurity: 90, averageMaintainability: 90 },
      scoreTrend: [],
      recentActivity: [],
    }
    let currentEmail = profile.email
    let resolveUserADashboard
    fetch.mockImplementation((url, options = {}) => {
      const path = new URL(url).pathname
      if (path === '/api/auth/login') {
        currentEmail = JSON.parse(options.body).email
        return Promise.resolve(jsonResponse(currentEmail === userB.email ? responseB : authResponse))
      }
      if (path === '/api/github/connection') return Promise.resolve(jsonResponse({ connected: false }))
      if (path === '/api/dashboard/overview' && currentEmail === profile.email) {
        return new Promise((resolve) => { resolveUserADashboard = resolve })
      }
      if (path === '/api/dashboard/overview') return Promise.resolve(jsonResponse(dashboardB))
      throw new Error(`Unexpected request ${path}`)
    })

    const { queryClient } = renderApp(['/login'])
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: profile.email } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'first-account-password' } })
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    await screen.findByRole('heading', { name: 'Overview' })
    await waitFor(() => expect(resolveUserADashboard).toBeTypeOf('function'))

    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    await screen.findByRole('heading', { name: /sign in to your workspace/i })
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: userB.email } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'second-account-password' } })
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    await screen.findByText(userB.email)
    expect(await screen.findByText('42', { exact: true })).toBeInTheDocument()

    resolveUserADashboard(jsonResponse({ ...dashboardB, completedReviews: 999 }))
    await waitFor(() => expect(queryClient.getQueryData(queryKeys.dashboard)).toEqual(dashboardB))
    expect(screen.queryByText('999', { exact: true })).not.toBeInTheDocument()
  })

  it('keeps session tokens out of persistent browser storage and clears session on logout', async () => {
    fetch.mockImplementation(async (url) => {
      if (String(url).endsWith('/api/auth/login')) return jsonResponse(authResponse)
      if (String(url).endsWith('/api/github/connection')) return jsonResponse({ connected: false })
      if (String(url).endsWith('/api/dashboard/overview')) return jsonResponse({ connectedRepositories: 0, activeRepositories: 0, inactiveRepositories: 0, completedReviews: 0, pendingReviews: 0, processingReviews: 0, failedReviews: 0, findingsBySeverity: {}, scoreStatistics: {}, scoreTrend: [], recentActivity: [] })
      throw new Error(`Unexpected request ${url}`)
    })
    const { queryClient } = renderApp(['/login'])
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: profile.email } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'valid-password-91' } })
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByText(profile.email)).toBeInTheDocument()
    expect(localStorage.length).toBe(0)
    await screen.findByRole('heading', { name: 'Overview' })
    await waitFor(() => expect(queryClient.getQueryCache().getAll().length).toBeGreaterThan(0))
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(await screen.findByRole('heading', { name: /sign in to your workspace/i })).toBeInTheDocument()
    expect(screen.queryByText(profile.email)).not.toBeInTheDocument()
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0)
  })
})
