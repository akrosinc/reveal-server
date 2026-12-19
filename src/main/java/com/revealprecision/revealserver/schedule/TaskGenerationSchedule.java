package com.revealprecision.revealserver.schedule;

import com.revealprecision.revealserver.persistence.domain.ActionLocationRecaptureLimit;
import com.revealprecision.revealserver.service.ActionLocationRecaptureLimitService;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Outcome;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Result;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Trigger;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Daily schedule that generates tasks from the {@code action_location_recapture_limit} table.
 *
 * <p>For each recapture limit entry a task is created for the entry's action targeting its
 * location, with the entry's {@code count} stored as the {@code limitCounter} in the task's
 * {@code details} jsonb column, once per recurrence window. The rule is in
 * {@link RecaptureLimitTaskGenerator} (shared with the creation on submission).</p>
 *
 * <p>The cron expression is supplied by {@link
 * com.revealprecision.revealserver.props.TaskGenerationScheduleProperties} and defaults to a daily
 * run.</p>
 */
@RequiredArgsConstructor
@Component
@Slf4j
public class TaskGenerationSchedule {

  private final ActionLocationRecaptureLimitService actionLocationRecaptureLimitService;
  private final RecaptureLimitTaskGenerator recaptureLimitTaskGenerator;

  @Scheduled(cron = "#{taskGenerationScheduleProperties.recaptureLimitSchedule}")
  public void generateRecaptureLimitTasks() {
    log.info("TASK_GENERATION recapture-limit schedule start");

    List<ActionLocationRecaptureLimit> recaptureLimits = actionLocationRecaptureLimitService.getAll();

    log.info("TASK_GENERATION recapture-limit schedule: {} recapture limit(s) to process",
        recaptureLimits.size());

    LocalDateTime now = LocalDateTime.now();
    Map<Outcome, Integer> summary = new EnumMap<>(Outcome.class);

    for (ActionLocationRecaptureLimit recaptureLimit : recaptureLimits) {
      Outcome outcome;
      try {
        Result result = recaptureLimitTaskGenerator.generateIfDue(recaptureLimit.getAction(),
            recaptureLimit.getLocation(), recaptureLimit.getCount(), Trigger.SCHEDULE, now);
        outcome = result.getOutcome();
        log.info("TASK_GENERATION recapture limit {}: {} (recurrence {}, window [{} - {}))",
            recaptureLimit.getIdentifier(), outcome, result.getRecurrence(),
            result.getWindowStart(), result.getWindowEnd());
      } catch (Exception e) {
        outcome = Outcome.FAILED;
        log.error("TASK_GENERATION failed to generate task for recapture limit {}: {}",
            recaptureLimit.getIdentifier(), e.getMessage(), e);
      }
      summary.merge(outcome, 1, Integer::sum);
    }

    log.info("TASK_GENERATION recapture-limit schedule end: {}", summary);
  }
}
