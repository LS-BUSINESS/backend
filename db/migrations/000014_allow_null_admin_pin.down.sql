UPDATE admins SET pin_hash = '' WHERE pin_hash IS NULL;
ALTER TABLE admins
    ALTER COLUMN pin_hash SET NOT NULL;
