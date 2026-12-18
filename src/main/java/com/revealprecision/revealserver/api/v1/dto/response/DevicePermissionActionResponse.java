package com.revealprecision.revealserver.api.v1.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** An action of the instance's plans, as offered on the group screen for device permissions. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DevicePermissionActionResponse {

  private String title;

  /** True when the action's template allows creating its tasks on the device. */
  private boolean allowDeviceCreation;
}
