-- WED-006: record when a user last changed their own password (null = never changed, i.e. still the provisioned password).
ALTER TABLE users ADD COLUMN password_changed_at timestamptz;
