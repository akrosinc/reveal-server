-- Seeds the activity cost entity tags (double values): one tag per activity S1 to S5, set at site
-- level from the Activity tab, plus the total of the site's activity costs. They roll up to the
-- ancestors through mw_import_aggregate_numeric_by_date like the site planning tags (V0_2_7).
-- An action template links its action to one of these tags with actionTemplateConfig.costTag.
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
          ('s1_activity_cost', 'S1 activity cost'),
          ('s2_activity_cost', 'S2 activity cost'),
          ('s3_activity_cost', 'S3 activity cost'),
          ('s4_activity_cost', 'S4 activity cost'),
          ('s5_activity_cost', 'S5 activity cost'),
          ('total_activity_cost', 'Total activity cost')
     ) AS s (tag, description)
WHERE NOT EXISTS (
    SELECT 1
    FROM entity_tag et
    WHERE et.tag = s.tag
);
