import { apiClient, clearCsrfToken } from './apiClient'
import type { ApiEnvelope, AuthenticatedUser } from '../types/auth'

export async function login(email: string, password: string): Promise<AuthenticatedUser> {
  const response = await apiClient.post<ApiEnvelope<AuthenticatedUser>>('/auth/login', { email, password })
  clearCsrfToken() // the backend rotates the CSRF token when a session starts
  return response.data.data
}

/** Resolves to the current user, or throws an Axios error with status 401 when nobody is logged in. */
export async function fetchCurrentUser(): Promise<AuthenticatedUser> {
  const response = await apiClient.get<ApiEnvelope<AuthenticatedUser>>('/auth/me')
  return response.data.data
}

export async function logout(): Promise<void> {
  await apiClient.post('/auth/logout')
  clearCsrfToken()
}
