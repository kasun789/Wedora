# Authentication (WED-005)

Customer login, current-user lookup and logout, using Spring Security with **server-side sessions**.
Status: implemented. Not implemented here: first-login password change (WED-006), role-based access control (WED-007),
administrator authentication, password reset, registration.

## Decision: server-side session, not tokens

The browser app and the API are deployed same-site (for example `app.example.com` and `api.example.com`; `localhost:5173`
and `localhost:8080` in development). A session cookie fits this best:

- the browser holds only an opaque, **HttpOnly** session id, so scripts (and therefore XSS) cannot read it;
- logout and suspension are meaningful, because the server owns the session and can end it;
- no JWT signing keys, refresh-token rotation or revocation lists are needed.

Nothing is stored in `localStorage` or `sessionStorage`. Sessions live in the application's memory (Tomcat), which is enough
for a single instance. **Limits:** sessions are lost when the application restarts, and cannot be shared between several
instances. Moving to shared sessions (for example Spring Session with JDBC) is a configuration-level change if the
deployment ever needs it. Concurrent sessions per user are allowed, because a couple shares one account.

## Endpoints

| Method and path | Purpose | Success | Errors |
|---|---|---|---|
| `GET /api/v1/auth/csrf` | Returns `{headerName, token}` for the CSRF header | `200` | – |
| `POST /api/v1/auth/login` | Authenticates, starts a session | `200` | `400` validation / malformed, `401` generic failure, `403` CSRF, `429` throttled |
| `GET /api/v1/auth/me` | Current user from the session | `200` | `401` |
| `POST /api/v1/auth/logout` | Ends the session (idempotent) | `204` | `403` CSRF |

Login request: `{"email": "customer@example.com", "password": "..."}` (the login identifier is the e-mail address,
case-insensitive).

Login and `/me` response (`ApiResponse` envelope; never contains a password or hash):

```json
{
  "data": {
    "userId": "…", "customerId": "…", "email": "customer@example.com", "fullName": "Sample Customer",
    "accountStatus": "ACTIVE", "mustChangePassword": false
  },
  "meta": { "timestamp": "2026-12-07T10:00:00.123Z" }
}
```

`customerId` is the user's own tenant, taken from the authenticated account. No endpoint accepts a user or tenant id to
decide who the caller is.

Failure (identical for unknown e-mail, wrong password, inactive user, suspended customer, non-customer account):

```json
{ "type": "about:blank", "title": "Unauthorized", "status": 401, "detail": "Invalid email or password.",
  "instance": "/api/v1/auth/login", "timestamp": "…" }
```

## Authentication flow

