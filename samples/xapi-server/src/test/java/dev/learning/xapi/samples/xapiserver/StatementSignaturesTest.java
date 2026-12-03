/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Result;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.Verb;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class StatementSignaturesTest {

  private static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
  private static ValidatorFactory validators;
  private static StatementSignatures signatures;
  private static StatementSigningFixtures signing;

  @BeforeAll
  static void createSigningFixtures() throws Exception {
    validators = Validation.buildDefaultValidatorFactory();
    signatures =
        new StatementSignatures(MAPPER, validators.getValidator(), new StatementComparison(MAPPER));
    signing = StatementSigningFixtures.create();
  }

  @AfterAll
  static void closeValidatorFactory() {
    validators.close();
  }

  @ParameterizedTest(name = "{0}: {1}")
  @CsvSource(
      textBlock =
          """
      actor, '{"mbox":"mailto:learner@example.com","name":"Changed name"}'
      verb, '{"id":"http://adlnet.gov/expapi/verbs/completed"}'
      object, '{"id":"https://example.com/changed"}'
      result, '{"success":false}'
      context, '{"registration":"0f1f860c-67b2-40ca-9536-b207f26f9911"}'
      result, '{"duration":"PT60S"}'
      context, '{"extensions":{"https://example.com/result":"changed"}}'
      """)
  void whenSignedFieldDiffersThenValidationFails(String field, String replacement) {
    final var original = statement();
    final ObjectNode payload = MAPPER.valueToTree(original);
    payload.set(field, MAPPER.readTree(replacement));
    final var signed = signing.signPayload(original, payload);

    // When Validating A Statement With A Different Signed Field
    final var exception =
        assertThrows(ResponseStatusException.class, () -> signatures.validate(signed));

    // Then The Meaningful Change Is Rejected
    assertThat(exception.getStatusCode(), is(HttpStatus.BAD_REQUEST));
  }

  @Test
  void whenPayloadDiffersOnlyByLrsComparisonExceptionsThenItIsAccepted() throws Exception {
    final var original = statement();
    final var signed = signing.signPayload(original, lrsChanges(original));

    // When Validating Logically Equivalent Statements Then Validation Succeeds
    assertDoesNotThrow(() -> signatures.validate(signed));
  }

  @Test
  void whenGroupMembersAreReorderedAndMailboxDomainsChangeCaseThenItIsAccepted() throws Exception {
    final var signed = signing.signPayload(groupStatement(false), groupStatement(true));

    // When Validating Logically Equivalent Groups Then Validation Succeeds
    assertDoesNotThrow(() -> signatures.validate(signed));
  }

  @Test
  void whenDurationUsesDifferentUnitsThenTheSignatureIsRejected() throws Exception {
    final var original = statement().withResult(Result.builder().duration("PT1M").build());
    final var signed =
        signing.signPayload(
            original, original.withResult(Result.builder().duration("PT60S").build()));

    // When Validating A Different Duration Serialization
    final var exception =
        assertThrows(ResponseStatusException.class, () -> signatures.validate(signed));

    // Then The Duration Change Is Rejected
    assertThat(exception.getStatusCode(), is(HttpStatus.BAD_REQUEST));
  }

  @Test
  void whenAnExtensionArrayLooksLikeGroupMembersThenItsOrderStillMatters() throws Exception {
    final var signed = signing.signPayload(groupLikeExtension(false), groupLikeExtension(true));

    // When Validating A Reordered Extension Array
    final var exception =
        assertThrows(ResponseStatusException.class, () -> signatures.validate(signed));

    // Then The Extension Change Is Rejected
    assertThat(exception.getStatusCode(), is(HttpStatus.BAD_REQUEST));
  }

  private static Statement groupStatement(boolean reversed) {
    final var first =
        Agent.builder()
            .name("First")
            .mbox(reversed ? "mailto:first@EXAMPLE.COM" : "mailto:first@example.com")
            .build();
    final var second = Agent.builder().name("Second").mbox("mailto:second@example.com").build();
    return statement()
        .withActor(
            Group.builder()
                .member(reversed ? List.of(second, first) : List.of(first, second))
                .build());
  }

  private static Statement lrsChanges(Statement original) {
    return original
        .withId(UUID.randomUUID())
        .withStored(Instant.parse("2025-01-01T00:00:00Z"))
        .withTimestamp(Instant.parse("2025-01-01T00:00:00Z"))
        .withVerb(
            Verb.builder()
                .id(original.getVerb().getId())
                .addDisplay(Locale.ENGLISH, "Different display")
                .build())
        .withObject(
            Activity.builder()
                .id(((Activity) original.getObject()).getId())
                .definition(definition -> definition.addName(Locale.ENGLISH, "Different name"))
                .build());
  }

  private static Statement groupLikeExtension(boolean reversed) {
    final var members = reversed ? List.of("second", "first") : List.of("first", "second");
    final var extensions = new LinkedHashMap<URI, Object>();
    extensions.put(
        URI.create("https://example.com/group"), Map.of("objectType", "Group", "member", members));
    return statement().withContext(Context.builder().extensions(extensions).build());
  }
}
