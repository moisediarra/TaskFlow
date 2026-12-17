import Keycloak from 'keycloak-js'
import { authApi } from '@/api/endpoints'
import type { AuthConfig } from '@/api/types'

/**
 * Sign-in through Keycloak, using Authorization Code with PKCE. The app is told where the realm is by the
 * backend (GET /api/auth/config) rather than at build time, so one build runs in every environment.
 *
 * Keycloak is served from the same origin as the app (/auth), which keeps its session cookie first-party
 * and the app's content security policy same-origin.
 */

/** Renew the token when less than this is left on it, so a request never carries an expired one. */
const MIN_VALIDITY_SECONDS = 30

let instance: Keycloak | null = null

export interface SignIn {
  authenticated: boolean
  accountUrl: string
}

export async function initKeycloak(): Promise<SignIn> {
  const config: AuthConfig = await authApi.config()
  const keycloak = new Keycloak({ url: config.authServerUrl, realm: config.realm, clientId: config.clientId })
  const authenticated = await keycloak.init({
    // Picks up an existing Keycloak session without a visible redirect, in a hidden same-origin frame.
    onLoad: 'check-sso',
    silentCheckSsoRedirectUri: `${window.location.origin}/silent-check-sso.html`,
    pkceMethod: 'S256',
    responseMode: 'query',
    // The app notices a session that ended by failing to renew its token, which needs no polling frame.
    checkLoginIframe: false,
  })
  instance = keycloak
  return { authenticated, accountUrl: config.accountUrl }
}

/** The current access token, renewed when it is about to expire. Null when nobody is signed in. */
export async function accessToken(forceRenewal = false): Promise<string | null> {
  if (!instance?.authenticated) return null
  try {
    await instance.updateToken(forceRenewal ? -1 : MIN_VALIDITY_SECONDS)
    return instance.token ?? null
  } catch {
    return null
  }
}

/** Sends the browser to Keycloak's sign-in page, and back to {@link next} (a path) afterwards. */
export function signIn(next?: string) {
  void instance?.login({ redirectUri: absolute(next) })
}

/** Sends the browser to Keycloak's registration page (claude.md §4). */
export function signUp(next?: string) {
  void instance?.register({ redirectUri: absolute(next) })
}

/** Ends the Keycloak session, not just this app's view of it. */
export function signOut() {
  void instance?.logout({ redirectUri: window.location.origin })
}

/** Only same-site paths are accepted as a destination, so a crafted link cannot redirect elsewhere. */
function absolute(next?: string) {
  const safe = next && next.startsWith('/') && !next.startsWith('//') && !next.startsWith('/\\') ? next : '/'
  return window.location.origin + safe
}
