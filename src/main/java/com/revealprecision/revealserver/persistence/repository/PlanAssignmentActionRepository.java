package com.revealprecision.revealserver.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Actions a team is assigned for at a location (table plan_assignment_action, one row per selected
 * plan_assignment holding a uuid[]). No row means all actions. Native queries, because the list
 * column has no JPA mapping.
 */
@Repository
public class PlanAssignmentActionRepository {

  @PersistenceContext
  private EntityManager entityManager;

  /** Stores the list for the assignment, replacing an earlier one. */
  @Transactional
  public void saveActions(UUID planAssignmentIdentifier, Collection<UUID> actionIdentifiers) {
    String literal = actionIdentifiers.stream().map(UUID::toString)
        .collect(Collectors.joining(",", "{", "}"));
    entityManager.createNativeQuery(
            "INSERT INTO plan_assignment_action (plan_assignment_identifier, action_identifiers) "
                + "VALUES (:assignment, cast(:actions as uuid[])) "
                + "ON CONFLICT (plan_assignment_identifier) "
                + "DO UPDATE SET action_identifiers = EXCLUDED.action_identifiers")
        .setParameter("assignment", planAssignmentIdentifier)
        .setParameter("actions", literal)
        .executeUpdate();
  }

  /**
   * True when one of the organizations has a SELECTED assignment in the plan whose explicit action
   * list contains the action and whose location is the given location or one of its ancestors in
   * the plan's hierarchy. An assignment without an action list does not count.
   */
  public boolean isCoveredByExplicitAssignment(Collection<UUID> organizationIdentifiers,
      UUID planIdentifier, UUID actionIdentifier, UUID locationIdentifier) {
    if (organizationIdentifiers == null || organizationIdentifiers.isEmpty()) {
      return false;
    }
    Number count = (Number) entityManager.createNativeQuery(
            "SELECT count(*) FROM plan_assignment pa "
                + "JOIN plan_locations pl ON pl.identifier = pa.plan_locations_identifier "
                + "JOIN plan p ON p.identifier = pl.plan_identifier "
                + "JOIN plan_assignment_action paa ON paa.plan_assignment_identifier = pa.identifier "
                + "WHERE pa.organization_identifier IN (:orgs) "
                + "AND pa.selected = true AND pa.entity_status = 'ACTIVE' "
                + "AND pl.entity_status = 'ACTIVE' AND pl.plan_identifier = :plan "
                + "AND cast(:action as uuid) = ANY(paa.action_identifiers) "
                + "AND (pl.location_identifier = :location OR EXISTS ("
                + "  SELECT 1 FROM location_relationship lr "
                + "  WHERE lr.location_identifier = :location "
                + "  AND lr.location_hierarchy_identifier = p.hierarchy_identifier "
                + "  AND lr.entity_status = 'ACTIVE' "
                + "  AND lr.ancestry @> ARRAY[pl.location_identifier]))")
        .setParameter("orgs", organizationIdentifiers)
        .setParameter("plan", planIdentifier)
        .setParameter("action", actionIdentifier)
        .setParameter("location", locationIdentifier)
        .getSingleResult();
    return count.longValue() > 0;
  }

  /**
   * Marks the organization's assignments on the given locations of the plan as selected and returns
   * their identifiers as pairs (assignment identifier, location identifier).
   */
  @Transactional
  @SuppressWarnings("unchecked")
  public List<Object[]> selectAndFindAssignments(UUID planIdentifier, UUID organizationIdentifier,
      Collection<UUID> locationIdentifiers) {
    entityManager.createNativeQuery(
            "UPDATE plan_assignment pa SET selected = true "
                + "FROM plan_locations pl "
                + "WHERE pa.plan_locations_identifier = pl.identifier "
                + "AND pl.plan_identifier = :plan AND pa.organization_identifier = :org "
                + "AND pl.location_identifier IN (:locations) "
                + "AND pa.entity_status = 'ACTIVE' AND pa.selected = false")
        .setParameter("plan", planIdentifier)
        .setParameter("org", organizationIdentifier)
        .setParameter("locations", locationIdentifiers)
        .executeUpdate();
    return entityManager.createNativeQuery(
            "SELECT cast(pa.identifier as varchar), cast(pl.location_identifier as varchar) "
                + "FROM plan_assignment pa "
                + "JOIN plan_locations pl ON pl.identifier = pa.plan_locations_identifier "
                + "WHERE pl.plan_identifier = :plan AND pa.organization_identifier = :org "
                + "AND pl.location_identifier IN (:locations) "
                + "AND pa.entity_status = 'ACTIVE' AND pa.selected = true")
        .setParameter("plan", planIdentifier)
        .setParameter("org", organizationIdentifier)
        .setParameter("locations", locationIdentifiers)
        .getResultList();
  }
}
