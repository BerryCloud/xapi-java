/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import dev.learning.xapi.jackson.JjwtSerializer;
import dev.learning.xapi.model.Agent.AgentObjectType;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import dev.learning.xapi.model.validation.constraints.ValidAuthority;
import dev.learning.xapi.model.validation.constraints.ValidStatementPlatform;
import dev.learning.xapi.model.validation.constraints.ValidStatementRevision;
import dev.learning.xapi.model.validation.constraints.ValidStatementVerb;
import dev.learning.xapi.model.validation.constraints.Variant;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.lang.UnknownClassException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.beans.ConstructorProperties;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.EqualsAndHashCode;
import lombok.Value;
import lombok.With;

/**
 * This class represents the xAPI Statement object.
 *
 * @author Thomas Turrell-Croft
 * @author István Rátkai (Selindek)
 * @see <a href=
 *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#statement-properties">xAPI
 *     Statement</a>
 */
@With
@Value
@ValidStatementPlatform
@ValidStatementRevision
@ValidStatementVerb
@lombok.Builder(toBuilder = true)
@JsonInclude(Include.NON_EMPTY)
@EqualsAndHashCode(of = {"actor", "verb", "object", "result", "context"})
public class Statement implements CoreStatement {

  /** UUID assigned by LRS if not set by the Learning Record Provider. */
  @Variant(2)
  private UUID id;

  /** Whom the Statement is about, as an Agent or Group Object. */
  @NotNull @Valid @ValidActor private Actor actor;

  /** Action taken by the Actor. */
  @NotNull @Valid private Verb verb;

  /** Activity, Agent, or another Statement that is the Object of the Statement. */
  @NotNull @Valid @ValidActor private StatementObject object;

  /** Result Object, further details representing a measured outcome. */
  @Valid private Result result;

  /** Context that gives the Statement more meaning. */
  @Valid private Context context;

  /** Timestamp of when the events described within this Statement occurred. */
  private Instant timestamp;

  /** Timestamp of when this Statement was recorded. */
  private Instant stored;

  /** Agent or Group who is asserting this Statement is true. */
  @Valid @ValidActor @ValidAuthority private Actor authority;

  /** The Statement’s associated xAPI version. */
  @Pattern(regexp = "^1\\.0(\\.\\d)?$")
  private String version;

  /** Headers for Attachments to the Statement. */
  @JsonFormat(without = {JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY})
  private List<@Valid Attachment> attachments;

  // **Warning** do not add fields that are not required by the xAPI specification.

  @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
  @ConstructorProperties({
    "id",
    "actor",
    "verb",
    "object",
    "result",
    "context",
    "timestamp",
    "stored",
    "authority",
    "version",
    "attachments"
  })
  Statement(
      UUID id,
      Actor actor,
      Verb verb,
      StatementObject object,
      Result result,
      Context context,
      Instant timestamp,
      Instant stored,
      Actor authority,
      String version,
      List<Attachment> attachments) {
    this.id = id;
    this.actor = actor;
    this.verb = verb;
    this.object = object;
    this.result = result;
    this.context = context;
    this.timestamp = timestamp;
    this.stored = stored;
    this.authority = authority;
    this.version = version;
    this.attachments =
        attachments == null ? null : Collections.unmodifiableList(new ArrayList<>(attachments));
  }

  /** Builder for Statement. */
  public static class Builder {

    // This static class extends the lombok builder.

    /**
     * Special build method for signing and building a {@link Statement}.
     *
     * <p>The signature covers the complete JSON of the Statement before the signature attachment is
     * added.
     *
     * @param privateKey a {@link PrivateKey} for signing the {@link Statement}.
     * @return an immutable, signed {@link Statement} object.
     * @see <a href=
     *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#26-signed-statements">
     *     Signed Statements</a>
     */
    public Statement signAndBuild(PrivateKey privateKey) {
      final var unsignedStatement = build();
      try {
        final var token =
            Jwts.builder()
                .json(new JjwtSerializer<>())
                .content(new JjwtSerializer<Statement>().serialize(unsignedStatement))
                .signWith(privateKey, Jwts.SIG.RS512)
                .compact();
        final var signatureContent = token.getBytes(StandardCharsets.UTF_8);

        final var originalAttachments = unsignedStatement.getAttachments();
        final List<Attachment> signedAttachments =
            originalAttachments == null ? new ArrayList<>() : new ArrayList<>(originalAttachments);
        signedAttachments.add(
            Attachment.builder()
                .usageType(URI.create("http://adlnet.gov/expapi/attachments/signature"))
                .addDisplay(Locale.ENGLISH, "JWS signature")
                .content(signatureContent)
                .length(signatureContent.length)
                .contentType("application/octet-stream")
                .build());
        return unsignedStatement.withAttachments(signedAttachments);

      } catch (final UnknownClassException | ExceptionInInitializerError e) {
        throw new IllegalStateException(
            """

            Statement cannot be signed, because an optional dependency was NOT provided.
            Please add the following dependencies into your project:

            <dependency>
              <groupId>io.jsonwebtoken</groupId>
              <artifactId>jjwt-impl</artifactId>
            </dependency>
            """,
            e);
      }
    }

