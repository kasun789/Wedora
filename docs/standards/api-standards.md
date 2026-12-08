# Wedora API Standards

Applies to every REST endpoint of the backend. Status: the building blocks below (`ApiPaths`, `ApiResponse`, `GlobalExceptionHandler`, validation handling, CORS, OpenAPI) are **implemented**. Endpoint examples such as `/customers` are **illustrations of the convention only**; no business endpoints exist yet.

## 1. URL and naming conventions

- Base path: `/api/v1`. Build mappings from `ApiPaths.V1`, never from string literals: `@RequestMapping(ApiPaths.V1 + "/customers")`.
- Resources are **plural nouns in kebab-case**: `/customers`, `/wedding-events`. No verbs in paths.
- Path parameters are camelCase and named after the resource: `/customers/{customerId}`.
- Nest only for true ownership, one level deep: `/weddings/{weddingId}/guests`. Prefer `/guests/{guestId}` for direct access.
- JSON properties use `camelCase`.
- Actions that are not CRUD are modelled as sub-resources or state changes (`POST /invitations/{id}/publication`), not as `/publishInvitation`.
- Health and operational endpoints live outside the versioned API: `/actuator/...`.
- Administrator-only endpoints live under `ApiPaths.ADMIN` (`/api/v1/admin/...`), which is guarded by the admin access boundary; never put admin operations elsewhere.

## 2. API versioning

URI-based: `/api/v1`. Adding fields or endpoints is **not** breaking and stays in `v1`. A breaking change (removing/renaming a field, changing meaning or types, tightening validation incompatibly) introduces `ApiPaths.V2` with new controllers, while `v1` keeps working until clients have migrated and it is deprecated in the changelog. Do not copy whole modules: share services and give each version its own controllers and DTOs.

## 3. HTTP methods

| Method | Use | Idempotent |
|---|---|---|
| `GET` | Read a resource or collection. Never changes state. | yes |
| `POST` | Create a resource (collection URL) or trigger a non-CRUD action. | no |
| `PUT` | Replace a resource completely. | yes |
| `PATCH` | Partially update a resource. | no (treat as such) |
| `DELETE` | Remove a resource. | yes |

## 4. HTTP status codes

| Code | When |
|---|---|
| `200 OK` | Successful `GET`, `PUT`, `PATCH`, or action with a body. |
| `201 Created` | Successful `POST` that creates a resource; include a `Location` header **when the created resource can be fetched at a URL** (omitted while no `GET` for it exists, e.g. `POST /admin/customers` in WED-004). |
| `204 No Content` | Successful `DELETE` or update with nothing to return (no body, no envelope). |
| `400 Bad Request` | Malformed JSON, invalid/missing parameters, validation failures. |
| `401 Unauthorized` / `403 Forbidden` | Not authenticated / not allowed (session-based, see `docs/architecture/authentication.md`). Written by the security filters as problem details; `403` is also returned for a missing/invalid CSRF token. `/api/v1/admin/**` is denied to everyone until RBAC (WED-007). Accessing another tenant's resource returns `404`, not `403`, so existence is not revealed. |
| `404 Not Found` | Unknown URL or resource (anonymous callers get `401` for anything not explicitly public). |
| `429 Too Many Requests` | Rate limit reached (failed logins); `Retry-After` header in seconds. |
| `405 Method Not Allowed` | Method not supported on the URL (`Allow` header included). |
| `409 Conflict` | State conflict, e.g. duplicate unique value, optimistic-lock failure. Implemented as `ConflictException`; the message must not echo user data (e-mail, phone). |
| `415 Unsupported Media Type` | Request content type not supported. |
| `422 Unprocessable Content` | Syntactically valid request that breaks a business rule. |
| `500 Internal Server Error` | Unexpected failure. Generic body only. |
| `503 Service Unavailable` | Dependency down (used by readiness probe). |

## 5. Success response format

Responses with a body use the envelope `ApiResponse<T>`:

```json
{
  "data": { "id": "3f2c...", "name": "Asha" },
  "meta": { "timestamp": "2026-12-07T10:00:00.123Z" }
}
```

