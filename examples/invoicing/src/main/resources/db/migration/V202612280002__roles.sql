-- Roles live in platform-security's tables (roles, role_permissions, user_roles), which
-- that library migrates before this file runs. PermissionRegistry checks at startup that
-- every authority below is declared in InvoicePermission.
INSERT INTO roles (name, description, system) VALUES
    ('accountant', 'Issues invoices and records payments', true),
    ('auditor', 'Reads invoices', true);

INSERT INTO role_permissions (role_name, authority) VALUES
    ('accountant', 'invoicing:invoices:read'),
    ('accountant', 'invoicing:invoices:issue'),
    ('accountant', 'invoicing:invoices:pay'),
    ('auditor', 'invoicing:invoices:read');

-- Demo callers for local development. Mint a token for either with LocalTokenMinter.
INSERT INTO user_roles (subject, role_name) VALUES
    ('accountant@example.com', 'accountant'),
    ('auditor@example.com', 'auditor');
