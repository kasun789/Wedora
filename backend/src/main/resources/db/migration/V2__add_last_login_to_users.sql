-- WED-005: record when a user last authenticated successfully.
ALTER TABLE users ADD COLUMN last_login_at timestamptz;
