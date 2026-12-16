package com.revealprecision.revealserver.service;

import com.revealprecision.revealserver.api.v1.dto.factory.LocationResponseFactory;
import com.revealprecision.revealserver.api.v1.dto.request.InstanceCustomLocationRequest;
import com.revealprecision.revealserver.api.v1.dto.request.InstanceLocationEntityTagCountRequest;
import com.revealprecision.revealserver.api.v1.dto.response.GeoTreeResponse;
import com.revealprecision.revealserver.api.v1.dto.response.InstanceLocationEntityTagCountResponse;
import com.revealprecision.revealserver.api.v1.dto.response.LocationResponse;
import com.revealprecision.revealserver.config.InstanceContext;
import com.revealprecision.revealserver.constants.EntityTagFieldTypes;
import com.revealprecision.revealserver.constants.LocationConstants;
import com.revealprecision.revealserver.enums.EntityStatus;
import com.revealprecision.revealserver.enums.LocationStatus;
import com.revealprecision.revealserver.exceptions.NotFoundException;
import com.revealprecision.revealserver.persistence.domain.EntityTag;
import com.revealprecision.revealserver.persistence.domain.GeographicLevel;
import com.revealprecision.revealserver.persistence.domain.Instance;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.domain.LocationProperty;
import com.revealprecision.revealserver.persistence.domain.LocationRelationship;
import com.revealprecision.revealserver.persistence.domain.Plan;
import com.revealprecision.revealserver.persistence.domain.aggregation.ImportAggregationNumeric;
import com.revealprecision.revealserver.persistence.projection.LocationEntityTagCountProjection;
import com.revealprecision.revealserver.persistence.repository.ImportAggregationNumericRepository;
import com.revealprecision.revealserver.persistence.repository.InstanceRepository;
import com.revealprecision.revealserver.persistence.repository.LocationRelationshipRepository;
import com.revealprecision.revealserver.persistence.repository.LocationRepository;
import com.revealprecision.revealserver.util.JtsGeometryUtil;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Point;
import org.springframework.data.util.Pair;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/*
Instance custom locations drawn under a shared Health Facility, and points inside a custom location.
Both are rows of the location table owned by an instance (location.instance_identifier), linked to
their parent through location_relationship in the instance's hierarchy. Always scoped to the instance
of the current request (X-Instance-ID, see InstanceContextFilter).
*/
@Service
@RequiredArgsConstructor
@Slf4j
public class InstanceCustomLocationService {

  private final InstanceRepository instanceRepository;
  private final LocationRepository locationRepository;
  private final LocationRelationshipRepository locationRelationshipRepository;
  private final GeographicLevelService geographicLevelService;
  private final EntityTagService entityTagService;
  private final ImportAggregationNumericRepository importAggregationNumericRepository;
  private final MetadataService metadataService;
  private final PlanService planService;
  private final PlanLocationsService planLocationsService;

  /** Creates a custom location and its points in one transaction; any failure rolls everything back. */
  @Transactional
  public List<LocationResponse> createCustomLocation(InstanceCustomLocationRequest request) {
    Instance instance = findInstanceById(InstanceContext.get());
    Location parentLocation = findParentLocation(request);
    Location customLocation = locationRepository.save(buildCustomLocation(
        Location.builder().instanceIdentifier(instance.getIdentifier()).build(), request));
    LocationRelationship customLocationRelationship = saveRelationship(instance, customLocation,
        parentLocation);
    List<LocationRelationship> points = savePoints(instance, customLocationRelationship, request);
    incrementParentLocationTag(instance, parentLocation, request.getTagName());
    assignToPlan(instance, request.getPlanIdentifier(), customLocation);
    return toResponses(customLocationRelationship, points);
  }

  /**
   * Adds the created custom location to a plan of the instance; PlanLocationsService#assignLocation
   * also adds its descendants (the points) according to the plan's intervention type.
   */
  private void assignToPlan(Instance instance, UUID planIdentifier, Location customLocation) {
    if (planIdentifier == null) {
      return;
    }
    Plan plan = planService.findPlanByIdentifier(planIdentifier);
    if (plan.getInstance() == null
        || !instance.getIdentifier().equals(plan.getInstance().getIdentifier())) {
      throw new IllegalArgumentException(
          "Plan " + planIdentifier + " does not belong to the current instance");
    }
    planLocationsService.assignLocation(planIdentifier, customLocation.getIdentifier());
  }

