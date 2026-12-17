package com.revealprecision.revealserver.persistence.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.vladmihalcea.hibernate.type.json.JsonBinaryType;
import java.time.LocalDateTime;
import java.util.UUID;
import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.PrePersist;
import javax.persistence.PreUpdate;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;
import org.hibernate.annotations.Type;
import org.hibernate.annotations.TypeDef;

/**
 * Reusable plan configuration. {@code config} is a JSON object keyed by config section, for example
 * {@code {"activity_progress_config": {...}}}. Plans link to a template optionally.
 */
@FieldNameConstants
@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@TypeDef(name = "jsonb", typeClass = JsonBinaryType.class)
public class PlanConfigTemplate {

  public static final String ACTIVITY_PROGRESS_CONFIG = "activity_progress_config";

  /**
   * Levels where each action can be added as an activity in campaign planning. A JSON object keyed by
   * the full action title (an {@code ActionTitleEnum} value, e.g. {@code S3 — Linking immunisation
   * services}); the value is the list of geographic level names, {@code "*"} meaning any level, e.g.
   * {@code {"S3 — Linking immunisation services": ["site"]}}.
   */
  public static final String ACTIVITY_LEVEL_CONFIG = "activity_level_config";

  @Id
  @GeneratedValue
  private UUID identifier;

  private String name;

  private String description;

  @Type(type = "jsonb")
  @Column(name = "config", columnDefinition = "jsonb")
  private JsonNode config;

  private LocalDateTime createdDatetime;

  private LocalDateTime modifiedDatetime;

  @PrePersist
  public void prePersist() {
    LocalDateTime now = LocalDateTime.now();
    this.createdDatetime = now;
    this.modifiedDatetime = now;
  }

  @PreUpdate
  public void preUpdate() {
    this.modifiedDatetime = LocalDateTime.now();
  }
}
