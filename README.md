# Wedora

Wedora is a multi-tenant digital wedding invitation SaaS platform, initially targeting the Sri Lankan market. Couples will customise predefined invitation templates, share a public invitation page and manage guests and RSVPs.

> **Status: foundation (WED-001) plus database migration infrastructure (WED-002).** There is no authentication, no business functionality and **no business tables yet**. Customer accounts are never self-registered; they will be provisioned by Wedora administrators in later tickets.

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
| `CORS_ALLOWED_ORIGINS` | backend | Comma-separated frontend origins (default `http://localhost:5173`) |
| `VITE_API_BASE_URL` | frontend | Backend API base URL (default `http://localhost:8080/api`) |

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

Backend tests: `WedoraApplicationTests` and `DatabaseConfigurationTests` need no database. `DatabaseMigrationTests` starts a real PostgreSQL 16 with Testcontainers and **requires a running Docker daemon**; it is reported as skipped when Docker is not available.

## Database

PostgreSQL 16 is the system of record, shared by all tenants (shared schema, `tenant_id` discriminator). **No business tables exist yet**; the planned model, conventions and multi-tenant strategy are in [`docs/architecture/database-design.md`](docs/architecture/database-design.md).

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

The backend log also lists Flyway's actions at startup. If `flyway_schema_history` does not exist, no migration has been applied yet (currently expected, as none exist).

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

## Health endpoint

`GET http://localhost:8080/actuator/health` returns `{"status":"UP"}` when the application (and, outside tests, its database connection) is healthy. Only the `health` actuator endpoint is exposed.

## API conventions

- Business endpoints live under `/api/...`.
- Errors use one JSON shape (`ApiError`: `timestamp`, `status`, `error`, `message`, `path`, optional `violations[]`), produced by `GlobalExceptionHandler`.
- Validation failures return `400`, unknown resources `404`, unexpected errors `500` (details are logged, not returned).

## Troubleshooting

- **Backend fails with a password/datasource error** – `POSTGRES_PASSWORD` is not set. Create `.env` and start the backend from `backend/` (or export the variables).
- **`Connection refused` to PostgreSQL** – check `docker compose ... ps`; confirm `DATABASE_URL` port matches `POSTGRES_PORT`.
- **Port 5432 already in use** – change `POSTGRES_PORT` (and `DATABASE_URL`) in `.env`.
- **Changed the DB password in `.env` but login still fails** – PostgreSQL only reads the password when the data directory is first created. Change it in place instead: `docker exec -it wedora-postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres'` then `ALTER USER wedora_user PASSWORD 'new_password';` (use your user name) and update `.env` to match.
- **Backend fails at startup with a Flyway validation error** – an applied migration was edited or is missing. Restore the original file and add a new migration instead (see *Database migrations*).
- **Frontend shows "Backend unreachable"** – backend not running, or the frontend origin is missing from `CORS_ALLOWED_ORIGINS`; also check `VITE_API_BASE_URL`.
- **Wrong Java version** – run `java -version`; Java 21 is required.
