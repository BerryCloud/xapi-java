/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.BINARY;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.attachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.learning.xapi.client.XapiClient;
import dev.learning.xapi.model.Agent;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.reactive.function.client.WebClient;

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

  @Test
  void whenPuttingSignedStatementWithoutTimestampThenDefaultsTimestampAndPreservesSignature()
      throws Exception {
    final var signed = signatures.sign(statement(), "RS256", true);

    // When Putting a Signed Statement and Retrieving It in IDs Format
    assertEquals(204, upload("PUT", signed).statusCode());
    final var result =
        getMultipart("?statementId=" + signed.getId() + "&format=ids&attachments=true");

    // Then the LRS Defaults the Timestamp and Returns the Original Signature
    assertEquals(result.json().path("stored").asText(), result.json().path("timestamp").asText());
    assertFalse(result.json().at("/actor").has("name"));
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

  @Test
  void whenSignedActorNameIsAlteredThenTheEntireBatchIsRejected() throws Exception {
    final var original = statement();
    final var changed =
        signatures
            .sign(original)
            .withActor(
                Agent.builder().name("Changed name").mbox("mailto:learner@example.com").build());
    final var before = counts();

    // When Posting A Statement Changed After Signing
    final var response = postMultipart(multipart(statement(), changed));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenJwsIsMalformedThenTheEntireBatchIsRejected() throws Exception {
    final var invalid = signatures.withToken(statement(), "not a JWS");
    final var before = counts();

    // When Posting A Malformed JWS
    final var response = postMultipart(multipart(statement(), invalid));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenSignedPayloadIsMalformedJsonThenTheEntireBatchIsRejected() throws Exception {
    final var invalid = signatures.signPayload(statement(), "{broken}");
    final var before = counts();

    // When Posting An Invalid JSON Payload
    final var response = postMultipart(multipart(statement(), invalid));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenSignedPayloadIsIncompleteThenTheEntireBatchIsRejected() throws Exception {
    final var original = statement();
    final var invalid = signatures.signPayload(original, original.withActor(null));
    final var before = counts();

    // When Posting An Incomplete Statement Payload
    final var response = postMultipart(multipart(statement(), invalid));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenSignatureUsesHmacThenTheEntireBatchIsRejected() throws Exception {
    final var invalid = signatures.withHmacSignature(statement());
    final var before = counts();

    // When Posting An Unsupported HMAC Signature
    final var response = postMultipart(multipart(statement(), invalid));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenJwsIsUnsecuredThenTheEntireBatchIsRejected() throws Exception {
    final var invalid = signatures.withUnsecuredSignature(statement());
    final var before = counts();

    // When Posting An Unsecured JWS
    final var response = postMultipart(multipart(statement(), invalid));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenCertificateIsMalformedThenTheEntireBatchIsRejected() throws Exception {
    final var invalid = signatures.withInvalidCertificate(statement());
    final var before = counts();

    // When Posting An Invalid Certificate
    final var response = postMultipart(multipart(statement(), invalid));

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenSignatureContentTypeIsWrongThenTheEntireBatchIsRejected() throws Exception {
    final var invalid = signatures.withWrongContentType(statement());
    final var before = counts();

    // When Posting A Signature With The Wrong Content Type
    final var response = postMultipart(multipart(statement(), invalid));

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
    final var client =
        new XapiClient(
            WebClient.builder()
                .baseUrl(base() + "/xapi")
                .defaultHeader("Authorization", TestBasicAuthentication.AUTHORIZATION));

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
}
