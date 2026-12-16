package com.revealprecision.revealserver.persistence.repository;

import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.domain.LocationRelationship;
import com.revealprecision.revealserver.persistence.projection.LocationAndHigherParentProjection;
import com.revealprecision.revealserver.persistence.projection.LocationChildrenCountProjection;
import com.revealprecision.revealserver.persistence.projection.LocationMainData;
import com.revealprecision.revealserver.persistence.projection.LocationRelationshipAncestryIdentifierProjection;
import com.revealprecision.revealserver.persistence.projection.LocationRelationshipAncestryProjection;
import com.revealprecision.revealserver.persistence.projection.LocationRelationshipProjection;
import com.revealprecision.revealserver.persistence.projection.LocationStructureCount;
import com.revealprecision.revealserver.persistence.projection.LocationWithParentProjection;
import com.revealprecision.revealserver.persistence.projection.PlanLocationDetails;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.transaction.Transactional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface LocationRelationshipRepository extends JpaRepository<LocationRelationship, UUID> {

    Optional<LocationRelationship> findByLocationHierarchyIdentifierAndLocationIdentifier(
        UUID locationHierarchyIdentifier, UUID locationIdentifier);

    // instance-owned locations directly under the given parents in a hierarchy
    @Query("SELECT lr FROM LocationRelationship lr "
        + "JOIN FETCH lr.location l "
        + "JOIN FETCH lr.parentLocation p "
        + "WHERE l.instanceIdentifier = :instanceIdentifier "
        + "AND lr.locationHierarchy.identifier = :locationHierarchyIdentifier "
        + "AND p.identifier IN :parentIdentifiers "
        + "ORDER BY l.name")
    List<LocationRelationship> findInstanceLocationsByParents(
        @Param("instanceIdentifier") UUID instanceIdentifier,
        @Param("locationHierarchyIdentifier") UUID locationHierarchyIdentifier,
        @Param("parentIdentifiers") Collection<UUID> parentIdentifiers);

    @Query(value =
        "SELECT cast(lr.identifier as varchar) identifier"
            + ", l.name locationName"
            + ", cast(l.identifier as varchar) locationIdentifier"
            + ", cast(lr.parent_identifier as varchar) parentIdentifier"
            + ", gl.name geographicLevelName FROM location_relationship lr "
            + "LEFT JOIN location l ON lr.location_identifier = l.identifier "
            + "LEFT JOIN geographic_level gl ON l.geographic_level_identifier = gl.identifier "
            + "WHERE l.instance_identifier IS NULL ", nativeQuery = true)
    List<LocationRelationshipProjection> findByLocationHierarchyIdentifier(
        UUID locationHierarchyIdentifier);

    @Query(value =
        "SELECT cast(lr.identifier as varchar) identifier"
            + ", l.name locationName"
            + ", cast(l.identifier as varchar) locationIdentifier"
            + ", cast(lr.parent_identifier as varchar) parentIdentifier"
            + ", gl.name geographicLevelName FROM location_relationship lr "
            + "LEFT JOIN location l ON lr.location_identifier = l.identifier "
            + "LEFT JOIN geographic_level gl ON l.geographic_level_identifier = gl.identifier "
            + "WHERE gl.name != 'structure' AND l.instance_identifier IS NULL ", nativeQuery = true)
    List<LocationRelationshipProjection> findLocationTreeWithoutStructures(
        UUID locationHierarchyIdentifier);

    @Query(value = "SELECT "
        + "CAST(l.identifier as varchar) as identifier,\n"
        + "l.name as name,\n"
        + "replace(ST_GeometryType(l.geometry), 'ST_', '') as type,\n"
        + "ST_AsGeoJSON(l.geometry, 15) as geometry,\n"
        + "l.status as status,\n"
        + "CAST(l.external_id as varchar) as externalId,\n"
        + "gl.name as geographicLevelName,\n"
        + "CAST(l.location_property as varchar) as locationProperty,\n"
        + "l.entity_status as entityStatus,\n"
        + "l.server_version as serverVersion,\n"
        + "l.hash_value as hashValue,\n"
        + "CAST(lr.parent_identifier as varchar) as parentIdentifier"
        + " FROM location_relationship lr "
        + "                  left JOIN location l on l.identifier = lr.location_identifier "
        + "                  LEFT JOIN geographic_level gl on l.geographic_level_identifier = gl.identifier "
        + "where lr.location_hierarchy_identifier = :locationHierarchyIdentifier "
        + "  AND gl.name = :geographicLevelName AND "
        + "        lr.parent_identifier in :locationIdentifierListString"
        + " and l.server_version >= :serverVersion and l.entity_status = 'ACTIVE'", nativeQuery = true)
    List<LocationWithParentProjection> getChildrenByGeoLevelNameWithinLocationListHierarchyAndServerVersion(
        @Param("geographicLevelName") String geographicLevelName,
        @Param("locationIdentifierListString") List<UUID> locationIdentifierListString,
        @Param("locationHierarchyIdentifier") UUID locationHierarchyIdentifier, Long serverVersion);

    /**
     * Locations visible to a set of organizations, at every geographic level. For every SELECTED
     * plan_assignment of the organizations on an ACTIVE plan, returns the selected location, all of
     * its descendants (structures included) and its ancestors (the path used to draw the map).
     * Only relationships of the plan's own hierarchy count, and the parent returned is the parent
     * in that hierarchy. No plan target level and no client-supplied hierarchy are involved.
     * Descendants come from the GIN-indexed ancestry array, so there is no recursive walk.
     * Instance scoping: a location is returned when it is shared (instance_identifier is null) or
     * owned by the instance of the plan that brought it into scope (sites and site points drawn
     * for that instance). Locations owned by another instance are never returned, even when they
     * sit under the same parent in the same hierarchy.
     * Geometry is a PostGIS column: type and GeoJSON are derived with ST_GeometryType and
     * ST_AsGeoJSON, the same way as the other location sync queries.
     */
    @Query(value = "WITH scope AS ( "
        + "  SELECT pl.location_identifier AS location_identifier, "
        + "    p.hierarchy_identifier AS hierarchy_identifier, "
        + "    p.instance_identifier AS instance_identifier "
        + "  FROM plan_assignment pa "
        + "  JOIN plan_locations pl ON pl.identifier = pa.plan_locations_identifier "
        + "  JOIN plan p ON p.identifier = pl.plan_identifier "
        + "  WHERE pa.organization_identifier IN (:organizationIds) "
        + "    AND pa.selected = true AND pa.entity_status = 'ACTIVE' "
        + "    AND pl.entity_status = 'ACTIVE' "
        + "    AND p.status = 'ACTIVE' AND p.entity_status = 'ACTIVE' "
        + "), scope_locations AS ( "
        + "  SELECT s.hierarchy_identifier, s.instance_identifier, s.location_identifier FROM scope s "
        + "  UNION "
        + "  SELECT s.hierarchy_identifier, s.instance_identifier, lr.location_identifier FROM scope s "
        + "  JOIN location_relationship lr ON lr.ancestry @> ARRAY[s.location_identifier] "
        + "    AND lr.location_hierarchy_identifier = s.hierarchy_identifier "
        + "  WHERE lr.entity_status = 'ACTIVE' "
        + "  UNION "
        + "  SELECT s.hierarchy_identifier, s.instance_identifier, unnest(lr.ancestry) FROM scope s "
        + "  JOIN location_relationship lr ON lr.location_identifier = s.location_identifier "
        + "    AND lr.location_hierarchy_identifier = s.hierarchy_identifier "
        + "  WHERE lr.entity_status = 'ACTIVE' "
        + "), rows AS ( "
        + "  SELECT DISTINCT ON (l.identifier) "
        + "    CAST(l.identifier as varchar) as identifier, "
        + "    l.name as name, "
        + "    replace(ST_GeometryType(l.geometry), 'ST_', '') as type, "
        + "    ST_AsGeoJSON(l.geometry, 15) as geometry, "
        + "    l.status as status, "
        + "    CAST(l.external_id as varchar) as externalId, "
        + "    gl.name as geographicLevelName, "
        + "    CAST(l.location_property as varchar) as locationProperty, "
        + "    l.entity_status as entityStatus, "
        + "    l.server_version as serverVersion, "
        + "    l.hash_value as hashValue, "
        + "    CAST(lr.parent_identifier as varchar) as parentIdentifier "
        + "  FROM scope_locations sl "
        + "  JOIN location l ON l.identifier = sl.location_identifier "
        + "  LEFT JOIN geographic_level gl ON gl.identifier = l.geographic_level_identifier "
        + "  LEFT JOIN location_relationship lr ON lr.location_identifier = sl.location_identifier "
        + "    AND lr.location_hierarchy_identifier = sl.hierarchy_identifier "
        + "    AND lr.entity_status = 'ACTIVE' "
        + "  WHERE l.entity_status = 'ACTIVE' AND l.server_version >= :serverVersion "
        + "    AND (l.instance_identifier IS NULL OR l.instance_identifier = sl.instance_identifier) "
        + "  ORDER BY l.identifier "
        + ") "
        + "SELECT * FROM rows ORDER BY serverVersion", nativeQuery = true)
    List<LocationWithParentProjection> getLocationsForAssignedOrganizations(
        @Param("organizationIds") List<UUID> organizationIds,
        @Param("serverVersion") Long serverVersion);

    @Query(value =
        "SELECT cast(lr.identifier as varchar) identifier, l.name locationName, cast(l.identifier as varchar) locationIdentifier, cast(lr.parent_identifier as varchar) parentIdentifier, gl.name geographicLevelName FROM location_relationship lr "
            + "LEFT JOIN location l ON lr.location_identifier = l.identifier "
            + "LEFT JOIN geographic_level gl ON l.geographic_level_identifier = gl.identifier "
            + "WHERE gl.name NOT LIKE 'structure' AND l.instance_identifier IS NULL", nativeQuery = true)
    List<LocationRelationshipProjection> findByLocationHierarchyWithoutStructures(
        UUID locationHierarchyIdentifier);

    @Query(value =
        "SELECT cast(lr.identifier as varchar) identifier, l.name locationName, cast(l.identifier as varchar) locationIdentifier, cast(lr.parent_identifier as varchar) parentIdentifier, gl.name geographicLevelName FROM location_relationship lr "
            + "LEFT JOIN location l ON lr.location_identifier = l.identifier "
            + "LEFT JOIN geographic_level gl ON l.geographic_level_identifier = gl.identifier "
            + "WHERE gl.name NOT IN :nodeList AND l.instance_identifier IS NULL", nativeQuery = true)
    List<LocationRelationshipProjection> findByLocationHierarchyWithoutStructuresNotLike(
        @Param("nodeList") List<String> nodeList);

    @Query(value =
        "select cast(lr.parent_identifier as varchar) as parentIdentifier, count(lr.parent_identifier) as childrenCount from location_relationship lr "
            + "inner join location l on l.identifier = lr.location_identifier "
            + "where lr.location_hierarchy_identifier = :locationHierarchyIdentifier "
            + "and l.instance_identifier IS NULL "
            + "group by lr.parent_identifier", nativeQuery = true)
    List<LocationChildrenCountProjection> getLocationChildrenCount(
        UUID locationHierarchyIdentifier);

    @Query(value =
        "select cast(lr.parent_identifier as varchar) as parentIdentifier, count(lr.parent_identifier) as childrenCount from location_relationship lr "
            + "inner join location l on l.identifier = lr.location_identifier "
            + "where lr.location_hierarchy_identifier = :locationHierarchyIdentifier "
            + "and (l.instance_identifier IS NULL OR l.instance_identifier = (SELECT p_i.instance_identifier FROM plan p_i WHERE p_i.identifier = :planIdentifier)) "
            + "group by lr.parent_identifier", nativeQuery = true)
    List<LocationChildrenCountProjection> getLocationChildrenCountForPlan(
        @Param("locationHierarchyIdentifier") UUID locationHierarchyIdentifier,
        @Param("planIdentifier") UUID planIdentifier);

    @Query(value =
        "select cast(lr.parent_identifier as varchar) as parentIdentifier, count(lr.parent_identifier) as childrenCount from location_relationship lr "
            + "inner join plan_locations pl on pl.plan_identifier = :planIdentifier and pl.location_identifier = lr.location_identifier "
            + "where lr.location_hierarchy_identifier = :locationHierarchyIdentifier "
            + "group by lr.parent_identifier", nativeQuery = true)
    List<LocationChildrenCountProjection> getLocationAssignedChildrenCount(
        UUID locationHierarchyIdentifier, UUID planIdentifier);

    @Query(value = "select count(*) from location_relationship lr "
        + "where lr.parent_identifier = :locationIdentifier "
        + "group by lr.parent_identifier", nativeQuery = true)
    Optional<Long> getChildrenNumber(UUID locationIdentifier);

    @Query(value = "SELECT ST_Contains (ST_AsText(ST_GeomFromGeoJSON(:parent)),ST_AsText(ST_Centroid(ST_GeomFromGeoJSON(:child))))", nativeQuery = true)
    Boolean hasParentChildRelationship(@Param("parent") String parent,
        @Param("child") String child);


    @Query(value = "select "
        + "new com.revealprecision.revealserver.persistence.projection.PlanLocationDetails(lr.location, count(pl), count(pa)) from LocationRelationship lr "
        + "left join PlanLocations pl on lr.location.identifier = pl.location.identifier and pl.plan.identifier = :planIdentifier "
        + "left join PlanAssignment pa on pa.planLocations.identifier = pl.identifier "
        + "where lr.parentLocation.identifier = :parentLocationIdentifier "
        + "and (lr.location.instanceIdentifier is null or lr.location.instanceIdentifier = (select p_i.instance.identifier from Plan p_i where p_i.identifier = :planIdentifier)) "
        + "group by lr.identifier")
    List<PlanLocationDetails> getLocationDetailsByParentIdAndPlanId(
        @Param("parentLocationIdentifier") UUID parentLocationIdentifier,
        @Param("planIdentifier") UUID planIdentifier);

    @Query(value = "select "
        + "new com.revealprecision.revealserver.persistence.projection.PlanLocationDetails(lr.location, count(pl), count(pa)) from LocationRelationship lr "
        + "inner join PlanLocations pl on lr.location.identifier = pl.location.identifier and pl.plan.identifier = :planIdentifier "
        + "left join PlanAssignment pa on pa.planLocations.identifier = pl.identifier "
        + "where lr.parentLocation.identifier = :parentLocationIdentifier group by lr.identifier")
    List<PlanLocationDetails> getAssignedLocationDetailsByParentIdAndPlanId(
        @Param("parentLocationIdentifier") UUID parentLocationIdentifier,
        @Param("planIdentifier") UUID planIdentifier);

    @Query(value = "select "
        + "new com.revealprecision.revealserver.persistence.projection.PlanLocationDetails(lr.location, count(pl), count(pa)) from LocationRelationship lr "
        + "left join PlanLocations pl on lr.location.identifier = pl.location.identifier and pl.plan.identifier = :planIdentifier "
        + "left join PlanAssignment pa on pa.planLocations.identifier = pl.identifier "
        + "where lr.parentLocation.identifier is null group by lr.identifier")
    PlanLocationDetails getRootLocationDetailsByAndPlanId(
        @Param("planIdentifier") UUID planIdentifier);


    @Query(value = "select lr.location " + "from LocationRelationship lr "
        + "where lr.locationHierarchy.identifier = :hierarchyIdentifier "
        + "and lr.parentLocation.identifier = :locationIdentifier")
    List<Location> getChildren(@Param("hierarchyIdentifier") UUID hierarchyIdentifier,
        @Param("locationIdentifier") UUID locationIdentifier);


    @Query(value = "select lr.parentLocation from LocationRelationship lr "
        + "where lr.location.identifier = :locationIdentifier "
        + "and lr.locationHierarchy.identifier = :hierarchyIdentifier")
    Location getParentLocationByLocationIdAndHierarchyId(
        @Param("locationIdentifier") UUID locationIdentifier,
        @Param("hierarchyIdentifier") UUID hierarchyIdentifier);


    LocationRelationship getFirstLocationRelationshipByLocation_IdentifierAndLocationHierarchy_Identifier(
        UUID locationIdentifier, UUID hierarchyIdentifier);

    List<LocationRelationship> getLocationRelationshipByLocation_IdentifierInAndLocationHierarchy_Identifier(
        List<UUID> locationIdentifiers, UUID hierarchyIdentifier);


    List<LocationRelationship> findLocationRelationshipsByLocation_IdentifierAndLocationHierarchy_Identifier(
        UUID locationIdentifier, UUID hierarchyIdentifier);


    @Query(value =
        "select new com.revealprecision.revealserver.persistence.projection.LocationMainData(l.identifier, l.name) from LocationRelationship lr "
            + "left join Location l on l.identifier = lr.location.identifier "
            + "where l.geographicLevel.name = :levelName and lr.locationHierarchy.identifier = :hierarchyIdentifier")
    List<LocationMainData> getLocationsByHierarchyIdAndLevelName(
        @Param("hierarchyIdentifier") UUID hierarchyIdentifier,
        @Param("levelName") String levelName);

    @Query(value =
        "select cast(lr.location_identifier as varchar) as identifier, ( select count(*) from location_relationship lre "
            + "left join location loc on loc.identifier = lre.location_identifier "
            + "left join geographic_level gle on gle.identifier = loc.geographic_level_identifier "
            + "where lr.location_identifier = any(lre.ancestry)  and gle.name = 'structure') as structureCount "
            + "from location_relationship lr "
            + "left join location l on lr.location_identifier = l.identifier "
            + "left join geographic_level gl on gl.identifier = l.geographic_level_identifier "
            + "where gl.name = :geographicLevel and lr.location_hierarchy_identifier = :hierarchyIdentifier", nativeQuery = true)
    List<LocationStructureCount> getNumberOfStructures(UUID hierarchyIdentifier,
        String geographicLevel);

    @Query(value =
        "select cast(lr.location_identifier as varchar) as identifier, ( select count(*) from location_relationship lre "
            + "left join location loc on loc.identifier = lre.location_identifier "
            + "left join geographic_level gle on gle.identifier = loc.geographic_level_identifier "
            + "where lr.location_identifier = any(lre.ancestry)  and gle.name = 'structure') as structureCount "
            + "from location_relationship lr "
            + "left join location l on lr.location_identifier = l.identifier "
            + "left join geographic_level gl on gl.identifier = l.geographic_level_identifier "
            + "where gl.name = :geographicLevel and lr.location_hierarchy_identifier = :hierarchyIdentifier", nativeQuery = true)
    List<LocationStructureCount> getNumberOfStructuresBasedOnParentId(UUID hierarchyIdentifier,
        String geographicLevel);

    @Query(value = "SELECT cast(lr.location_identifier as varchar) as locationIdentifier, cast(unnest(array_append(lr.ancestry,lr.location_identifier)) as varchar) as ancestor from location_relationship lr WHERE lr.location_identifier in :ids", nativeQuery = true)
    List<LocationRelationshipAncestryProjection> getLocationAncestryListsFromLocationIds(
        List<UUID> ids);

    @Query(value = "select distinct lr.location.identifier from LocationRelationship  lr where lr.parentLocation.identifier in (:parentIdentifiers)")
    List<UUID> getDistinctChildrenLocationsGivenParentIds(
        @Param("parentIdentifiers") List<UUID> parentIdentifiers);

    @Query(value = "REFRESH MATERIALIZED VIEW CONCURRENTLY location_relationships", nativeQuery = true)
    @Transactional
    @Modifying
    void refreshLocationRelationshipMaterializedView();

    @Query(value =
        "SELECT  DISTINCT  cast(l.identifier  as varchar) as locationIdentifier"
            + ", l.name as locationName"
            + ", gl.name as locationGeographicLevelName"
            + ", cast(lp.identifier as varchar) as higherLocationParentIdentifier"
            + ", lp.name as higherLocationParentName"
            + ", pgl.name as higherLocationParentGeographicLevelName "
            + "from location l\n"
            + "left join geographic_level gl on gl.identifier = l.geographic_level_identifier\n"
            + "left join \n"
            + "(SELECT arr.item_object, lr.location_identifier from location_relationship lr, LATERAL unnest(lr.ancestry) WITH ORDINALITY arr(item_object, \"position\")\n"
            + "WHERE lr.location_hierarchy_identifier = :locationHierarchyIdentifier"
            + ") ancestors  on ancestors.location_identifier = l.identifier\n"
            + "left join location lp on lp.identifier = ancestors.item_object\n"
            + "left join geographic_level pgl on pgl.identifier = lp.geographic_level_identifier\n"
            + "WHERE l.identifier = :locationIdentifier and pgl.name = :parentGeographicLevelName", nativeQuery = true)
    LocationAndHigherParentProjection getHigherLocationParentByLocationAndParentGeographicLevelType(
        UUID locationIdentifier, UUID locationHierarchyIdentifier,
        String parentGeographicLevelName);

    @Query(
        "SELECT lr.identifier as identifier,l.name as  locationName,l.identifier as locationIdentifier , "
            + "lr.parentLocation as parentIdentifier, gl.name as  geographicLevelName , lr.ancestry as ancestry "
            + " FROM LocationRelationship lr " +
            "JOIN  lr.location l " +
            "JOIN  l.geographicLevel gl " +
            "LEFT JOIN  lr.parentLocation " +
            "WHERE lr.location.identifier IN :locationIds and lr.locationHierarchy.identifier  = :locationHierarchy")
    List<LocationRelationshipAncestryIdentifierProjection> getRelationshipsByLocationIdsAndLocationHierarchy(List<UUID> locationIds, UUID locationHierarchy);

    @Query("SELECT lr.identifier as identifier,l.name as  locationName,l.identifier as locationIdentifier , "
        + "lr.parentLocation as parentIdentifier, gl.name as  geographicLevelName , lr.ancestry as ancestry "
        + " FROM LocationRelationship lr " +
        "JOIN  lr.location l " +
        "JOIN  l.geographicLevel gl " +
        "LEFT JOIN  lr.parentLocation " +
        "WHERE lr.location.identifier IN :locationIds AND gl.name NOT IN :nodeList  and lr.locationHierarchy.identifier  = :locationHierarchy")
    List<LocationRelationshipAncestryIdentifierProjection> getRelationshipsByLocationIdsAndNodeListNotIn(
        List<UUID> locationIds, List<String> nodeList, UUID locationHierarchy);

  @Query("SELECT lr FROM LocationRelationship lr " +
      "JOIN FETCH lr.location l " +
      "JOIN FETCH l.geographicLevel gl " +
      "LEFT JOIN FETCH lr.parentLocation pl " +
      "WHERE lr.location.identifier IN :locationIds and  lr.entityStatus = 'ACTIVE' and  "
      + "l.entityStatus = 'ACTIVE' and  gl.entityStatus = 'ACTIVE'  and lr.locationHierarchy.identifier  = :locationHierarchy")
  List<LocationRelationship> findAllByLocationIds(List<UUID> locationIds, UUID locationHierarchy);

    @Query("SELECT lr FROM LocationRelationship lr "
        + "JOIN FETCH lr.location l "
        + "LEFT JOIN FETCH lr.parentLocation pl "
        + "WHERE lr.locationHierarchy.identifier = :hierarchyIdentifier "
        + "AND lr.entityStatus = 'ACTIVE' "
        + "AND l.entityStatus = 'ACTIVE'")
    List<LocationRelationship> findAllByHierarchyIdentifierWithLocations(
        @Param("hierarchyIdentifier") UUID hierarchyIdentifier);
}
