ALTER TABLE admins
    ADD COLUMN otp_hash       VARCHAR(100),
    ADD COLUMN otp_expires_at TIMESTAMPTZ;
