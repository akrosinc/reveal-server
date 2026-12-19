package com.revealprecision.revealserver.api.v1.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A team that covers a location through a selected assignment on one of its ancestors (e.g. a team
 * assigned on a district covers its catchments and sites). The device sync gives the team the tasks
 * of the location; the campaign planning popup shows it as "via" the ancestor.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class InheritedTeamResponse {

  private UUID identifier;
  private String name;
  private UUID viaLocationIdentifier;
  private String viaLocationName;
}
