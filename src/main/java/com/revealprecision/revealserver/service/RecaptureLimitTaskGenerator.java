package com.revealprecision.revealserver.service;

import com.revealprecision.revealserver.enums.PlanStatusEnum;
import com.revealprecision.revealserver.model.ActionTemplateConfig;
import com.revealprecision.revealserver.model.ActionTemplateConfig.TaskGenerationRecurrence;
import com.revealprecision.revealserver.persistence.domain.Action;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.domain.Plan;
import com.revealprecision.revealserver.persistence.domain.Task;
import com.revealprecision.revealserver.persistence.repository.TaskRepository;
import com.revealprecision.revealserver.props.TaskGenerationScheduleProperties;
import com.revealprecision.revealserver.util.RecurrenceWindowUtil;
import com.revealprecision.revealserver.util.RecurrenceWindowUtil.Window;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * One rule for creating the task of a recapture limit (activity at a location), used by the daily
 * schedule, by the submission of an activity in campaign planning ({@code createUponSubmission}) and
 * by the read-only preview behind the confirmation dialog.
 *
 * <p>A task is due when the action's plan is ACTIVE, the action has a template config that allows
 * the trigger (schedule: {@code scheduleGeneration}; submission: {@code createUponSubmission}), the
 * count is at least 1 and no task exists for the action and location in the current recurrence
 * window. Without a recurrence the activity gets one task in total. The window check ignores the
 * task status (see T075, T217).</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RecaptureLimitTaskGenerator {

  private final TaskService taskService;
  private final TaskRepository taskRepository;
  private final TaskGenerationScheduleProperties taskGenerationScheduleProperties;

  public enum Trigger {
    SCHEDULE, SUBMISSION
  }

  public enum Outcome {
    /** A task was created. */
    CREATED,
    /** Preview only: a task would be created. */
    WILL_CREATE,
    /** A task already exists in the current window (or, without a recurrence, at all). */
    ALREADY_EXISTS,
    /** The template does not allow this trigger (no createUponSubmission, or scheduleGeneration off). */
    NOT_FOR_TRIGGER,
    /** The action has no template or template config. */
    NO_TEMPLATE,
    /** The plan of the action is not ACTIVE. */
    PLAN_NOT_ACTIVE,
    /** No count (recapture limit) of at least 1. */
    NO_COUNT,
    /** Action or location missing. */
    MISSING,
    /** Creating the task failed; see the server log. */
    FAILED
  }

  @Getter
  @Builder
  public static class Result {

    private final Outcome outcome;
    private final TaskGenerationRecurrence recurrence;
    private final LocalDateTime windowStart;
    private final LocalDateTime windowEnd;
    private final UUID taskIdentifier;
  }

  /** Read-only: what {@link #generateIfDue} would do now for this trigger. */
  public Result preview(Action action, Location location, Integer count, Trigger trigger) {
    return evaluate(action, location, count, trigger, LocalDateTime.now(), false);
  }

  /** Creates the task when it is due for this trigger. */
  public Result generateIfDue(Action action, Location location, Integer count, Trigger trigger,
      LocalDateTime now) {
    return evaluate(action, location, count, trigger, now, true);
  }

  private Result evaluate(Action action, Location location, Integer count, Trigger trigger,
      LocalDateTime now, boolean create) {
    if (action == null || location == null) {
      return Result.builder().outcome(Outcome.MISSING).build();
    }

    ActionTemplateConfig config = action.getActionTemplate() == null ? null
        : action.getActionTemplate().getActionTemplateConfig();
    TaskGenerationRecurrence recurrence = config == null ? null : config.getRecurrence();
    Window window = recurrence == null ? null : RecurrenceWindowUtil.windowFor(recurrence, now);
    Result.ResultBuilder result = Result.builder().recurrence(recurrence)
        .windowStart(window == null ? null : window.getStart())
        .windowEnd(window == null ? null : window.getEnd());

    Plan plan = action.getGoal() != null ? action.getGoal().getPlan() : null;
    if (plan == null || !PlanStatusEnum.ACTIVE.equals(plan.getStatus())) {
      return result.outcome(Outcome.PLAN_NOT_ACTIVE).build();
    }
    if (config == null) {
      return result.outcome(Outcome.NO_TEMPLATE).build();
    }
    boolean allowed = trigger == Trigger.SCHEDULE ? config.generatesOnSchedule()
        : config.createsUponSubmission();
    if (!allowed) {
      return result.outcome(Outcome.NOT_FOR_TRIGGER).build();
    }

    boolean exists = window == null
        ? taskRepository.existsByAction_IdentifierAndLocation_Identifier(action.getIdentifier(),
        location.getIdentifier())
        : taskRepository.existsForActionAndLocationInWindow(action.getIdentifier(),
            location.getIdentifier(), window.getStart(), window.getEnd());
    if (exists) {
      return result.outcome(Outcome.ALREADY_EXISTS).build();
    }
    if (count == null || count < 1) {
      return result.outcome(Outcome.NO_COUNT).build();
    }
    if (!create) {
      return result.outcome(Outcome.WILL_CREATE).build();
    }

    try {
      Task task = taskService.generateRecaptureLimitTask(action, location, count,
          taskGenerationScheduleProperties.getRecaptureLimitTaskOwner());
      return result.outcome(Outcome.CREATED).taskIdentifier(task.getIdentifier()).build();
    } catch (Exception e) {
      log.error("TASK_GENERATION {} failed to create the task for action {} and location {}: {}",
          trigger, action.getIdentifier(), location.getIdentifier(), e.getMessage(), e);
      return result.outcome(Outcome.FAILED).build();
    }
  }
}
