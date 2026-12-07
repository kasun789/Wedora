-- WED-004: customer account provisioning.
-- A tenant is a customer account (the tenant boundary); a user is a person who can log in.
-- Customer users belong to exactly one tenant; administrators have no tenant.

CREATE TABLE tenants (
    id          uuid        NOT NULL DEFAULT gen_random_uuid(),
    status      text        NOT NULL DEFAULT 'ACTIVE',
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    CONSTRAINT pk_tenants PRIMARY KEY (id),
    CONSTRAINT ck_tenants__status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

CREATE TABLE users (
    id                            uuid        NOT NULL DEFAULT gen_random_uuid(),
    tenant_id                     uuid,
    role                          text        NOT NULL,
    full_name                     text        NOT NULL,
    email                         text        NOT NULL,
    phone_number                  text,
    password_hash                 text        NOT NULL,
    must_change_password          boolean     NOT NULL DEFAULT true,
    temporary_password_issued_at  timestamptz,
    is_active                     boolean     NOT NULL DEFAULT true,
    created_at                    timestamptz NOT NULL DEFAULT now(),
    updated_at                    timestamptz NOT NULL DEFAULT now(),
    created_by                    uuid,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uq_users__email UNIQUE (email),
    CONSTRAINT fk_users__tenants FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_users__users_created_by FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT ck_users__role CHECK (role IN ('ADMIN', 'CUSTOMER')),
    CONSTRAINT ck_users__role_tenant CHECK (
        (role = 'ADMIN' AND tenant_id IS NULL) OR (role = 'CUSTOMER' AND tenant_id IS NOT NULL)),
    -- The application stores trimmed, lower-case e-mails; the database refuses anything else,
    -- so the unique constraint above is effectively case-insensitive.
    CONSTRAINT ck_users__email_normalized CHECK (email = lower(email) AND email = btrim(email)),
    -- E.164 international format, e.g. +94771234567
    CONSTRAINT ck_users__phone_e164 CHECK (phone_number IS NULL OR phone_number ~ '^\+[1-9][0-9]{7,14}$')
);

-- tenants.created_by references users, which did not exist when tenants was created.
ALTER TABLE tenants
    ADD CONSTRAINT fk_tenants__users_created_by FOREIGN KEY (created_by) REFERENCES users (id);

CREATE INDEX ix_users__tenant_id ON users (tenant_id);
CREATE INDEX ix_users__created_by ON users (created_by);
CREATE INDEX ix_tenants__created_by ON tenants (created_by);
