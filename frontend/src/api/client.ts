import axios, { AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'

/**
 * HTTP client for the TaskFlow API. Access tokens are issued by Keycloak and never stored by the app:
 * the provider registered here hands out the current one and renews it shortly before it expires. On a 401
 * the client renews once and retries; if that is refused too, the session is over.
 */

/** @param forceRenewal ask Keycloak for a new token even though the current one has not expired */
type TokenProvider = (forceRenewal?: boolean) => Promise<string | null>

let tokenProvider: TokenProvider = async () => null
let sessionExpiredHandler: (() => void) | null = null

export function setTokenProvider(provider: TokenProvider) {
  tokenProvider = provider
}

/** The token to present right now, renewed if it is about to expire; null when signed out. */
export function accessToken(forceRenewal = false) {
  return tokenProvider(forceRenewal)
}

export function onSessionExpired(handler: () => void) {
  sessionExpiredHandler = handler
}

/** Ends the browser session when the server no longer accepts it (e.g. the account was deactivated). */
export function expireSession() {
  sessionExpiredHandler?.()
}

/** Error with a user-friendly message; raw technical details are never shown (claude.md §37). */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: Record<string, string>
  readonly requestId?: string

  constructor(status: number, code: string, message: string, fieldErrors: Record<string, string> = {}, requestId?: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
    this.requestId = requestId
  }

  get isNetworkError() {
    return this.status === 0
  }
}

interface ProblemBody {
  detail?: string
  code?: string
  fieldErrors?: Record<string, string>
  requestId?: string
}

function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) return error
  if (axios.isAxiosError(error)) {
    if (!error.response) {
      return new ApiError(0, 'NETWORK_ERROR', "Can't reach TaskFlow. Check your connection and try again.")
    }
    const body = (error.response.data ?? {}) as ProblemBody
    const status = error.response.status
    const fallback =
      status >= 500 ? 'Something went wrong on our side. Please try again.' : 'The request could not be completed.'
    return new ApiError(status, body.code ?? 'ERROR', body.detail ?? fallback, body.fieldErrors ?? {}, body.requestId)
  }
  return new ApiError(0, 'UNKNOWN', 'Something unexpected happened. Please try again.')
}

const baseConfig: AxiosRequestConfig = {
  baseURL: '/api',
  headers: { 'Content-Type': 'application/json' },
  timeout: 20_000,
}

/** For the few calls made before anyone is signed in, such as reading the sign-in settings. */
export const authHttp = axios.create(baseConfig)

export const http = axios.create(baseConfig)

http.interceptors.request.use(async (config) => {
  const token = await accessToken()
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

type RetriableConfig = InternalAxiosRequestConfig & { _retried?: boolean }

http.interceptors.response.use(
  (response) => response,
  async (error: AxiosError) => {
    const original = error.config as RetriableConfig | undefined
    if (error.response?.status === 401 && original) {
      if (!original._retried) {
        original._retried = true
        const token = await accessToken(true)
        if (token) {
          original.headers.Authorization = `Bearer ${token}`
          return http(original)
        }
      }
      // No token could be obtained, or a freshly issued one was refused as well: the session is over.
      sessionExpiredHandler?.()
    }
    return Promise.reject(toApiError(error))
  },
)

authHttp.interceptors.response.use(
  (response) => response,
  (error) => Promise.reject(toApiError(error)),
)
