package com.revealprecision.revealserver.persistence.repository;

import com.cosium.spring.data.jpa.entity.graph.repository.EntityGraphJpaRepository;
import com.revealprecision.revealserver.persistence.domain.Plan;
import com.revealprecision.revealserver.persistence.domain.PlanAssignment;
import com.revealprecision.revealserver.persistence.projection.PlanLocationProjection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.transaction.Transactional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PlanAssignmentRepository extends EntityGraphJpaRepository<PlanAssignment, UUID> {

  List<PlanAssignment> findPlanAssignmentsByOrganization_Identifier(UUID organizationIdentifier);

  @Query(value = "select pl.planLocations.location.identifier from PlanAssignment pl where pl.planLocations.plan.identifier = :planIdentifier and pl.selected = true and pl.organization.identifier = :organizationIdentifier")
  List<UUID> findSelectedLocationsAssignedForOrganization(UUID planIdentifier, UUID organizationIdentifier);


  // Carries selected and the location name too (campaign planning: assigned here, inherited "via" an ancestor)
  @Query(value = "select new com.revealprecision.revealserver.persistence.domain.PlanAssignment(pl.identifier, pl.organization.identifier, pl.organization.name, pl.planLocations.identifier, pl.planLocations.location.identifier, pl.planLocations.location.name, pl.selected) from PlanAssignment pl where pl.planLocations.plan.identifier = :planIdentifier")
  List<PlanAssignment> findPlanAssignmentsByPlanLocations_Plan_Identifier(UUID planIdentifier);

  Integer deletePlanAssignmentsByPlanLocations_Plan_IdentifierAndPlanLocations_Location_Identifier(
      UUID planIdentifier, UUID locationIdentifier);

  @Modifying
  @Transactional
  @Query(value = "delete from plan_assignment pa "
      + "using plan_locations pl "
      + "where pa.plan_locations_identifier = pl.identifier "
      + "and pl.plan_identifier = :planIdentifier", nativeQuery = true)
  void deletePlanAssignmentsByPlanLocations_Plan_Identifier(
      @Param("planIdentifier") UUID planIdentifier);

  @Modifying
  @Transactional
  @Query(value = "delete from plan_assignment pa "
      + "using plan_locations pl "
      + "where pa.plan_locations_identifier = pl.identifier "
      + "and pl.plan_identifier = :planIdentifier "
      + "and pa.organization_identifier = :orgIdentifier", nativeQuery = true)
  void deletePlanAssignmentsPerOrganizationPerPlan(@Param("planIdentifier") UUID planIdentifier,
      @Param("orgIdentifier") UUID orgIdentifier);

  List<PlanAssignment> findPlanAssignmentsByPlanLocations_Plan_IdentifierAndPlanLocations_Location_Identifier(
      UUID planIdentifier, UUID locationIdentifier);

  @Query(value = "select pa from PlanAssignment pa where pa.organization.identifier in :identifiers")
  List<PlanAssignment> findPlansByOrganization(@Param("identifiers") List<UUID> identifiers);

  @Query(value = "SELECT DISTINCT pa.planLocations.plan FROM PlanAssignment pa "
      + "WHERE pa.organization.identifier IN :organizations "
      + "AND pa.planLocations.plan.status = 'ACTIVE' "
      + "AND pa.planLocations.plan.serverVersion >= :serverVersion")
  Set<Plan> findPlansByOrganizationsAndServerVersion(
      @Param("organizations") List<UUID> organizations,
      @Param("serverVersion") Long serverVersion);

  @Query(value = "SELECT DISTINCT pa.planLocations.plan FROM PlanAssignment pa "
      + "WHERE pa.organization.identifier IN :organizations "
      + "AND pa.planLocations.plan.status = 'ACTIVE' "
      + "AND pa.planLocations.plan.serverVersion >= :serverVersion "
      + "AND pa.planLocations.plan.instance.identifier IN :instances")
  Set<Plan> findPlansByOrganizationsAndServerVersionAndInstances(
      @Param("organizations") List<UUID> organizations,
      @Param("serverVersion") Long serverVersion,
      @Param("instances") List<UUID> instances);

  @Query(value = "SELECT DISTINCT pa.planLocations.plan FROM PlanAssignment pa "
      + "WHERE pa.organization.identifier IN :organizations "
      + "AND pa.planLocations.plan.status = 'ACTIVE' "
      + "AND pa.planLocations.plan.serverVersion >= :serverVersion "
      + "AND pa.planLocations.plan.identifier IN :plans")
  Set<Plan> findPlansByOrganizationsAndServerVersionAndPlans(
      @Param("organizations") List<UUID> organizations,
      @Param("serverVersion") Long serverVersion,
      @Param("plans") List<UUID> plans);

  @Query(value = "SELECT DISTINCT pa.planLocations.plan FROM PlanAssignment pa "
      + "WHERE pa.organization.identifier IN :organizations "
      + "AND pa.planLocations.plan.status = 'ACTIVE' "
      + "AND pa.planLocations.plan.serverVersion >= :serverVersion "
      + "AND pa.planLocations.plan.instance.identifier IN :instances "
      + "AND pa.planLocations.plan.identifier IN :plans")
  Set<Plan> findPlansByOrganizationsAndServerVersionAndInstancesAndPlans(
      @Param("organizations") List<UUID> organizations,
      @Param("serverVersion") Long serverVersion,
      @Param("instances") List<UUID> instances,
      @Param("plans") List<UUID> plans);

  @Query(value = "select pl.identifier as identifier,pl.location.identifier as locationIdentifier from PlanLocations pl where pl.plan.identifier = :planIdentifier")
  List<PlanLocationProjection> getPlanLocationsIdentifiers(UUID planIdentifier);

  // Every team's rows at the locations: used where the full team list of the locations is replaced
  @Modifying
  @Query(value = "delete from plan_assignment pa "
      + "using plan_locations pl "
      + "where pa.plan_locations_identifier = pl.identifier "
      + "and pl.location_identifier in :locationIdentifier "
      + "and pl.plan_identifier = :planIdentifier", nativeQuery = true)
  void deleteAllByPlanIdentifierAndLocationIdentifiers(List<UUID> locationIdentifier,
      UUID planIdentifier);

  // Only the given team's rows: other teams assigned at the same locations keep their assignments
  @Modifying
  @Query(value = "delete from plan_assignment pa "
      + "using plan_locations pl "
      + "where pa.plan_locations_identifier = pl.identifier "
      + "and pl.location_identifier in :locationIdentifier "
      + "and pl.plan_identifier = :planIdentifier "
      + "and pa.organization_identifier = :organizationIdentifier", nativeQuery = true)
  void deleteAllByPlanIdentifierAndLocationIdentifiersAndOrganization(List<UUID> locationIdentifier,
      UUID planIdentifier, UUID organizationIdentifier);

  @Query("SELECT COUNT(pa) > 0 FROM PlanAssignment pa WHERE pa.planLocations.plan.identifier = :planIdentifier")
  boolean existsByPlanIdentifier(UUID planIdentifier);
}