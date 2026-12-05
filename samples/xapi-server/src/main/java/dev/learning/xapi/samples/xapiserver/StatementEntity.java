/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementReference;
import io.hypersistence.utils.hibernate.type.json.JsonType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Type;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A statement document and the fields used for filtered retrieval.
 *
 * @author Thomas Turrell-Croft
 */
@Entity
@Table(
    indexes = {
      @Index(name = "statement_stored_id", columnList = "stored,id"),
      @Index(name = "statement_reference_voiding", columnList = "referenceId,voiding"),
      @Index(name = "statement_verb", columnList = "verb"),
      @Index(name = "statement_activity", columnList = "activity"),
      @Index(name = "statement_registration", columnList = "registration")
    })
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

  // No foreign key: a reference may be stored before its target.
  private UUID referenceId;

  @Column(nullable = false)
  private boolean voiding;

  @ElementCollection
  @CollectionTable(
      name = "statement_agent",
      joinColumns = @JoinColumn(name = "statement_id"),
      indexes = @Index(name = "statement_agent_identity", columnList = "identity,statement_id"))
  @Column(name = "identity", nullable = false, columnDefinition = "VARCHAR")
  private Set<String> agentIdentities;

  @ElementCollection
  @CollectionTable(
      name = "statement_related_identity",
      joinColumns = @JoinColumn(name = "statement_id"),
      indexes = @Index(name = "statement_related_key", columnList = "identity,statement_id"))
  @Column(name = "identity", nullable = false, columnDefinition = "VARCHAR")
  private Set<String> relatedIdentities;

  @ElementCollection
  @CollectionTable(
      name = "statement_resource_metadata",
      joinColumns = @JoinColumn(name = "statement_id"),
      indexes = @Index(name = "statement_resource_identity", columnList = "identity,statement_id"))
  @OrderColumn(name = "observation_order")
  private List<StatementResourceMetadata> resourceMetadata;

  @Type(JsonType.class)
  @Column(nullable = false, columnDefinition = "BLOB")
  private JsonNode statement;

  StatementEntity(Statement value, ObjectMapper mapper) {
    this.id = value.getId();
    this.stored = value.getStored();
    this.verb = value.getVerb().getId().toString();
    this.activity = value.getObject() instanceof Activity object ? object.getId().toString() : null;
    this.registration = value.getContext() == null ? null : value.getContext().getRegistration();
    this.referenceId =
        value.getObject() instanceof StatementReference reference ? reference.getId() : null;
    this.voiding = referenceId != null && verb.equals("http://adlnet.gov/expapi/verbs/voided");
    this.agentIdentities = StatementAgentIdentity.forStatement(value);
    this.statement = mapper.valueToTree(value);
    this.resourceMetadata = StatementResourceMetadata.from(value, mapper);
    indexRelatedAndVerbs(value, mapper);
  }

  void indexRelatedAndVerbs(Statement value, ObjectMapper mapper) {
    this.relatedIdentities = StatementRelatedIdentities.from(value);
    this.resourceMetadata.addAll(StatementResourceMetadata.verbs(value, mapper));
  }
}
