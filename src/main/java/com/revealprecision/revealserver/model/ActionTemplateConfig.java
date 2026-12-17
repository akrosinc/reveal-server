package com.revealprecision.revealserver.model;

import java.io.Serializable;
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

  /** Dynamic formula and variable definitions, e.g. {@code a * b * c}. */
  private CostContainer costContainer;

  /**
   * Name of the entity tag (e.g. {@code s3_activity_cost}) that receives the calculated cost of
   * an action using this template, through the instance custom location entity-tag-counts endpoint.
   * The tag itself is seeded by a Flyway migration; the template only links it to the activity.
   */
  private String costTag;

  /**
   * Name of the entity tag (e.g. {@code s3_activity_count}) that receives the number of activities
   * captured for an action using this template. Seeded by a Flyway migration like {@link #costTag}.
   */
  private String countTag;

  /**
   * Name of the entity tag (e.g. {@code s3_activity_recurrence_count}) that receives the number
   * captured for a recurring action using this template (one with a {@link #recurrence}). Seeded by
   * a Flyway migration like {@link #costTag}.
   */
  private String recurrenceCountTag;

  private TaskGenerationRecurrence recurrence;

  public enum TaskGenerationRecurrence {
    MINUTELY, HOURLY, DAILY, WEEKLY, MONTHLY
  }
}
