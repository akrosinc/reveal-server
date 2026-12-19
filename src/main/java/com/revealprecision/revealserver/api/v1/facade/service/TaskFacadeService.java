package com.revealprecision.revealserver.api.v1.facade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.revealprecision.revealserver.api.v1.dto.request.LocationRequest;
import com.revealprecision.revealserver.api.v1.facade.factory.TaskFacadeFactory;
import com.revealprecision.revealserver.api.v1.facade.models.TaskDto;
import com.revealprecision.revealserver.api.v1.facade.models.TaskFacade;
import com.revealprecision.revealserver.api.v1.facade.models.TaskUpdateFacade;
import com.revealprecision.revealserver.api.v1.facade.util.DateTimeFormatter;
import com.revealprecision.revealserver.constants.KafkaConstants;
import com.revealprecision.revealserver.constants.LocationConstants;
import com.revealprecision.revealserver.enums.EntityStatus;
import com.revealprecision.revealserver.enums.TaskPriorityEnum;
import com.revealprecision.revealserver.exceptions.NotFoundException;
import com.revealprecision.revealserver.messaging.TaskEventFactory;
import com.revealprecision.revealserver.messaging.message.TaskEvent;
import com.revealprecision.revealserver.persistence.domain.Action;
import com.revealprecision.revealserver.persistence.domain.ActionLocationRecaptureLimit;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.domain.LookupTaskStatus;
import com.revealprecision.revealserver.persistence.domain.LookupTaskStatus.Fields;
import com.revealprecision.revealserver.persistence.domain.Organization;
import com.revealprecision.revealserver.persistence.domain.Person;
import com.revealprecision.revealserver.persistence.projection.TaskSyncProjection;
import com.revealprecision.revealserver.persistence.domain.Plan;
import com.revealprecision.revealserver.persistence.domain.Task;
import com.revealprecision.revealserver.persistence.domain.TaskDetails;
import com.revealprecision.revealserver.persistence.domain.User;
import com.revealprecision.revealserver.persistence.repository.ActionLocationRecaptureLimitRepository;
import com.revealprecision.revealserver.props.KafkaProperties;
import com.revealprecision.revealserver.service.ActionService;
import com.revealprecision.revealserver.service.DevicePermissionService;
import com.revealprecision.revealserver.service.BusinessStatusService;
import com.revealprecision.revealserver.service.LocationService;
import com.revealprecision.revealserver.service.MetadataEsService;
import com.revealprecision.revealserver.service.PersonService;
import com.revealprecision.revealserver.service.PlanService;
import com.revealprecision.revealserver.service.PublisherService;
import com.revealprecision.revealserver.service.TaskService;
import com.revealprecision.revealserver.service.UserService;
import com.revealprecision.revealserver.util.ActionUtils;
import com.revealprecision.revealserver.util.UserUtils;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.data.util.Pair;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class TaskFacadeService {

  private final TaskService taskService;
  private final ActionService actionService;
  private final PlanService planService;
  private final PersonService personService;
  private final LocationService locationService;
  private final BusinessStatusService businessStatusService;
  private final PublisherService publisherService;
  private final KafkaProperties kafkaProperties;
  private final Environment env;
  private final UserService userService;
  private final MetadataEsService metadataEsService;
  private final ObjectMapper objectMapper;
  private final DevicePermissionService devicePermissionService;
  private final ActionLocationRecaptureLimitRepository recaptureLimitRepository;


  public List<TaskFacade> syncTasks(List<String> planIdentifiers,
      List<UUID> jurisdictionIdentifiers, Long serverVersion, String requester) {

    List<Plan> plans = planIdentifiers.stream().map(UUID::fromString)
        .map(planService::findPlanByIdentifier).collect(Collectors.toList());

    Map<UUID, List<Location>> planTargetsMap = plans.stream().map(
            plan -> getUuidListSimpleEntry(jurisdictionIdentifiers, plan))
        .collect(Collectors.toMap(Entry::getKey, Entry::getValue));

    return plans.stream().flatMap(plan -> {
      if (plan.getPlanTargetType().getGeographicLevel().getName()
          .equals(LocationConstants.STRUCTURE)) {
        List<Task> structureTaskFacadesByLocationServerVersionAndPlan = taskService.getStructureTaskFacadesByLocationServerVersionAndPlan(
            plan.getIdentifier(),
            planTargetsMap.get(plan.getIdentifier()).stream().map(Location::getIdentifier).collect(
                Collectors.toList()), serverVersion);

        List<Task> peopleTasks = taskService.getStructureForPeopleTaskFacadesByLocationServerVersionAndPlan(
            plan.getIdentifier(),
            planTargetsMap.get(plan.getIdentifier()).stream().map(Location::getIdentifier).collect(
                Collectors.toList()), serverVersion);

        structureTaskFacadesByLocationServerVersionAndPlan.addAll(peopleTasks);

        return structureTaskFacadesByLocationServerVersionAndPlan.stream()
            .filter(task -> task.getTaskFacade() != null)
            .map(task -> {
              TaskFacade taskFacadeObj = TaskFacadeFactory.getTaskFacadeObj(task,requester,
                  task.getTaskFacade().getParentLocation().toString()
                  , task.getTaskFacade(), objectMapper);
              taskFacadeObj.setServerVersion(task.getServerVersion());
              return taskFacadeObj;
            });
      } else {
        return taskService.getNonStructureTaskFacadesByLocationServerVersionAndPlan(
                plan.getIdentifier(),
                planTargetsMap.get(plan.getIdentifier()).stream()
                    .map(Location::getIdentifier)
                    .collect(Collectors.toList()), serverVersion)
            .stream()
            .filter(task -> task.getTaskFacade() != null)
            .map(task -> {
              TaskFacade taskFacadeObj = TaskFacadeFactory.getTaskFacadeObj(task,requester,
                  task.getTaskFacade().getParentLocation().toString()
                  , task.getTaskFacade(), objectMapper);
              taskFacadeObj.setServerVersion(task.getServerVersion());
              return taskFacadeObj;
            });
      }
    }).distinct().collect(Collectors.toList());

  }


  /**
   * Assignment driven sync: scope comes from the caller's organizations (user_organization) and
   * their SELECTED plan_assignment locations, including every descendant location. The requested
   * plans are intersected with the assigned plans. No plan target type or client group involved.
   * The task group is the location the task sits on.
   */
  public List<TaskFacade> syncTasksByAssignment(List<String> planIdentifiers, Long serverVersion,
      String requester) {

    List<UUID> planIds = planIdentifiers == null ? new ArrayList<>()
        : planIdentifiers.stream().map(UUID::fromString).collect(Collectors.toList());

    List<UUID> organizationIds = userService.getCurrentUser().getOrganizations().stream()
        .map(Organization::getIdentifier).collect(Collectors.toList());

    List<TaskSyncProjection> rows = taskService.getTasksForAssignedOrganizations(
        organizationIds, planIds, serverVersion == null ? 0L : serverVersion);

    return rows.stream()
        .sorted(Comparator.comparing(TaskSyncProjection::getServerVersion,
            Comparator.nullsFirst(Comparator.naturalOrder())))
        .map(row -> {
          try {
            TaskEvent taskEvent = objectMapper.readValue(row.getTaskFacade(), TaskEvent.class);
            TaskFacade taskFacade = TaskFacadeFactory.getTaskFacadeObj(null, requester,
                row.getLocationIdentifier(), taskEvent, objectMapper);
            taskFacade.setServerVersion(row.getServerVersion());
            return taskFacade;
          } catch (Exception e) {
            log.error("Unable to build task facade for task {}: {}", row.getIdentifier(),
                e.getMessage(), e);
            return null;
          }
        })
        .filter(Objects::nonNull)
        .collect(Collectors.toList());
  }

  private SimpleEntry<UUID, List<Location>> getUuidListSimpleEntry(
      List<UUID> jurisdictionIdentifiers, Plan plan) {

    Set<Location> locationsWithoutGeoJsonByIdentifierIn = locationService.findLocationsWithoutGeoJsonByIdentifierIn(
        new HashSet<>(jurisdictionIdentifiers));

    List<Location> locations = locationsWithoutGeoJsonByIdentifierIn.stream().filter(
        location -> {
          if (plan.getPlanTargetType().getGeographicLevel().getName()
              .equals(LocationConstants.STRUCTURE)) {
            return
                location.getGeographicLevel().getName().equals(
                    plan.getLocationHierarchy().getNodeOrder().get(
                        plan.getLocationHierarchy().getNodeOrder()
                            .indexOf(LocationConstants.STRUCTURE) - 1));
          } else {
            return location.getGeographicLevel().getName()
                .equals(plan.getPlanTargetType().getGeographicLevel().getName());
          }
        }).collect(Collectors.toList());

    return new SimpleEntry<>(plan.getIdentifier(),
        locations);
  }


  public List<String> updateTaskStatusAndBusinessStatusForListOfTasks(
      List<TaskUpdateFacade> taskUpdateFacades) {

    return taskUpdateFacades.stream().map(taskUpdateFacade -> updateTaskStatusAndBusinessStatus(taskUpdateFacade,
            getOwner()))
        .filter(Optional::isPresent).map(Optional::get).collect(Collectors.toList());
  }

  public String getOwner() {
    String owner = null;

    if (UserUtils.getCurrentPrincipleName()!=null){
      User user = userService.getByKeycloakId(UUID.fromString(UserUtils.getCurrentPrincipleName()));
      owner = user.getUsername();
    }
    return owner;
  }

  public Optional<String> updateTaskStatusAndBusinessStatus(TaskUpdateFacade updateFacade, String owner) {
    String identifier = null;
    UUID identifierUuid;
    try {
      Task task = taskService.getTaskByIdentifier(UUID.fromString(updateFacade.getIdentifier()));

      Optional<LookupTaskStatus> taskStatus = taskService.getAllTaskStatus().stream().filter(
              lookupTaskStatus -> lookupTaskStatus.getCode().equalsIgnoreCase(updateFacade.getStatus()))
          .findFirst();

      if (taskStatus.isPresent()) {
        task.setLookupTaskStatus(taskStatus.get());
        task.setBusinessStatus(updateFacade.getBusinessStatus());

        // Merge client details (limitCounter decrement, child pass stamp). Only non-null fields
        // overwrite, so status-only callers never wipe existing details. Done before the
        // TaskEvent is built, so the synced facade carries the new values back to devices.
        if (updateFacade.getDetails() != null) {
          TaskDetails details = task.getDetails() != null ? task.getDetails() : new TaskDetails();
          if (updateFacade.getDetails().getLimitCounter() != null) {
            details.setLimitCounter(updateFacade.getDetails().getLimitCounter());
          }
          if (updateFacade.getDetails().getPass() != null) {
            details.setPass(updateFacade.getDetails().getPass());
          }
          task.setDetails(details);
        }

        identifierUuid = task.getIdentifier();
        identifier = identifierUuid.toString();

        TaskEvent taskEvent = TaskEventFactory.getTaskEventFromTask(task);

        taskEvent.setOwnerId(UserUtils.getCurrentPrincipleName());
        taskEvent.setOwner(owner);

        task.setTaskFacade(taskEvent);

        taskService.saveTask(task);

        publisherService.send(kafkaProperties.getTopicMap().get(KafkaConstants.TASK), taskEvent);

      } else {
        log.error("Unknown task state in task update: {}", updateFacade.getStatus());
      }
    } catch (NotFoundException notFoundException) {
      log.error("Task does not exist: {}", updateFacade.getIdentifier());
    } catch (Exception e) {
      e.printStackTrace();
      log.error("Some error with updating task: {}", e.getMessage(),e);
    }
    return Optional.ofNullable(identifier);
  }

  public List<TaskDto> addTaskDtos(List<TaskDto> taskDtos) {

    // Most tasks have no parent: parentTaskId is null, and UUID.fromString(null) throws a
    // NullPointerException (not an IllegalArgumentException), which failed the whole request with 500.
    List<UUID> parentTaskIds = taskDtos.stream().map(TaskFacade::getParentTaskId)
        .filter(Objects::nonNull)
        .map(str->{
          try {
            return UUID.fromString(str);
          } catch (IllegalArgumentException e){
            return null;
          }
        })
        .filter(Objects::nonNull)
        .collect(Collectors.toList());

    List<Task> parentTasksByIdentifierList = taskService.getTasksByIdentifierList(parentTaskIds);

    Map<UUID, Task> parentTaskMap = parentTasksByIdentifierList.stream()
        .map(task -> new SimpleEntry<>(task.getIdentifier(), task))
        .collect(Collectors.toMap(Entry::getKey, Entry::getValue, (a, b) -> b));

    List<TaskDto> unprocessedTaskIds = new ArrayList<>();

    taskDtos.forEach(taskDto -> {
      try {
        saveTaskDto(taskDto,getOwner(),parentTaskMap);
      } catch (Exception e) {
        log.error("Exception adding tasks {}",e.getMessage(), e);
        e.printStackTrace();
        unprocessedTaskIds.add(taskDto);
      }
    });

    return unprocessedTaskIds;
  }

  private void saveTaskDto(TaskDto taskDto, String owner, Map<UUID, Task> parentTaskMap) throws Exception {

    String taskCode = taskDto.getCode();
    Plan plan = planService.findPlanByIdentifier(UUID.fromString(taskDto.getPlanIdentifier()));
    Action action = actionService.findByTitleAndPlanIdentifier(taskCode, plan.getIdentifier());
    List<LookupTaskStatus> lookupTaskStatuses = taskService.getAllTaskStatus();

    Optional<LookupTaskStatus> taskStatus = lookupTaskStatuses.stream().filter(
            lookupTaskStatus -> lookupTaskStatus.getCode().equalsIgnoreCase(taskDto.getStatus().name()))
        .findFirst();
    saveTask(taskDto, plan, action, taskStatus,owner,parentTaskMap);
  }

  private Task saveTask(TaskDto taskDto, Plan plan, Action action,
      Optional<LookupTaskStatus> taskStatus, String owner, Map<UUID, Task> parentTaskMap) throws Exception {
    Task task;
    boolean isNewTask = false;
    try {
      task = taskService.getTaskByIdentifier(UUID.fromString(taskDto.getIdentifier()));
    } catch (NotFoundException notFoundException) {
      task = new Task();
      task.setIdentifier(UUID.fromString(taskDto.getIdentifier()));
      isNewTask = true;
    }

    // A new task of an action that has an action template, arriving from the device and not a
    // child of another task, is a task the user created on the device: it needs the group's
    // CREATE_TASK permission. Other new tasks (actions without a template, child tasks) and
    // updates of existing tasks are not checked.
    if (isNewTask && action.getActionTemplate() != null && taskDto.getParentTaskId() == null) {
      devicePermissionService.assertMayCreateTask(action, plan.getIdentifier(),
          UUID.fromString(taskDto.getStructureId() != null ? taskDto.getStructureId()
              : taskDto.getForEntity()),
          userService.getCurrentUser().getOrganizations());
    }

    if (taskStatus.isPresent()) {
      task.setLookupTaskStatus(taskStatus.get());
      task.setAction(action);
      task.setDescription(taskDto.getDescription());
      task.setIdentifier(UUID.fromString(taskDto.getIdentifier()));
      task.setPriority(TaskPriorityEnum.valueOf(taskDto.getPriority().name().toUpperCase()));
      task.setPlan(plan);
      task.setAuthoredOn(
          DateTimeFormatter.getLocalDateTimeFromAndroidFacadeString(taskDto.getAuthoredOn()));
      task.setExecutionPeriodEnd(taskDto.getExecutionPeriod().getEnd() != null
          ? DateTimeFormatter.getLocalDateTimeFromAndroidFacadeString(
          taskDto.getExecutionPeriod().getEnd()).toLocalDate() : action.getTimingPeriodEnd());
      task.setExecutionPeriodStart(DateTimeFormatter.getLocalDateTimeFromAndroidFacadeString(
          taskDto.getExecutionPeriod().getStart()).toLocalDate());
      task.setBaseEntityIdentifier(UUID.fromString(taskDto.getForEntity()));
      task.setBusinessStatus(taskDto.getBusinessStatus());

      if (taskDto.getDetails() != null) {
        task.setDetails(TaskDetails.builder()
            .limitCounter(taskDto.getDetails().getLimitCounter())
            .pass(taskDto.getDetails().getPass())
            .build());
      }

      // A task the device creates for an action the schedule also generates gets the number of
      // passes from the action's recapture limit at the location, like a scheduled task. Without
      // a limit the task has none and completes on the first capture.
      if (isNewTask && action.getActionTemplate() != null && taskDto.getParentTaskId() == null
          && action.getActionTemplate().getActionTemplateConfig() != null
          && action.getActionTemplate().getActionTemplateConfig().generatesOnSchedule()
          && (task.getDetails() == null || task.getDetails().getLimitCounter() == null)
          && plan.getInstance() != null) {
        UUID limitLocationId = UUID.fromString(
            taskDto.getStructureId() != null ? taskDto.getStructureId() : taskDto.getForEntity());
        Optional<ActionLocationRecaptureLimit> recaptureLimit = recaptureLimitRepository
            .findByInstance_IdentifierAndLocation_IdentifierAndAction_Identifier(
                plan.getInstance().getIdentifier(), limitLocationId, action.getIdentifier());
        if (recaptureLimit.isPresent()) {
          TaskDetails details = task.getDetails() != null ? task.getDetails() : new TaskDetails();
          details.setLimitCounter(recaptureLimit.get().getCount());
          task.setDetails(details);
        }
      }

      task.setEntityStatus(EntityStatus.ACTIVE);

      Location location = null;
      boolean locationFound = true;
      try {
        location = locationService.findByIdentifier(UUID.fromString(taskDto.getStructureId()));
      } catch (NotFoundException notFoundException) {
        locationFound = false;
      }
      if (locationFound) {
        boolean isActionForLocation = ActionUtils.isActionForLocation(action);
        if (isActionForLocation) {
          task.setLocation(location);
        }
      } else {
        //Let's add the new location
        LocationRequest locationRequest = taskDto.getLocationRequest();
        location = locationService.createLocation(locationRequest, null, false, null, null);
        if (ActionUtils.isActionForLocation(action)) {
          task.setLocation(location);
        }
      }

      //TODO: Incoming task should have a "client" with metadata instead of person request obj so that we save all client info for subsequent event syncs.
      boolean isActionForPerson = ActionUtils.isActionForPerson(action);
      if (isActionForPerson) {
        Person person;
        try {
          person = personService.getPersonByIdentifier(UUID.fromString(taskDto.getForEntity()));
        } catch (NotFoundException e) {
          //We received task for new Person, record the person
          person = personService.createPerson(taskDto.getPersonRequest());
        }
        if (location != null) {
          Set<Location> locations = person.getLocations();
          if (locations != null) {
            List<Location> locationArrayList = new ArrayList<>(locations);
            locationArrayList.add(location);
            person.setLocations(new HashSet<>(locationArrayList));
          } else {
            person.setLocations(Set.of(location));
          }

          if (Arrays.asList(env.getActiveProfiles()).contains("Simulation")) {
            metadataEsService.updatePersonDetailsOnElasticSearch(person);
          }
        }
        task.setPerson(person);
      }
      if (taskDto.getParentTaskId()!=null){
        Task parentTask = parentTaskMap.get(UUID.fromString(taskDto.getParentTaskId()));
        if (parentTask != null) {
          task.setParentTaskIdentifier(parentTask);
        } else {
          throw new NotFoundException("Parent task: "+taskDto.getParentTaskId()+" not found");
        }
      }
      TaskEvent taskEvent = TaskEventFactory.getTaskEventFromTask(task);
      taskEvent.setOwnerId(UserUtils.getCurrentPrincipleName());
      taskEvent.setOwner(owner);
      task.setTaskFacade(taskEvent);
      Task taskSaved = taskService.saveTask(task);

      publisherService.send(kafkaProperties.getTopicMap().get(KafkaConstants.TASK), taskEvent);
      return taskSaved;
    } else {
      log.error("Unknown task state in sync: {}", taskDto.getStatus().name());
      throw new NotFoundException(Pair.of(Fields.code, taskDto.getStatus().name()),
          LookupTaskStatus.class);
    }
  }


}
