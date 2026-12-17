import { z } from 'zod'

/**
 * Rules shared by the account forms the IT Manager uses. They mirror the backend, which in turn mirrors the
 * Keycloak realm's password policy (8–72 characters). People's own sign-in details — their password and
 * email address — are changed in Keycloak, which validates them there.
 */
const email = z.string().trim().min(1, 'Email is required.').email('Enter a valid email address.').max(254)

const newPassword = z
  .string()
  .min(8, 'Password must be at least 8 characters.')
  .refine((value) => new TextEncoder().encode(value).length <= 72, 'Password must be at most 72 characters.')

export const emailField = email
export const newPasswordField = newPassword
