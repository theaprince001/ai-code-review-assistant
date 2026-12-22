import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import { Route, Routes } from 'react-router-dom'
import Repositories from './Repositories.jsx'
import { jsonResponse, renderAuthenticatedPage } from '../test/helpers.jsx'
import { queryKeys } from '../api/queryKeys.js'
import { setAccessToken } from '../api/client.js'

const oneTimeSecret = 'synthetic-webhook-secret-for-test-only'

describe('repository management', () => {
  beforeEach(() => {
    vi.stubGlobal('fetch', vi.fn())
    setAccessToken('synthetic-test-session')
  })

  it('registers a repository and keeps its one-time webhook secret out of query cache', async () => {
    fetch.mockImplementation(async (url, init = {}) => {
      const path = new URL(url).pathname
      if (path === '/api/repositories' && init.method === 'POST') return jsonResponse({ id: 7, githubRepositoryId: 700, fullName: 'acme/service', active: true, createdAt: '2026-02-01T00:00:00', webhookSecret: oneTimeSecret }, 201)
      if (path === '/api/repositories') return jsonResponse({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 })
      throw new Error(`Unexpected request ${url}`)
    })
    const { queryClient } = renderAuthenticatedPage(<Routes><Route path="/repositories" element={<Repositories />} /></Routes>, ['/repositories'])
    await screen.findByRole('heading', { name: 'Registered repositories' })
    expect(screen.getByText('Use the GitHub owner/name format. Access is checked using your connected GitHub token.')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Repository name'), { target: { value: 'acme/service' } })
    fireEvent.click(screen.getByRole('button', { name: 'Register repository' }))
    expect(await screen.findByRole('heading', { name: 'Save the webhook secret' })).toBeInTheDocument()
    expect(screen.getByText('••••••••••••••••••••••••••••••••')).toBeInTheDocument()
    expect(JSON.stringify(queryClient.getQueryData(queryKeys.repositories(0)))).not.toContain(oneTimeSecret)
    expect(localStorage.length).toBe(0)
  })

  it('uses confirmation before deactivating a repository', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(false)
    fetch.mockResolvedValue(jsonResponse({ items: [{ id: 7, githubRepositoryId: 700, fullName: 'acme/service', active: true, createdAt: '2026-02-01T00:00:00' }], page: 0, size: 20, totalItems: 1, totalPages: 1 }))
    renderAuthenticatedPage(<Routes><Route path="/repositories" element={<Repositories />} /></Routes>, ['/repositories'])
    await screen.findByText('acme/service')
    fireEvent.click(screen.getByRole('button', { name: 'Deactivate' }))
    expect(window.confirm).toHaveBeenCalledOnce()
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1))
    expect(fetch.mock.calls[0][1].method).toBe('GET')
  })
})
