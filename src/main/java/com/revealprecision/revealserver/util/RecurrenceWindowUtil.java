package com.revealprecision.revealserver.util;

import com.revealprecision.revealserver.model.ActionTemplateConfig.TaskGenerationRecurrence;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;

/**
 * Computes the recurrence window {@code [start, end)} that a reference date falls into for a given
 * {@link TaskGenerationRecurrence}.
 *
 * <p>Used by the recapture-limit task generation (schedule and submission) to decide whether a task
 * has already been generated for the current window: one per day for DAILY, one per week (7 days
 * starting Sunday 00:00) for WEEKLY, one per calendar month for MONTHLY.</p>
 */
public final class RecurrenceWindowUtil {

  /** First day of a WEEKLY window (business rule 2026-12-19: weeks are 7 days starting Sunday). */
  public static final DayOfWeek FIRST_DAY_OF_WEEK = DayOfWeek.SUNDAY;

  private RecurrenceWindowUtil() {
  }

  @Getter
  @AllArgsConstructor
  @ToString
  public static class Window {

    private final LocalDateTime start;
    private final LocalDateTime end;
  }

  /**
   * Returns the half-open window {@code [start, end)} that {@code reference} falls into for the
   * supplied recurrence. A null recurrence is treated as {@link TaskGenerationRecurrence#DAILY};
   * callers that mean "no recurrence, one task in total" must not call this method.
   */
  public static Window windowFor(TaskGenerationRecurrence recurrence, LocalDateTime reference) {
    TaskGenerationRecurrence effective =
        recurrence == null ? TaskGenerationRecurrence.DAILY : recurrence;

    LocalDate refDate = reference.toLocalDate();

    switch (effective) {
      case WEEKLY: {
        // Sunday 00:00 (inclusive) to the next Sunday 00:00 (exclusive)
        LocalDate weekStart = refDate.with(TemporalAdjusters.previousOrSame(FIRST_DAY_OF_WEEK));
        LocalDateTime start = weekStart.atStartOfDay();
        return new Window(start, start.plusWeeks(1));
      }
      case MONTHLY: {
        // Calendar month: 1st 00:00 (inclusive) to 1st of next month 00:00 (exclusive)
        LocalDate monthStart = refDate.with(TemporalAdjusters.firstDayOfMonth());
        LocalDateTime start = monthStart.atStartOfDay();
        return new Window(start, start.plusMonths(1));
      }
      case DAILY:
      default: {
        LocalDateTime start = refDate.atStartOfDay();
        return new Window(start, start.plusDays(1));
      }
    }
  }
}
