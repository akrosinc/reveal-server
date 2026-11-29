-- Convert location.geometry (and its Envers audit copy) from GeoJSON jsonb to a PostGIS
-- geometry(Geometry,4326) column, mapped as org.locationtech.jts.geom.Geometry on the Location entity.
--
-- GeoJSON is always WGS84; ST_Force2D drops any Z ordinate because the typmod column is 2D.
-- Rows whose GeoJSON PostGIS cannot parse make this migration fail; find them beforehand with:
--   SELECT identifier FROM location
--   WHERE NOT (geometry ? 'type' AND geometry ? 'coordinates');

ALTER TABLE location
    ALTER COLUMN geometry TYPE geometry(Geometry, 4326)
        USING ST_SetSRID(ST_Force2D(ST_GeomFromGeoJSON(geometry::text)), 4326);

ALTER TABLE location_aud
    ALTER COLUMN geometry TYPE geometry(Geometry, 4326)
        USING ST_SetSRID(ST_Force2D(ST_GeomFromGeoJSON(geometry::text)), 4326);

CREATE INDEX IF NOT EXISTS idx_location_geometry
    ON location USING GIST (geometry);
