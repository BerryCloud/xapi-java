/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Statement;
import io.hypersistence.utils.hibernate.type.json.JsonType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Type;
import tools.jackson.databind.JsonNode;

/**
 * A statement document and the fields used for filtered retrieval.
 *
 * @author Thomas Turrell-Croft
 */
@Entity
@Table(indexes = @Index(name = "statement_stored_id", columnList = "stored,id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StatementEntity {

  @Id private UUID id;

  @Column(nullable = false, secondPrecision = 9)
  private Instant stored;

  @Column(nullable = false, columnDefinition = "VARCHAR")
  private String verb;

  @Column(columnDefinition = "VARCHAR")
  private String activity;

  private UUID registration;

  @ElementCollection
  @CollectionTable(
      name = "statement_agent",
      joinColumns = @JoinColumn(name = "statement_id"),
      indexes = @Index(name = "statement_agent_identity", columnList = "identity,statement_id"))
  @Column(name = "identity", nullable = false, columnDefinition = "VARCHAR")
  private Set<String> agentIdentities;

  @Type(JsonType.class)
  @Column(nullable = false, columnDefinition = "BLOB")
  private JsonNode statement;

  StatementEntity(Statement value, JsonNode statement) {
    this.id = value.getId();
    this.stored = value.getStored();
    this.verb = value.getVerb().getId().toString();
    this.activity = value.getObject() instanceof Activity object ? object.getId().toString() : null;
    this.registration = value.getContext() == null ? null : value.getContext().getRegistration();
    this.agentIdentities = StatementAgentIdentity.forStatement(value);
    this.statement = statement;
  }
}
