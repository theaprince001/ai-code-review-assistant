import '@testing-library/jest-dom/vitest'
import { afterEach } from 'vitest'
import { cleanup } from '@testing-library/react'
import { setAccessToken, setUnauthorizedHandler } from '../api/client.js'

afterEach(() => {
  cleanup()
  setAccessToken(null)
  setUnauthorizedHandler(null)
})
