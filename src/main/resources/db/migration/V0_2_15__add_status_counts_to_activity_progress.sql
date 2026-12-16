-- Per business status task counts for a location (e.g. {"not visited": 3, "refused": 1}).
-- Plan config rules for ActivityProgress are evaluated against these counts on the client.

ALTER TABLE IF EXISTS activity_progress
    ADD COLUMN IF NOT EXISTS status_counts JSONB;
