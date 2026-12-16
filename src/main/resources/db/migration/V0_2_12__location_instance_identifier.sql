-- Instance-owned locations: sites drawn under a shared Health Facility and points inside a site are
-- rows of location with instance_identifier set (null for shared locations), linked to their parent
-- through location_relationship in the instance's hierarchy.

ALTER TABLE location
    ADD COLUMN IF NOT EXISTS instance_identifier UUID;

ALTER TABLE location
    DROP CONSTRAINT IF EXISTS fk_location_instance;
ALTER TABLE location
    ADD CONSTRAINT fk_location_instance
        FOREIGN KEY (instance_identifier) REFERENCES instance (identifier);

CREATE INDEX IF NOT EXISTS idx_location_instance_identifier
    ON location (instance_identifier)
    WHERE instance_identifier IS NOT NULL;

ALTER TABLE location_aud
    ADD COLUMN IF NOT EXISTS instance_identifier UUID;


-- mw_import_aggregate_numeric_by_date
--   1) dataset imports: full statistics, already expanded to ancestors in the source table
--   2) user-set counts (plan_identifier holds the instance): rolled up to the location and every
--      ancestor of its active location_relationship, so counts set on an instance's sites and points
--      also reach the Health Facility and the areas above it
--   3) raster zonal stats
DROP MATERIALIZED VIEW IF EXISTS public.mw_import_aggregate_numeric_by_date;

CREATE MATERIALIZED VIEW public.mw_import_aggregate_numeric_by_date AS
SELECT md5(concat_ws('|',
                     u.hierarchyidentifier,
                     u.locationidentifier,
                     COALESCE(u.planidentifier, ''),
                     u.eventtype,
                     u.fieldcode,
                     COALESCE(u.datacapturedate::text, '')))::uuid AS id,
       u.name,
       u.locationidentifier,
       u.hierarchyidentifier,
       u.planidentifier,
       u.eventtype,
       u.fieldcode,
       u.datacapturedate,
       u.year,
       u.sum,
       u.avg,
       u.median,
       u.min,
       u.max,
       u.count
FROM (
         -- 1) Dataset imports
         SELECT ean2.ancestor                                                                  AS name,
                ean2.ancestor                                                                  AS locationidentifier,
                ean2.hierarchy_identifier                                                      AS hierarchyidentifier,
                ean2.plan_identifier                                                           AS planidentifier,
                ean2.event_type                                                                AS eventtype,
                ean2.field_code                                                                AS fieldcode,
                ean2.data_capture_date                                                         AS datacapturedate,
                COALESCE(date_part('year'::text, ean2.data_capture_date), 0::double precision) AS year,
                sum(ean2.val)                                                                  AS sum,
                avg(ean2.val)                                                                  AS avg,
                percentile_cont(0.5::double precision) WITHIN GROUP (ORDER BY ean2.val)        AS median,
                min(ean2.val)                                                                  AS min,
                max(ean2.val)                                                                  AS max,
                count(ean2.val)                                                                AS count
         FROM import_aggregation_numeric ean2
         WHERE ean2.event_type = 'import'
           AND ean2.val <> 0
         GROUP BY ean2.hierarchy_identifier, ean2.ancestor, ean2.plan_identifier,
                  ean2.event_type, ean2.field_code, ean2.data_capture_date

         UNION ALL

         -- 2) User-set counts: the location itself + every ancestor
         SELECT anc.ancestor                                                                 AS name,
                anc.ancestor                                                                 AS locationidentifier,
                us.hierarchy_identifier                                                      AS hierarchyidentifier,
                us.plan_identifier                                                           AS planidentifier,
                us.event_type                                                                AS eventtype,
                us.field_code                                                                AS fieldcode,
                us.data_capture_date                                                         AS datacapturedate,
                COALESCE(date_part('year'::text, us.data_capture_date), 0::double precision) AS year,
                sum(us.val)                                                                  AS sum,
                NULL::double precision                                                       AS avg,
                NULL::double precision                                                       AS median,
                NULL::double precision                                                       AS min,
                NULL::double precision                                                       AS max,
                count(us.val)                                                                AS count
         FROM import_aggregation_numeric us
                  JOIN location_relationship lr
                       ON lr.location_identifier::text = us.ancestor
                           AND lr.location_hierarchy_identifier::text = us.hierarchy_identifier
                           AND lr.entity_status = 'ACTIVE'
                  CROSS JOIN LATERAL (
             SELECT DISTINCT a::text AS ancestor
             FROM unnest(array_append(COALESCE(lr.ancestry, '{}'::uuid[]), lr.location_identifier)) AS a
             ) anc
         WHERE us.event_type = 'user-set'
           AND us.val <> 0
         GROUP BY anc.ancestor, us.hierarchy_identifier, us.plan_identifier,
                  us.event_type, us.field_code, us.data_capture_date

         UNION ALL

         -- 3) Raster zonal stats
         SELECT r.location_identifier::text                                            AS name,
                r.location_identifier::text                                            AS locationidentifier,
                lr.location_hierarchy_identifier::text                                 AS hierarchyidentifier,
                NULL::character varying                                                AS planidentifier,
                'RASTER'::character varying                                            AS eventtype,
                r.tag                                                                  AS fieldcode,
                r.capture_date                                                         AS datacapturedate,
                COALESCE(date_part('year'::text, r.capture_date), 0::double precision) AS year,
                r.sum,
                r.mean                                                                 AS avg,
                NULL::double precision                                                 AS median,
                r.min,
                r.max,
                r.item_count                                                           AS count
         FROM location_stats r
                  JOIN location_relationship lr ON lr.location_identifier = r.location_identifier
                  JOIN location_hierarchy lh ON lh.identifier = lr.location_hierarchy_identifier
             AND lh.hierarchy_status = 'ACTIVE'
         WHERE r.entity_status::text = 'ACTIVE'::text) u;

-- Required for REFRESH MATERIALIZED VIEW CONCURRENTLY (unique, no WHERE clause)
CREATE UNIQUE INDEX mw_import_aggregate_numeric_by_date_id_idx
    ON public.mw_import_aggregate_numeric_by_date (id);

-- findYearRangePerTag / findLatestYearPerTag (hierarchy + tag, aggregating year)
CREATE INDEX mw_import_aggregate_numeric_by_date_hier_field_year_idx
    ON public.mw_import_aggregate_numeric_by_date (hierarchyidentifier, fieldcode, year);

-- findLocationsWithMetadata (location + hierarchy + tag + year)
CREATE INDEX mw_import_aggregate_numeric_by_date_loc_hier_field_year_idx
    ON public.mw_import_aggregate_numeric_by_date (locationidentifier, hierarchyidentifier, fieldcode, year);
