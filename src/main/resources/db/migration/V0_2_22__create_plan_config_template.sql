-- Renumbered from V0_2_14 to V0_2_22 when merging vaccine_microplanning (upstream took V0_2_6 to V0_2_13).
-- Idempotent: safe to re-run on a database that already applied it under the old number.

-- Plan config template: reusable, general purpose configuration that plans can link to.
-- `config` is a jsonb object keyed by config section, e.g. {"activity_progress_config": {...}}.
-- The link from a plan is optional (NULL = no template, clients use their built-in defaults).

CREATE TABLE IF NOT EXISTS plan_config_template
(
    identifier        UUID         NOT NULL,
    name              VARCHAR(255) NOT NULL,
    description       VARCHAR(1024),
    config            JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_datetime  TIMESTAMP    NOT NULL DEFAULT now(),
    modified_datetime TIMESTAMP    NOT NULL DEFAULT now(),
    PRIMARY KEY (identifier),
    CONSTRAINT uq_plan_config_template_name UNIQUE (name)
);

ALTER TABLE IF EXISTS plan
    ADD COLUMN IF NOT EXISTS plan_config_template_identifier UUID;

DO
$$
BEGIN
    IF to_regclass('plan') IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_plan_plan_config_template') THEN
        ALTER TABLE plan
            ADD CONSTRAINT fk_plan_plan_config_template
                FOREIGN KEY (plan_config_template_identifier)
                    REFERENCES plan_config_template (identifier);
    END IF;
END
$$;

-- Plan is audited by Envers; the audit table mirrors the new column.
ALTER TABLE IF EXISTS plan_aud
    ADD COLUMN IF NOT EXISTS plan_config_template_identifier UUID;
