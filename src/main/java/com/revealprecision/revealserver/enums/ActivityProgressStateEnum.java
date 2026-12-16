package com.revealprecision.revealserver.enums;

/**
 * State of a location for a plan, evaluated on the client from the location's parent tasks and
 * synced here. Must be kept in step with the client's {@code ActivityProgressState}.
 *
 * <p>The first three are the built-in states. The colour-named states are a palette for plan
 * config rules: the name only identifies a colour, and the plan's rules decide what it means.
 * Canceled and Not Relevant are intentionally absent for now.</p>
 */
public enum ActivityProgressStateEnum {
  NOT_STARTED,
  IN_PROGRESS,
  COMPLETE,
  RED,
  ORANGE,
  PURPLE,
  TEAL,
  PINK,
  BROWN,
  GREY,
  BLACK
}
