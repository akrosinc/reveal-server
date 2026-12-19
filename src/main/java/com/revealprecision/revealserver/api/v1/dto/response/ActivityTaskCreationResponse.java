package com.revealprecision.revealserver.api.v1.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.revealprecision.revealserver.model.ActionTemplateConfig;
import com.revealprecision.revealserver.model.ActionTemplateConfig.TaskGenerationRecurrence;
import com.revealprecision.revealserver.persistence.domain.Action;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Outcome;
import com.revealprecision.revealserver.service.RecaptureLimitTaskGenerator.Result;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Task creation for an activity on submission: what happened (POST) or would happen (preview), with
 * the window and the template flags the confirmation dialog describes.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ActivityTaskCreationResponse {

  private UUID actionIdentifier;
  private Outcome outcome;
  private TaskGenerationRecurrence recurrence;
  private LocalDateTime windowStart;
  private LocalDateTime windowEnd;
  /** Windows per month for the estimated monthly cost (1 without a recurrence). */
  private Integer monthlyFactor;
  private UUID taskIdentifier;
  private Boolean createUponSubmission;
  private Boolean scheduleGeneration;
  private Boolean allowDeviceCreation;

  public static ActivityTaskCreationResponse of(Action action, Result result) {
    ActionTemplateConfig config = action.getActionTemplate() == null ? null
        : action.getActionTemplate().getActionTemplateConfig();
    return ActivityTaskCreationResponse.builder()
        .actionIdentifier(action.getIdentifier())
        .outcome(result.getOutcome())
        .recurrence(result.getRecurrence())
        .windowStart(result.getWindowStart())
        .windowEnd(result.getWindowEnd())
        .monthlyFactor(result.getRecurrence() == null ? 1 : result.getRecurrence().getWindowsPerMonth())
        .taskIdentifier(result.getTaskIdentifier())
        .createUponSubmission(config != null && config.createsUponSubmission())
        .scheduleGeneration(config != null && config.generatesOnSchedule())
        .allowDeviceCreation(config != null && config.allowsDeviceCreation())
        .build();
  }
}
