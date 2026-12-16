-- Renumbered from V0_2_8 to V0_2_16 when merging vaccine_microplanning (upstream took V0_2_6 to V0_2_13).
-- Idempotent: safe to re-run on a database that already applied it under the old number.

CREATE TABLE IF NOT EXISTS cost_by_location
(
    identifier          UUID  NOT NULL,
    location_identifier UUID,
    action_identifier   UUID,
    cost_container      jsonb,
    calculated_value    DOUBLE PRECISION,
    PRIMARY KEY (identifier),
    FOREIGN KEY (location_identifier) REFERENCES location (identifier),
    FOREIGN KEY (action_identifier) REFERENCES "action" (identifier)
);
