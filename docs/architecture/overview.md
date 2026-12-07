# Wedora – Architecture Overview (WED-001)

## High-level architecture

```
Browser ── React SPA (Vite, :5173) ── HTTP/JSON ──▶ Spring Boot API (:8080) ── JDBC ──▶ PostgreSQL (:5432)
```

A single-page application talks to a single backend deployable, which owns a single PostgreSQL database.

## Responsibilities

**Frontend** – presentation, routing, form handling and calling the backend. No business rules. API access lives in `src/services/`, stateful logic in `src/hooks/`, UI in `components/`, `layouts/` and `pages/`. The backend URL comes from `VITE_API_BASE_URL`.

**Backend** – business rules, validation, persistence and (in future tickets) authentication and authorisation. It exposes a REST API under `/api` and the Actuator health endpoint.

## Modular monolith

The backend is one Spring Boot application organised by business capability:

- `com.wedora.common` – shared API building blocks (`ApiError`, exception handling).
- `com.wedora.config` – technical configuration (CORS).
- `com.wedora.modules.*` – business modules (planned: admin, customer, wedding, invitation, guest, payment). Each module owns its controllers, services, repositories and entities and exposes a small public service API to others. Modules are created by the tickets that need them; none exist yet.

This keeps deployment and operations simple and cost-effective while leaving clear seams if a module ever needs extraction.

## Database connectivity

Spring Data JPA with the PostgreSQL JDBC driver. Connection settings come from environment variables (`DATABASE_URL`, `POSTGRES_USER`, `POSTGRES_PASSWORD`). Schema changes are made only by Flyway migrations that run at startup; Hibernate only validates (`ddl-auto: validate`). No business tables exist yet. See [database-design.md](database-design.md) for the planned model, conventions and multi-tenant strategy.

## Local development environment

- PostgreSQL runs in Docker Compose (`deployment/docker-compose.yml`) with a persistent named volume, a health check and `restart: unless-stopped`. The host port is bound to `127.0.0.1` only.
- Backend and frontend run directly on the developer machine (`mvn spring-boot:run`, `npm run dev`).
- CORS allows the configured frontend origins for `/api/**` and the health endpoint.

## Error handling and API conventions

All errors are mapped by `GlobalExceptionHandler` to the `ApiError` JSON structure with appropriate HTTP status codes. Successful responses return the resource directly, with no generic envelope.

## Future work (out of scope for WED-001)

Business tables (introduced by their feature tickets), authentication and authorisation, business modules, file storage for photographs, production deployment and CD.
