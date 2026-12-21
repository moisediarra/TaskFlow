import { useEffect } from 'react'
import { Outlet, useLocation } from 'react-router'
import { FullPageLoader } from '@/components/common/FullPageLoader'
import { ForbiddenPage } from '@/pages/ForbiddenPage'
import { canUseManagement } from './auth-context'
import { SignInUnavailablePage } from './SignInUnavailablePage'
import { useAuth } from './use-auth'

/**
 * Signed-in area. Anonymous visitors are handed to Keycloak, which brings them back to where they were
 * going; TaskFlow has no sign-in page of its own.
 */
export function RequireAuth() {
  const { status, login } = useAuth()
  const location = useLocation()
  const next = location.pathname + location.search

  useEffect(() => {
    if (status === 'anonymous') login(next)
  }, [status, login, next])

  if (status === 'unavailable') return <SignInUnavailablePage />
  if (status !== 'authenticated') return <FullPageLoader />
  return <Outlet />
}

/** IT Management pages. The backend checks the same permissions on every request (claude.md §32). */
export function RequireManagement() {
  const { user } = useAuth()
  if (!canUseManagement(user)) return <ForbiddenPage />
  return <Outlet />
}
