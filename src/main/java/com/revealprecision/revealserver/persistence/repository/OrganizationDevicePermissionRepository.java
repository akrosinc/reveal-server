package com.revealprecision.revealserver.persistence.repository;

import com.revealprecision.revealserver.api.v1.dto.request.DevicePermissionDto;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Device permissions of groups (table organization_device_permission: one row per group and
 * permission, holding the action titles as a text[] list). Native queries, because the list column
 * has no JPA mapping.
 */
@Repository
public class OrganizationDevicePermissionRepository {

  @PersistenceContext
  private EntityManager entityManager;

  /** Replaces all permissions of the group with the given ones. */
  @Transactional
  public void replace(UUID organizationIdentifier, List<DevicePermissionDto> permissions) {
    entityManager.createNativeQuery(
            "DELETE FROM organization_device_permission WHERE organization_identifier = :org")
        .setParameter("org", organizationIdentifier)
        .executeUpdate();
    for (DevicePermissionDto permission : permissions) {
      String literal = permission.getActions().stream()
          .map(OrganizationDevicePermissionRepository::quote)
          .collect(Collectors.joining(",", "{", "}"));
      entityManager.createNativeQuery(
              "INSERT INTO organization_device_permission "
                  + "(organization_identifier, permission, action_titles) "
                  + "VALUES (:org, :permission, cast(:titles as text[]))")
          .setParameter("org", organizationIdentifier)
          .setParameter("permission", permission.getPermission())
          .setParameter("titles", literal)
          .executeUpdate();
    }
  }

  /** Permission name to action titles, for the union of the given groups. */
  @SuppressWarnings("unchecked")
  public Map<String, Set<String>> findPermissionActions(Collection<UUID> organizationIdentifiers) {
    Map<String, Set<String>> result = new LinkedHashMap<>();
    if (organizationIdentifiers == null || organizationIdentifiers.isEmpty()) {
      return result;
    }
    List<Object[]> rows = entityManager.createNativeQuery(
            "SELECT permission, unnest(action_titles) FROM organization_device_permission "
                + "WHERE organization_identifier IN (:orgs) ORDER BY permission")
        .setParameter("orgs", organizationIdentifiers)
        .getResultList();
    for (Object[] row : rows) {
      result.computeIfAbsent((String) row[0], key -> new TreeSet<>()).add((String) row[1]);
    }
    return result;
  }

  /**
   * Of the given action titles, those that have an action in an ACTIVE plan of the groups' instance
   * whose template allows creating on the device (action template config allowDeviceCreation = true).
   */
  @SuppressWarnings("unchecked")
  public Set<String> findAllowedTitles(Collection<UUID> organizationIdentifiers,
      Collection<String> titles) {
    if (organizationIdentifiers == null || organizationIdentifiers.isEmpty() || titles == null
        || titles.isEmpty()) {
      return new HashSet<>();
    }
    List<String> rows = entityManager.createNativeQuery(
            "SELECT DISTINCT a.title FROM action a "
                + "JOIN goal g ON g.identifier = a.goal_identifier "
                + "JOIN plan p ON p.identifier = g.plan_identifier "
                + "JOIN organization o ON o.instance_id = p.instance_identifier "
                + "JOIN action_template t ON t.identifier = a.action_template_identifier "
                + "WHERE o.identifier IN (:orgs) AND p.status = 'ACTIVE' "
                + "AND p.entity_status = 'ACTIVE' AND a.entity_status = 'ACTIVE' "
                + "AND a.title IN (:titles) "
                + "AND t.action_template_config ->> 'allowDeviceCreation' = 'true'")
        .setParameter("orgs", organizationIdentifiers)
        .setParameter("titles", titles)
        .getResultList();
    return new HashSet<>(rows);
  }

  /**
   * Distinct titles of the actions in the plans of the instance, with whether the action's template
   * allows creating tasks on the device (allowDeviceCreation). A title is allowed when any of its
   * actions is.
   */
  @SuppressWarnings("unchecked")
  public Map<String, Boolean> findActionTitlesForInstance(UUID instanceIdentifier) {
    List<Object[]> rows = entityManager.createNativeQuery(
            "SELECT a.title, "
                + "COALESCE(t.action_template_config ->> 'allowDeviceCreation', 'false') = 'true' "
                + "FROM action a "
                + "JOIN goal g ON g.identifier = a.goal_identifier "
                + "JOIN plan p ON p.identifier = g.plan_identifier "
                + "LEFT JOIN action_template t ON t.identifier = a.action_template_identifier "
                + "WHERE p.instance_identifier = :instance AND p.entity_status = 'ACTIVE' "
                + "AND a.entity_status = 'ACTIVE' "
                + "ORDER BY a.title")
        .setParameter("instance", instanceIdentifier)
        .getResultList();
    Map<String, Boolean> result = new LinkedHashMap<>();
    for (Object[] row : rows) {
      result.merge((String) row[0], (Boolean) row[1], (a, b) -> a || b);
    }
    return result;
  }

  private static String quote(String title) {
    return "\"" + title.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }
}
