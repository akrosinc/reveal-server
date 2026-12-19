package com.revealprecision.revealserver.model;

import java.io.Serializable;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * Configuration stored in the {@code ActionTemplate} JSONB column.
 *
 * <p>Holds the dynamic cost definition ({@link #costContainer}) describing the formula and its
 * variables. The captured values for those variables are stored separately at the time the template
 * is used (see the capture cost domain).</p>
 */
@Getter
@Setter
@Builder
@ToString
@NoArgsConstructor
@AllArgsConstructor
public class ActionTemplateConfig implements Serializable {

  private static final long serialVersionUID = 1L;

  /** Unit cost of one occurrence of the activity: formula and variables, e.g. {@code a * b}. */
  private CostContainer costContainer;

  /**
   * Name of the entity tag (e.g. {@code s2_activity_cost}) that receives the estimated monthly cost
   * of an action using this template, through the instance custom location entity-tag-counts
   * endpoint. The tag itself is seeded by a Flyway migration; the template only links it.
   */
  private String costTag;

  /**
   * Name of the entity tag (e.g. {@code s2_activity_count}) that receives the number of activities
   * captured for an action using this template. Seeded by a Flyway migration like {@link #costTag}.
   */
  private String countTag;

  /**
   * Name of the entity tag (e.g. {@code s2_activity_recurrence_count}) that receives the number
   * captured for a recurring action using this template (one with a {@link #recurrence}). Seeded by
   * a Flyway migration like {@link #costTag}.
   */
  private String recurrenceCountTag;

  /**
   * Period of the action: how often the schedule generates a task, or (when the schedule does not
   * generate, see {@link #scheduleGeneration}) the period a quota would count in, e.g. MONTHLY.
   */
  private TaskGenerationRecurrence recurrence;

  /**
   * Whether the server schedule generates tasks for this action. Null or true: it does (the
   * behaviour before this field existed). False: the schedule skips the action, tasks are created
   * by users on the device (S4).
   */
  private Boolean scheduleGeneration;

  /**
   * True lets a group be given the CREATE_TASK device permission for this action, so its tasks can
   * be created on the device. Null or false (and an action without a template): not allowed.
   */
  private Boolean allowDeviceCreation;

  /**
   * True: when the activity is submitted in campaign planning (recapture limit saved), the task for
   * the current recurrence window is created at once; later windows come from the schedule. No task
   * is created when one already exists in the window (without a recurrence: when any task exists).
   * Null or false: only the schedule creates tasks.
   */
  private Boolean createUponSubmission;

  /**
   * Text of the confirmation shown before Submit in campaign planning, per locale (e.g. {@code en},
   * {@code fr}); the web falls back to {@code en}, then to its own default. Placeholders:
   * {@code {activity}}, {@code {recurrence}}, {@code {windowStart}}, {@code {windowEnd}},
   * {@code {recaptureLimit}}, {@code {unitCost}}, {@code {calculatedCost}}, {@code {monthlyCost}},
   * {@code {creation}}.
   */
  private Map<String, String> confirmationTemplate;

  public boolean generatesOnSchedule() {
    return scheduleGeneration == null || scheduleGeneration;
  }

  public boolean allowsDeviceCreation() {
    return allowDeviceCreation != null && allowDeviceCreation;
  }

  /**
   * Whether campaign planning asks for the recapture limit (captures per task). Null or true: yes.
   * False: the field is greyed out and saved as 1, so each task closes after one capture (S4).
   */
  private Boolean recaptureLimitEnabled;

  /**
   * True: campaign planning asks for a task target (tasks per period), saved in
   * {@code action_location_task_count_target}. Null or false: no task target. Independent of
   * {@link #recaptureLimitEnabled}; an activity can use both.
   */
  private Boolean taskTargetEnabled;

  /** Entity tag (e.g. {@code s4_activity_task_target}, seeded by V0_2_28) that receives the task target. */
  private String taskTargetTag;

  /**
   * Optional labels of the two counts per locale, e.g.
   * {@code {"en": {"recaptureLimit": "Visits per task", "taskTarget": "Supervisions per month"}}}.
   * The web falls back to en, then to its own labels.
   */
  private Map<String, Map<String, String>> countLabels;

  public boolean createsUponSubmission() {
    return createUponSubmission != null && createUponSubmission;
  }

  public boolean hasRecaptureLimit() {
    return recaptureLimitEnabled == null || recaptureLimitEnabled;
  }

  public boolean hasTaskTarget() {
    return taskTargetEnabled != null && taskTargetEnabled;
  }

  /**
   * Recurrence of an activity. The monthly factor turns a cost per window into an estimated monthly
   * cost (estimation constants: 30 days and 4 weeks per month). No recurrence uses factor 1.
   */
  public enum TaskGenerationRecurrence {
    DAILY(30), WEEKLY(4), MONTHLY(1);

    private final int windowsPerMonth;

    TaskGenerationRecurrence(int windowsPerMonth) {
      this.windowsPerMonth = windowsPerMonth;
    }

    public int getWindowsPerMonth() {
      return windowsPerMonth;
    }
  }
}
