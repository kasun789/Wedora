/** Response envelope used by the backend for successful calls. */
export interface ApiEnvelope<T> {
  data: T
  meta: { timestamp: string }
}

export interface AuthenticatedUser {
  userId: string
  customerId: string
  email: string
  fullName: string
  accountStatus: string
  /** When true the session may only be used to change the temporary password (WED-006). */
  mustChangePassword: boolean
}

export interface CsrfToken {
  headerName: string
  token: string
}
