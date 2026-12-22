import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen } from '@testing-library/react'
import { Route, Routes } from 'react-router-dom'
import RepositoryDetail from './RepositoryDetail.jsx'
import { jsonResponse, renderWithRouter } from '../test/helpers.jsx'
import { queryKeys } from '../api/queryKeys.js'

const webhookSecret = 'synthetic-webhook-secret-for-test-only'

describe('repository webhook setup', () => {
  beforeEach(() => {
    vi.stubGlobal('fetch', vi.fn())
    vi.spyOn(window, 'confirm').mockReturnValue(true)
  })

  it('rotates the webhook secret through the bodyless endpoint and keeps it out of query cache', async () => {
    fetch.mockImplementation(async (url, options = {}) => {
      const path = new URL(url).pathname
      if (path === '/api/repositories/7') {
        return jsonResponse({ id: 7, githubRepositoryId: 700, fullName: 'acme/service', active: true, createdAt: '2026-02-01T00:00:00', pullRequestCount: 0, reviewCount: 0 })
      }
      if (path === '/api/repositories/7/webhook-setup') {
        return jsonResponse({ url: 'https://reviews.example.test/api/webhooks/7', events: ['pull_request'], actions: ['opened', 'synchronize'], secretConfigured: true })
      }
      if (path === '/api/repositories/7/reviews' || path === '/api/repositories/7/pull-requests') {
        return jsonResponse({ items: [], page: 0, size: 10, totalItems: 0, totalPages: 0 })
      }
      if (path === '/api/repositories/7/webhook-secret' && options.method === 'POST') {
        return jsonResponse({ secret: webhookSecret })
      }
      throw new Error(`Unexpected request ${url}`)
    })

    const { queryClient } = renderWithRouter(
      <Routes><Route path="/repositories/:repositoryId" element={<RepositoryDetail />} /></Routes>,
      ['/repositories/7'],
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Rotate webhook secret' }))
    expect(await screen.findByRole('heading', { name: 'Save the new webhook secret' })).toBeInTheDocument()

    const rotation = fetch.mock.calls.find(([url, options]) => new URL(url).pathname === '/api/repositories/7/webhook-secret' && options.method === 'POST')
    expect(rotation[1].body).toBeUndefined()
    expect(rotation[1].headers.has('Content-Type')).toBe(false)
    expect(JSON.stringify(queryClient.getQueryData(queryKeys.webhookSetup(7)))).not.toContain(webhookSecret)
  })
})
