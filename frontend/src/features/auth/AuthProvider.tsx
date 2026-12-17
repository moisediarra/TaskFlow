import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { onSessionExpired, setTokenProvider } from '@/api/client'
import { authApi } from '@/api/endpoints'
import type { Profile } from '@/api/types'
import { AuthContext, type AuthContextValue, type AuthStatus } from './auth-context'
import { accessToken, initKeycloak, signIn, signOut, signUp } from './keycloak'

interface AuthState {
  status: AuthStatus
  user: Profile | null
  accountUrl: string | null
}

const SIGNED_OUT: AuthState = { status: 'anonymous', user: null, accountUrl: null }

/**
 * Holds who is signed in. Keycloak owns the session itself: on load the app asks it, without a visible
 * redirect, whether this browser already has one, and if so reads the matching TaskFlow profile.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [state, setState] = useState<AuthState>({ status: 'loading', user: null, accountUrl: null })

  useEffect(() => {
    let cancelled = false
    setTokenProvider(accessToken)
    void (async () => {
      try {
        const { authenticated, accountUrl } = await initKeycloak()
        if (cancelled) return
        if (!authenticated) {
          setState({ ...SIGNED_OUT, accountUrl })
          return
        }
        const user = await authApi.me()
        if (!cancelled) setState({ status: 'authenticated', user, accountUrl })
      } catch {
        // Keycloak or the API could not be reached, or refused this account: nothing to sign in as.
        if (!cancelled) setState((current) => ({ ...current, status: 'unavailable', user: null }))
      }
    })()
    return () => {
      cancelled = true
    }
  }, [])

  useEffect(() => {
    onSessionExpired(() => {
      queryClient.clear()
      setState((current) => {
        if (current.status !== 'authenticated') return current
        toast.info('Your session has expired. Please sign in again.')
        return { ...SIGNED_OUT, accountUrl: current.accountUrl }
      })
    })
  }, [queryClient])

  const login = useCallback((next?: string) => signIn(next), [])

  const register = useCallback(() => signUp(), [])

  const logout = useCallback(() => {
    queryClient.clear()
    signOut()
  }, [queryClient])

  const updateUser = useCallback((profile: Profile) => {
    setState((current) => ({ ...current, user: profile }))
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({ ...state, login, register, logout, updateUser }),
    [state, login, register, logout, updateUser],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
