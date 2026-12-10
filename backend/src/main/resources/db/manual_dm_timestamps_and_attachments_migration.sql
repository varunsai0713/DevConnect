
-- DevConnect: Direct Messaging Timestamp and Attachment Migration
--
-- IMPORTANT:
-- 1. Production backup must exist before execution.
-- 2. Historical timestamp values are interpreted as UTC.
-- 3. Existing users, conversations and messages are preserved.
-- 4. This migration is safe to rerun.

BEGIN;

-- =========================================================
-- 1. Convert each existing DM timestamp independently
-- =========================================================

DO $$
DECLARE
    item RECORD;
    existing_type TEXT;
BEGIN
    FOR item IN
        SELECT *
        FROM (
            VALUES
                ('direct_conversations', 'last_message_at'),
                ('direct_conversations', 'created_at'),
                ('direct_conversations', 'updated_at'),
                ('direct_messages', 'read_at'),
                ('direct_messages', 'created_at')
        ) AS columns_to_migrate(table_name, column_name)
    LOOP
        existing_type := NULL;

        SELECT data_type
        INTO existing_type
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = item.table_name
          AND column_name = item.column_name;

        IF existing_type IS NULL THEN
            RAISE EXCEPTION
                'Column public.%.% does not exist',
                item.table_name,
                item.column_name;

        ELSIF existing_type = 'timestamp without time zone' THEN

            EXECUTE format(
                'ALTER TABLE public.%I
                 ALTER COLUMN %I TYPE TIMESTAMPTZ
                 USING %I AT TIME ZONE ''UTC''',
                item.table_name,
                item.column_name,
                item.column_name
            );

        ELSIF existing_type = 'timestamp with time zone' THEN

            RAISE NOTICE
                'Column %.% is already TIMESTAMPTZ',
                item.table_name,
                item.column_name;

        ELSE

            RAISE EXCEPTION
                'Unexpected type % for %.%',
                existing_type,
                item.table_name,
                item.column_name;

        END IF;
    END LOOP;
END $$;

-- =========================================================
-- 2. Create direct message attachment table
-- =========================================================

CREATE TABLE IF NOT EXISTS public.direct_message_attachments (

    id BIGSERIAL PRIMARY KEY,

    message_id BIGINT
        REFERENCES public.direct_messages(id)
        ON DELETE CASCADE,

    conversation_id BIGINT NOT NULL
        REFERENCES public.direct_conversations(id)
        ON DELETE CASCADE,

    uploader_id BIGINT NOT NULL
        REFERENCES public.users(id)
        ON DELETE CASCADE,

    original_filename VARCHAR(255) NOT NULL,

    file_extension VARCHAR(20) NOT NULL,

    category VARCHAR(20) NOT NULL,

    storage_object_key VARCHAR(500) NOT NULL,

    storage_provider VARCHAR(20) NOT NULL,

    content_type VARCHAR(150) NOT NULL,

    file_size BIGINT NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uk_dm_att_storage_key
        UNIQUE (storage_object_key),

    CONSTRAINT chk_dm_att_positive_size
        CHECK (file_size > 0),

    CONSTRAINT chk_dm_att_category
        CHECK (category IN ('IMAGE', 'VIDEO', 'DOCUMENT'))
);

-- =========================================================
-- 3. Create indexes
-- =========================================================

CREATE INDEX IF NOT EXISTS idx_dm_att_message_id
    ON public.direct_message_attachments (message_id);

CREATE INDEX IF NOT EXISTS idx_dm_att_conv_created
    ON public.direct_message_attachments
    (conversation_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_dm_att_uploader_msg
    ON public.direct_message_attachments
    (uploader_id, message_id);

COMMIT;