    /**
     * Consumer Builder for agent.
     *
     * @param agent The Consumer Builder for agent
     * @return This builder
     * @see Statement#actor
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
     * @see Statement#actor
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
     * @see Statement#verb
     */
    public Builder verb(Consumer<Verb.Builder> verb) {

      final var builder = Verb.builder();

      verb.accept(builder);

      return verb(builder.build());
    }

    /**
     * Sets the verb.
     *
     * @param verb The definition of the Statement
     * @return This builder
     * @see Statement#verb
     */
    public Builder verb(Verb verb) {

      this.verb = verb;

      return this;
    }

    /**
     * Consumer Builder for result.
     *
     * @param result The Consumer Builder for result
     * @return This builder
     * @see Statement#result
     */
    public Builder result(Consumer<Result.Builder> result) {

      final var builder = Result.builder();

      result.accept(builder);

      return result(builder.build());
    }

    /**
     * Sets the result.
     *
     * @param result The result of the Statement
     * @return This builder
     * @see Statement#result
     */
    public Builder result(Result result) {

      this.result = result;

      return this;
    }

    /**
     * Consumer Builder for context.
     *
     * @param authority The Consumer Builder for authority
     * @return This builder
     * @see Statement#authority
     */
    public Builder agentAuthority(Consumer<Agent.Builder<?, ?>> authority) {

      final Agent.Builder<?, ?> builder = Agent.builder();

      authority.accept(builder);

      return authority(builder.build());
    }

    /**
     * Sets the object. <b> This custom setter makes sure that if the object is an Agent then its
     * objectType property was set properly. </b>
     *
     * @param object The object of the Statement.
     * @return This builder.
     */
    public Builder object(StatementObject object) {

      if (object instanceof final Agent agent && AgentObjectType.AGENT != agent.getObjectType()) {
        this.object = agent.toBuilder().objectType(AgentObjectType.AGENT).build();
      } else {
        this.object = object;
      }

      return this;
    }

    /**
     * Consumer Builder for activity object.
     *
     * @param activity The Consumer Builder for activity object
     * @return This builder
     * @see Statement#object
     */
    public Builder activityObject(Consumer<Activity.Builder> activity) {

      final var builder = Activity.builder();

      activity.accept(builder);

      return object(builder.build());
    }

    /**
     * Consumer Builder for statement reference object.
     *
     * @param statementReference The Consumer Builder for statement reference object
     * @return This builder
     * @see Statement#object
     */
    public Builder statementReferenceObject(
        Consumer<StatementReference.Builder> statementReference) {

      final var builder = StatementReference.builder();

      statementReference.accept(builder);

      return object(builder.build());
    }

    /**
     * Consumer Builder for context.
     *
     * @param context The Consumer Builder for context
     * @return This builder
     * @see Statement#context
     */
    public Builder context(Consumer<Context.Builder> context) {

      final var builder = Context.builder();

      context.accept(builder);

      return context(builder.build());
    }

    /**
     * Sets the context.
     *
     * @param context The context of the Statement
     * @return This builder
     * @see Statement#context
     */
    public Builder context(Context context) {

      this.context = context;

      return this;
    }

    /**
     * Sets the attachments from a copy of the supplied list.
     *
     * @param attachments The attachments for this statement.
     * @return This builder
     */
    public Builder attachments(List<Attachment> attachments) {
      this.attachments = attachments == null ? null : new ArrayList<>(attachments);
      return this;
    }

    /**
     * Adds an attachment.
     *
     * @param attachment An {@link Attachment} object.
     * @return This builder
     * @see Statement#attachments
     */
    public Builder addAttachment(Attachment attachment) {

      if (this.attachments == null) {
        this.attachments = new ArrayList<>();
      }

      this.attachments.add(attachment);
      return this;
    }

    /**
     * Consumer Builder for attachment.
     *
     * @param attachment The Consumer Builder for attachment
     * @return This builder
     * @see Statement#attachments
     */
    public Builder addAttachment(Consumer<Attachment.Builder> attachment) {

      final var builder = Attachment.builder();

      attachment.accept(builder);

      return addAttachment(builder.build());
    }
  }
}
