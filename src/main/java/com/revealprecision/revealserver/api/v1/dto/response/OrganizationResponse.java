package com.revealprecision.revealserver.api.v1.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.revealprecision.revealserver.persistence.domain.User;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OrganizationResponse {

  private UUID identifier;
  private String name;
  private TypeResponse type;
  private boolean active;
  private UUID partOf;
  private Set<OrganizationResponse> headOf;
  private List<UserResponse> members;
  // Only on the teams of a location in campaign planning: true = assigned on this location,
  // false = the row exists because the team is assigned on an ancestor or a descendant
  private Boolean selected;
}
