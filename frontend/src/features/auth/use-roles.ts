import { useQuery } from '@tanstack/react-query'
import { authApi } from '@/api/endpoints'
import type { Role, RoleOption } from '@/api/types'

/**
 * Turns a role's name into something readable, for a role the catalog has not supplied: while it loads, or
 * one an account still holds after it was removed from the configuration. Short words stay capitalised, so
 * IT_MANAGER reads as "IT Manager" rather than "It Manager".
 */
export function prettifyRole(name: Role): string {
  return name
    .split('_')
    .filter(Boolean)
    .map((word) => (word.length <= 2 ? word : word.charAt(0) + word.slice(1).toLowerCase()))
    .join(' ')
}

/**
 * The roles this installation has. They come from the server because they are configuration, not something
 * the app is built with, so adding a role needs no new frontend. Cached for the session: they change about
 * as often as the deployment does.
 */
export function useRoles(): {
  roles: RoleOption[]
  isLoading: boolean
  label: (name: Role) => string
  hint: (name: Role) => string
} {
  const { data, isLoading } = useQuery({
    queryKey: ['auth', 'roles'],
    queryFn: authApi.roles,
    staleTime: Number.POSITIVE_INFINITY,
    gcTime: Number.POSITIVE_INFINITY,
  })
  const roles = data ?? []
  const byName = new Map(roles.map((role) => [role.name, role]))
  return {
    roles,
    isLoading,
    label: (name) => byName.get(name)?.label ?? prettifyRole(name),
    hint: (name) => byName.get(name)?.description ?? '',
  }
}
