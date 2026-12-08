# Wedora Backend Development Standards

## 1. Package organisation

```
com.wedora
├── WedoraApplication
├── common/                 Cross-cutting building blocks used by all modules
│   ├── api/                ApiPaths, ApiResponse, ApiFieldError
│   └── exception/          GlobalExceptionHandler, shared exception types
├── config/                 Technical configuration only (CORS, OpenAPI, ...)
└── modules/
    └── <module>/           e.g. wedding, guest (created by the ticket that needs it)
        ├── controller/     REST controllers
        ├── dto/            Request/response records
        ├── service/        Business logic and transactions
        ├── repository/     Spring Data repositories
        └── entity/         JPA entities
```

`common` and `config` never depend on `modules`. Business code never lives in `config`.

## 2. Modular monolith rules

- A module owns its entities, tables, repositories and services.
- Other modules talk to it **only through its public service interface and DTOs**, never its repositories or entities.
- Modules reference each other's data by ID (foreign key), not by JPA relationships across module boundaries.
- No cyclic dependencies between modules; if two modules need each other, extract the shared concept or use an application event.
- New module = new package under `modules`, its Flyway migration(s), and its tests, in the same ticket.

## 3. Layer responsibilities

**Controller** – HTTP only: map URL/method, bind and validate input (`@Valid`), call one service method, translate the result into `ApiResponse` and status. No business logic, no repository access, no entities in signatures, no transaction handling, no try/catch for ordinary errors (the global handler does that).

**Service** – business rules, orchestration, authorisation/tenant checks (future), mapping between entities and DTOs, transaction boundaries. Throws domain/common exceptions (`ResourceNotFoundException`, ...). Knows nothing about HTTP.

**Repository** – persistence only: Spring Data interfaces and queries. No business rules. Tenant-owned queries must be tenant-scoped (see `database-design.md`).

**Entity** – persistence model. Never exposed through the API.

## 3a. DTO conventions

- Java `record`s named for their purpose: `CreateCustomerRequest`, `CustomerResponse`. Separate request and response types; never reuse one for both.
- Requests carry validation annotations (see `api-standards.md` §9) and only the fields a client may set (no `id`, `tenantId`, audit fields, roles) – this prevents mass-assignment.
- Mapping is explicit (small mapper methods or a mapper class in the module); no reflection-based "copy properties".
- Responses never include password hashes, internal flags or other tenants' data.

## 4. Exception handling

- Throw exceptions; do not return error codes or `null`.
- Use existing types (`ResourceNotFoundException`) or add a small one in `common.exception` and map it in `GlobalExceptionHandler`.
- Never catch `Exception` to swallow it. Catch only what you can handle, and rethrow with context otherwise.
- Controllers and services do not log-and-rethrow; the global handler logs once.
- Exception messages that reach clients must be safe to show.

## 5. Dependency injection

- **Constructor injection only**; fields `private final`. No `@Autowired` on fields or setters.
- Depend on interfaces where there are (or will realistically be) several implementations, or to define a module's public API; otherwise a concrete class is fine. Avoid interfaces that have exactly one implementation purely by habit.
- Configuration values are read with typed `@ConfigurationProperties` records, not scattered `@Value` strings (see `CorsProperties`).

## 6. Transactions

- Declare `@Transactional` on **service** methods (class-level `@Transactional(readOnly = true)` with `@Transactional` on writing methods is a good default). Not on controllers or repositories.
- One service method = one business operation = one transaction. Keep transactions short; no remote calls or file I/O inside them.
- `spring.jpa.open-in-view` is disabled: map to DTOs inside the transaction; lazy loading in controllers will fail by design.
- Schema changes happen only through Flyway migrations (`database-design.md` §6).

## 7. Testing expectations

- Every new endpoint: controller tests per `api-standards.md` §14.
- Services with logic: plain unit tests with Mockito; no Spring context.
- Repositories and migrations: integration tests against PostgreSQL via Testcontainers.
- A bug fix starts with a failing test.
- Tests are independent and order-agnostic; no reliance on dev data, real credentials or a `.env` file.
- Build must pass with `mvn verify`; Docker-dependent tests skip themselves without Docker and must be run in CI.

## 8. Security considerations

(Authentication and authorisation are not implemented yet; these rules apply from the first feature.)

- Never log or return secrets, tokens, passwords or hashes. Never commit credentials; configuration comes from environment variables.
- Validate all input at the boundary; use parameterised queries only (Spring Data/JPA; no SQL string concatenation).
- Return DTOs, never entities. Do not echo internal exception details (see `api-standards.md` §6).
- Tenant isolation is **not** automatic: every query on tenant-owned data must be filtered by the tenant of the authenticated user, and the tenant must never come from request input. Cross-tenant access returns `404`.
- Keep production configuration minimal: Swagger/OpenAPI off, only the health Actuator endpoint exposed, explicit CORS origins (no wildcards), no development settings in `application-prod.yml`.
- Customers cannot self-register; account creation is an admin-only use case (`POST /api/v1/admin/customers`, WED-004).
- **Deny by default:** `SecurityConfig` opens only what is listed; every other path is refused. `/api/v1/admin/**` is denied to everyone until RBAC (WED-007). Never add a bypass, development shortcut or hardcoded administrator.
- **Identity and tenant come from the security context** (`@AuthenticationPrincipal AuthenticatedUser`), never from request parameters, headers or bodies. Every tenant-owned query must be filtered by the principal's `tenantId`.
- **Authentication failures are generic:** the same status, message and (as far as practical) timing for unknown account, wrong password and ineligible account; check account state *after* the password.
- **Sessions and CSRF:** do not disable CSRF, do not put tokens or session ids in `localStorage`, and do not log them. Changing the authentication state (login, password change) must change the session id.
- **Tests that need no security** (`@WebMvcTest` of a single controller) exclude the security auto-configuration explicitly; anything about security uses the full context with the real filter chain.
- **Passwords:** only ever stored as a hash from the injected `PasswordEncoder` (delegating BCrypt). Generate secrets with `SecureRandom`. A credential may appear in one HTTP response where the workflow requires it, with `Cache-Control: no-store`; it must never be logged, stored in plain text, or placed in exception messages, and DTOs holding secrets must override `toString()`.
- **Uniqueness** is enforced by database constraints; a pre-check in the service is only a fast path. Translate the specific constraint violation to `ConflictException`.
- Keep dependencies few and current; add a dependency only with a clear need.
