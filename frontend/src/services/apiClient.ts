import axios from 'axios'
import type { ApiEnvelope, CsrfToken } from '../types/auth'

const DEFAULT_API_BASE_URL = 'http://localhost:8080/api/v1'

export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL || DEFAULT_API_BASE_URL

const SAFE_METHODS = ['get', 'head', 'options']

/**
 * Shared Axios instance for all business API calls (`/api/v1/...`).
 * Authentication uses an HttpOnly session cookie, so requests must be credentialed. Nothing secret is ever kept
 * in localStorage/sessionStorage; the CSRF token below lives only in memory.
 */
export const apiClient = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10_000,
  withCredentials: true,
  headers: { 'Content-Type': 'application/json' },
})

let csrfToken: CsrfToken | null = null

/** Forget the cached CSRF token. Call after login and logout, because the backend rotates it. */
export function clearCsrfToken(): void {
  csrfToken = null
}

async function loadCsrfToken(): Promise<CsrfToken> {
  // Plain axios call (not apiClient) so the interceptor below cannot recurse.
  const response = await axios.get<ApiEnvelope<CsrfToken>>(`${API_BASE_URL}/auth/csrf`, {
    withCredentials: true,
    timeout: 10_000,
  })
  csrfToken = response.data.data
  return csrfToken
}

apiClient.interceptors.request.use(async (config) => {
  const method = (config.method ?? 'get').toLowerCase()
  if (!SAFE_METHODS.includes(method)) {
    const csrf = csrfToken ?? (await loadCsrfToken())
    config.headers.set(csrf.headerName, csrf.token)
  }
  return config
})
