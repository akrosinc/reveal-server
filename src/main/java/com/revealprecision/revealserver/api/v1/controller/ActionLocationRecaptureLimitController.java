package com.revealprecision.revealserver.api.v1.controller;

import com.revealprecision.revealserver.api.v1.dto.request.ActionLocationRecaptureLimitRequest;
import com.revealprecision.revealserver.api.v1.dto.response.ActionLocationRecaptureLimitResponse;
import com.revealprecision.revealserver.api.v1.dto.response.ActivityTaskCreationResponse;
import com.revealprecision.revealserver.persistence.domain.ActionLocationRecaptureLimit;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.service.ActionLocationRecaptureLimitService;
import com.revealprecision.revealserver.service.ActionService;
import com.revealprecision.revealserver.service.LocationService;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Result;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Trigger;
import io.swagger.v3.oas.annotations.Parameter;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/action-location-recapture-limit")
public class ActionLocationRecaptureLimitController {

  private final ActionLocationRecaptureLimitService actionLocationRecaptureLimitService;
  private final RecaptureLimitTaskGenerator recaptureLimitTaskGenerator;
  private final LocationService locationService;
  private final ActionService actionService;

  @GetMapping("/{identifier}")
  public ResponseEntity<ActionLocationRecaptureLimitResponse> getByIdentifier(
      @PathVariable("identifier") UUID identifier) {
    return ResponseEntity.status(HttpStatus.OK)
        .body(ActionLocationRecaptureLimitResponse.fromEntity(
            actionLocationRecaptureLimitService.getByIdentifier(identifier)));
  }

  @GetMapping
  public ResponseEntity<List<ActionLocationRecaptureLimitResponse>> search(
      @Parameter(description = "Instance identifier") @RequestParam(name = "instanceIdentifier", required = false) UUID instanceIdentifier,
      @Parameter(description = "Location identifier") @RequestParam(name = "locationIdentifier", required = false) UUID locationIdentifier,
      @Parameter(description = "Action identifier") @RequestParam(name = "actionIdentifier", required = false) UUID actionIdentifier) {
    List<ActionLocationRecaptureLimitResponse> responses;
    if (instanceIdentifier != null && locationIdentifier != null) {
      responses = actionLocationRecaptureLimitService
          .getByInstanceAndLocation(instanceIdentifier, locationIdentifier).stream()
          .map(ActionLocationRecaptureLimitResponse::fromEntity).collect(Collectors.toList());
    } else if (instanceIdentifier != null) {
      responses = actionLocationRecaptureLimitService.getByInstance(instanceIdentifier).stream()
          .map(ActionLocationRecaptureLimitResponse::fromEntity).collect(Collectors.toList());
    } else if (locationIdentifier != null) {
      responses = actionLocationRecaptureLimitService.getByLocation(locationIdentifier).stream()
          .map(ActionLocationRecaptureLimitResponse::fromEntity).collect(Collectors.toList());
    } else if (actionIdentifier != null) {
      responses = actionLocationRecaptureLimitService.getByAction(actionIdentifier).stream()
          .map(ActionLocationRecaptureLimitResponse::fromEntity).collect(Collectors.toList());
    } else {
      responses = List.of();
    }
    return ResponseEntity.status(HttpStatus.OK).body(responses);
  }

  /**
   * Saves (upserts) the recapture limit of an activity. When the action's template has
   * createUponSubmission, the task of the current window is created at once unless one exists; the
   * outcome is returned in {@code taskCreation}. A failed task creation does not undo the save.
   */
  @PostMapping
  public ResponseEntity<ActionLocationRecaptureLimitResponse> create(
      @Valid @RequestBody ActionLocationRecaptureLimitRequest request) {
    ActionLocationRecaptureLimit limit = actionLocationRecaptureLimitService.create(
        request.getInstanceIdentifier(), request.getLocationIdentifier(),
        request.getActionIdentifier(), request.getCount());
    ActionLocationRecaptureLimitResponse response = ActionLocationRecaptureLimitResponse.fromEntity(
        limit);
    Result result = recaptureLimitTaskGenerator.generateIfDue(limit.getAction(),
        limit.getLocation(), limit.getCount(), Trigger.SUBMISSION, LocalDateTime.now());
    response.setTaskCreation(ActivityTaskCreationResponse.of(limit.getAction(), result));
    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  /**
   * Read-only: for each action, what a submission at the location would do now (task created, one
   * already in the window, or nothing on submission), with the window and the monthly factor. Used by
   * the confirmation dialog before Submit. The count is checked by the web, so it is not passed here.
   */
  @GetMapping("/preview")
  public ResponseEntity<List<ActivityTaskCreationResponse>> preview(
      @Parameter(description = "Location identifier") @RequestParam(name = "locationIdentifier") UUID locationIdentifier,
      @Parameter(description = "Action identifiers") @RequestParam(name = "actionIdentifier") List<UUID> actionIdentifiers) {
    Location location = locationService.findByIdentifier(locationIdentifier);
    List<ActivityTaskCreationResponse> responses = actionIdentifiers.stream()
        .map(actionService::getByIdentifier)
        .map(action -> ActivityTaskCreationResponse.of(action,
            recaptureLimitTaskGenerator.preview(action, location, 1, Trigger.SUBMISSION)))
        .collect(Collectors.toList());
    return ResponseEntity.status(HttpStatus.OK).body(responses);
  }

  @PutMapping("/{identifier}")
  public ResponseEntity<ActionLocationRecaptureLimitResponse> update(
      @PathVariable("identifier") UUID identifier,
      @Valid @RequestBody ActionLocationRecaptureLimitRequest request) {
    return ResponseEntity.status(HttpStatus.OK)
        .body(ActionLocationRecaptureLimitResponse.fromEntity(
            actionLocationRecaptureLimitService.update(identifier, request.getInstanceIdentifier(),
                request.getLocationIdentifier(), request.getActionIdentifier(),
                request.getCount())));
  }

  @DeleteMapping("/{identifier}")
  public ResponseEntity<Void> delete(@PathVariable("identifier") UUID identifier) {
    actionLocationRecaptureLimitService.delete(identifier);
    return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
  }
}
