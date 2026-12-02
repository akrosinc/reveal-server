package com.revealprecision.revealserver.api.v1.dto.factory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.revealprecision.revealserver.api.v1.dto.response.EntityMetadataResponse;
import com.revealprecision.revealserver.api.v1.dto.response.GeoTreeResponse;
import com.revealprecision.revealserver.api.v1.dto.response.LocationPropertyResponse;
import com.revealprecision.revealserver.api.v1.dto.response.LocationResponse;
import com.revealprecision.revealserver.constants.LocationConstants;
import com.revealprecision.revealserver.enums.SummaryEnum;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.domain.LocationRelationship;
import com.revealprecision.revealserver.persistence.es.HierarchyDetailsElastic;
import com.revealprecision.revealserver.persistence.es.LocationElastic;
import com.revealprecision.revealserver.persistence.projection.LocationWithAncestryProjection;
import com.revealprecision.revealserver.persistence.projection.LocationWithChildrenCountProjection;
import com.revealprecision.revealserver.persistence.projection.PlanLocationDetails;
import com.revealprecision.revealserver.util.JtsGeometryUtil;

import java.util.*;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.elasticsearch.common.document.DocumentField;
import org.elasticsearch.search.SearchHit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class LocationResponseFactory {

  public static LocationResponse fromEntity(Location location) {
    return LocationResponse.builder().identifier(location.getIdentifier())
        .type(location.getType()).geometry(JtsGeometryUtil.toGeoJson(location.getGeometry())).properties(
            LocationPropertyResponse.builder().name(location.getName()).status(location.getStatus())
                .externalId(location.getExternalId())
                .geographicLevel(location.getGeographicLevel().getName()).build()).build();
  }

  // an instance custom location (site) or point: a location owned by an instance, linked to its
  // parent through location_relationship
  public static LocationResponse fromInstanceCustomLocation(LocationRelationship relationship) {
    return LocationResponse.builder()
        .identifier(relationship.getLocation().getIdentifier())
        .type(LocationConstants.FEATURE)
        .geometry(JtsGeometryUtil.toGeoJson(relationship.getLocation().getGeometry()))
        .properties(instanceCustomLocationProperties(relationship))
        .build();
  }

  // location tree node of an instance custom location (no geometry, like the other tree nodes);
  // a custom location's points are its children
  public static GeoTreeResponse instanceCustomLocationToGeoTree(LocationRelationship relationship,
      List<LocationRelationship> children) {
    return GeoTreeResponse.builder()
        .identifier(relationship.getLocation().getIdentifier())
        .type(LocationConstants.FEATURE)
        .properties(instanceCustomLocationProperties(relationship))
        .children(children.stream()
            .map(child -> instanceCustomLocationToGeoTree(child, new ArrayList<>()))
            .collect(Collectors.toList()))
        .build();
  }

  // parentIdentifier is the shared Health Facility for a custom location, and the custom location
  // for a point
  private static LocationPropertyResponse instanceCustomLocationProperties(
      LocationRelationship relationship) {
    Location location = relationship.getLocation();
    String locationSubtype = location.getLocationProperty() == null ? null
        : location.getLocationProperty().getLocationSubtype();
    return LocationPropertyResponse.builder()
        .name(location.getName())
        .status(location.getStatus())
        .parentIdentifier(relationship.getParentLocation() == null ? null
            : relationship.getParentLocation().getIdentifier())
        .locationSubtype(locationSubtype)
        .build();
  }

  public static List<LocationResponse> fromEntityList(List<Location> locations) {
    return locations.stream().map(LocationResponseFactory::fromEntity)
        .collect(Collectors.toList());
  }

  public static LocationResponse fromEntityWithPopulationAndAncestry(Location location, String ancestryString, Long numberOfTeams) {
    List<String> ancestry = Collections.emptyList();
    if(ancestryString != null && !ancestryString.isEmpty()) {
      Gson gson = new Gson();
      String[] ancestryArray = gson.fromJson(ancestryString, String[].class);
      ancestry = Arrays.asList(ancestryArray);
    }
    return LocationResponse.builder()
            .identifier(location.getIdentifier())
            .type(location.getType())
            .geometry(JtsGeometryUtil.toGeoJson(location.getGeometry()))
            .ancestry(ancestry)
            .properties(
                    LocationPropertyResponse.builder()
                            .name(location.getName())
                            .status(location.getStatus())
                            .externalId(location.getExternalId())
                            .population(location.getPopulationData())
                            .geographicLevel(location.getGeographicLevel().getName())
                            .numberOfTeams(numberOfTeams)
                            .build()
            ).build();
  }

  public static LocationResponse fromEntityWithChildCount(Location location, Long childrenNumber) {
    return LocationResponse.builder()
        .identifier(location.getIdentifier())
        .type(location.getType())
        .geometry(JtsGeometryUtil.toGeoJson(location.getGeometry()))
        .properties(
            LocationPropertyResponse.builder()
                .name(location.getName())
                .status(location.getStatus())
                .externalId(location.getExternalId())
                .geographicLevel(location.getGeographicLevel().getName())
                .childrenNumber(childrenNumber)
                .build())
        .build();
  }

  public static LocationResponse fromEntityWithChildCountAndParent(Location location, Long childrenNumber, UUID parentIdentifier) {
    return LocationResponse.builder()
            .identifier(location.getIdentifier())
            .type(location.getType())
            .geometry(JtsGeometryUtil.toGeoJson(location.getGeometry()))
            .properties(
                    LocationPropertyResponse.builder()
                            .name(location.getName())
                            .status(location.getStatus())
                            .externalId(location.getExternalId())
                            .geographicLevel(location.getGeographicLevel().getName())
                            .childrenNumber(childrenNumber)
                            .parentIdentifier(parentIdentifier)
                            .build())
            .build();
  }

  public static LocationResponse fromEntitySummary(Location location) {
    return LocationResponse.builder().identifier(location.getIdentifier())
        .type(location.getType()).properties(
            LocationPropertyResponse.builder().name(location.getName()).status(location.getStatus())
                .externalId(location.getExternalId())
                .geographicLevel(location.getGeographicLevel().getName()).build()).build();
  }

  public static Page<LocationResponse> fromEntityPage(Page<Location> locations, Pageable pageable,
      SummaryEnum summary) {
    var locationsResponseContent = locations.getContent().stream()
        .map(summary.equals(SummaryEnum.TRUE) ? LocationResponseFactory::fromEntitySummary
            : LocationResponseFactory::fromEntity).collect(
            Collectors.toList());
    return new PageImpl<>(locationsResponseContent, pageable, locations.getTotalElements());
  }

  public static Page<LocationResponse> fromEntityWithChildrenCountToPage(Page<LocationWithChildrenCountProjection> locationsWithCount, Pageable pageable){
    var locations = locationsWithCount.getContent().stream().map(
            locationWithCount -> LocationResponseFactory.fromEntityWithChildCountAndParent(locationWithCount.getLocation(), locationWithCount.getChildrenCount(), locationWithCount.getParentIdentifier())
    ).collect(Collectors.toList());
    return new PageImpl<>(locations, pageable, locationsWithCount.getTotalElements());
  }

  public static LocationResponse fromPlanLocationDetails(PlanLocationDetails planLocationDetails,
      UUID parentIdentifier) {
    return LocationResponse.builder()
        .identifier(planLocationDetails.getLocation().getIdentifier())
        .type(planLocationDetails.getLocation().getType())
        .geometry(JtsGeometryUtil.toGeoJson(planLocationDetails.getLocation().getGeometry()))
        .properties(
            LocationPropertyResponse.builder()
                .name(planLocationDetails.getLocation().getName())
                .status(planLocationDetails.getLocation().getStatus())
                .externalId(planLocationDetails.getLocation().getExternalId())
                .geographicLevel(planLocationDetails.getLocation().getGeographicLevel().getName())
                .numberOfTeams(planLocationDetails.getAssignedTeams())
                .assigned(planLocationDetails.getAssignedLocations() > 0)
                .parentIdentifier(planLocationDetails.getParentLocation() == null ? parentIdentifier
                    : planLocationDetails.getParentLocation().getIdentifier())
                .childrenNumber(planLocationDetails.getChildrenNumber())
                .build())
        .build();
  }

  public static LocationResponse fromElasticModel(LocationElastic locationElastic,
      HierarchyDetailsElastic hierarchyDetailsElastic, List<EntityMetadataResponse> entityMetadataResponses) {
    LocationResponse feature = LocationResponse.builder()
        .geometry(locationElastic.getGeometry())
        .identifier(UUID.fromString(locationElastic.getId()))
        .type("Feature")
        .properties(LocationPropertyResponse.builder()
            .name(locationElastic.getName())
            .metadata(entityMetadataResponses)
            .geographicLevel(locationElastic.getLevel())
            .build())

        .build();

    if (hierarchyDetailsElastic != null) {
      try {
        if (hierarchyDetailsElastic.getParent() != null) {
          feature.getProperties().setParent(UUID.fromString(hierarchyDetailsElastic.getParent()));
        }
        if (hierarchyDetailsElastic.getAncestry() != null && !hierarchyDetailsElastic.getAncestry()
            .isEmpty()) {
          List<String> newAncestry = new ArrayList<>();
          newAncestry.add(locationElastic.getId());
          newAncestry.addAll(hierarchyDetailsElastic.getAncestry());
          feature.setAncestry(newAncestry);
        }

        feature.getProperties()
            .setGeographicLevelNodeNumber(hierarchyDetailsElastic.getGeographicLevelNumber());

      } catch (IllegalArgumentException e) {
        log.error("Cannot set parent Id of location {}", feature.getIdentifier(), e);
      }
    } else {
      feature.getProperties()
          .setGeographicLevelNodeNumber(0);
    }

    return feature;
  }

  public static LocationResponse fromSearchHit(SearchHit hit, Set<String> parents,
      String hierarchyId) throws JsonProcessingException {
    ObjectMapper mapper = new ObjectMapper();
    String source = hit.getSourceAsString();


    hit.getFields().get("meta");
    List<EntityMetadataResponse> collect = new ArrayList<>();
    log.trace("fromSearchHit processing meta");
    if (hit.getFields().size() > 0) {
      if (hit.getFields().containsKey("meta")) {

        DocumentField meta = hit.getFields().get("meta");

        collect = meta.getValues().stream().map(val -> {
          Double valueNumber1 = (Double) ((HashMap<?, ?>) val).get("valueNumber");
          return EntityMetadataResponse.builder()
              .value(valueNumber1 != null ? valueNumber1 : ((HashMap<?, ?>) val).get("value"))
              .type((String) ((HashMap<?, ?>) val).get("tag"))
              .fieldType((String) ((HashMap<?, ?>) val).get("fieldType"))
              .build();
        }).collect(Collectors.toList());

      }

    }
    log.trace("fromSearchHit processed meta");

    LocationElastic locationElastic = mapper.readValue(source, LocationElastic.class);

    log.trace("fromSearchHit unmarshalling location response");

    if (locationElastic.getHierarchyDetailsElastic() != null) {
      Set<String> id = new HashSet<>(List.of(locationElastic.getId()));
      if (locationElastic.getHierarchyDetailsElastic().get(hierarchyId).getAncestry() != null) {
        id.addAll(locationElastic.getHierarchyDetailsElastic().get(hierarchyId).getAncestry());
      }
      if (parents != null){
        parents.addAll(id);
      }
      log.trace("fromSearchHit returning response");
      return fromElasticModel(locationElastic,
          locationElastic.getHierarchyDetailsElastic().get(hierarchyId),collect);
    } else {
      log.trace("fromSearchHit returning response");
      return fromElasticModel(locationElastic, null,collect);
    }
  }

  public static List<LocationResponse> fromLocationWithAncestryProjectionList(
      List<LocationWithAncestryProjection> locations) {
    return locations.stream().map(LocationResponseFactory::fromLocationWithAncestryProjection).collect(
        Collectors.toList());
  }

  public static LocationResponse fromLocationWithAncestryProjection(
      LocationWithAncestryProjection locationWithAncestryProjection) {

    List<String> ancestry = Collections.emptyList();

    if(locationWithAncestryProjection.getAncestry() != null){
      String  ancestryString = locationWithAncestryProjection.getAncestry().toString();

      if(ancestryString != null && !ancestryString.isEmpty()) {
        Gson gson = new Gson();
        String[] ancestryArray = gson.fromJson(ancestryString, String[].class);
        ancestry = Arrays.asList(ancestryArray);
      }
    }



    return LocationResponse.builder().identifier(locationWithAncestryProjection.getLocation().getIdentifier())
        .type(locationWithAncestryProjection.getLocation().getType()).geometry(JtsGeometryUtil.toGeoJson(locationWithAncestryProjection.getLocation().getGeometry())).properties(
            LocationPropertyResponse.builder().name(locationWithAncestryProjection.getLocation().getName())
                .status(locationWithAncestryProjection.getLocation().getStatus())
                .externalId(locationWithAncestryProjection.getLocation().getExternalId())
                .geographicLevel(locationWithAncestryProjection.getLocation().getGeographicLevel().getName()).build())
        .ancestry(ancestry)
        .build();
  }
}
