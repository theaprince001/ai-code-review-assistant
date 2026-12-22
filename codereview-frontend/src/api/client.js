/** @typedef {import('./contracts.js').ApiErrorBody} ApiErrorBody */

const configuredApiBaseUrl = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080').replace(/\/+$/, '')
let accessToken = null
let sessionVersion = 0
let unauthorizedHandler = null

export class ApiError extends Error {
  /** @param {number} status @param {string} code @param {string} message @param {number | null} retryAfterSeconds */
  constructor(status, code, message, retryAfterSeconds = null) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.retryAfterSeconds = retryAfterSeconds
  }
}

export function setAccessToken(token) {
  accessToken = token || null
  sessionVersion += 1
}

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler
  return () => {
    if (unauthorizedHandler === handler) unauthorizedHandler = null
  }
}

function retryAfter(response) {
  const value = response.headers.get('Retry-After')
  if (!value) return null
  const seconds = Number(value)
  if (Number.isFinite(seconds) && seconds >= 0) return Math.ceil(seconds)
  const date = Date.parse(value)
  return Number.isNaN(date) ? null : Math.max(0, Math.ceil((date - Date.now()) / 1000))
}

function errorMessage(status, body) {
  const serverMessage = body && typeof body.message === 'string' ? body.message : ''
  if (status === 400) return serverMessage || 'Check the form fields and try again.'
  if (status === 401) return serverMessage || 'Your session has expired. Sign in again.'
  if (status === 403) return serverMessage || 'You do not have access to this information.'
  if (status === 404) return serverMessage || 'This item could not be found.'
  if (status === 409) return serverMessage || 'This change conflicts with existing information.'
  if (status === 429) return 'Too many requests. Wait a moment and try again.'
  if (status >= 500) return 'The service could not complete the request. Try again later.'
  return serverMessage || 'The request could not be completed.'
}

/** @param {string} path @param {{ method?: string, body?: unknown, signal?: AbortSignal, headers?: Record<string, string> }} [options] */
export async function request(path, options = {}) {
  if (!path.startsWith('/api/')) throw new Error('API paths must start with /api/.')
  let base
  try {
    base = new URL(configuredApiBaseUrl)
  } catch {
    throw new ApiError(0, 'invalid_api_origin', 'The configured service address is invalid.')
  }
  if (!['http:', 'https:'].includes(base.protocol) || base.username || base.password || base.search || base.hash) {
    throw new ApiError(0, 'invalid_api_origin', 'The configured service address is invalid.')
  }
  if (window.location.protocol === 'https:' && base.protocol !== 'https:') {
    throw new ApiError(0, 'insecure_api_origin', 'Secure pages require an HTTPS service address.')
  }
  const target = new URL(path, base)
  const tokenForRequest = accessToken
  const requestSessionVersion = sessionVersion
  const headers = new Headers({ Accept: 'application/json', ...options.headers })
  if (tokenForRequest) headers.set('Authorization', `Bearer ${tokenForRequest}`)
  if (options.body !== undefined) headers.set('Content-Type', 'application/json')

  let response
  try {
    response = await fetch(target, {
      method: options.method || 'GET',
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    })
  } catch (error) {
    if (requestSessionVersion !== sessionVersion) {
      throw new ApiError(0, 'session_changed', 'The session changed while this request was in progress. Try again.')
    }
    if (options.signal?.aborted) throw error
    throw new ApiError(0, 'network_error', 'The service is unavailable. Check your connection and try again.')
  }

  if (requestSessionVersion !== sessionVersion) {
    throw new ApiError(0, 'session_changed', 'The session changed while this request was in progress. Try again.')
  }
  if (response.status === 204) return null
  let payload = null
  try {
    payload = await response.json()
  } catch {
    // Some infrastructure errors have no JSON body; status still determines the message.
  }
  if (requestSessionVersion !== sessionVersion) {
    throw new ApiError(0, 'session_changed', 'The session changed while this request was in progress. Try again.')
  }
  if (!response.ok) {
    const body = /** @type {ApiErrorBody | null} */ (payload)
    const error = new ApiError(
      response.status,
      body && typeof body.code === 'string' ? body.code : 'http_error',
      errorMessage(response.status, body),
      retryAfter(response),
    )
    if (response.status === 401 && tokenForRequest) {
      accessToken = null
      sessionVersion += 1
      unauthorizedHandler?.()
    }
    throw error
  }
  return payload
}

export const api = {
  /** @template T @param {string} path @param {AbortSignal} [signal] @returns {Promise<T>} */
  get: (path, signal) => request(path, { signal }),
  /** @template T @param {string} path @param {unknown} [body] @returns {Promise<T>} */
  post: (path, body) => request(path, { method: 'POST', body }),
  /** @template T @param {string} path @param {unknown} body @returns {Promise<T>} */
  put: (path, body) => request(path, { method: 'PUT', body }),
  /** @param {string} path @returns {Promise<null>} */
  delete: (path) => request(path, { method: 'DELETE' }),
}