1. The request is validated (`400` on missing fields; the password is limited to 128 characters).
2. The login throttle is consulted (see below).
3. `CustomerAuthenticationProvider` (Spring's `DaoAuthenticationProvider`) loads the account through
   `CustomerUserDetailsService`, verifies the password with the application's single `PasswordEncoder` (delegating BCrypt)
   and **only then** checks the account state. Checking state first would let ineligible accounts answer faster than others
   and reveal that they exist. For unknown e-mails Spring hashes a dummy password to keep timing similar.
4. An account is eligible when `users.is_active`, role `CUSTOMER`, it belongs to a tenant and `tenants.status = ACTIVE`.
5. On success: `users.last_login_at` is updated, the session id is **changed** (session-fixation protection), the CSRF token
   is rotated and the security context is stored in the session.
6. Infrastructure failures (for example the database is down) are not reported as bad credentials; they become a generic `500`.

Temporary credentials: WED-004 stores no expiry for temporary passwords (only `temporary_password_issued_at`), so none is
enforced. Add the rule at the authentication provider when it is decided.

## Temporary-password restriction

A user with `must_change_password = true` can log in, and the response says `mustChangePassword: true`, but the session holds
only the authority `PASSWORD_CHANGE_REQUIRED`. Ordinary customer endpoints (`/api/v1/**` other than the auth endpoints)
require `ROLE_CUSTOMER` and answer `403` to such a session. WED-006 will add the password-change endpoint (open to this
authority), which removes the restriction by issuing the normal authority afterwards.

## Cookies and sessions

| Setting | Value | Where |
|---|---|---|
| Session cookie name | `WEDORA_SESSION` | `server.servlet.session.cookie.name` |
| `HttpOnly` | yes | `...cookie.http-only` |
| `SameSite` | `Lax` | `...cookie.same-site` |
| `Secure` | **prod: yes**; dev/test: no (plain http on localhost) | `application-prod.yml` |
| Idle timeout | 30 minutes | `server.servlet.session.timeout` |
| Absolute lifetime | none yet (idle timeout only) | – |
| Session id tracking | cookie only (never in URLs) | `...tracking-modes` |
| Fixation protection | session id changed at login | `AuthenticatedSessionManager` |

`SameSite=Lax` requires the frontend and API to share a registrable domain (same site). A cross-site deployment would need
`SameSite=None; Secure` and a fresh review of CSRF protection.

## CSRF

CSRF protection is **enabled** for every state-changing request, including login and logout. The permanently denied
`/api/v1/admin/**` boundary is exempt while admin authorization is unavailable, so CSRF does not mask its `401`/`403`
authorization responses.

- The backend sets an `XSRF-TOKEN` cookie (HttpOnly, `SameSite=Lax`, `Secure` in prod) and validates the request header
  `X-XSRF-TOKEN` against it.
- Because the cookie is HttpOnly, the frontend obtains the value to send from `GET /api/v1/auth/csrf` (readable only by an
  allowed CORS origin) – this also works when the app and API are on different sub-domains.
- The token is rotated at login and cleared at logout: fetch it again after both.
- CSRF failures return `403` with detail "Invalid or missing CSRF token.". For other protected endpoints CSRF is checked
  before authentication, so an anonymous state-changing request without a token gets `403`, not `401`.

## CORS

Credentialed requests are allowed (`Access-Control-Allow-Credentials: true`) **only** for the explicit origins in
`wedora.cors.allowed-origins`; wildcards are rejected at startup. Allowed headers: `Content-Type`, `Accept`,
`X-XSRF-TOKEN`. One `CorsPolicy` feeds both the Spring Security CORS filter (which also covers logout) and the MVC mapping.

## Authorisation rules (deny by default)

| Request | Rule |
|---|---|
| `/actuator/health/**`, Swagger/OpenAPI (dev/test only), `/error` | public |
| `GET /api/v1/auth/csrf`, `POST /api/v1/auth/login` | public |
| `GET /api/v1/auth/me` | any authenticated session |
| `POST /api/v1/auth/logout` | handled by the logout filter; works with or without a session |
| `/api/v1/admin/**` | denied to everyone (`401` anonymous, `403` logged in) until administrator authentication and RBAC (WED-007) |
| other `/api/v1/**` | role `CUSTOMER` (not `PASSWORD_CHANGE_REQUIRED`) |
| anything else | denied |

The WED-004 `AdminAccessInterceptor` remains as a second layer; WED-007 replaces the `/api/v1/admin/**` rule with an
ADMIN-role rule.

## Login throttling

A lightweight in-memory limiter, no external service: failures are counted in a 15-minute sliding window, **5 per
(e-mail, client address)** and **20 per e-mail** (`wedora.security.login.*`). Beyond the limit the API answers `429` with
`Retry-After`, even for the correct password. Unknown e-mails count like known ones. Limits: per application instance,
reset on restart, and the client address is `getRemoteAddr()`, so behind a reverse proxy the server must be configured to
honour forwarded headers (`server.forward-headers-strategy`) for per-client limits to be meaningful.

## Known limitations

- Suspending a customer or deactivating a user does **not** end sessions that already exist; they expire after 30 idle
  minutes. Terminating them needs a session registry (planned with the admin account-management work).
- No absolute session lifetime, no "remember me".
- WED-006 must keep `mustChangePassword` in the session in step when the password changes (re-issue the authentication).

## Frontend integration

- Send every request with credentials (`withCredentials: true` in Axios); the shared `apiClient` already does.
- Before the first state-changing call, `GET /api/v1/auth/csrf`, then send the token in the returned `headerName`; refresh it
  after login and logout. `apiClient` and `authService` (`login`, `fetchCurrentUser`, `logout`) implement this; no UI exists yet.
- Never store the session id or CSRF token in `localStorage`/`sessionStorage` (the session cookie is not readable by script anyway).
- Treat `401` as "not logged in" and `mustChangePassword: true` as "show only the change-password screen".
- Use the same site for app and API, and an HTTPS origin in production.
