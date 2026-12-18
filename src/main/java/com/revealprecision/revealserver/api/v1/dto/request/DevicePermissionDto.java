package com.revealprecision.revealserver.api.v1.dto.request;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A device permission of a group and the action titles it applies to. Used in the group request and
 * response and (on the team) in the login response.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DevicePermissionDto {

  /** Name of a {@link com.revealprecision.revealserver.enums.DevicePermissionEnum}. */
  private String permission;

  /** Action titles (ActionTitleEnum). */
  private List<String> actions;
}
