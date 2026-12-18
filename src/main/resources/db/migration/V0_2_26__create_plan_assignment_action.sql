-- Actions a team is assigned for at a location. One row per plan_assignment, holding the action
-- identifiers as a list. No row means all actions (assignments made before this table existed).
-- Used by the assignment driven task sync to limit the tasks a team receives.

CREATE TABLE IF NOT EXISTS plan_assignment_action
(
    plan_assignment_identifier UUID   NOT NULL,
    action_identifiers         UUID[] NOT NULL,
    PRIMARY KEY (plan_assignment_identifier),
    FOREIGN KEY (plan_assignment_identifier) REFERENCES plan_assignment (identifier) ON DELETE CASCADE,
    CONSTRAINT ck_plan_assignment_action_not_empty CHECK (cardinality(action_identifiers) > 0)
);