  /**
   * Adds one to the request's tag for the custom location's parent location: a 'user-set' row (no
   * dataCaptureDate) in import_aggregation_numeric for the instance's hierarchy, created with 1 when
   * absent. Only the parent location itself is updated, not its ancestors.
   */
  private void incrementParentLocationTag(Instance instance, Location parentLocation,
      String tagName) {
    if (StringUtils.isEmpty(tagName)) {
      return;
    }
    EntityTag entityTag = entityTagService.getEntityTagByTagName(tagName)
        .orElseThrow(() -> new IllegalArgumentException("Entity tag not found"));

    addToParentLocationTag(instance, parentLocation, entityTag.getTag(), 1);
  }

  /**
   * Takes one off the tag a custom location incremented on its parent location when it was created
   * (see {@link #incrementParentLocationTag}); never goes below 0, and does nothing when there is no
   * such row.
   */
  private void decrementParentLocationTag(Instance instance, Location parentLocation,
      String tagName) {
    addToParentLocationTag(instance, parentLocation, tagName, -1);
  }

  /**
   * Adds delta to the parent location's 'user-set' row for the tag. A missing row is created only for
   * a positive delta, and the value never goes below 0.
   */
  private void addToParentLocationTag(Instance instance, Location parentLocation, String tag,
      double delta) {
    if (StringUtils.isEmpty(tag) || parentLocation == null) {
      return;
    }
    Optional<ImportAggregationNumeric> existing = findParentLocationTagAggregation(instance,
        parentLocation, tag);
    if (existing.isEmpty() && delta <= 0) {
      return;
    }
    ImportAggregationNumeric aggregation = existing.orElseGet(() -> ImportAggregationNumeric.builder()
        .name(parentLocation.getName())
        .ancestor(parentLocation.getIdentifier().toString())
        .hierarchyIdentifier(instance.getLocationHierarchy().getIdentifier().toString())
        .fieldCode(tag)
        .eventType(EntityTagFieldTypes.USER_SET)
        .planIdentifier(instance.getIdentifier().toString())
        .val(0d)
        .build());
    double val = aggregation.getVal() == null ? 0d : aggregation.getVal();
    aggregation.setVal(Math.max(0d, val + delta));
    importAggregationNumericRepository.save(aggregation);
  }

  private Optional<ImportAggregationNumeric> findParentLocationTagAggregation(Instance instance,
      Location parentLocation, String tag) {
    return importAggregationNumericRepository
        .findByNameAndAncestorAndFieldCodeAndHierarchyIdentifierAndDataCaptureDateAndEventTypeAndPlanIdentifier(
            parentLocation.getName(), parentLocation.getIdentifier().toString(), tag,
            instance.getLocationHierarchy().getIdentifier().toString(), null,
            EntityTagFieldTypes.USER_SET, instance.getIdentifier().toString());
  }

  /** Custom locations of the current instance under a shared parent, each followed by its points. */
  public List<LocationResponse> getCustomLocations(UUID parentLocationId) {
    Instance instance = findInstanceById(InstanceContext.get());
    List<LocationRelationship> customLocations = findCustomLocations(instance,
        List.of(parentLocationId));
    if (customLocations.isEmpty()) {
      return new ArrayList<>();
    }
    Map<UUID, List<LocationRelationship>> pointsByCustomLocation = findPointsByCustomLocation(
        instance, customLocations);

    List<LocationResponse> response = new ArrayList<>();
    customLocations.forEach(customLocation -> response.addAll(toResponses(customLocation,
        pointsByCustomLocation.getOrDefault(customLocation.getLocation().getIdentifier(),
            new ArrayList<>()))));
    return response;
  }

