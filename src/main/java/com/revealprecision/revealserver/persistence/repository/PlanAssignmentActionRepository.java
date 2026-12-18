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
