package com.revealprecision.revealserver.api.v1.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.revealprecision.revealserver.api.v1.dto.request.DevicePermissionDto;
import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
@NoArgsConstructor
@AllArgsConstructor
public class GroupManagementResponse {
  private UUID identifier;
  private String name;
  private String type;
  private boolean active;
  private List<IdentifierNameResponse> members;
  private List<IdentifierNameResponse> datasets;
  private List<RoleWithPermissionsResponse> roles;
  private List<GeoTreeResponse> areas;
  private List<IdNameResponse> complexTags;
  /** Teams only: what the device of a team member may do (e.g. CREATE_TASK and its actions). */
  private List<DevicePermissionDto> devicePermissions;
}
