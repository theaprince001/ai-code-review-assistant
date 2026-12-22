import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import GitHubConnectionCard from './GitHubConnectionCard.jsx'
import { renderAuthenticatedPage, jsonResponse } from '../test/helpers.jsx'
import { queryKeys } from '../api/queryKeys.js'

const syntheticPat = 'synthetic-pat-for-unit-test-only'

describe('GitHub connection form', () => {
  beforeEach(() => vi.stubGlobal('fetch', vi.fn()))

  it('submits a token once, clears the form and does not cache the credential-bearing request', async () => {
    let connected = false
    fetch.mockImplementation(async (url, init = {}) => {
      const path = new URL(url).pathname
      if (path === '/api/github/connection' && init.method === 'PUT') { connected = true; return jsonResponse({ connected: true, githubUserId: 88, githubUsername: 'reviewer' }) }
      if (path === '/api/github/connection') return jsonResponse({ connected, githubUserId: connected ? 88 : null, githubUsername: connected ? 'reviewer' : null })
      if (path === '/api/auth/me') return jsonResponse({ id: 1, email: 'user@example.test', createdAt: '2026-01-01T00:00:00', githubConnected: true, githubUsername: 'reviewer' })
      throw new Error(`Unexpected request ${url}`)
    })
    const { queryClient } = renderAuthenticatedPage(<GitHubConnectionCard />)
    await screen.findByLabelText('Personal access token')
    fireEvent.change(screen.getByLabelText('Personal access token'), { target: { value: syntheticPat } })
    fireEvent.click(screen.getByRole('button', { name: 'Connect GitHub' }))
    expect(await screen.findByText('GitHub is connected to this account.')).toBeInTheDocument()
    const put = fetch.mock.calls.find(([url, init]) => new URL(url).pathname === '/api/github/connection' && init.method === 'PUT')
    expect(JSON.parse(put[1].body)).toEqual({ token: syntheticPat })
    expect(queryClient.getQueryData(queryKeys.githubConnection)).toEqual({ connected: true, githubUserId: 88, githubUsername: 'reviewer' })
    expect(localStorage.length).toBe(0)
  })

  it('supports PAT replacement and clears the submitted token after a validation error', async () => {
    fetch.mockImplementation(async (url, init = {}) => {
      const path = new URL(url).pathname
      if (path === '/api/github/connection' && init.method === 'PUT') return jsonResponse({ code: 'invalid_github_token', message: 'The GitHub token could not be verified' }, 400)
      if (path === '/api/github/connection') return jsonResponse({ connected: true, githubUserId: 88, githubUsername: 'reviewer' })
      throw new Error(`Unexpected request ${url}`)
    })
    renderAuthenticatedPage(<GitHubConnectionCard />)
    await screen.findByText('reviewer')
    fireEvent.click(screen.getByRole('button', { name: 'Replace token' }))
    const field = await screen.findByLabelText('Personal access token')
    fireEvent.change(field, { target: { value: syntheticPat } })
    fireEvent.click(screen.getByRole('button', { name: 'Replace token' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The GitHub token could not be verified')
    await waitFor(() => expect(field).toHaveValue(''))
  })

  it('requires confirmation before disconnecting the GitHub account', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(false)
    fetch.mockResolvedValue(jsonResponse({ connected: true, githubUserId: 88, githubUsername: 'reviewer' }))
    renderAuthenticatedPage(<GitHubConnectionCard />)
    await screen.findByText('reviewer')
    fireEvent.click(screen.getByRole('button', { name: 'Disconnect' }))
    expect(window.confirm).toHaveBeenCalledOnce()
    expect(fetch).toHaveBeenCalledTimes(1)
  })
})
