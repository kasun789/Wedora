# Authentication (WED-005)

Customer login, current-user lookup and logout, using Spring Security with **server-side sessions**.
Status: implemented (login/logout WED-005, first-login password change WED-006). Not implemented here: role-based access control (WED-007),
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
| `POST /api/v1/auth/change-password` | Changes the caller's own password (first-login change or voluntary) | `200` | `400` validation / wrong current password, `401`, `403` CSRF, `409` concurrent change, `429` throttled |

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
require `ROLE_CUSTOMER` and answer `403` to such a session. The only ordinary exceptions are `GET /auth/me`, logout and
`POST /auth/change-password`, which are open to both authorities. A successful password change removes the restriction
(see below). The restriction is enforced by Spring Security's authorisation rules in `SecurityConfig`, so it applies to
every current and future `/api/v1/**` endpoint without any per-endpoint code or frontend cooperation.

## Changing the password (WED-006)

`POST /api/v1/auth/change-password` (CSRF header required, session required):

```json
{ "currentPassword": "…", "newPassword": "…", "confirmPassword": "…" }
```

Success `200` returns the refreshed user (`mustChangePassword: false`, no secrets):

```json
{ "data": { "userId": "…", "customerId": "…", "email": "…", "fullName": "…", "accountStatus": "ACTIVE",
            "mustChangePassword": false }, "meta": { "timestamp": "…" } }
```

Workflow: the customer logs in with the temporary password (restricted session) → calls this endpoint → keeps using the
**same session**, now with normal access. Steps inside `PasswordChangeService` (one transaction):

1. The caller is the authenticated principal from the security context. The request has no user or tenant field, and any
   such extra field is ignored.
2. Throttle check (shared with login, see below), then the new password is checked against the policy and against the
   confirmation.
3. The current password is verified with the application's `PasswordEncoder`; the new password must differ from it.
4. The new password is hashed (delegating BCrypt) and stored with a **compare-and-set** on the verified hash
   (`UPDATE … WHERE password_hash = <verified hash>`), together with `must_change_password = false`,
   `password_changed_at = now()` and `temporary_password_issued_at = NULL`. A concurrent change makes the second request fail
   with `409` instead of being silently overwritten.

Voluntary change: a customer that is not restricted may also use the endpoint (the current password is still required).

### Session behaviour after the change

- The authenticated state is **replaced** in the existing session with the normal authority (`ROLE_CUSTOMER`), so there is no
  stale first-login state and no new login is needed.
- The session id changes (session-fixation protection) and the CSRF token is rotated: fetch a new one with `GET /auth/csrf`.
- **All other sessions of the same customer are expired** (tracked by a `SessionRegistry`); their next request gets `401`
  ("The session has ended. Please log in again."). Sessions of other customers are untouched.
- The old password stops working immediately; the temporary password cannot be reused.

### Password policy

Configured under `wedora.security.password.*` in `application.yml`:

| Rule | Default | Property |
|---|---|---|
| Minimum length | 12 characters | `min-length` |
| Maximum length | 128 characters | `max-length` |
| Maximum size when encoded | 72 UTF-8 bytes | `max-bytes` |
| Blank / whitespace-only | rejected | – |
| Equal to the current password | rejected | – |
| Confirmation must match | yes | – |
| Well-known passwords (`password-blocklist.txt`, case-insensitive) | rejected | `reject-common-passwords` |

There are no composition rules (upper-case, digits, symbols). **Note on the maximum:** BCrypt only uses the first 72 bytes of
a password; anything longer would be silently ignored. The policy therefore rejects input above `max-bytes` instead of
truncating it, which means that in practice passwords are limited to 72 bytes (72 ASCII characters) even though
`max-length` is 128. Raising `max-bytes` is only meaningful after changing the hashing algorithm.

### Error responses (all RFC 9457 problem details)

| Situation | Status | Detail / field |
|---|---|---|
| Missing field, blank or whitespace-only value | `400` | `errors[]` with the field (`currentPassword`, `newPassword`, `confirmPassword`) |
| New password too short / too long / too common | `400` | `errors[]` on `newPassword` |
| Confirmation does not match | `400` | `errors[]` on `confirmPassword` |
| Wrong current password | `400` | `errors[]` on `currentPassword`: "Current password is incorrect." (counts towards throttling) |
| New equals current password | `400` | `errors[]` on `newPassword` |
| No session / session ended or expired | `401` | "Authentication is required." / "The session has ended. Please log in again." |
| Missing or invalid CSRF token | `403` | "Invalid or missing CSRF token." |
| Password changed concurrently | `409` | "The password was changed by another request. Please try again." |
| Too many wrong current passwords | `429` | `Retry-After` header |

Messages never contain a password or hash. A wrong *current* password is reported as `400` (not `401`) because the
caller is authenticated; `401` always means "no valid session".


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

CSRF protection is **enabled** for every state-changing request, including login and logout.

- The backend sets an `XSRF-TOKEN` cookie (HttpOnly, `SameSite=Lax`, `Secure` in prod) and validates the request header
  `X-XSRF-TOKEN` against it.
- Because the cookie is HttpOnly, the frontend obtains the value to send from `GET /api/v1/auth/csrf` (readable only by an
  allowed CORS origin) – this also works when the app and API are on different sub-domains.
- The token is rotated at login and cleared at logout: fetch it again after both.
- Failures return `403` with detail "Invalid or missing CSRF token.". For protected endpoints CSRF is checked before
  authentication, so an anonymous state-changing request without a token gets `403`, not `401`.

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

A lightweight in-memory limiter, no external service (also used for wrong *current* passwords on the password-change
endpoint, so a stolen session cannot be used to guess the password): failures are counted in a 15-minute sliding window, **5 per
(e-mail, client address)** and **20 per e-mail** (`wedora.security.login.*`). Beyond the limit the API answers `429` with
`Retry-After`, even for the correct password. Unknown e-mails count like known ones. Limits: per application instance,
reset on restart, and the client address is `getRemoteAddr()`, so behind a reverse proxy the server must be configured to
honour forwarded headers (`server.forward-headers-strategy`) for per-client limits to be meaningful.

## Known limitations

- Suspending a customer or deactivating a user does **not** end sessions that already exist; they expire after 30 idle
  minutes. Terminating them needs a session registry (planned with the admin account-management work).
- No absolute session lifetime, no "remember me".
- The in-session `mustChangePassword` flag only changes through the password-change endpoint. If an administrator forces a new
  temporary password later (not implemented), existing sessions must be expired at the same time.

## Frontend integration

- Send every request with credentials (`withCredentials: true` in Axios); the shared `apiClient` already does.
- Before the first state-changing call, `GET /api/v1/auth/csrf`, then send the token in the returned `headerName`; refresh it
  after login and logout. `apiClient` and `authService` (`login`, `fetchCurrentUser`, `logout`) implement this; no UI exists yet.
- Never store the session id or CSRF token in `localStorage`/`sessionStorage` (the session cookie is not readable by script anyway).
- Treat `401` as "not logged in" and `mustChangePassword: true` as "show only the change-password screen".
- Use the same site for app and API, and an HTTPS origin in production.
