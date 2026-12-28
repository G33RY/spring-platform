-- The app's own table. Money is stored as an exact decimal plus its currency code,
-- never a float.
CREATE TABLE invoices (
    id          uuid PRIMARY KEY,
    customer    text NOT NULL,
    amount      numeric(19, 4) NOT NULL,
    currency    char(3) NOT NULL,
    status      text NOT NULL, -- 'OPEN' or 'PAID'
    issued_by   text NOT NULL, -- AppPrincipal.subject of the caller who issued it
    issued_at   timestamptz NOT NULL,
    paid_at     timestamptz,
    version     bigint NOT NULL -- optimistic lock, exposed as the ETag
);

-- Keyset pagination walks (issued_at, id) in order.
CREATE INDEX idx_invoices_issued_at_id ON invoices (issued_at, id);
