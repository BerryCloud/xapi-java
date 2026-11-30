/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.model;

import dev.learning.xapi.model.Agent.AgentObjectType;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import dev.learning.xapi.model.validation.constraints.ValidStatementPlatform;
import dev.learning.xapi.model.validation.constraints.ValidStatementRevision;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.beans.ConstructorProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import lombok.EqualsAndHashCode;
import lombok.Value;

/**
 * This class represents the xAPI SubStatement object.
 *
 * @author Thomas Turrell-Croft
 * @see <a href="https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#substatements">xAPI
 *     SubStatement</a>
 */
@Value
@lombok.Builder
@ValidStatementPlatform
@ValidStatementRevision
@EqualsAndHashCode(exclude = {"timestamp", "attachments"})
public class SubStatement implements StatementObject, CoreStatement {

  private final String objectType = "SubStatement"; // NOSONAR

  /** {@inheritDoc} */
  @NotNull @Valid @ValidActor private Actor actor;

  /** {@inheritDoc} */
  @NotNull @Valid private Verb verb;

  /**
   * {@inheritDoc}
   *
   * <p>A SubStatement MUST NOT contain a SubStatement of its own, i.e., cannot be nested.
   */
  @NotNull @Valid @ValidActor private SubStatementObject object;

  /** {@inheritDoc} */
  @Valid private Result result;

  /** {@inheritDoc} */
  @Valid private Context context;

  /** {@inheritDoc} */
  private Instant timestamp;

  /** {@inheritDoc} */
  private List<@Valid Attachment> attachments;

  // **Warning** do not add fields that are not required by the xAPI specification.

  @ConstructorProperties({
    "actor",
    "verb",
    "object",
    "result",
    "context",
    "timestamp",
    "attachments"
  })
  SubStatement(
      Actor actor,
      Verb verb,
      SubStatementObject object,
      Result result,
      Context context,
      Instant timestamp,
      List<Attachment> attachments) {
    this.actor = actor;
    this.verb = verb;
    this.object = object;
    this.result = result;
    this.context = context;
    this.timestamp = timestamp;
    this.attachments =
        attachments == null ? null : Collections.unmodifiableList(new ArrayList<>(attachments));
  }

  /**
   * Returns a copy of this SubStatement with the supplied attachments.
   *
   * @param attachments the attachments to copy, or null to omit them
   * @return the SubStatement with the supplied attachments
   */
  public SubStatement withAttachments(List<Attachment> attachments) {
    return new SubStatement(actor, verb, object, result, context, timestamp, attachments);
  }

  /** Builder for SubStatement. */
  public static class Builder {

    // This static class extends the lombok builder.

    /**
     * Consumer Builder for agent.
     *
     * @param agent The Consumer Builder for agent
     * @return This builder
     * @see SubStatement#actor
     */
    public Builder agentActor(Consumer<Agent.Builder<?, ?>> agent) {

      final Agent.Builder<?, ?> builder = Agent.builder();

      agent.accept(builder);

      return actor(builder.build());
    }

    /**
     * Consumer Builder for group.
     *
     * @param group The Consumer Builder for group
     * @return This builder
     * @see SubStatement#actor
     */
    public Builder groupActor(Consumer<Group.Builder<?, ?>> group) {

      final Group.Builder<?, ?> builder = Group.builder();

      group.accept(builder);

      return actor(builder.build());
    }

    /**
     * Consumer Builder for verb.
     *
     * @param verb The Consumer Builder for verb
     * @return This builder
     * @see SubStatement#verb
     */
    public Builder verb(Consumer<Verb.Builder> verb) {

      final var builder = Verb.builder();

      verb.accept(builder);

      return verb(builder.build());
    }

    /**
     * Sets the verb.
     *
     * @param verb The definition of the SubStatement
     * @return This builder
     * @see SubStatement#verb
     */
    public Builder verb(Verb verb) {

      this.verb = verb;

      return this;
    }

    /**
     * Sets the object. <b> This custom setter makes sure that if the object is an Agent then its
     * objectType property was set properly. </b>
     *
     * @param object The object of the SubStatement.
     * @return This builder.
     */
    public Builder object(SubStatementObject object) {

      if (object instanceof final Agent agent && AgentObjectType.AGENT != agent.getObjectType()) {
        this.object = agent.toBuilder().objectType(AgentObjectType.AGENT).build();
      } else {
        this.object = object;
      }

      return this;
    }

    /**
     * Sets the attachments from a copy of the supplied list.
     *
     * @param attachments The attachments for this sub-statement.
     * @return This builder
     */
    public Builder attachments(List<Attachment> attachments) {
      this.attachments = attachments == null ? null : new ArrayList<>(attachments);
      return this;
    }

    /**
     * Consumer Builder for attachment.
     *
     * @param attachment The Consumer Builder for attachment
     * @return This builder
     * @see SubStatement#attachments
     */
    public Builder addAttachment(Consumer<Attachment.Builder> attachment) {

      final var builder = Attachment.builder();

      attachment.accept(builder);

      return addAttachment(builder.build());
    }

    /**
     * Adds an attachment.
     *
     * @param attachment An {@link Attachment} object.
     * @return This builder
     * @see SubStatement#attachments
     */
    public Builder addAttachment(Attachment attachment) {

      if (this.attachments == null) {
        this.attachments = new ArrayList<>();
      }

      this.attachments.add(attachment);
      return this;
    }
  }
}
