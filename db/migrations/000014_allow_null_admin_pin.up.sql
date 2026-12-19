-- Allow initial admin accounts to be created without a PIN; the admin sets it after resetting the temp password.
ALTER TABLE admins
    ALTER COLUMN pin_hash DROP NOT NULL;