  /**
   * Adds the instance's custom locations to a location tree: each custom location under its shared parent
   * (Health Facility) node, with its points as the custom location's children. Custom locations whose parent is not in
   * the tree (e.g. outside a user's filtered tree) are left out.
   */
  public void attachCustomLocationsToTree(UUID instanceId, List<GeoTreeResponse> tree) {
    if (instanceId == null || tree == null || tree.isEmpty()) {
      return;
    }
    Map<UUID, GeoTreeResponse> nodes = new HashMap<>();
    indexTree(tree, nodes);
    Instance instance = findInstanceById(instanceId);
    List<LocationRelationship> customLocations = findCustomLocations(instance, nodes.keySet());
    if (customLocations.isEmpty()) {
      return;
    }
    Map<UUID, List<LocationRelationship>> pointsByCustomLocation = findPointsByCustomLocation(
        instance, customLocations);

    customLocations.forEach(customLocation -> {
      GeoTreeResponse parent = nodes.get(customLocation.getParentLocation().getIdentifier());
      List<GeoTreeResponse> children = parent.getChildren() == null ? new ArrayList<>()
          : new ArrayList<>(parent.getChildren());
      children.add(LocationResponseFactory.instanceCustomLocationToGeoTree(customLocation,
          pointsByCustomLocation.getOrDefault(customLocation.getLocation().getIdentifier(),
              new ArrayList<>())));
      parent.setChildren(children);
    });
  }

  private void indexTree(List<GeoTreeResponse> tree, Map<UUID, GeoTreeResponse> nodes) {
    if (tree == null) {
      return;
    }
    tree.forEach(node -> {
      nodes.put(node.getIdentifier(), node);
      indexTree(node.getChildren(), nodes);
    });
  }

  /**
   * Sets counts of numeric entity tags for a location, through the same import aggregation tables
   * as a dataset upload (MetadataService#updateDB): like an upload, the value is written for the
   * location and each of its ancestors (location_relationship ancestry), stored with the current
   * instance's hierarchy identifier, and replaces the previous value for the same location, tag and
   * dataCaptureDate.
   */
  public void setLocationEntityTagCounts(InstanceLocationEntityTagCountRequest request) {
    if (StringUtils.isEmpty(request.getTag())) {
      return;
    }
    Instance instance = findInstanceById(InstanceContext.get());
    Location location = locationRepository.findById(request.getLocationId())
        .filter(found -> isVisibleTo(found, instance))
        .orElseThrow(() -> new IllegalArgumentException("Location not found"));

    EntityTag entityTag = entityTagService.getEntityTagByTagName(request.getTag())
        .orElseThrow(() -> new IllegalArgumentException("Entity tag not found"));

    String hierarchyIdentifier = instance.getLocationHierarchy().getIdentifier().toString();

    metadataService.updateDB(
        location.getName(), location.getIdentifier().toString(), request.getCount(), entityTag.getTag(),
        entityTag.getValueType(), hierarchyIdentifier, request.getDataCaptureDate(),
        EntityTagFieldTypes.USER_SET, instance.getIdentifier().toString());
  }

  /**
   * Entity tag counts of a location, as set by {@link #setLocationEntityTagCounts}, for the current
   * instance's hierarchy and the given dataCaptureDate (null: the values set without a date). Every
   * requested tag is returned; count and total are null when nothing was set.
   */
  public InstanceLocationEntityTagCountResponse getLocationEntityTagCounts(UUID locationId,
      List<String> tags, LocalDate dataCaptureDate) {
    Instance instance = findInstanceById(InstanceContext.get());
    Location location = locationRepository.findById(locationId)
        .filter(found -> isVisibleTo(found, instance))
        .orElseThrow(() -> new NotFoundException(Pair.of("identifier", locationId), Location.class));
    List<String> tagNames = tags == null ? new ArrayList<>()
        : tags.stream().distinct().collect(Collectors.toList());

    Map<String, LocationEntityTagCountProjection> counts = new HashMap<>();
    if (!tagNames.isEmpty()) {
      String hierarchyIdentifier = instance.getLocationHierarchy().getIdentifier().toString();
      String ancestor = location.getIdentifier().toString();
      String planIdentifier = instance.getIdentifier().toString();
      (dataCaptureDate == null
          ? importAggregationNumericRepository.findTagCountsByLocationWithoutDataCaptureDate(
              ancestor, location.getName(), hierarchyIdentifier, tagNames, planIdentifier)
          : importAggregationNumericRepository.findTagCountsByLocationAndDataCaptureDate(
              ancestor, location.getName(), hierarchyIdentifier, tagNames, dataCaptureDate,
              planIdentifier))
          .forEach(row -> counts.put(row.getTag(), row));
    }

    return InstanceLocationEntityTagCountResponse.builder()
        .locationId(location.getIdentifier())
        .dataCaptureDate(dataCaptureDate)
        .tags(tagNames.stream().map(tag -> {
          LocationEntityTagCountProjection row = counts.get(tag);
          return InstanceLocationEntityTagCountResponse.TagCount.builder()
              .tag(tag)
              .count(row == null ? null : row.getOwnCount())
              .total(row == null ? null : row.getTotalCount())
              .build();
        }).collect(Collectors.toList()))
        .build();
  }

