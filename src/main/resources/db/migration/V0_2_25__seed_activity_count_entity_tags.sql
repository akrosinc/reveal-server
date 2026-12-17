-- Seeds the activity count entity tags (double values), one per activity S1 to S5 each:
--   sN_activity_count             1 for an activity added at a site (summed above the site)
--   sN_activity_recurrence_count  the number captured for an activity with a recurrence
-- They roll up to the ancestors through mw_import_aggregate_numeric_by_date like the cost tags (V0_2_24).
-- An action template links its action to them with actionTemplateConfig.countTag / recurrenceCountTag.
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
          ('s1_activity_count', 'S1 activity count'),
          ('s2_activity_count', 'S2 activity count'),
          ('s3_activity_count', 'S3 activity count'),
          ('s4_activity_count', 'S4 activity count'),
          ('s5_activity_count', 'S5 activity count'),
          ('s1_activity_recurrence_count', 'S1 activity recurrence count'),
          ('s2_activity_recurrence_count', 'S2 activity recurrence count'),
          ('s3_activity_recurrence_count', 'S3 activity recurrence count'),
          ('s4_activity_recurrence_count', 'S4 activity recurrence count'),
          ('s5_activity_recurrence_count', 'S5 activity recurrence count')
     ) AS s (tag, description)
WHERE NOT EXISTS (
    SELECT 1
    FROM entity_tag et
    WHERE et.tag = s.tag
);
