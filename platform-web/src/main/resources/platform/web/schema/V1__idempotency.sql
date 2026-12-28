-- Backs hu.gergoimre.platform.web.idempotency.JdbcIdempotencyStore.
-- Run automatically by hu.gergoimre.platform.web.schema.PlatformWebSchemaInitializer
-- (see platform.web.schema.management in README) - nothing to copy.
-- Schema files are immutable once released: a future change ships as V2__..., never an
-- edit to this file.
CREATE TABLE idempotency_keys (
    id                     uuid PRIMARY KEY,
    idempotency_key        text NOT NULL,
    principal_subject      text NOT NULL,
    endpoint               text NOT NULL,
    request_hash           text NOT NULL,
    status                 text NOT NULL, -- 'IN_PROGRESS' | 'COMPLETED'
    response_status        integer,
    response_content_type  text,
    response_body          bytea,
    response_headers       text, -- JSON object of header name to list of values
    created_at             timestamptz NOT NULL,
    completed_at           timestamptz,
    expires_at             timestamptz NOT NULL,
    CONSTRAINT uq_idempotency_scope UNIQUE (idempotency_key, principal_subject, endpoint)
);

-- Expired rows are evicted lazily on the next attempt for the same scope. Use this index
-- for a scheduled bulk cleanup job, which this library does not maintain.
CREATE INDEX idx_idempotency_expires_at ON idempotency_keys (expires_at);