- Controllers return `ApiResponse.of(dto)`; wrap in `ResponseEntity` only to set a status/headers (e.g. `201` + `Location`).
- Collections return `ApiResponse.ofPage(page)`: `data` is an array and `meta.page` is added (see §7).
- `204` responses have no body.
- Responses that contain a credential (e.g. a temporary password) must send `Cache-Control: no-store` and `Pragma: no-cache`.
- **Never return JPA entities.** Return DTOs (records) so the schema can evolve independently of the database.

## 6. Error response format

All errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem details with content type `application/problem+json`, produced only by `GlobalExceptionHandler`. There is no other error format.

```json
{
  "type": "about:blank",
  "title": "Validation Failed",
  "status": 400,
  "detail": "One or more request fields are invalid.",
  "instance": "/api/v1/example",
  "timestamp": "2026-12-07T10:00:00.123Z",
  "errors": [
    { "field": "email", "message": "Email must be valid." }
  ]
}
```

- `errors` appears on validation failures only. `field` is the request property or parameter name.
- **5xx responses are generic.** They return `"An unexpected error occurred. Please try again later."` plus an `errorId` (UUID). The same `errorId` is logged with the full stack trace, so support can find the cause without it ever reaching the client.
- Messages never contain stack traces, SQL, class names, configuration or credentials. Exception messages that you pass to `ResourceNotFoundException` are sent to the client, so write them for users and never include internal details.
- To add a new error type: create a small exception in `common.exception` and map it in `GlobalExceptionHandler` (use `ProblemDetail` and `handleExceptionInternal`).
- Known gap: persistence exceptions (e.g. `DataIntegrityViolationException`) currently fall through to the generic 500; map them to `409` when the first feature needs it.

## 7. Pagination, filtering and sorting

Collection endpoints are paginated by default.

- `page` – zero-based page number (default `0`).
- `size` – page size (default `20`, maximum `100`; larger values are capped).
- `sort` – `field,asc|desc`, repeatable: `?sort=createdAt,desc&sort=name,asc`. Only fields on an explicit allow-list may be sorted; others return `400`.
- Response: `data` array plus `meta.page = { number, size, totalElements, totalPages }`.
- **Filtering:** one query parameter per field using the field's camelCase name, e.g. `?status=ACTIVE`. Multiple values: comma-separated (`?status=ACTIVE,SUSPENDED`). Ranges: `<field>From` / `<field>To` inclusive (`?createdFrom=2026-01-01T00:00:00Z`). Free-text search: `q`. Unknown filter parameters are rejected with `400`, not ignored.
- Controllers accept Spring's `Pageable`; the limits above are configured in `application.yml` (`spring.data.web.pageable`).

## 8. Date and time

- Instants: ISO-8601 in UTC with `Z`, e.g. `2026-12-07T10:00:00Z` (Java `Instant`; database `timestamptz`).
- Calendar dates without time: `YYYY-MM-DD` (`LocalDate`).
- Event local times are sent as an instant plus an IANA zone name (`"timezone": "Asia/Colombo"`).
- Never send epoch numbers; `write-dates-as-timestamps` is disabled.

## 9. Request validation

Use Jakarta Bean Validation on request DTOs (records) and annotate the controller parameter with `@Valid`.

- Required strings: `@NotBlank` (not `@NotNull` alone). Optional fields are nullable and have no `@NotBlank`.
- Every string has an upper bound with `@Size(max = ...)` matching the database column. Typical limits: names 100, emails 254, free text 2000.
- Emails: `@NotBlank @Email @Size(max = 254)`; normalise (trim, lowercase) in the service, not the DTO.
- Provide human-readable `message` values: `@NotBlank(message = "Name is required.")`.
- Parameter constraints go directly on the parameter: `@RequestParam @Size(min = 2) String q`.
- Handled automatically with `400` and consistent bodies: invalid bodies, constraint violations on parameters, malformed JSON, missing parameters, type mismatches.
- Validation checks shape only. Business rules (uniqueness, state transitions) are enforced in services.

## 10. Logging

- Use SLF4J: `private static final Logger log = LoggerFactory.getLogger(MyClass.class);` and parameterised messages (`log.info("Created wedding {}", id)`), never string concatenation.
- Levels: `ERROR` – operation failed and needs attention (the global handler logs 5xx with stack trace and `errorId`); `WARN` – recoverable anomaly worth noticing; `INFO` – significant business events (account provisioned, invitation published); `DEBUG` – developer diagnostics, off in production.
- **Never log** passwords, tokens, temporary credentials, password hashes, full request bodies, or personal data beyond identifiers. Log IDs, not names, e-mails or phone numbers.
- Log an exception **once**, where it is handled (the global handler). Do not log-and-rethrow.
- Log levels per profile: `dev` → `com.wedora=DEBUG`; `test` → defaults; `prod` → `com.wedora=INFO`, frameworks `WARN`. Logs go to stdout; no external logging platform is configured.

