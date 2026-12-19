-- Admin accounts (password + 4-digit PIN, both BCrypt hashed)
CREATE TABLE admins (
    id                  BIGSERIAL PRIMARY KEY,
    email               VARCHAR(255) NOT NULL,
    name                VARCHAR(100) NOT NULL DEFAULT 'Admin',
    password_hash       VARCHAR(100) NOT NULL,
    pin_hash            VARCHAR(100) NOT NULL,
    failed_pin_attempts INTEGER      NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    token_version       INTEGER      NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_admins_email UNIQUE (email),
    CONSTRAINT ck_admins_failed_pin_attempts CHECK (failed_pin_attempts >= 0),
    CONSTRAINT ck_admins_token_version CHECK (token_version >= 0)
);
