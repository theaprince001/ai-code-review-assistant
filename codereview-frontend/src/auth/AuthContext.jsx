import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { api, setAccessToken, setUnauthorizedHandler } from '../api/client.js'

const AuthContext = createContext(null)

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null)
  const queryClient = useQueryClient()

  const expireSession = useCallback(() => {
    setAccessToken(null)
    queryClient.clear()
    setUser(null)
  }, [queryClient])

  useEffect(() => setUnauthorizedHandler(expireSession), [expireSession])

  const acceptSession = useCallback((authResponse) => {
    queryClient.clear()
    setAccessToken(authResponse.accessToken)
    setUser(authResponse.user)
  }, [queryClient])

  const logout = useCallback(() => {
    expireSession()
  }, [expireSession])

  const refreshUser = useCallback(async () => {
    const profile = await api.get('/api/auth/me')
    setUser(profile)
    return profile
  }, [])

  const value = useMemo(() => ({ user, acceptSession, logout, refreshUser }),
    [user, acceptSession, logout, refreshUser])

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

// eslint-disable-next-line react-refresh/only-export-components
export function useAuth() {
  const value = useContext(AuthContext)
  if (!value) throw new Error('useAuth must be used inside AuthProvider')
  return value
}
