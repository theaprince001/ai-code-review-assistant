import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api, setAccessToken, setUnauthorizedHandler } from './client.js'
import { jsonResponse } from '../test/helpers.jsx'

describe('central API client', () => {
  beforeEach(() => {
    vi.stubGlobal('fetch', vi.fn())
    setAccessToken(null)
    setUnauthorizedHandler(null)
  })

  it('adds the Bearer token to protected requests and never persists it', async () => {
    setAccessToken('synthetic-memory-token')
    fetch.mockResolvedValue(jsonResponse({ ok: true }))
    await expect(api.get('/api/example')).resolves.toEqual({ ok: true })
    expect(fetch.mock.calls[0][1].headers.get('Authorization')).toBe('Bearer synthetic-memory-token')
    expect(localStorage.length).toBe(0)
  })

  it('clears an expired session once and reports retry timing for rate limits', async () => {
    const expired = vi.fn()
    setAccessToken('synthetic-expiring-token')
    setUnauthorizedHandler(expired)
    fetch.mockResolvedValueOnce(jsonResponse({ code: 'unauthorized', message: 'Authentication is required' }, 401))
    await expect(api.get('/api/private')).rejects.toMatchObject({ status: 401, code: 'unauthorized' })
    expect(expired).toHaveBeenCalledOnce()
    fetch.mockResolvedValueOnce(jsonResponse({ code: 'rate_limit_exceeded', message: 'Too many requests' }, 429, { 'Retry-After': '24' }))
    await expect(api.get('/api/private')).rejects.toMatchObject({ status: 429, retryAfterSeconds: 24, message: 'Too many requests. Wait a moment and try again.' })
    expect(fetch.mock.calls[1][1].headers.has('Authorization')).toBe(false)
  })

  it('converts network failures into a safe message without exposing request details', async () => {
    fetch.mockRejectedValue(new TypeError('private connection internals'))
    await expect(api.get('/api/private')).rejects.toMatchObject({ status: 0, code: 'network_error', message: 'The service is unavailable. Check your connection and try again.' })
  })

  it('sends bodyless POST endpoints without a JSON body or content type', async () => {
    fetch.mockResolvedValue(jsonResponse({ secret: 'synthetic-secret' }))
    await expect(api.post('/api/example')).resolves.toEqual({ secret: 'synthetic-secret' })
    const [, options] = fetch.mock.calls[0]
    expect(options.method).toBe('POST')
    expect(options.body).toBeUndefined()
    expect(options.headers.has('Content-Type')).toBe(false)
  })

  it('rejects a successful response from an earlier session after the account changes', async () => {
    let resolveResponse
    setAccessToken('synthetic-user-a-token')
    fetch.mockReturnValue(new Promise((resolve) => { resolveResponse = resolve }))

    const pendingRequest = api.get('/api/private')
    setAccessToken('synthetic-user-b-token')
    resolveResponse(jsonResponse({ owner: 'user-a' }))

    await expect(pendingRequest).rejects.toMatchObject({ status: 0, code: 'session_changed' })
    expect(fetch.mock.calls[0][1].headers.get('Authorization')).toBe('Bearer synthetic-user-a-token')
  })

  it('does not expire a newer session when an earlier request returns 401', async () => {
    let resolveResponse
    const expired = vi.fn()
    setAccessToken('synthetic-user-a-token')
    setUnauthorizedHandler(expired)
    fetch.mockReturnValue(new Promise((resolve) => { resolveResponse = resolve }))

    const pendingRequest = api.get('/api/private')
    setAccessToken('synthetic-user-a-token')
    resolveResponse(jsonResponse({ code: 'unauthorized' }, 401))

    await expect(pendingRequest).rejects.toMatchObject({ status: 0, code: 'session_changed' })
    expect(expired).not.toHaveBeenCalled()
    fetch.mockResolvedValueOnce(jsonResponse({ owner: 'user-b' }))
    await expect(api.get('/api/private')).resolves.toEqual({ owner: 'user-b' })
    expect(fetch.mock.calls[1][1].headers.get('Authorization')).toBe('Bearer synthetic-user-a-token')
  })

  it('handles simultaneous 401 responses only once for the current session', async () => {
    const resolveResponses = []
    const expired = vi.fn()
    setAccessToken('synthetic-expiring-token')
    setUnauthorizedHandler(expired)
    fetch.mockImplementation(() => new Promise((resolve) => { resolveResponses.push(resolve) }))

    const firstRequest = api.get('/api/private/first')
    const secondRequest = api.get('/api/private/second')
    resolveResponses[0](jsonResponse({ code: 'unauthorized' }, 401))
    resolveResponses[1](jsonResponse({ code: 'unauthorized' }, 401))

    const results = await Promise.allSettled([firstRequest, secondRequest])
    expect(results.filter((result) => result.status === 'rejected')).toHaveLength(2)
    expect(expired).toHaveBeenCalledOnce()
  })
})
