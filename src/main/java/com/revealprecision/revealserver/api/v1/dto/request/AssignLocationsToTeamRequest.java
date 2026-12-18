package com.revealprecision.revealserver.api.v1.dto.request;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class AssignLocationsToTeamRequest {

  @NotNull
  private UUID organizationIdentifier;

  @NotNull
  private Set<UUID> locationIdentifiers;

  /**
   * Optional: location identifier to the actions the team is assigned for there. Only the
   * locations named here get an action list; the others keep what they have (no list means all
   * actions). Each key must be one of {@link #locationIdentifiers}.
   */
  private Map<UUID, Set<UUID>> locationActions;
}
