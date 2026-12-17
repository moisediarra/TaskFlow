import { createContext } from 'react'
import type { Profile } from '@/api/types'

/** "unavailable": Keycloak could not be reached, so nobody can sign in until it is back. */
export type AuthStatus = 'loading' | 'authenticated' | 'anonymous' | 'unavailable'

export interface AuthContextValue {
  status: AuthStatus
  user: Profile | null
  /** Keycloak's Account Console, where people change their own password and sign-in email. */
  accountUrl: string | null
  /** Sends the browser to Keycloak to sign in, returning to {@link next} (a path) afterwards. */
  login: (next?: string) => void
  /** Sends the browser to Keycloak to create an account. */
  register: () => void
  logout: () => void
  updateUser: (profile: Profile) => void
}

export const AuthContext = createContext<AuthContextValue | null>(null)

/** Where a user lands after signing in (claude.md §4). */
export function homePath(user: Pick<Profile, 'role'>): string {
  return user.role === 'IT_MANAGER' ? '/management' : '/dashboard'
}
