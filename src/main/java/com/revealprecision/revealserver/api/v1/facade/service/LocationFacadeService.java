package com.revealprecision.revealserver.api.v1.facade.service;

import com.revealprecision.revealserver.api.v1.dto.request.LocationRequest;
import com.revealprecision.revealserver.api.v1.facade.factory.LocationRequestFactory;
import com.revealprecision.revealserver.api.v1.facade.factory.PhysicalLocationResponseFactory;
import com.revealprecision.revealserver.api.v1.facade.models.CreateLocationRequest;
import com.revealprecision.revealserver.api.v1.facade.models.PhysicalLocation;
import com.revealprecision.revealserver.api.v1.facade.request.LocationSyncRequest;
import com.revealprecision.revealserver.constants.LocationConstants;
import com.revealprecision.revealserver.persistence.domain.Organization;
import com.revealprecision.revealserver.persistence.domain.Plan;
import com.revealprecision.revealserver.persistence.projection.LocationWithParentProjection;
import com.revealprecision.revealserver.persistence.repository.LocationRelationshipRepository;
import com.revealprecision.revealserver.service.LocationRelationshipService;
import com.revealprecision.revealserver.service.LocationService;
import com.revealprecision.revealserver.service.UserService;
import com.revealprecision.revealserver.service.PlanService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class LocationFacadeService {

  public static final String TOTAL_RECORDS = "total_records";

  private final LocationService locationService;

  private final LocationRelationshipService locationRelationshipService;

  private final PhysicalLocationResponseFactory physicalLocationResponseFactory;

  private final PlanService planService;

  private final LocationRelationshipRepository locationRelationshipRepository;

  private final UserService userService;

  public List<PhysicalLocation> syncLocations(LocationSyncRequest locationSyncRequest,
      UUID hierarchyIdentifier) {
    boolean isJurisdiction = locationSyncRequest.getIsJurisdiction();
    List<PhysicalLocation> physicalLocations;
    if (isJurisdiction) {
      physicalLocations = getLocationsByJurisdictionsWithoutGeometry(locationSyncRequest);
    } else {
      physicalLocations = getStructuresWithoutGeometry(locationSyncRequest, hierarchyIdentifier);
    }
    return physicalLocations;

  }

  /**
   * Assignment driven location sync: every location the caller's organizations can see (selected
   * assignment locations, their descendants at every level and their ancestors), each with its
   * parent in the plan's own hierarchy. Replaces the jurisdiction / structure split on the client.
   */
  public List<PhysicalLocation> syncLocationsByAssignment(Long serverVersion) {
    List<UUID> organizationIds = userService.getCurrentUser().getOrganizations().stream()
        .map(Organization::getIdentifier).collect(Collectors.toList());
    if (organizationIds.isEmpty()) {
      return new ArrayList<>();
    }
    return locationRelationshipRepository
        .getLocationsForAssignedOrganizations(organizationIds,
            serverVersion == null ? 0L : serverVersion)
        .stream()
        .map(physicalLocationResponseFactory::fromLocationWithParentProjection)
        .collect(Collectors.toList());
  }

  public HttpHeaders addCountToHeaders(Long count,
      HttpHeaders headers) {
    headers.add(TOTAL_RECORDS, String.valueOf(count));
    return headers;
  }

  /**
   * Saves synced locations. When a plan is given, the locations belong to the plan's instance and
   * are linked in the plan's hierarchy (unless a hierarchy is given explicitly). Without a plan,
   * the locations are added to the given (or active) hierarchy with no instance.
   */
  public Set<String> saveSyncedLocations(List<CreateLocationRequest> createLocationRequests,
      UUID planIdentifier, UUID hierarchyIdentifier) {
    UUID instanceIdentifier = null;
    if (planIdentifier != null) {
      Plan plan = planService.findPlanByIdentifier(planIdentifier);
      if (plan.getInstance() != null) {
        instanceIdentifier = plan.getInstance().getIdentifier();
      }
      if (hierarchyIdentifier == null && plan.getLocationHierarchy() != null) {
        hierarchyIdentifier = plan.getLocationHierarchy().getIdentifier();
      }
    }
    Set<String> locationRequestsWithErrors = new HashSet<>();
    Map<LocationRequest, UUID> locationRequestWithParent = LocationRequestFactory
        .fromPhysicalLocationRequests(createLocationRequests);
    for (Entry<LocationRequest, UUID> locationRequestUUIDEntry : locationRequestWithParent.entrySet()) {
      try {
        locationService.createLocation(locationRequestUUIDEntry.getKey(),
            locationRequestUUIDEntry.getValue(), true, hierarchyIdentifier, instanceIdentifier);
      } catch (Exception e) {
        log.error(e.getMessage(), e);
        locationRequestsWithErrors.add(
            locationRequestUUIDEntry.getKey().getProperties().getExternalId().toString());
      }
    }
    return locationRequestsWithErrors;
  }


  private List<PhysicalLocation> getStructuresWithoutGeometry(LocationSyncRequest locationSyncRequest,
      UUID hierarchyIdentifier) {

    if (locationSyncRequest.getParentId() != null) {
      List<UUID> parents = locationSyncRequest.getParentId().stream()
          .filter(parent -> !parent.isBlank())
          .map(UUID::fromString)
          .collect(
              Collectors.toList());

      if (!parents.isEmpty()) {
        return locationRelationshipService
            .getChildrenByGeoLevelNameWithinLocationListHierarchyAndServerVersion(
                parents
                , hierarchyIdentifier
                , locationSyncRequest.getServerVersion()
                , LocationConstants.STRUCTURE
            )
            .stream()
            .map(physicalLocationResponseFactory::fromLocationWithParentProjection)
            .collect(Collectors.toList());
      }
    }
    return new ArrayList<>();
  }

  private List<PhysicalLocation> getLocationsByJurisdictionsWithoutGeometry(
      LocationSyncRequest locationSyncRequest) {
    List<LocationWithParentProjection> locations;
    List<String> requestLocationIds = locationSyncRequest.getLocationIds();
    if (requestLocationIds != null && !requestLocationIds.isEmpty()) {
      List<UUID> locationIdentifiers = extractLocationIdentifiers(
          locationSyncRequest.getLocationIds());
      //TODO: until we find way to differentiate target level and structures
      locations = locationService.getAllNotStructuresByIdentifiersAndServerVersion(
          locationIdentifiers, locationSyncRequest.getServerVersion());
    } else {
      //TODO: until we find way to differentiate target level and structures
      locations = locationService.getAllNotStructureByNamesAndServerVersion(
          locationSyncRequest.getLocationNames(), locationSyncRequest.getServerVersion());
    }
    return locations.stream()
        .map(physicalLocationResponseFactory::fromLocationWithParentProjection)
        .collect(
            Collectors.toList());
  }

  private List<UUID> extractLocationIdentifiers(List<String> locationIds) {
    return locationIds.stream().map(UUID::fromString)
        .collect(
            Collectors.toList());
  }

}
