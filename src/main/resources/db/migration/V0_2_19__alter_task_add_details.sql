-- Renumbered from V0_2_11 to V0_2_19 when merging vaccine_microplanning (upstream took V0_2_6 to V0_2_13).
-- Idempotent: safe to re-run on a database that already applied it under the old number.

-- Add a jsonb `details` column to the task table to store extensible task metadata.
-- Initial contents: { "limitCounter": <int> } indicating the number of times a
-- task can be executed before it is closed.

ALTER TABLE IF EXISTS task
    ADD COLUMN IF NOT EXISTS details jsonb;

ALTER TABLE IF EXISTS task_aud
    ADD COLUMN IF NOT EXISTS details jsonb;
