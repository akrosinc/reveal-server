-- Task target of an activity at a location: how many tasks of the action the teams should complete per period (the action
-- template's recurrence, e.g. 4 S4 tasks per month). Separate from action_location_recapture_limit (captures per task); an activity
-- can use both. Entered in campaign planning when the template has taskTargetEnabled. Counts the tasks completed at the location
-- and below it, credited to the team that completed them (Q002, Q010). One row per instance, location and action.
CREATE TABLE IF NOT EXISTS action_location_task_count_target
(
    identifier          UUID    NOT NULL,
    instance_identifier UUID    NOT NULL,
    location_identifier UUID    NOT NULL,
    action_identifier   UUID    NOT NULL,
    count               INTEGER NOT NULL,
    PRIMARY KEY (identifier),
    FOREIGN KEY (instance_identifier) REFERENCES instance (identifier),
    FOREIGN KEY (location_identifier) REFERENCES location (identifier),
    FOREIGN KEY (action_identifier) REFERENCES "action" (identifier),
    CONSTRAINT uq_task_count_target_instance_location_action
        UNIQUE (instance_identifier, location_identifier, action_identifier),
    CONSTRAINT ck_task_count_target_count CHECK (count >= 0)
);

-- Reporting tags for the task target (double values, roll up like the other activity tags of V0_2_24 and V0_2_25).
-- A template links its action to one with actionTemplateConfig.taskTargetTag.
INSERT INTO entity_tag (
    identifier, tag, value_type, definition, description,
    aggregation_method, is_aggregate, is_public, is_deleting,
    simulation_display
)
SELECT
    uuid_generate_v4(),
    s.tag,
    'double',
    s.tag,
    s.description,
    NULL,
    false,
    true,
    false,
    false
FROM (VALUES
          ('s1_activity_task_target', 'S1 activity task target'),
          ('s2_activity_task_target', 'S2 activity task target'),
          ('s4_activity_task_target', 'S4 activity task target'),
          ('s5_activity_task_target', 'S5 activity task target')
     ) AS s (tag, description)
WHERE NOT EXISTS (
    SELECT 1
    FROM entity_tag et
    WHERE et.tag = s.tag
);