  /**
   * Updates a custom location of the current instance. When points are sent they replace the current points
   * of the custom location; a point subtype is always re-derived from the custom location.
   */
  @Transactional
  public List<LocationResponse> updateCustomLocation(UUID identifier, InstanceCustomLocationRequest request) {
    Instance instance = findInstanceById(InstanceContext.get());
    LocationRelationship customLocationRelationship = findCustomLocation(instance, identifier);
    Location previousParentLocation = customLocationRelationship.getParentLocation();
    Location parentLocation = findParentLocation(request);

    Location customLocation = locationRepository.save(
        buildCustomLocation(customLocationRelationship.getLocation(), request));
    customLocationRelationship.setLocation(customLocation);
    if (previousParentLocation == null
        || !previousParentLocation.getIdentifier().equals(parentLocation.getIdentifier())) {
      customLocationRelationship.setParentLocation(parentLocation);
      customLocationRelationship.setAncestry(
          childAncestry(findRelationship(instance, parentLocation)));
      customLocationRelationship = locationRelationshipRepository.save(customLocationRelationship);
    }
    moveParentLocationTag(instance, previousParentLocation, parentLocation, request.getTagName());

    List<LocationRelationship> currentPoints = findPoints(instance, customLocationRelationship);
    List<LocationRelationship> points;
    if (request.getPoints() == null) {
      String pointSubtype = locationSubtype(request);
      GeographicLevel pointGeographicLevel = findGeographicLevel(request.getPointGeographicLevelName());
      List<UUID> pointAncestry = childAncestry(customLocationRelationship);
      currentPoints.forEach(point -> {
        Location pointLocation = point.getLocation();
        if (pointLocation.getLocationProperty() == null) {
          pointLocation.setLocationProperty(buildMetadata(pointLocation.getName(), pointSubtype));
        } else {
          pointLocation.getLocationProperty().setLocationSubtype(pointSubtype);
        }
        pointLocation.setGeographicLevel(pointGeographicLevel);
        point.setLocation(locationRepository.save(pointLocation));
        // the custom location may have moved to another parent
        point.setAncestry(new ArrayList<>(pointAncestry));
      });
      points = locationRelationshipRepository.saveAll(currentPoints);
    } else {
      deleteAll(currentPoints);
      points = savePoints(instance, customLocationRelationship, request);
    }
    return toResponses(customLocationRelationship, points);
  }

  /**
   * When a custom location's parent changes, moves the count for the request's tag from the previous
   * parent location to the new one.
   */
  private void moveParentLocationTag(Instance instance, Location previousParentLocation,
      Location parentLocation, String tagName) {
    if (StringUtils.isEmpty(tagName) || previousParentLocation == null
        || parentLocation == null
        || previousParentLocation.getIdentifier().equals(parentLocation.getIdentifier())) {
      return;
    }
    addToParentLocationTag(instance, previousParentLocation, tagName, -1);
    addToParentLocationTag(instance, parentLocation, tagName, 1);
  }

  /**
   * Soft-deletes a custom location of the current instance with its points (the locations and their
   * location_relationship rows). When tagName is given, takes one off that tag on the custom
   * location's parent location.
   */
  @Transactional
  public void deleteCustomLocation(UUID identifier, String tagName) {
    Instance instance = findInstanceById(InstanceContext.get());
    LocationRelationship customLocation = findCustomLocation(instance, identifier);
    deleteAll(findPoints(instance, customLocation));
    deleteAll(List.of(customLocation));
    decrementParentLocationTag(instance, customLocation.getParentLocation(), tagName);
  }

