import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { ApiClient, ApiError, type ApiRequestOptions } from '../api/client'
import type { AuthResponse, AuthUser } from '../api/types'
import { useQueryClient } from '@tanstack/react-query'

type BootstrapState = 'loading' | 'ready' | 'error'

interface AuthContextValue {
  client: ApiClient
  apiRequest: <T>(path: string, options?: ApiRequestOptions) => Promise<T>
  user: AuthUser | null
  bootstrapState: BootstrapState
  bootstrapError: string | null
  logoutError: string | null
  authenticationError: string | null
  retryBootstrap: () => void
  login: (username: string, password: string) => Promise<void>
  logout: () => Promise<void>
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const clientRef = useRef<ApiClient | null>(null)
  if (!clientRef.current) clientRef.current = new ApiClient()
  const client = clientRef.current
  const [user, setUser] = useState<AuthUser | null>(null)
  const [bootstrapState, setBootstrapState] = useState<BootstrapState>('loading')
  const [bootstrapError, setBootstrapError] = useState<string | null>(null)
  const [logoutError, setLogoutError] = useState<string | null>(null)
  const [authenticationError, setAuthenticationError] = useState<string | null>(null)
  const bootstrapVersion = useRef(0)

  const clearSession = useCallback(() => {
    client.setCsrfToken(null)
    setUser(null)
    queryClient.clear()
  }, [client, queryClient])

  useEffect(() => {
    const handler = (detail: string, path: string) => {
      if (path === '/api/auth/me' || path === '/api/auth/login') return
      setAuthenticationError(detail)
      clearSession()
    }
    client.setUnauthorizedHandler(handler)
    return () => {
      bootstrapVersion.current += 1
      client.setCsrfToken(null)
      client.setUnauthorizedHandler(null)
    }
  }, [client, clearSession])

  const bootstrap = useCallback(() => {
    const requestVersion = ++bootstrapVersion.current
    setBootstrapState('loading')
    setBootstrapError(null)
    client.request<AuthResponse>('/api/auth/me')
      .then((session) => {
        if (bootstrapVersion.current !== requestVersion) return
        client.setCsrfToken(session.csrf_token)
        setUser(session.user)
        setBootstrapState('ready')
      })
      .catch((error: unknown) => {
        if (bootstrapVersion.current !== requestVersion) return
        if (error instanceof ApiError && error.status === 401) {
          clearSession()
          setBootstrapState('ready')
          return
        }
        setBootstrapError('无法验证登录状态，请检查网络后重试。')
        setBootstrapState('error')
      })
  }, [client, clearSession])

  useEffect(() => { bootstrap() }, [bootstrap])

  const login = useCallback(async (username: string, password: string) => {
    const requestVersion = ++bootstrapVersion.current
    const session = await client.request<AuthResponse>('/api/auth/login', {
      method: 'POST', csrf: true, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username, password }),
    })
    if (bootstrapVersion.current !== requestVersion) return
    client.setCsrfToken(session.csrf_token)
    setUser(session.user)
    setLogoutError(null)
    setAuthenticationError(null)
    setBootstrapState('ready')
  }, [client])

  const logout = useCallback(async () => {
    const logoutRequest = client.request('/api/auth/logout', { method: 'POST', csrf: true })
    clearSession()
    try {
      await logoutRequest
      setLogoutError(null)
    } catch {
      setLogoutError('服务器退出登录失败。请重试；如无法恢复，请关闭浏览器。')
    }
  }, [client, clearSession])

  const apiRequest = useCallback(<T,>(path: string, options?: ApiRequestOptions) => client.request<T>(path, options), [client])
  const value = useMemo(() => ({ client, apiRequest, user, bootstrapState, bootstrapError, logoutError, authenticationError, retryBootstrap: bootstrap, login, logout }), [client, apiRequest, user, bootstrapState, bootstrapError, logoutError, authenticationError, bootstrap, login, logout])
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth 必须在 AuthProvider 内使用')
  return context
}
