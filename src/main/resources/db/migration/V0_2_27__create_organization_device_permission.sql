-- Device permissions of a group (organization of type TEAM): one row per permission (e.g. CREATE_TASK) holding
-- the action titles the permission applies to. Titles come from ActionTitleEnum, so they are the same on every
-- instance. Used at login (sent on the team to the device) and when the device pushes a new task (/rest/v2/task/add).
CREATE TABLE IF NOT EXISTS organization_device_permission
(
    organization_identifier UUID        NOT NULL,
    permission              VARCHAR(64) NOT NULL,
    action_titles           TEXT[]      NOT NULL,
    PRIMARY KEY (organization_identifier, permission),
    FOREIGN KEY (organization_identifier) REFERENCES organization (identifier) ON DELETE CASCADE,
    CONSTRAINT ck_organization_device_permission_not_empty CHECK (cardinality(action_titles) > 0)
);
