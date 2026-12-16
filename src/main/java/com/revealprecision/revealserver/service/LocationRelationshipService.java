package com.revealprecision.revealserver.service;

import com.revealprecision.revealserver.util.JtsGeometryUtil;
import static com.revealprecision.revealserver.constants.LocationConstants.STRUCTURE;

import com.revealprecision.revealserver.api.v1.dto.factory.LocationHierarchyResponseFactory;
import com.revealprecision.revealserver.api.v1.dto.response.GeoTreeResponse;
import com.revealprecision.revealserver.enums.EntityStatus;
import com.revealprecision.revealserver.exceptions.NotFoundException;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.domain.LocationHierarchy;
import com.revealprecision.revealserver.persistence.domain.LocationRelationship;
import com.revealprecision.revealserver.persistence.projection.LocationAndHigherParentProjection;
import com.revealprecision.revealserver.persistence.projection.LocationChildrenCountProjection;
import com.revealprecision.revealserver.persistence.projection.LocationMainData;
import com.revealprecision.revealserver.persistence.projection.LocationRelationshipAncestryIdentifierProjection;
import com.revealprecision.revealserver.persistence.projection.LocationRelationshipAncestryProjection;
import com.revealprecision.revealserver.persistence.projection.LocationRelationshipProjection;
import com.revealprecision.revealserver.persistence.projection.LocationWithParentProjection;
import com.revealprecision.revealserver.persistence.projection.ParentMapProjection;
import com.revealprecision.revealserver.persistence.projection.PlanLocationDetails;
import com.revealprecision.revealserver.persistence.repository.GeographicLevelRepository;
import com.revealprecision.revealserver.persistence.repository.LiteStructureCountRepository;
import com.revealprecision.revealserver.persistence.repository.LocationCountsRepository;
import com.revealprecision.revealserver.persistence.repository.LocationHierarchyRepository;
import com.revealprecision.revealserver.persistence.repository.LocationRelationshipRepository;
import com.revealprecision.revealserver.persistence.repository.LocationRepository;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.data.util.Pair;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class LocationRelationshipService {

  private final LocationRelationshipRepository locationRelationshipRepository;
  private final GeographicLevelRepository geographicLevelRepository;
  private final LocationRepository locationRepository;
  private final LocationHierarchyRepository locationHierarchyRepository;
  private final Environment env;
  private final LocationCountsRepository locationCountsRepository;
  private final LiteStructureCountRepository liteStructureCountRepository;
  private final LocationUtilService locationUtilService;

  @Autowired
  public LocationRelationshipService(LocationRelationshipRepository locationRelationshipRepository,
      GeographicLevelRepository geographicLevelRepository, LocationRepository locationRepository,
      LocationHierarchyRepository locationHierarchyRepository,
      Environment env, LocationCountsRepository locationCountsRepository,
      LiteStructureCountRepository liteStructureCountRepository,
      LocationUtilService locationUtilService) {
    this.locationRelationshipRepository = locationRelationshipRepository;
    this.geographicLevelRepository = geographicLevelRepository;
    this.locationRepository = locationRepository;
    this.locationHierarchyRepository = locationHierarchyRepository;
    this.env = env;
    this.locationCountsRepository = locationCountsRepository;
    this.liteStructureCountRepository = liteStructureCountRepository;
    this.locationUtilService = locationUtilService;
  }


  public Map<String, List<String>> getAncestryMap(List<String> locationIds){

    List<LocationRelationshipAncestryProjection> locationAncestryListsFromLocationIds = locationRelationshipRepository
        .getLocationAncestryListsFromLocationIds(
            locationIds.stream().map(UUID::fromString).collect(Collectors.toList()));

    Map<String, List<String>> collect = locationAncestryListsFromLocationIds
        .stream().collect(
            Collectors.groupingBy(LocationRelationshipAncestryProjection::getLocationIdentifier,
                Collectors.mapping(LocationRelationshipAncestryProjection::getAncestor,
                    Collectors.toList())));

    return collect;

  }


  public List<LocationWithParentProjection> getChildrenByGeoLevelNameWithinLocationListHierarchyAndServerVersion(
      List<UUID> parentIdentifiers,
      UUID locationHierarchyIdentifier, Long serverVersion, String geographicLevelName) {
    return locationRelationshipRepository.getChildrenByGeoLevelNameWithinLocationListHierarchyAndServerVersion(
        geographicLevelName, parentIdentifiers,
        locationHierarchyIdentifier, serverVersion);
  }

  public void deleteLocationRelationshipsForHierarchy(LocationHierarchy locationHierarchy) {
    List<LocationRelationship> locationRelationshipsToDelete = locationHierarchy
        .getLocationRelationships();
    if (!locationRelationshipsToDelete.isEmpty()) {
      locationRelationshipRepository.deleteAllById(
          locationRelationshipsToDelete.stream().map(LocationRelationship::getIdentifier).collect(
              Collectors.toList()));
    }
  }



  public void updateLocationRelationshipsForNewLocation(Location location) throws IOException {
    var locationHierarchies = locationHierarchyRepository
        .findLocationHierarchiesByNodeOrderContaining(location.getGeographicLevel().getName());
    for (var locationHierarchy : locationHierarchies) {

      Integer nodePosition =
          locationHierarchy.getNodeOrder().indexOf(location.getGeographicLevel().getName()) - 1;
      if (nodePosition < locationHierarchy.getNodeOrder().size() && nodePosition >= 0) {
        var parentGeographicLevelName = locationHierarchy.getNodeOrder()
            .get(nodePosition);

        var parentGeographicLevel = geographicLevelRepository.findByName(parentGeographicLevelName);

        var upperGeographicLevelLocations = locationRepository
            .findByGeographicLevelIdentifier(parentGeographicLevel.get()
                .getIdentifier());

        for (Location parentLocation : upperGeographicLevelLocations) {
          createParentChildRelationship(parentLocation, location,
              locationHierarchy);
        }
      } else if (nodePosition == -1) {
        locationUtilService.createRelationshipForRoot(location, locationHierarchy);
      }

      nodePosition =
          locationHierarchy.getNodeOrder().indexOf(location.getGeographicLevel().getName()) + 1;
      if (nodePosition < locationHierarchy.getNodeOrder().size()) {
        var lowerLevelGeographicLevelName = locationHierarchy.getNodeOrder()
            .get(nodePosition);
        var lowerGeographicLevel = geographicLevelRepository
            .findByName(lowerLevelGeographicLevelName);
        var lowerGeographicLevelLocations = locationRepository
            .findByGeographicLevelIdentifier(lowerGeographicLevel.get()
                .getIdentifier());

        for (Location childLocation : lowerGeographicLevelLocations) {
          createParentChildRelationship(location, childLocation,
              locationHierarchy);
        }
      }
    }
  }

  private void createParentChildRelationship(Location parentLocation, Location childLocation,
      LocationHierarchy locationHierarchy) throws IOException {
    String parentGeometry = JtsGeometryUtil.toGeoJsonString(parentLocation.getGeometry());
    String childGeometry = JtsGeometryUtil.toGeoJsonString(childLocation.getGeometry());
    if (locationRelationshipRepository.hasParentChildRelationship(parentGeometry, childGeometry)) {
      List<UUID> ancestry = getAncestryFromParentLocation(parentLocation, locationHierarchy);
      LocationRelationship locationRelationshipToSave = LocationRelationship.builder()
          .parentLocation(parentLocation)
          .location(childLocation)
          .locationHierarchy(locationHierarchy)
          .ancestry(ancestry)
          .build();
      locationRelationshipToSave.setEntityStatus(EntityStatus.ACTIVE);
      locationRelationshipRepository.save(locationRelationshipToSave);
    }
  }




  private List<UUID> getAncestryFromParentLocation(Location parentLocation,
      LocationHierarchy locationHierarchy) {
    List<UUID> ancestry = new ArrayList<>();
    if (parentLocation == null) {
      return ancestry;
    }
    Optional<LocationRelationship> locationRelationshipOptional = locationRelationshipRepository
        .findByLocationHierarchyIdentifierAndLocationIdentifier(
            locationHierarchy.getIdentifier(), parentLocation.getIdentifier());
    if (locationRelationshipOptional.isPresent()) {
      ancestry.addAll(locationRelationshipOptional.get().getAncestry());
    }
    ancestry.add(parentLocation.getIdentifier());
    return ancestry;
  }

  public List<LocationRelationship> getLocationRelationshipsForLocationHierarchy(
      LocationHierarchy locationHierarchy) {
    return locationRelationshipRepository.findByLocationHierarchyIdentifier(
        locationHierarchy.getIdentifier()).stream().map((LocationRelationship::new)).collect(
        Collectors.toList());
  }

  public List<LocationRelationship> getLocationRelationshipsWithoutStructuresForLocationHierarchy(
      LocationHierarchy locationHierarchy) {
    return locationRelationshipRepository.findLocationTreeWithoutStructures(
        locationHierarchy.getIdentifier()).stream().map((LocationRelationship::new)).collect(
        Collectors.toList());
  }

  public List<LocationRelationshipProjection> getLocationRelationshipsForLocationHierarchyId(
      String locationHierarchy) {
    return locationRelationshipRepository.findByLocationHierarchyIdentifier(
        UUID.fromString(locationHierarchy));
  }

  public List<LocationRelationshipProjection> getLocationRelationshipsNotLike(
      LocationHierarchy locationHierarchy, List<String> notLike) {
    return locationRelationshipRepository.findByLocationHierarchyWithoutStructuresNotLike(notLike);
  }

  public List<LocationRelationshipProjection> getLocationRelationshipsWithoutStructure(
      LocationHierarchy locationHierarchy) {
    return locationRelationshipRepository.findByLocationHierarchyWithoutStructures(
        locationHierarchy.getIdentifier());
  }

  public List<LocationChildrenCountProjection> getLocationChildrenCount(
      UUID locationHierarchyIdentifier) {
    return locationRelationshipRepository.getLocationChildrenCount(locationHierarchyIdentifier);
  }

  // children counts seen by a plan: shared locations and the sites/points of the plan's instance
  public List<LocationChildrenCountProjection> getLocationChildrenCountForPlan(
      UUID locationHierarchyIdentifier, UUID planIdentifier) {
    return locationRelationshipRepository.getLocationChildrenCountForPlan(
        locationHierarchyIdentifier, planIdentifier);
  }

  public List<LocationChildrenCountProjection> getLocationAssignedChildrenCount(
      UUID locationHierarchyIdentifier, UUID planIdentifier) {
    return locationRelationshipRepository.getLocationAssignedChildrenCount(
        locationHierarchyIdentifier, planIdentifier);
  }

  public long getNumberOfChildren(UUID locationIdentifier) {
    Optional<Long> response = locationRelationshipRepository.getChildrenNumber(locationIdentifier);
    if (response.isPresent()) {
      return response.get();
    }
    return 0;
  }


  public List<PlanLocationDetails> getLocationChildrenByLocationParentIdentifierAndPlanIdentifier(
      UUID parentLocationIdentifiers, UUID planIdentifier) {

    return locationRelationshipRepository.getLocationDetailsByParentIdAndPlanId(
        parentLocationIdentifiers, planIdentifier);
  }

  public List<PlanLocationDetails> getAssignedLocationChildrenByLocationParentIdentifierAndPlanIdentifier(
      UUID parentLocationIdentifiers, UUID planIdentifier) {
    return locationRelationshipRepository.getAssignedLocationDetailsByParentIdAndPlanId(
        parentLocationIdentifiers, planIdentifier);
  }

  public PlanLocationDetails getRootLocationDetailsByPlanId(UUID planIdentifier) {
    return locationRelationshipRepository.getRootLocationDetailsByAndPlanId(planIdentifier);
  }


  public Location findParentLocationByLocationIdAndHierarchyId(UUID locationIdentifier,
      UUID hierarchyIdentifier) {
    return locationRelationshipRepository.getParentLocationByLocationIdAndHierarchyId(
        locationIdentifier, hierarchyIdentifier);
  }



  public LocationRelationship getLocationRelationshipsForLocation(
      UUID locationHierarchyIdentifier, UUID locationIdentifier) {
    return locationRelationshipRepository.getFirstLocationRelationshipByLocation_IdentifierAndLocationHierarchy_Identifier(
        locationIdentifier, locationHierarchyIdentifier);
  }

  public Map<UUID, Location> getLocationRelationshipLocationsForLocations(
      UUID locationHierarchyIdentifier, List<UUID> locationIdentifiers) {
    return locationRelationshipRepository.getLocationRelationshipByLocation_IdentifierInAndLocationHierarchy_Identifier(
        locationIdentifiers, locationHierarchyIdentifier).stream().collect(
        Collectors.toMap(locationRelationship -> locationRelationship.getLocation().getIdentifier(),
            locationRelationship ->
                locationRelationship.getParentLocation() == null ? new Location()
                    : locationRelationship.getParentLocation(), (a, b) -> b));

  }
  public List<LocationRelationship> getLocationRelationshipsForLocations(
      UUID locationHierarchyIdentifier, List<UUID> locationIdentifiers) {
    return locationRelationshipRepository.getLocationRelationshipByLocation_IdentifierInAndLocationHierarchy_Identifier(
        locationIdentifiers, locationHierarchyIdentifier);

  }
  public Map<String, ParentMapProjection> getParentMap(
      UUID locationHierarchyIdentifier, List<UUID> locationIdentifiers) {
    List<ParentMapProjection> parentMap = locationRepository.getParentMap(locationIdentifiers,
        locationHierarchyIdentifier);

    return parentMap.stream()
        .collect(Collectors.toMap(ParentMapProjection::getLocationId, e -> e, (a, b) -> b));

  }
  @Async
  public void refreshLocationCountsView() {
    locationCountsRepository.refreshLocationCountsMaterializedView();
  }

  @Async
  public void refreshLocationRelationshipMaterializedView() {
    locationRelationshipRepository.refreshLocationRelationshipMaterializedView();
  }

  @Async
  public void refreshLiteStructureCountView() {
    liteStructureCountRepository.refreshLiteStructureCount();
  }

  public List<Location> getChildrenLocations(UUID hierarchyIdentifier, UUID locationIdentifier) {
    List<Location> children = locationRelationshipRepository.getChildren(hierarchyIdentifier,
        locationIdentifier);
    return children;
  }


  public Set<Location> getStructuresForPlanIfHierarchyHasStructure(
      LocationHierarchy locationHierarchy, List<Pair<UUID, String>> planLocations) {

    // 1. check if hierarchy has structures
    // 2. get the parent of structure from the hierarchy
    // 3. get children locations of the locations that has that parent node name
    // 4. If structure is not in hierarchy then get children of the lowest location level in hierarchy

    Set<Location> structureLocations = new HashSet<>();

    if (locationHierarchy.getNodeOrder().contains(STRUCTURE)) {
      Set<Location> structures = planLocations.stream()
          .filter(planLocation -> planLocation.getSecond().equals(
              locationHierarchy.getNodeOrder()
                  .get(locationHierarchy.getNodeOrder().indexOf(STRUCTURE) - 1))
          )
          .flatMap(filteredPlanLocation -> getChildrenLocations(
              locationHierarchy.getIdentifier(), filteredPlanLocation.getFirst())
              .stream()).collect(Collectors.toSet());
      structureLocations.addAll(structures);
    } else {
      Set<Location> structures = planLocations.stream()
          .filter(planLocation -> planLocation.getSecond().equals(
              locationHierarchy.getNodeOrder()
                  .get(locationHierarchy.getNodeOrder().size() - 1))
          ).flatMap(filteredPlanLocation -> getChildrenLocations(
              locationHierarchy.getIdentifier(), filteredPlanLocation.getFirst())
              .stream()).collect(Collectors.toSet());
      structureLocations.addAll(structures);
    }

    return structureLocations;
  }

  public Location getLocationParent(UUID locationIdentifier, UUID locationHierarchyIdentifier) {
    return locationRelationshipRepository.getParentLocationByLocationIdAndHierarchyId(
        locationIdentifier, locationHierarchyIdentifier);
  }


  public List<LocationMainData> getLocationsByHierarchyIdAndLevelName(UUID hierarchyIdentifier,
      String levelName) {
    return locationRelationshipRepository.getLocationsByHierarchyIdAndLevelName(hierarchyIdentifier,
        levelName);
  }

  public List<UUID> getAncestryForLocation(UUID locationId, UUID locationHierarchyId)
      throws NotFoundException {

    List<LocationRelationship> locationRelationships = locationRelationshipRepository.findLocationRelationshipsByLocation_IdentifierAndLocationHierarchy_Identifier(
        locationId, locationHierarchyId);

    if (locationRelationships != null && !locationRelationships.isEmpty()) {
      LocationRelationship locationRelationship = locationRelationships.get(0);
      if (locationRelationship.getAncestry() != null) {
        return locationRelationship.getAncestry();
      }
    }
    throw new NotFoundException("No Ancestry for location id " + locationId + " hierarchy " +
        locationHierarchyId);
  }

  public List<UUID> getChildrenLocationIdentifiersGivenParentIdentifiers(
      List<UUID> parentIdentifiers) {
    return locationRelationshipRepository.getDistinctChildrenLocationsGivenParentIds(
        parentIdentifiers);
  }

  public void createLocationRelationship(Location parentLocation, Location childLocation,
      LocationHierarchy hierarchy) {
    if (hierarchy == null) {
      return;
    }
    List<UUID> ancestry = new ArrayList<>();
    ancestry.add(parentLocation.getIdentifier());
    ancestry.addAll(
        locationRelationshipRepository.findByLocationHierarchyIdentifierAndLocationIdentifier(
            hierarchy.getIdentifier(), parentLocation.getIdentifier()).get().getAncestry());
    LocationRelationship locationRelationship = LocationRelationship.builder()
        .parentLocation(parentLocation)
        .location(childLocation)
        .locationHierarchy(hierarchy).ancestry(ancestry).build();
    locationRelationship.setEntityStatus(EntityStatus.ACTIVE);
    locationRelationshipRepository.save(
        locationRelationship);
  }

  public LocationAndHigherParentProjection getHigherLocationParentByLocationAndParentGeographicLevelType(
      UUID locationIdentifier,
      UUID locationHierarchyIdentifier, String parentGeographicLevelName) {
    return locationRelationshipRepository.getHigherLocationParentByLocationAndParentGeographicLevelType(
        locationIdentifier, locationHierarchyIdentifier, parentGeographicLevelName);
  }

  private List<LocationRelationshipAncestryIdentifierProjection> getRelationshipsByLocationIds(UUID locationHierarchy ,  List<UUID> locationIds, List<String> nodeList ) {
    if(CollectionUtils.isEmpty(nodeList)){
      return  locationRelationshipRepository.getRelationshipsByLocationIdsAndLocationHierarchy(locationIds, locationHierarchy);
    }
    else {
      return  locationRelationshipRepository.getRelationshipsByLocationIdsAndNodeListNotIn(locationIds, nodeList, locationHierarchy);
    }
  }
  

  public List<GeoTreeResponse> getFilteredGeoTreeByLocationIds(LocationHierarchy locationHierarchy, List<UUID> locationIds, List<String> nodeList ) {

    if (locationIds == null || locationIds.isEmpty()) {
      return new ArrayList<>();
    }

    List<LocationRelationshipAncestryIdentifierProjection> directRelationships = getRelationshipsByLocationIds(locationHierarchy.getIdentifier(), locationIds , nodeList);

    if (directRelationships.isEmpty()) {
      log.warn("No relationships found for provided locationIds");
      return new ArrayList<>();
    }

    Set<UUID> directIds = directRelationships.stream()
        .map(lr -> lr.getLocationIdentifier())
        .collect(Collectors.toSet());

    Set<UUID> ancestorIds = directRelationships.stream()
        .filter(lr -> lr.getAncestry() != null && !lr.getAncestry().isEmpty())
        .flatMap(lr -> lr.getAncestry().stream())
        .filter(id -> !directIds.contains(id))
        .collect(Collectors.toSet());


    List<LocationRelationshipAncestryIdentifierProjection> ancestorRelationships = ancestorIds.isEmpty()
        ? new ArrayList<>()
        : getRelationshipsByLocationIds(locationHierarchy.getIdentifier(), new ArrayList<>(ancestorIds) , nodeList);


    Set <UUID> locationRelationshipIds = new HashSet<>();

    ancestorRelationships.forEach(lr ->
        locationRelationshipIds.add(lr.getLocationIdentifier()));

    directRelationships.forEach(lr ->
        locationRelationshipIds.add(lr.getLocationIdentifier()));

    List<LocationRelationship> locationRelationshipsList = locationRelationshipRepository.findAllByLocationIds(new ArrayList<>(locationRelationshipIds), locationHierarchy.getIdentifier());

    List<LocationRelationship> uniqueLocationRelationshipsList =  locationRelationshipsList.stream()
                                                                .collect(Collectors.toMap(
                                                                    lr -> lr.getLocation().getIdentifier(),
                                                                    lr -> lr,
                                                                    (existing, replacement) -> existing
                                                                ))
                                                                .values()
                                                                .stream()
                                                                .collect(Collectors.toList());

    return LocationHierarchyResponseFactory.generateLocationTreeResponseWithoutGeom( uniqueLocationRelationshipsList);
  }
}

