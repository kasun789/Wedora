# Wedora

Wedora is a multi-tenant digital wedding invitation SaaS platform, initially targeting the Sri Lankan market. Couples will customise predefined invitation templates, share a public invitation page and manage guests and RSVPs.

> **Status: foundation (WED-001), database migrations (WED-002), API/configuration standards (WED-003), admin-managed customer account creation (WED-004) and customer login/logout (WED-005) and first-login password change (WED-006).** Customer accounts are never self-registered; administrators provision them (the admin API stays locked until administrator authentication/RBAC, WED-007). The first-login password change is WED-006.

## Technology stack

| Layer    | Technology |
|----------|------------|
| Frontend | React, TypeScript (strict), Vite, Tailwind CSS 4, React Router, Axios |
| Backend  | Java 21, Spring Boot 3.5 (Web, Data JPA, Validation, Actuator), Flyway, Maven |
| Database | PostgreSQL 16 via Docker Compose |
| CI       | GitHub Actions (`.github/workflows/ci.yml`) |

## Repository structure

```
wedora/
├── frontend/            React + Vite app (src/: components, layouts, pages, routes, services, hooks, types, utils)
├── backend/             Spring Boot app (com.wedora: common, config, modules)
├── deployment/          docker-compose.yml (PostgreSQL)
├── docs/architecture/   Architecture documentation
├── .github/workflows/   CI
├── .env.example         Environment template
└── README.md
```

## Prerequisites

- Java 21 (JDK)
- Maven 3.9+
- Node.js 20+ (22 recommended) and npm
- Docker with Docker Compose v2
- Git

## Local development setup

### 1. Environment configuration

```bash
cp .env.example .env
# edit .env and set POSTGRES_PASSWORD to a real value
```

| Variable | Used by | Purpose |
|----------|---------|---------|
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | Docker, backend | Database name and credentials, **required** (backend uses user/password; Docker also uses the db name) |
| `POSTGRES_PORT` | Docker | Host port bound to `127.0.0.1` (default 5432) |
| `DATABASE_URL` | backend | JDBC URL, **required** (e.g. `jdbc:postgresql://localhost:5432/wedora`) |
| `SERVER_PORT` | backend | HTTP port (default 8080) |
| `SPRING_PROFILES_ACTIVE` | backend | `dev` (default if unset), `test`, or `prod`. **Production must set `prod`.** |
| `CORS_ALLOWED_ORIGINS` | backend (prod only) | **Required in prod**: comma-separated explicit frontend origins, no wildcards. Ignored in dev, which allows `http://localhost:5173` and `:5174` |
| `VITE_API_BASE_URL` | frontend | Backend API base URL (default `http://localhost:8080/api/v1`) |

The backend loads `../.env` automatically when started from `backend/`; real environment variables take precedence. `.env` is git-ignored, only `.env.example` is committed. Keep `POSTGRES_PORT`, `POSTGRES_DB` and the host/port/name inside `DATABASE_URL` in sync. If a required database variable is missing, the backend stops at startup with `Could not resolve placeholder '<NAME>'` and Docker Compose reports `<NAME> is required`.

### 2. Start PostgreSQL

From the repository root:

```bash
docker compose --env-file .env -f deployment/docker-compose.yml up -d
docker compose --env-file .env -f deployment/docker-compose.yml ps   # should show "healthy"
```

Data persists in the named volume `wedora_postgres_data`. Stop with `docker compose --env-file .env -f deployment/docker-compose.yml down`; this keeps the data.

### 3. Start the backend

```bash
cd backend
mvn spring-boot:run
```

### 4. Start the frontend

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173
```

The home page shows a status badge that calls the backend health endpoint.

## Build and test

```bash
# Backend
cd backend && mvn verify

