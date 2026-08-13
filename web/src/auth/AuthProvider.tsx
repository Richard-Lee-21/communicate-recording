import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { ApiError, apiRequest, setCsrfToken, setUnauthorizedHandler } from '../api/client'
import type { AuthResponse, AuthUser } from '../api/types'
import { queryClient } from '../app/queryClient'

interface AuthContextValue {
  user: AuthUser | null
  ready: boolean
  login: (username: string, password: string) => Promise<void>
  logout: () => Promise<void>
}

const AuthContext = createContext<AuthContextValue | null>(null)

function applySession(session: AuthResponse | null, setUser: (user: AuthUser | null) => void) {
  setUser(session?.user ?? null)
  setCsrfToken(session?.csrf_token ?? null)
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<AuthUser | null>(null)
  const [ready, setReady] = useState(false)

  const clearSession = useCallback(() => {
    applySession(null, setUser)
    queryClient.clear()
  }, [])

  useEffect(() => {
    setUnauthorizedHandler(clearSession)
    return () => setUnauthorizedHandler(null)
  }, [clearSession])

  useEffect(() => {
    let active = true
    apiRequest<AuthResponse>('/api/auth/me')
      .then((session) => {
        if (active) applySession(session, setUser)
      })
      .catch((error: unknown) => {
        if (active && error instanceof ApiError && error.status === 401) clearSession()
      })
      .finally(() => {
        if (active) setReady(true)
      })
    return () => {
      active = false
    }
  }, [clearSession])

  const login = useCallback(async (username: string, password: string) => {
    const session = await apiRequest<AuthResponse>('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username, password }),
    })
    applySession(session, setUser)
  }, [])

  const logout = useCallback(async () => {
    try {
      await apiRequest('/api/auth/logout', { method: 'POST', csrf: true })
    } finally {
      clearSession()
    }
  }, [clearSession])

  const value = useMemo(() => ({ user, ready, login, logout }), [user, ready, login, logout])
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth 必须在 AuthProvider 内使用')
  return context
}
