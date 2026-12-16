-- DevConnect: Web Push Subscription Migration
-- Creates storage for multiple browser/device subscriptions per user.
-- Existing users, conversations and messages remain untouched.

BEGIN;

CREATE TABLE IF NOT EXISTS public.push_subscriptions (
    id BIGSERIAL PRIMARY KEY,

    user_id BIGINT NOT NULL
        REFERENCES public.users(id)
        ON DELETE CASCADE,

    endpoint VARCHAR(2048) NOT NULL,

    p256dh VARCHAR(255) NOT NULL,

    auth VARCHAR(255) NOT NULL,

    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uk_push_subscriptions_endpoint
        UNIQUE (endpoint)
);

CREATE INDEX IF NOT EXISTS idx_push_subscriptions_user_id
    ON public.push_subscriptions (user_id);

COMMIT;