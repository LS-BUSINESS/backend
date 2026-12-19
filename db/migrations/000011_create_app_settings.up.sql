-- Settings edited from the admin "Mode of Operation" (MOP) page.
-- A row overrides the matching environment variable; no row = the .env value is used.
-- Secret values (bot token, Bakong API token) are stored AES-GCM encrypted by the backend.
CREATE TABLE app_settings (
    key        VARCHAR(80)  PRIMARY KEY,
    value      TEXT,
    secret     BOOLEAN      NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by VARCHAR(150),
    CONSTRAINT ck_app_settings_key CHECK (key ~ '^[a-z][a-zA-Z0-9.]{1,79}$')
);
