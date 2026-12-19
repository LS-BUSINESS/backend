-- Every login step (password / PIN) is recorded, successful or not
CREATE TABLE login_logs (
    id         BIGSERIAL PRIMARY KEY,
    admin_id   BIGINT       REFERENCES admins (id) ON DELETE SET NULL,
    email      VARCHAR(255),
    ip         VARCHAR(64)  NOT NULL,
    step       VARCHAR(16)  NOT NULL,
    success    BOOLEAN      NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_login_logs_step CHECK (step IN ('PASSWORD', 'PIN'))
);

CREATE INDEX idx_login_logs_admin_created ON login_logs (admin_id, created_at DESC);
CREATE INDEX idx_login_logs_created ON login_logs (created_at DESC);
