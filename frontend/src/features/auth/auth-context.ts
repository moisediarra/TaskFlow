import { createContext } from 'react'
import type { Permission, Profile } from '@/api/types'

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

/** The permissions that open the IT Management area; holding any one of them is enough. */
const MANAGEMENT_PERMISSIONS: Permission[] = ['VIEW_ALL_WORK', 'VIEW_ACTIVITY_LOG', 'MANAGE_ACCOUNTS']

type WithPermissions = Pick<Profile, 'permissions'>

/**
 * Whether this user's role allows something. Roles are configured per installation, so nothing in the app
 * compares role names; it asks what the role permits. The backend checks the same permission on every
 * request, so this only decides what is worth showing (claude.md §32).
 */
export function can(user: WithPermissions | null | undefined, permission: Permission): boolean {
  return user?.permissions?.includes(permission) ?? false
}

/** Whether any part of the IT Management area is open to this user. */
export function canUseManagement(user: WithPermissions | null | undefined): boolean {
  return MANAGEMENT_PERMISSIONS.some((permission) => can(user, permission))
}

/** Where a user lands after signing in (claude.md §4). */
export function homePath(user: WithPermissions): string {
  return canUseManagement(user) ? '/management' : '/dashboard'
}