# Frontend (TypeScript check + production build)
cd frontend && npm run build
```

Backend tests: `WedoraApplicationTests`, `DatabaseConfigurationTests`, and the API/configuration tests (`ApiStandardsWebMvcTests`, `ActuatorAndOpenApiTests`, `ProductionProfileTests`, `ProfileDefaultsTests`, `ApiResponseTests`, `CorsPropertiesTests`) need no database. `DatabaseMigrationTests` and `CustomerAccountIntegrationTests` and `AuthenticationIntegrationTests` start a real PostgreSQL 16 with Testcontainers and **require a running Docker daemon**; they are reported as skipped when Docker is not available. Customer-account unit and controller tests (`CustomerAccountServiceTests`, `TemporaryPasswordGeneratorTests`, `CreateCustomerRequestValidationTests`, `AdminCustomerControllerTests`, `AdminAccessDefaultDenyTests`) need no database. Authentication tests that need no database: `CustomerAuthenticationServiceTests`, `LoginThrottleTests`, `AuthenticationFlowTests` (real security filter chain, mocked account lookup) and `AuthSessionCookieTests` (real embedded server, checks cookie attributes and session-id change). First-login password change: `PasswordPolicyTests`, `PasswordChangeServiceTests` and `PasswordChangeFlowTests` need no database; `PasswordChangeIntegrationTests` needs Docker.

## Database

PostgreSQL 16 is the system of record, shared by all tenants (shared schema, `tenant_id` discriminator). **Implemented tables: `tenants` and `users`** (migration `V1__create_tenants_and_users.sql`); the rest of the planned model, conventions and multi-tenant strategy are in [`docs/architecture/database-design.md`](docs/architecture/database-design.md).

### Migrations (Flyway)

- The schema is changed **only** through Flyway migrations in `backend/src/main/resources/db/migration/`. Hibernate runs with `ddl-auto: validate` and never changes the schema.
- Migrations run **automatically when the backend starts** (start PostgreSQL first, then `mvn spring-boot:run`). There is no separate migrate command.
- Validation is always on: if an already-applied migration is edited or missing, the backend refuses to start. `flyway clean` is disabled.

**Create a migration**

1. Create `backend/src/main/resources/db/migration/V<next number>__<description>.sql`, e.g. `V1__create_tenants.sql` (two underscores, snake_case description, next sequential number).
2. Follow the naming conventions in `database-design.md` (explicit constraint/index names, `timestamptz`, etc.).
3. Run the backend (or `mvn verify` with Docker running) to apply and test it.
4. Commit the file. **Never edit a migration that has been applied or merged**; add a new one.

**Check migration status** (after the backend has applied migrations at least once)

```bash
docker exec wedora-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank;"'
```

The backend log also lists Flyway's actions at startup. If `flyway_schema_history` does not exist, no migration has been applied yet (the backend has not started against this database).

### Back up and reset the local development database

Back up first:

```bash
docker exec wedora-postgres sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' > wedora_backup.sql
```

To start over with an empty database, **stop the backend**, then drop and recreate the database inside the running container. This keeps the Docker volume and the container's other data untouched:

```bash
docker exec wedora-postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres -c "DROP DATABASE \"$POSTGRES_DB\" WITH (FORCE)" -c "CREATE DATABASE \"$POSTGRES_DB\""'
```

Restart the backend and Flyway re-applies all migrations. Restore a backup into an empty database with `docker exec -i wedora-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < wedora_backup.sql`.

## Configuration and profiles

| Profile | Used for | Notes |
|---|---|---|
| `dev` | Local development. **Default when no profile is set**, so production is never activated by accident. | Loads `../.env` if present, Swagger UI on, `com.wedora` logs at DEBUG, CORS for `localhost:5173/5174`. |
| `test` | Automated tests (`@ActiveProfiles("test")`). | Database auto-configuration off for non-database tests. |
| `prod` | Production. Set `SPRING_PROFILES_ACTIVE=prod`. | Swagger/OpenAPI off, INFO/WARN logging, graceful shutdown, no `.env` loading. |

Shared settings are in `application.yml`; profile-specific ones in `application-dev.yml` / `application-prod.yml` (test: `src/test/resources/application-test.yml`).

**Required in every profile:** `DATABASE_URL`, `POSTGRES_USER`, `POSTGRES_PASSWORD`. **Also required in `prod`:** `CORS_ALLOWED_ORIGINS`. A missing value stops startup with `Could not resolve placeholder '<NAME>'`; a wildcard or empty CORS list is rejected with a clear message. Optional: `SERVER_PORT` (default 8080). No secrets are stored in the repository.

## API standards and documentation

- Business endpoints live under **`/api/v1`**. Conventions (naming, versioning, status codes, success/error formats, pagination, validation, logging, CORS, testing) are in [`docs/standards/api-standards.md`](docs/standards/api-standards.md); backend layering rules are in [`docs/standards/backend-development-standards.md`](docs/standards/backend-development-standards.md).
- Successful responses: `{"data": ..., "meta": {...}}`. Errors: RFC 9457 problem details (`application/problem+json`); unexpected errors return a generic message and an `errorId` that matches the server log.
- **OpenAPI (dev only):** start the backend, then open <http://localhost:8080/swagger-ui/index.html> (UI) or <http://localhost:8080/v3/api-docs> (JSON). Both are disabled in `prod`.
- No business endpoints exist yet, so the documentation currently lists the health endpoints and shared error schemas only.

## Customer account creation (WED-004)

Customers cannot self-register. An administrator creates the account with `POST /api/v1/admin/customers` (`fullName`, `email`, `phoneNumber`); the backend creates a tenant and its customer user, generates a secure temporary password, stores only its BCrypt hash and returns the password **once** in the `201` response. The customer must change it on first login (not implemented yet).

**The endpoint cannot be called yet:** administrator authentication does not exist, so everything under `/api/v1/admin/**` is denied to everyone by default until WED-007 provides it. This is intentional; there is no bypass. Details, field rules, errors and the integration plan: [`docs/architecture/customer-account-provisioning.md`](docs/architecture/customer-account-provisioning.md). The schema is documented in [`database-design.md`](docs/architecture/database-design.md) section 8.

## Authentication (WED-005)

Customers log in with e-mail and password (`POST /api/v1/auth/login`) and receive a server-side session in an HttpOnly
`WEDORA_SESSION` cookie (`SameSite=Lax`, `Secure` in prod, 30 minutes idle). `GET /api/v1/auth/me` returns the current user,
`POST /api/v1/auth/logout` ends the session. State-changing requests need a CSRF token (`GET /api/v1/auth/csrf`, header
`X-XSRF-TOKEN`); the frontend `apiClient` already handles credentials and the token. Accounts with a temporary password get a
restricted session until they change the password with `POST /api/v1/auth/change-password` (policy: 12 to 128 characters, at most 72 bytes because of BCrypt, no common passwords; configurable under `wedora.security.password`). The change keeps the session, lifts the restriction and ends the customer's other sessions. Failed logins are throttled (5 per e-mail and client, 20 per e-mail, per 15 minutes).
No new environment variables are required. Full details: [`docs/architecture/authentication.md`](docs/architecture/authentication.md).

## Health endpoints

| Endpoint | Purpose |
|---|---|
| `GET /actuator/health` | Overall status including the database (`{"status":"UP"}`, no details). |
| `GET /actuator/health/liveness` | Process is alive; independent of the database. |
| `GET /actuator/health/readiness` | Ready to serve traffic; `503` while the database is unreachable. |

Only the health endpoint is exposed by Actuator; environment, beans, properties and other endpoints are not.

## CORS

Allowed origins come from one property (`wedora.cors.allowed-origins`) used by both the REST API and Actuator. In `dev` these are `http://localhost:5173` and `http://localhost:5174`; in `prod` they come from `CORS_ALLOWED_ORIGINS`. Credentials are enabled (the session cookie) for those explicit origins only; other origins receive `403`.

## Troubleshooting

- **Backend fails with a password/datasource error** – `POSTGRES_PASSWORD` is not set. Create `.env` and start the backend from `backend/` (or export the variables).
- **`Connection refused` to PostgreSQL** – check `docker compose ... ps`; confirm `DATABASE_URL` port matches `POSTGRES_PORT`.
- **Port 5432 already in use** – change `POSTGRES_PORT` (and `DATABASE_URL`) in `.env`.
- **Changed the DB password in `.env` but login still fails** – PostgreSQL only reads the password when the data directory is first created. Change it in place instead: `docker exec -it wedora-postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres'` then `ALTER USER wedora_user PASSWORD 'new_password';` (use your user name) and update `.env` to match.
- **Backend fails at startup with a Flyway validation error** – an applied migration was edited or is missing. Restore the original file and add a new migration instead (see *Database migrations*).
- **Frontend shows "Backend unreachable"** – backend not running, or the frontend runs on a port other than 5173/5174 (dev) / is missing from `CORS_ALLOWED_ORIGINS` (prod); also check `VITE_API_BASE_URL`.
- **Backend refuses to start in `prod` with a CORS error** – set `CORS_ALLOWED_ORIGINS` to explicit origins (no `*`).
- **`POST /api/v1/admin/customers` returns 401/403** – expected until administrator authentication is implemented (WED-007); see Customer account creation.
- **Swagger UI returns 404** – it is only enabled in `dev`; check that `SPRING_PROFILES_ACTIVE` is not set to `prod`.
- **Wrong Java version** – run `java -version`; Java 21 is required.