  private void deleteAll(List<LocationRelationship> relationships) {
    if (relationships.isEmpty()) {
      return;
    }
    List<Location> locations = relationships.stream().map(LocationRelationship::getLocation)
        .collect(Collectors.toList());
    locationRelationshipRepository.deleteAll(relationships);
    locationRepository.deleteAll(locations);
  }

  // a location owned by the instance, with its relationship in the instance's hierarchy
  private LocationRelationship findCustomLocation(Instance instance, UUID identifier) {
    Location location = locationRepository
        .findByIdentifierAndInstanceIdentifier(identifier, instance.getIdentifier())
        .orElseThrow(() -> new NotFoundException(
            Pair.of(Location.Fields.identifier, identifier), Location.class));
    return locationRelationshipRepository
        .findByLocationHierarchyIdentifierAndLocationIdentifier(
            instance.getLocationHierarchy().getIdentifier(), location.getIdentifier())
        .orElseThrow(() -> new NotFoundException(
            Pair.of(Location.Fields.identifier, identifier), LocationRelationship.class));
  }

  // custom locations of the instance directly under the given shared locations; points are left
  // out, their parent is a custom location and not a shared one
  private List<LocationRelationship> findCustomLocations(Instance instance,
      Collection<UUID> parentIdentifiers) {
    if (parentIdentifiers.isEmpty()) {
      return new ArrayList<>();
    }
    return locationRelationshipRepository.findInstanceLocationsByParents(instance.getIdentifier(),
            instance.getLocationHierarchy().getIdentifier(), parentIdentifiers)
        .stream()
        .filter(relationship -> relationship.getParentLocation().getInstanceIdentifier() == null)
        .collect(Collectors.toList());
  }

  private Map<UUID, List<LocationRelationship>> findPointsByCustomLocation(Instance instance,
      List<LocationRelationship> customLocations) {
    List<UUID> customLocationIds = customLocations.stream()
        .map(customLocation -> customLocation.getLocation().getIdentifier())
        .collect(Collectors.toList());
    return locationRelationshipRepository.findInstanceLocationsByParents(instance.getIdentifier(),
            instance.getLocationHierarchy().getIdentifier(), customLocationIds)
        .stream()
        .collect(Collectors.groupingBy(point -> point.getParentLocation().getIdentifier()));
  }

  private List<LocationRelationship> findPoints(Instance instance,
      LocationRelationship customLocation) {
    return locationRelationshipRepository.findInstanceLocationsByParents(instance.getIdentifier(),
        instance.getLocationHierarchy().getIdentifier(),
        List.of(customLocation.getLocation().getIdentifier()));
  }

  private List<LocationResponse> toResponses(LocationRelationship customLocation,
      List<LocationRelationship> points) {
    List<LocationResponse> response = new ArrayList<>();
    response.add(LocationResponseFactory.fromInstanceCustomLocation(customLocation));
    points.forEach(point -> response.add(LocationResponseFactory.fromInstanceCustomLocation(point)));
    return response;
  }

  private Location findParentLocation(InstanceCustomLocationRequest request) {
    if (request.getParentLocationIdentifier() == null) {
      throw new IllegalArgumentException("parentLocationIdentifier is required");
    }
    return locationRepository.findById(request.getParentLocationIdentifier()).orElseThrow(
        () -> new NotFoundException("Parent location not found"));
  }

  private Location buildCustomLocation(Location customLocation,
      InstanceCustomLocationRequest request) {
    String locationSubtype = locationSubtype(request);
    GeographicLevel boundaryGeographicLevel = findGeographicLevel(request.getBoundaryGeographicLevelName());
    Geometry boundary = JtsGeometryUtil.withWgs84Srid(request.getLocationBoundary());
    LocationProperty metadata = buildMetadata(request.getName(), locationSubtype);
    customLocation.setType(LocationConstants.FEATURE);
    customLocation.setName(request.getName());
    customLocation.setStatus(LocationStatus.ACTIVE);
    customLocation.setGeographicLevel(boundaryGeographicLevel);
    customLocation.setGeometry(boundary);
    customLocation.setLocationProperty(metadata);
    customLocation.setEntityStatus(EntityStatus.ACTIVE);
    return customLocation;
  }

