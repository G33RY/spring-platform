-- Proves the application's own Flyway ran after platform-web's schema migration:
-- this fails with "relation idempotency_keys does not exist" if it ran first.
CREATE TABLE app_thing (
    id uuid PRIMARY KEY,
    idempotency_key_id uuid NOT NULL REFERENCES idempotency_keys (id)
);
