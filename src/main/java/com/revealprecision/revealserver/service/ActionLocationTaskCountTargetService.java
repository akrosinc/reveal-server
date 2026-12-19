package com.revealprecision.revealserver.service;

import com.revealprecision.revealserver.persistence.domain.Action;
import com.revealprecision.revealserver.persistence.domain.ActionLocationTaskCountTarget;
import com.revealprecision.revealserver.persistence.domain.Instance;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.repository.ActionLocationTaskCountTargetRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Task targets of activities at locations (see {@link ActionLocationTaskCountTarget}). */
@RequiredArgsConstructor
@Service
public class ActionLocationTaskCountTargetService {

  private final ActionLocationTaskCountTargetRepository repository;
  private final InstanceService instanceService;
  private final LocationService locationService;
  private final ActionService actionService;

  public List<ActionLocationTaskCountTarget> getByInstanceAndLocation(UUID instanceIdentifier,
      UUID locationIdentifier) {
    return repository.findByInstance_IdentifierAndLocation_Identifier(instanceIdentifier,
        locationIdentifier);
  }

  // Upserts by instance + location + action, like the recapture limit
  public ActionLocationTaskCountTarget save(UUID instanceIdentifier, UUID locationIdentifier,
      UUID actionIdentifier, Integer count) {
    if (count == null || count < 0) {
      throw new IllegalArgumentException("Task target must be 0 or more");
    }
    Instance instance = instanceService.findById(instanceIdentifier);
    Location location = locationService.findByIdentifier(locationIdentifier);
    Action action = actionService.getByIdentifier(actionIdentifier);

    ActionLocationTaskCountTarget target = repository
        .findByInstance_IdentifierAndLocation_IdentifierAndAction_Identifier(
            instance.getIdentifier(), location.getIdentifier(), action.getIdentifier())
        .orElseGet(ActionLocationTaskCountTarget::new);
    target.setInstance(instance);
    target.setLocation(location);
    target.setAction(action);
    target.setCount(count);
    return repository.save(target);
  }
}
