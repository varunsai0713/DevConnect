-- Non-destructive schema migration for Google Identity Services (sub + explicit account linking).
-- IMPORTANT:
--   1. Back up the database first before running this script:
--        pg_dump -h <HOST> -U <USER> -d devconnect -Fc -f devconnect_pre_google_migration.dump
--   2. Test against a development/staging PostgreSQL database before running on production Cloud SQL.
--   3. Existing user IDs, usernames, emails, and BCrypt password hashes remain completely untouched.

BEGIN;

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS google_sub VARCHAR(255);

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS auth_provider VARCHAR(32) NOT NULL DEFAULT 'LOCAL';

ALTER TABLE users
    ALTER COLUMN password DROP NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_users_google_sub
    ON users (google_sub)
    WHERE google_sub IS NOT NULL;

CREATE TABLE IF NOT EXISTS google_link_tokens (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    google_sub VARCHAR(255) NOT NULL,
    google_email VARCHAR(255) NOT NULL,
    google_full_name VARCHAR(255),
    google_avatar TEXT,
    expires_at TIMESTAMPTZ NOT NULL,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    used_at TIMESTAMPTZ,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_google_link_token_hash
    ON google_link_tokens (token_hash);

COMMIT;
