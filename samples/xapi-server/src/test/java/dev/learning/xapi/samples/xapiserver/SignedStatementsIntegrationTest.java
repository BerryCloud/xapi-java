/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Result;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class SignedStatementsIntegrationTest extends StatementHttpTestSupport {

  private static final Duration TIMEOUT = Duration.ofSeconds(20);
  private static StatementSigningFixtures signatures;

  @BeforeAll
  static void createSigningFixtures() throws Exception {
    signatures = StatementSigningFixtures.create();
  }

  @ParameterizedTest
  @CsvSource({
    "RS256,false",
    "RS384,false",
    "RS512,false",
    "RS256,true",
    "RS384,true",
    "RS512,true"
  })
  void whenPostingRsaSignatureThenItIsAccepted(String algorithm, boolean certificate)
      throws Exception {
    final var signed = signatures.sign(statement(), algorithm, certificate);

    // When Posting A Signed Statement
    final var response = postMultipart(multipart(signed));

    // Then The Signature Is Accepted
    assertThat(response.statusCode(), is(200));
  }

  @ParameterizedTest
  @CsvSource({
    "RS256,false",
    "RS384,false",
    "RS512,false",
    "RS256,true",
    "RS384,true",
    "RS512,true"
  })
  void whenGettingSignatureThenItsOriginalBytesAreReturned(String algorithm, boolean certificate)
      throws Exception {
    final var signed = signatures.sign(statement(), algorithm, certificate);

    // Given A Stored Signed Statement
    store(signed);

    // When Getting The Statement With Attachments
    final var result = getMultipart(signed.getId());

    // Then The Original Signature Bytes Are Returned
    assertThat(result.parts(), hasSize(1));
    assertArrayEquals(
        signed.getAttachments().getFirst().getContent(), result.parts().getFirst().bytes());
  }

  @ParameterizedTest
  @ValueSource(strings = {"RS256", "RS384", "RS512"})
  void whenSignatureUsesAnotherCertificateKeyThenTheBatchIsRejected(String algorithm)
      throws Exception {
    final var invalid = signatures.signWithDifferentKey(statement(), algorithm);
    final var body = multipart(statement(), invalid);
    final var before = counts();

    // When Posting A Signature That Does Not Match Its Certificate
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("meaningfulChanges")
  void whenSignedFieldIsAlteredThenTheEntireBatchIsRejected(
      String field, UnaryOperator<Statement> change) throws Exception {
    final var changed = change.apply(signatures.sign(statement()));
    final var body = multipart(statement(), changed);
    final var before = counts();

    // When Posting A Statement Changed After Signing
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("malformedSignatures")
  void whenSignatureIsMalformedThenTheEntireBatchIsRejected(
      String description, Function<StatementSigningFixtures, Statement> fixture) throws Exception {
    final var invalid = fixture.apply(signatures);
    final var body = multipart(statement(), invalid);
    final var before = counts();

    // When Posting A Malformed Or Unsupported Signature
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenSignatureHasOnlyAFileUrlThenTheBatchIsRejected() throws Exception {
    final var body =
        List.of(statement(), withAttachments(StatementSigningFixtures.remoteSignature()));
    final var before = counts();

    // When Posting A Signature Without Its Bytes
    final var response = postJson(body);

    // Then A File URL Does Not Replace The Required Signature Bytes
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenPayloadDiffersOnlyByLrsComparisonExceptionsThenItIsAccepted() throws Exception {
    final var original = statement();
    final var signed = signatures.signPayload(original, lrsChanges(original));

    // When Posting Logically Equivalent Statement Serializations
    final var response = postMultipart(multipart(signed));

    // Then The Statement Is Accepted
    assertThat(response.statusCode(), is(200));
  }

  @Test
  void whenGroupMembersAreReorderedAndMailboxDomainsChangeCaseThenItIsAccepted() throws Exception {
    final var signed = signatures.signPayload(groupStatement(false), groupStatement(true));

    // When Posting Logically Equivalent Group Serializations
    final var response = postMultipart(multipart(signed));

    // Then The Statement Is Accepted
    assertThat(response.statusCode(), is(200));
  }

  @Test
  void whenDurationUsesDifferentUnitsThenTheSignatureIsRejected() throws Exception {
    final var original = statement().withResult(Result.builder().duration("PT1M").build());
    final var signed =
        signatures.signPayload(
            original, original.withResult(Result.builder().duration("PT60S").build()));
    final var before = counts();

    // When Posting A Different Duration Serialization
    final var response = postMultipart(multipart(signed));

    // Then The Duration Change Is Rejected
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenAnExtensionArrayLooksLikeGroupMembersThenItsOrderStillMatters() throws Exception {
    final var signed = signatures.signPayload(groupLikeExtension(false), groupLikeExtension(true));
    final var before = counts();

    // When Reordering An Extension Array After Signing
    final var response = postMultipart(multipart(signed));

    // Then The Extension Change Is Rejected
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenALaterSignatureIsInvalidThenEarlierAttachmentBytesAreNotStored() throws Exception {
    final var attachment = uniqueAttachment();
    final var invalid = signatures.withToken(statement(), "malformed");
    final var body = multipart(withAttachments(attachment), invalid);
    final var before = counts();

    // When Posting A Valid Attachment Followed By An Invalid Signature
    final var response = postMultipart(body);

    // Then Neither Statements Nor Attachment Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
    assertThat(attachmentExists(attachment), is(false));
  }

  @Test
  void whenRoundTrippingASignedStatementWithTheJavaClientThenOriginalBytesAreReturned()
      throws Exception {
    final var signed = signatures.signWithClientBuilder(withAttachments(attachment(BINARY)));
    final var client = client();

    // When Posting And Retrieving A Signed Statement With The Java Client
    final var posted = client.postStatement(request -> request.statement(signed)).block(TIMEOUT);
    final var retrieved =
        client
            .getStatement(request -> request.id(signed.getId()).attachments(true))
            .block(TIMEOUT)
            .getBody();

    // Then The ID And Both Attachments Are Preserved
    assertThat(posted.getBody(), is(signed.getId()));
    assertThat(retrieved.getAttachments(), hasSize(2));
    assertArrayEquals(BINARY, retrieved.getAttachments().getFirst().getContent());
    assertArrayEquals(
        signed.getAttachments().get(1).getContent(),
        retrieved.getAttachments().get(1).getContent());
  }

  private static Stream<Arguments> meaningfulChanges() {
    return Stream.of(
        changed(
            "actor.name",
            value ->
                value.withActor(
                    Agent.builder()
                        .name("Changed name")
                        .mbox("mailto:learner@example.com")
                        .build())),
        changed("verb.id", value -> value.withVerb(Verb.COMPLETED)),
        changed(
            "object.id",
            value ->
                value.withObject(Activity.builder().id("https://example.com/changed").build())),
        changed(
            "result.success", value -> value.withResult(Result.builder().success(false).build())),
        changed(
            "context.registration",
            value -> value.withContext(Context.builder().registration(UUID.randomUUID()).build())),
        changed(
            "result.duration",
            value -> value.withResult(Result.builder().duration("PT60S").build())),
        changed(
            "context.extensions",
            value ->
                value.withContext(
                    Context.builder()
                        .extensions(
                            new LinkedHashMap<>(
                                Map.of(URI.create("https://example.com/result"), "changed")))
                        .build())));
  }

  private static Stream<Arguments> malformedSignatures() {
    return Stream.of(
        malformed("malformed JWS", fixture -> fixture.withToken(statement(), "not a JWS")),
        malformed("invalid JSON payload", fixture -> fixture.signPayload(statement(), "{broken}")),
        malformed(
            "incomplete statement payload",
            fixture -> {
              final var original = statement();
              return fixture.signPayload(original, original.withActor(null));
            }),
        malformed("unsupported HMAC algorithm", fixture -> fixture.withHmacSignature(statement())),
        malformed("unsecured JWS", fixture -> fixture.withUnsecuredSignature(statement())),
        malformed("invalid certificate", fixture -> fixture.withInvalidCertificate(statement())),
        malformed(
            "wrong signature content type", fixture -> fixture.withWrongContentType(statement())));
  }

  private static Arguments changed(String field, UnaryOperator<Statement> change) {
    return Arguments.of(field, change);
  }

  private static Arguments malformed(
      String description, Function<StatementSigningFixtures, Statement> fixture) {
    return Arguments.of(description, fixture);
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
