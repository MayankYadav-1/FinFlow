import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, onUnauthorized } from './api'

const STORAGE_KEY = 'finflow.token'

interface AuthState {
  token: string | null
  email: string | null
  login: (email: string, password: string) => Promise<void>
  logout: () => void
}

const AuthContext = createContext<AuthState | null>(null)

/** Reads the email claim from the JWT for display only. The server still verifies the token. */
function emailFromToken(token: string | null): string | null {
  if (!token) return null
  try {
    const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')))
    return payload.email ?? null
  } catch {
    return null
  }
}

function readStoredToken(): string | null {
  try {
    return sessionStorage.getItem(STORAGE_KEY)
  } catch {
    return null
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(readStoredToken)

  const logout = useCallback(() => {
    try {
      sessionStorage.removeItem(STORAGE_KEY)
    } catch {
      /* storage unavailable */
    }
    setToken(null)
  }, [])

  const login = useCallback(async (email: string, password: string) => {
    const { accessToken } = await api.login(email, password)
    try {
      sessionStorage.setItem(STORAGE_KEY, accessToken)
    } catch {
      /* storage unavailable: keep the token in memory only */
    }
    setToken(accessToken)
  }, [])

  useEffect(() => onUnauthorized(logout), [logout])

  const value = useMemo(
    () => ({ token, email: emailFromToken(token), login, logout }),
    [token, login, logout],
  )
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider')
  return ctx
}

/** For pages that only render when logged in. */
export function useToken(): string {
  const { token } = useAuth()
  if (!token) throw new Error('Not logged in')
  return token
}
