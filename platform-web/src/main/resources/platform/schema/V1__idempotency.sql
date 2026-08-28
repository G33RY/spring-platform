-- Backs com.g33ry.platform.web.idempotency.JdbcIdempotencyStore.
-- Copy this file into your own Flyway migrations directory, renaming to fit your own
-- numbering if you already have earlier migrations. Schema files are immutable once
-- released: a future change ships as V2__..., never an edit to this file.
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
    created_at             timestamptz NOT NULL,
    completed_at           timestamptz,
    expires_at             timestamptz NOT NULL,
    CONSTRAINT uq_idempotency_scope UNIQUE (idempotency_key, principal_subject, endpoint)
);

-- Used by a scheduled cleanup job to evict expired records - not maintained by this library.
CREATE INDEX idx_idempotency_expires_at ON idempotency_keys (expires_at);