  /**
   * Links a location of the instance to its parent in the instance's hierarchy; the ancestry is the
   * parent's ancestry followed by the parent, as for any other location of the hierarchy.
   */
  private LocationRelationship saveRelationship(Instance instance, Location location,
      Location parentLocation) {
    LocationRelationship relationship = LocationRelationship.builder()
        .locationHierarchy(instance.getLocationHierarchy())
        .location(location)
        .parentLocation(parentLocation)
        .ancestry(childAncestry(findRelationship(instance, parentLocation)))
        .build();
    relationship.setEntityStatus(EntityStatus.ACTIVE);
    return locationRelationshipRepository.save(relationship);
  }

  private LocationRelationship findRelationship(Instance instance, Location location) {
    return locationRelationshipRepository
        .findByLocationHierarchyIdentifierAndLocationIdentifier(
            instance.getLocationHierarchy().getIdentifier(), location.getIdentifier())
        .orElseThrow(() -> new IllegalArgumentException(
            "Location " + location.getIdentifier() + " is not in the instance's hierarchy"));
  }

  private List<UUID> childAncestry(LocationRelationship parentRelationship) {
    List<UUID> ancestry = parentRelationship.getAncestry() == null ? new ArrayList<>()
        : new ArrayList<>(parentRelationship.getAncestry());
    ancestry.add(parentRelationship.getLocation().getIdentifier());
    return ancestry;
  }

  // a shared location, or one owned by the instance
  private boolean isVisibleTo(Location location, Instance instance) {
    return location.getInstanceIdentifier() == null
        || location.getInstanceIdentifier().equals(instance.getIdentifier());
  }

  // a point always has the same subtype as its custom location
  private String locationSubtype(InstanceCustomLocationRequest request) {
    return request.getLocationSubtype() == null ? null : request.getLocationSubtype().name();
  }

  private List<LocationRelationship> savePoints(Instance instance,
      LocationRelationship customLocationRelationship, InstanceCustomLocationRequest request) {
    if (request.getPoints() == null || request.getPoints().isEmpty()) {
      return new ArrayList<>();
    }
    Location customLocation = customLocationRelationship.getLocation();
    String pointSubtype = locationSubtype(request);
    GeographicLevel pointGeographicLevel = findGeographicLevel(request.getPointGeographicLevelName());
    List<UUID> pointAncestry = childAncestry(customLocationRelationship);
    List<LocationRelationship> points = new ArrayList<>();
    for (int i = 0; i < request.getPoints().size(); i++) {
      Point point = request.getPoints().get(i);
      String name = customLocation.getName() + " point " + (i + 1);
      Location pointLocation = Location.builder()
          .instanceIdentifier(instance.getIdentifier())
          .type(LocationConstants.FEATURE)
          .name(name)
          .status(LocationStatus.ACTIVE)
          .geographicLevel(pointGeographicLevel)
          .geometry(JtsGeometryUtil.withWgs84Srid(point))
          .locationProperty(buildMetadata(name, pointSubtype))
          .build();
      pointLocation.setEntityStatus(EntityStatus.ACTIVE);

      LocationRelationship relationship = LocationRelationship.builder()
          .locationHierarchy(instance.getLocationHierarchy())
          .location(locationRepository.save(pointLocation))
          .parentLocation(customLocation)
          .ancestry(new ArrayList<>(pointAncestry))
          .build();
      relationship.setEntityStatus(EntityStatus.ACTIVE);
      points.add(relationship);
    }
    return locationRelationshipRepository.saveAll(points);
  }

  private GeographicLevel findGeographicLevel(String name) {
    return name == null || name.isBlank() ? null : geographicLevelService.findByName(name);
  }

  private LocationProperty buildMetadata(String name, String locationSubtype) {
    return LocationProperty.builder()
        .name(name)
        .status(LocationStatus.ACTIVE)
        .locationSubtype(locationSubtype)
        .build();
  }

  private Instance findInstanceById(UUID identifier) {
    return instanceRepository.findById(identifier)
        .orElseThrow(
            () -> new NotFoundException(Pair.of("identifier", identifier), Instance.class));
  }
}
