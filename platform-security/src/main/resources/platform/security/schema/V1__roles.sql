-- Backs hu.gergoimre.platform.security.authz.PermissionRegistry / JdbcRoleAuthorityReader.
-- Run automatically by hu.gergoimre.platform.security.schema.PlatformSecuritySchemaInitializer
-- (see platform.security.schema.management in README) - nothing to copy.
-- Schema files are immutable once released: a future change ships as V2__..., never an
-- edit to this file.
--
-- Deliberately no tenant column anywhere: roles are composed per subject, and a
-- multi-tenant project adds its own tenant scoping on top (see docs/tenancy.md) rather
-- than this library assuming one.
CREATE TABLE roles (
    name        text PRIMARY KEY,
    description text NOT NULL,
    system      boolean NOT NULL DEFAULT false -- system roles are not editable in an admin UI
);

CREATE TABLE role_permissions (
    role_name text NOT NULL REFERENCES roles (name) ON DELETE CASCADE,
    authority text NOT NULL, -- validated against the module catalogues at startup
    PRIMARY KEY (role_name, authority)
);

CREATE TABLE user_roles (
    subject   text NOT NULL, -- AppPrincipal.subject
    role_name text NOT NULL REFERENCES roles (name),
    PRIMARY KEY (subject, role_name)
);
