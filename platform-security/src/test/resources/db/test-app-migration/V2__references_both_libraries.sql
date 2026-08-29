-- Proves the application's own Flyway ran after BOTH platform-web's and
-- platform-security's schema migrations: this fails with "relation ... does not exist"
-- if either library's schema initializer ran second.
CREATE TABLE app_thing (
    id uuid PRIMARY KEY,
    idempotency_key_id uuid NOT NULL REFERENCES idempotency_keys (id),
    role_name text NOT NULL REFERENCES roles (name)
);
