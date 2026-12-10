-- Non-destructive schema migration for People Discovery, Connection Requests, and Private Direct Messaging.
-- IMPORTANT:
--   1. Back up the database first before running this script:
--        pg_dump -h <HOST> -U <USER> -d devconnect -Fc -f devconnect_pre_dm_migration.dump
--   2. Test against a development/staging PostgreSQL database before running on production Cloud SQL.
--   3. Existing users, workspaces, channels, messages, projects, and discussions remain completely untouched.

BEGIN;

CREATE INDEX IF NOT EXISTS idx_users_username_lower
    ON users (LOWER(username));

CREATE TABLE IF NOT EXISTS connection_requests (
    id BIGSERIAL PRIMARY KEY,
    sender_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    receiver_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_conn_req_no_self CHECK (sender_id <> receiver_id)
);

CREATE INDEX IF NOT EXISTS idx_conn_req_receiver_status
    ON connection_requests (receiver_id, status);

CREATE INDEX IF NOT EXISTS idx_conn_req_sender_status
    ON connection_requests (sender_id, status);

CREATE UNIQUE INDEX IF NOT EXISTS uk_conn_req_pending_pair
    ON connection_requests (LEAST(sender_id, receiver_id), GREATEST(sender_id, receiver_id))
    WHERE status = 'PENDING';

CREATE TABLE IF NOT EXISTS friendships (
    id BIGSERIAL PRIMARY KEY,
    user1_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user2_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_friendships_canonical CHECK (user1_id < user2_id),
    CONSTRAINT uk_friendships_pair UNIQUE (user1_id, user2_id)
);

CREATE INDEX IF NOT EXISTS idx_friendships_user1 ON friendships (user1_id);
CREATE INDEX IF NOT EXISTS idx_friendships_user2 ON friendships (user2_id);

CREATE TABLE IF NOT EXISTS direct_conversations (
    id BIGSERIAL PRIMARY KEY,
    user1_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user2_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    last_message_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_dm_conv_canonical CHECK (user1_id < user2_id),
    CONSTRAINT uk_direct_conversations_pair UNIQUE (user1_id, user2_id)
);

CREATE INDEX IF NOT EXISTS idx_dm_conv_user1_last ON direct_conversations (user1_id, last_message_at DESC);
CREATE INDEX IF NOT EXISTS idx_dm_conv_user2_last ON direct_conversations (user2_id, last_message_at DESC);

CREATE TABLE IF NOT EXISTS direct_messages (
    id BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES direct_conversations(id) ON DELETE CASCADE,
    sender_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    content VARCHAR(4000) NOT NULL,
    client_message_id VARCHAR(100) NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dm_msg_client_dedup UNIQUE (conversation_id, sender_id, client_message_id)
);

CREATE INDEX IF NOT EXISTS idx_dm_msg_conv_id_desc ON direct_messages (conversation_id, id DESC);
CREATE INDEX IF NOT EXISTS idx_dm_msg_conv_unread ON direct_messages (conversation_id, is_read, sender_id);

CREATE TABLE IF NOT EXISTS direct_message_attachments (
    id BIGSERIAL PRIMARY KEY,
    message_id BIGINT REFERENCES direct_messages(id) ON DELETE CASCADE,
    conversation_id BIGINT NOT NULL REFERENCES direct_conversations(id) ON DELETE CASCADE,
    uploader_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    original_filename VARCHAR(255) NOT NULL,
    file_extension VARCHAR(20) NOT NULL,
    category VARCHAR(20) NOT NULL,
    storage_object_key VARCHAR(500) NOT NULL,
    storage_provider VARCHAR(20) NOT NULL,
    content_type VARCHAR(150) NOT NULL,
    file_size BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dm_att_storage_key UNIQUE (storage_object_key),
    CONSTRAINT chk_dm_att_positive_size CHECK (file_size > 0)
);

CREATE INDEX IF NOT EXISTS idx_dm_att_message_id ON direct_message_attachments (message_id);
CREATE INDEX IF NOT EXISTS idx_dm_att_conv_created ON direct_message_attachments (conversation_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_dm_att_uploader_msg ON direct_message_attachments (uploader_id, message_id);

COMMIT;