## 11. CORS

- Allowed origins come from `wedora.cors.allowed-origins`, which is the single source for both the REST API and Actuator.
  - `dev`: `http://localhost:5173`, `http://localhost:5174` (fixed in `application-dev.yml`).
  - `prod`: environment variable `CORS_ALLOWED_ORIGINS`, comma-separated, e.g. `https://app.wedora.lk,https://admin.wedora.lk`. It is required; startup fails if it is missing, and wildcards (`*`) are rejected.
- REST API (`/api/**`): methods `GET, POST, PUT, PATCH, DELETE, OPTIONS`; headers `Content-Type, Accept, X-XSRF-TOKEN`; credentials **enabled** (the session cookie) for the explicit origins only; `Retry-After` exposed; preflight cached for 1 hour. One `CorsPolicy` feeds both the Spring Security CORS filter and the MVC mapping.
- Actuator has its own CORS support (it does not use the MVC configuration). It is configured in `application.yml` from the same property, `GET` only, so the frontend can read `/actuator/health`.
- Requests from other origins receive `403`.

## 11a. Authentication and CSRF

Authentication is a server-side session in an HttpOnly cookie. Every `POST`/`PUT`/`PATCH`/`DELETE` must carry the CSRF token in
`X-XSRF-TOKEN` (obtain it from `GET /api/v1/auth/csrf`); requests need credentials (`withCredentials`). New endpoints are
**denied by default** and must be opened explicitly in `SecurityConfig`. Controllers read the caller from the security context
(`@AuthenticationPrincipal AuthenticatedUser`), never from a parameter, header or body field.

## 12. Health endpoints

| Endpoint | Purpose |
|---|---|
| `/actuator/health` | Overall status (includes the database). Status only, no details. |
| `/actuator/health/liveness` | Is the process alive? Never depends on the database. Used by orchestrators to decide on restarts. |
| `/actuator/health/readiness` | Can it serve traffic? Includes the database; returns `503` while the database is unreachable. Used by load balancers. |

Only `health` is exposed by Actuator. Environment, beans, configuration properties, mappings and other endpoints are not exposed and return `404`.

## 13. API documentation

OpenAPI 3 via springdoc, configured centrally in `OpenApiConfig` (title *Wedora API*, version *1.0*). It documents the problem-details schema, shared error responses (`#/components/responses/BadRequest`, `NotFound`, ...) and the health endpoints.

| Profile | OpenAPI JSON | Swagger UI |
|---|---|---|
| `dev` (default) | `http://localhost:8080/v3/api-docs` | `http://localhost:8080/swagger-ui/index.html` |
| `test` | enabled | enabled |
| `prod` | **disabled** | **disabled** |

Reference the shared error responses on endpoints: `@ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest")`. Every `/api/**` operation automatically documents the generic `500`. Do not add endpoints just to populate the documentation.

## 14. Testing conventions

- **Controller tests:** `@WebMvcTest(MyController.class)` + `MockMvc`, `@ActiveProfiles("test")`, Mockito (`@MockitoBean`) for services. Assert status, content type, the `data`/`meta` envelope or problem-details members (`title`, `detail`, `instance`, `errors`).
- **Every endpoint** is covered for: success, validation failure, not found, and (where relevant) malformed JSON. Assert that 5xx bodies leak nothing.
- **Integration tests:** `@SpringBootTest` with Testcontainers PostgreSQL for anything touching the database (see `DatabaseMigrationTests`). They need Docker and skip themselves without it.
- **Reference tests:** `ApiStandardsWebMvcTests` shows the expected assertions for envelope, errors, validation, CORS; `ActuatorAndOpenApiTests` covers health, Actuator exposure and OpenAPI; `ProductionProfileTests` verifies production settings.
- Test-only controllers live in test sources (nested `@TestConfiguration`), never in `src/main`.
- Tests must not rely on development data or a developer's `.env`.
