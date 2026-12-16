-- Renumbered from V0_2_15 to V0_2_23 when merging vaccine_microplanning (upstream took V0_2_6 to V0_2_13).
-- Idempotent: safe to re-run on a database that already applied it under the old number.

-- Per business status task counts for a location (e.g. {"not visited": 3, "refused": 1}).
-- Plan config rules for ActivityProgress are evaluated against these counts on the client.

ALTER TABLE IF EXISTS activity_progress
    ADD COLUMN IF NOT EXISTS status_counts JSONB;
