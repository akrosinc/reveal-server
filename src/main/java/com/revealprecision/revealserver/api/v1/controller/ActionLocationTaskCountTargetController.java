package com.revealprecision.revealserver.api.v1.controller;

import com.revealprecision.revealserver.api.v1.dto.request.ActionLocationRecaptureLimitRequest;
import com.revealprecision.revealserver.api.v1.dto.response.ActionLocationTaskCountTargetResponse;
import com.revealprecision.revealserver.service.ActionLocationTaskCountTargetService;
import io.swagger.v3.oas.annotations.Parameter;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Task targets of activities at locations (tasks per period), entered in campaign planning when the
 * action template has taskTargetEnabled. The body has the same shape as the recapture limit
 * (instance, location, action, count).
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/action-location-task-count-target")
public class ActionLocationTaskCountTargetController {

  private final ActionLocationTaskCountTargetService service;

  @GetMapping
  public ResponseEntity<List<ActionLocationTaskCountTargetResponse>> search(
      @Parameter(description = "Instance identifier") @RequestParam(name = "instanceIdentifier") UUID instanceIdentifier,
      @Parameter(description = "Location identifier") @RequestParam(name = "locationIdentifier") UUID locationIdentifier) {
    return ResponseEntity.ok(service.getByInstanceAndLocation(instanceIdentifier, locationIdentifier)
        .stream().map(ActionLocationTaskCountTargetResponse::fromEntity).collect(Collectors.toList()));
  }

  // Upsert by instance + location + action
  @PostMapping
  public ResponseEntity<ActionLocationTaskCountTargetResponse> save(
      @Valid @RequestBody ActionLocationRecaptureLimitRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(ActionLocationTaskCountTargetResponse.fromEntity(service.save(
            request.getInstanceIdentifier(), request.getLocationIdentifier(),
            request.getActionIdentifier(), request.getCount())));
  }
}
