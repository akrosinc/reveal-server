package com.revealprecision.revealserver.service;

import com.revealprecision.revealserver.api.v1.dto.request.DevicePermissionDto;
import com.revealprecision.revealserver.api.v1.dto.response.DevicePermissionActionResponse;
import com.revealprecision.revealserver.enums.ActionTitleEnum;
import com.revealprecision.revealserver.enums.DevicePermissionEnum;
import com.revealprecision.revealserver.model.ActionTemplateConfig;
import com.revealprecision.revealserver.persistence.domain.Action;
import com.revealprecision.revealserver.persistence.domain.Organization;
import com.revealprecision.revealserver.persistence.repository.OrganizationDevicePermissionRepository;
import com.revealprecision.revealserver.persistence.repository.PlanAssignmentActionRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Device permissions of groups (teams): what the device of a team member may do, per action. At
 * present one permission exists, CREATE_TASK, with the list of action titles it applies to.
 */
@Service
@RequiredArgsConstructor
public class DevicePermissionService {

  private final OrganizationDevicePermissionRepository permissionRepository;
  private final PlanAssignmentActionRepository planAssignmentActionRepository;

  /** Checks the permission names and action titles, merges duplicates, drops empty entries. */
  public List<DevicePermissionDto> validate(List<DevicePermissionDto> permissions) {
    Map<String, Set<String>> merged = new LinkedHashMap<>();
    if (permissions != null) {
      for (DevicePermissionDto permission : permissions) {
        if (permission == null || permission.getPermission() == null) {
          throw new IllegalArgumentException("Device permission name is required");
        }
        String name;
        try {
          name = DevicePermissionEnum.valueOf(permission.getPermission()).name();
        } catch (IllegalArgumentException e) {
          throw new IllegalArgumentException(
              "Unknown device permission: " + permission.getPermission());
        }
        if (permission.getActions() == null) {
          continue;
        }
        Set<String> titles = merged.computeIfAbsent(name, key -> new TreeSet<>());
        for (String title : permission.getActions()) {
          // throws WrongEnumException for an unknown title
          titles.add(ActionTitleEnum.lookup(title).getActionTitle());
        }
      }
    }
    return merged.entrySet().stream()
        .filter(entry -> !entry.getValue().isEmpty())
        .map(entry -> DevicePermissionDto.builder().permission(entry.getKey())
            .actions(new ArrayList<>(entry.getValue())).build())
        .collect(Collectors.toList());
  }

  /** Replaces the device permissions of the group. A null list leaves them unchanged. */
  public void save(UUID organizationIdentifier, List<DevicePermissionDto> permissions) {
    if (permissions == null) {
      return;
    }
    permissionRepository.replace(organizationIdentifier, validate(permissions));
  }

  /** The actions of the instance's plans, each with its allowDeviceCreation flag. */
  public List<DevicePermissionActionResponse> getActionsForInstance(UUID instanceIdentifier) {
    return permissionRepository.findActionTitlesForInstance(instanceIdentifier).entrySet().stream()
        .map(entry -> DevicePermissionActionResponse.builder().title(entry.getKey())
            .allowDeviceCreation(entry.getValue()).build())
        .collect(Collectors.toList());
  }

  /** The stored permissions of one group (what the group screen shows). */
  public List<DevicePermissionDto> get(UUID organizationIdentifier) {
    return toDtos(permissionRepository.findPermissionActions(List.of(organizationIdentifier)));
  }

  /**
   * Permissions for the device: the union over the user's groups, keeping in CREATE_TASK only the
   * actions whose template allows device creation (allowDeviceCreation).
   */
  public List<DevicePermissionDto> forDevice(Collection<UUID> organizationIdentifiers) {
    Map<String, Set<String>> permissions = permissionRepository
        .findPermissionActions(organizationIdentifiers);
    Set<String> createTask = permissions.get(DevicePermissionEnum.CREATE_TASK.name());
    if (createTask != null) {
      createTask.retainAll(permissionRepository.findAllowedTitles(organizationIdentifiers,
          createTask));
      if (createTask.isEmpty()) {
        permissions.remove(DevicePermissionEnum.CREATE_TASK.name());
      }
    }
    return toDtos(permissions);
  }

  /**
   * Rule for a task a device creates for the action at the location. Throws when:
   * the action's template forbids device creation; none of the user's groups has CREATE_TASK for
   * the action; or the location is not at or below an assignment of one of the groups in the plan
   * whose explicit action list contains the action.
   */
  public void assertMayCreateTask(Action action, UUID planIdentifier, UUID locationIdentifier,
      Collection<Organization> organizations) {
    List<UUID> organizationIds = organizations.stream().map(Organization::getIdentifier)
        .collect(Collectors.toList());
    String title = action.getTitle();

    ActionTemplateConfig config = action.getActionTemplate() == null ? null
        : action.getActionTemplate().getActionTemplateConfig();
    if (config == null || !config.allowsDeviceCreation()) {
      throw new IllegalStateException(
          "Tasks of action '" + title + "' cannot be created on the device");
    }

    Set<String> allowed = permissionRepository.findPermissionActions(organizationIds)
        .get(DevicePermissionEnum.CREATE_TASK.name());
    if (allowed == null || !allowed.contains(title)) {
      throw new IllegalStateException(
          "The user's group has no CREATE_TASK permission for action '" + title + "'");
    }

    if (!planAssignmentActionRepository.isCoveredByExplicitAssignment(organizationIds,
        planIdentifier, action.getIdentifier(), locationIdentifier)) {
      throw new IllegalStateException("Location " + locationIdentifier
          + " is not under an assignment of the user's group that lists action '" + title + "'");
    }
  }

  private List<DevicePermissionDto> toDtos(Map<String, Set<String>> permissions) {
    return permissions.entrySet().stream()
        .map(entry -> DevicePermissionDto.builder().permission(entry.getKey())
            .actions(new ArrayList<>(entry.getValue())).build())
        .collect(Collectors.toList());
  }
}
