/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.BINARY;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.attachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withNestedAttachment;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Statement;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

class StatementAttachmentsIntegrationTest extends StatementHttpTestSupport {

  @Test
  void whenMultipartFixtureIsValidThenTheBatchIsAccepted() throws Exception {
    // When Posting The Valid Control Request
    final var response = postFixture("valid-batch.multipart");

    // Then The Batch Is Accepted
    assertThat(response.statusCode(), is(200));
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT"})
  void whenUploadingMultipartStatementThenStatusIsSuccessful(String method) throws Exception {
    final var statement = withAttachments(attachment(BINARY));

    // When Uploading A Multipart Statement
    final var response = upload(method, statement);

    // Then Status Is Successful
    assertThat(response.statusCode(), is(method.equals("PUT") ? 204 : 200));
  }

  @Test
  void whenHexAttachmentDeclaresDecodedLengthThenReceivedBytesAndLengthAreStored()
      throws Exception {
    final var attachment = hexLengthAttachment("FFD8ffd9", 4);
    final var statement = withAttachments(attachment);

    // When Uploading An Attachment With Its Decoded Length
    final var response = upload("POST", statement);

    // Then The Received Content, Its Length And Its Digest Are Returned
    assertThat(response.statusCode(), is(200));
    final var result = getMultipart(statement.getId());
    final var metadata = result.json().path("attachments").get(0);
    assertThat(metadata.path("length").asInt(), is(8));
    assertThat(metadata.path("sha2").asText(), is(attachment.getSha2()));
    assertThat(result.parts().getFirst().headers(), containsString("Content-Length: 8\r\n"));
    assertArrayEquals(attachment.getContent(), result.parts().getFirst().bytes());
  }

  @Test
  void whenHexAttachmentPartDeclaresDecodedLengthThenTheUploadIsRejected() throws Exception {
    final var attachment = hexLengthAttachment("FFD8ffd9", 4);
    final var part = part(attachment);
    final var wrongLengthPart = new Part(part.headers() + "Content-Length: 4\r\n", part.bytes());
    final var body = multipartBody(withAttachments(attachment), wrongLengthPart);
    final var before = counts();

    // When Uploading A Part Whose Content-Length Matches Metadata But Differs From Its Byte Count
    final var response = postMultipart(body);

    // Then The Upload Is Rejected Without Storing Statements Or Attachments
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @ParameterizedTest
  @CsvSource({"FFD8xxd9, 4", "FFD8ffd9, 3"})
  void whenLengthMismatchDoesNotMatchHexEncodingThenUploadIsRejected(String content, int length)
      throws Exception {
    final var statement = withAttachments(hexLengthAttachment(content, length));

    // When Uploading An Attachment With An Unexplained Length Mismatch
    final var response = upload("POST", statement);

    // Then The Upload Is Rejected
    assertThat(response.statusCode(), is(400));
  }

  @Nested
  @TestPropertySource(properties = "xapi.server.allow-hex-attachment-length-mismatch=false")
  class StrictAttachmentLength extends StatementHttpTestSupport {

    @Test
    void whenLeniencyIsDisabledThenHexAttachmentWithDecodedLengthIsRejected() throws Exception {
      final var statement = withAttachments(hexLengthAttachment("FFD8ffd9", 4));

      // When Uploading An Attachment With Its Decoded Length
      final var response = upload("POST", statement);

      // Then The Upload Is Rejected
      assertThat(response.statusCode(), is(400));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT"})
  void whenGettingAttachmentThenEveryByteIsPreserved(String method) throws Exception {
    final var statement = withAttachments(attachment(BINARY));

    // Given An Uploaded Attachment
    assertThat(upload(method, statement).statusCode(), is(method.equals("PUT") ? 204 : 200));

    // When Getting The Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then Every Binary Byte Is Preserved
    assertThat(result.parts(), hasSize(1));
    assertArrayEquals(BINARY, result.parts().getFirst().bytes());
  }

  @Test
  void whenGettingAttachmentThenBinaryHeadersAreReturned() throws Exception {
    final var attachment = attachment(BINARY);
    final var statement = withAttachments(attachment);

    // Given A Stored Attachment
    store(statement);

    // When Getting The Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then The Part Identifies Its Encoding And Digest
    assertThat(
        result.parts().getFirst().headers(), containsString("Content-Transfer-Encoding: binary"));
    assertThat(result.parts().getFirst().headers(), containsString(attachment.getSha2()));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = "false")
  void whenAttachmentsAreNotRequestedThenOnlyJsonMetadataIsReturned(String attachments)
      throws Exception {
    final var attachment = attachment(BINARY);
    final var statement = withAttachments(attachment);

    // Given A Stored Attachment
    store(statement);

    // When Getting The Statement Without Binary Attachments
    final var response =
        get(
            "?statementId="
                + statement.getId()
                + (attachments == null ? "" : "&attachments=" + attachments));

    // Then Only JSON Metadata Is Returned
    assertThat(
        response.headers().firstValue("Content-Type").orElseThrow(),
        startsWith("application/json"));
    assertThat(
        mapper.readTree(response.body()).path("attachments").get(0).path("sha2").asText(),
        is(attachment.getSha2()));
    assertThat(
        mapper.readTree(response.body()).path("attachments").get(0).has("content"), is(false));
  }

  @ParameterizedTest
  @ValueSource(strings = {"SHA-256", "SHA-384", "SHA-512"})
  void whenUploadingSha2AttachmentThenMatchingHeadersAreAccepted(String algorithm)
      throws Exception {
    final var bytes = allOctets();
    final var attachment = sha2Attachment(bytes, algorithm);
    final var part =
        new Part(
            part(attachment).headers()
                + "Content-Length: "
                + bytes.length
                + "\r\n"
                + "Content-Location: "
                + attachment.getFileUrl()
                + "\r\n",
            bytes);

    // When Uploading Matching Attachment Metadata And Headers
    final var response = postMultipart(multipartBody(withAttachments(attachment), part));

    // Then The Attachment Is Accepted
    assertThat(response.statusCode(), is(200));
  }

  @ParameterizedTest
  @ValueSource(strings = {"SHA-256", "SHA-384", "SHA-512"})
  void whenGettingLargeSha2AttachmentThenAllOctetsArePreserved(String algorithm) throws Exception {
    final var bytes = allOctets();
    final var attachment = sha2Attachment(bytes, algorithm);
    final var statement = withAttachments(attachment);

    // Given A Stored Attachment Spanning Multiple Parser Buffers
    assertThat(
        postMultipart(multipartBody(statement, new Part(part(attachment).headers(), bytes)))
            .statusCode(),
        is(200));

    // When Getting The Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then All Octets Are Preserved
    assertArrayEquals(bytes, result.parts().getFirst().bytes());
  }

  @Test
  void whenGettingEmptyAttachmentThenAnEmptyBinaryPartIsReturned() throws Exception {
    final var statement = withAttachments(attachment(new byte[0]));

    // Given A Stored Empty Attachment
    store(statement);

    // When Getting The Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then An Empty Binary Part Is Returned
    assertThat(result.parts(), hasSize(1));
    assertArrayEquals(new byte[0], result.parts().getFirst().bytes());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenPostingFileUrlOnlyAttachmentThenNoBytesAreStored(boolean multipart) throws Exception {
    final var statement = withAttachments(remoteAttachment());
    final var before = counts().attachments();

    // When Posting File URL Metadata Without Bytes
    final var response = postMetadata(statement, multipart);

    // Then The Metadata Is Accepted Without Storing Bytes
    assertThat(response.statusCode(), is(200));
    assertThat(counts().attachments(), is(before));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenGettingFileUrlOnlyAttachmentThenItsMetadataIsPreserved(boolean multipart)
      throws Exception {
    final var attachment = remoteAttachment();
    final var statement = withAttachments(attachment);

    // Given Stored File URL Metadata
    assertThat(postMetadata(statement, multipart).statusCode(), is(200));

    // When Getting The Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then The Metadata Is Preserved Without A Binary Part
    assertThat(result.parts(), hasSize(0));
    assertThat(result.json().path("attachments").get(0), equalTo(mapper.valueToTree(attachment)));
  }

  @Test
  void whenUploadingSharedAttachmentsThenPartOrderDoesNotMatter() throws Exception {
    final var shared = attachment(BINARY);
    final var other = uniqueAttachment();
    final var batch =
        List.of(
            withAttachments(shared, other), withNestedAttachment(shared), withAttachments(shared));

    // When Uploading Parts In A Different Order From Their References
    final var response = postMultipart(multipartBody(batch, part(other), part(shared)));

    // Then The Batch Is Accepted
    assertThat(response.statusCode(), is(200));
  }

  @Test
  void whenGettingSharedAttachmentsThenEachDigestIsReturnedOnce() throws Exception {
    final var shared = attachment(BINARY);
    final var other = uniqueAttachment();
    final var statement = withAttachments(shared, other, shared);

    // Given A Stored Statement With Repeated Attachment References
    store(statement);

    // When Getting The Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then Each Digest Is Returned Once
    assertThat(result.parts(), hasSize(2));
    assertThat(
        result.parts().stream().anyMatch(part -> Arrays.equals(BINARY, part.bytes())), is(true));
  }

  @Test
  void whenListingSharedAttachmentsThenEachDigestIsReturnedOnce() throws Exception {
    final var registration = UUID.randomUUID();
    final var shared = attachment(BINARY);
    final var batch =
        registered(
            registration,
            withAttachments(shared, uniqueAttachment()),
            withNestedAttachment(shared),
            withAttachments(shared));

    // Given Statements Sharing An Attachment
    store(batch);

    // When Listing Their Attachments Together
    final var result = getMultipart("?registration=" + registration + "&attachments=true");

    // Then Each Digest Is Returned Once Across The Batch
    assertThat(result.json().path("statements").size(), is(3));
    assertThat(result.parts(), hasSize(2));
  }

  @Test
  void whenGettingSubStatementThenItsAttachmentIsReturned() throws Exception {
    final var statement = withNestedAttachment(attachment(BINARY));

    // Given A Stored SubStatement Attachment
    store(statement);

    // When Getting The Containing Statement With Attachments
    final var result = getMultipart(statement.getId());

    // Then The Nested Attachment Is Returned
    assertThat(result.parts(), hasSize(1));
    assertArrayEquals(BINARY, result.parts().getFirst().bytes());
  }

  @Test
  void whenFollowingMultipartMoreLinksThenEveryStatementIsReturnedOnce() throws Exception {
    final var registration = UUID.randomUUID();

    // Given Three Stored Statements In The Registration
    final var statements = storePageStatements(registration);

    // When Following Every Multipart Continuation Link
    final var pages = readPages(pageQuery(registration));

    // Then Every Statement Is Returned Once
    assertThat(pages, hasSize(3));
    assertThat(pageIds(pages), containsInAnyOrder(statementIds(statements)));
  }

  @Test
  void whenPagingMultipartResultsThenMoreLinksPreserveTheQuery() throws Exception {
    final var registration = UUID.randomUUID();

    // Given More Statements Than Fit On One Page
    storePageStatements(registration);

    // When Getting The First Multipart Page
    final var result = getMultipart(pageQuery(registration));

    // Then The More Link Preserves The Query
    assertThat(result.json().path("more").asText(), containsString("attachments=true"));
    assertThat(result.json().path("more").asText(), containsString("registration=" + registration));
    assertThat(result.json().path("more").asText(), containsString("limit=1"));
    assertThat(result.json().path("more").asText(), containsString("ascending=true"));
  }

  @Test
  void whenPagingMultipartResultsThenEveryPageIncludesAttachmentBytes() throws Exception {
    final var registration = UUID.randomUUID();

    // Given Three Stored Statements With A Shared Attachment
    storePageStatements(registration);

    // When Following Every Multipart Continuation Link
    final var pages = readPages(pageQuery(registration));

    // Then Each Page Includes One Copy Of The Attachment
    assertThat(pages.stream().map(page -> page.parts().size()).toList(), everyItem(is(1)));
    assertThat(
        pages.stream().map(page -> page.parts().getFirst().bytes()).toList(),
        everyItem(is(BINARY)));
  }

  @Test
  void whenGettingVoidedStatementThenItsAttachmentIsReturned() throws Exception {
    final var statement = withAttachments(attachment(BINARY));

    // Given A Voided Statement With An Attachment
    store(statement);
    voidStatement(statement);

    // When Getting The Voided Statement With Attachments
    final var result =
        getMultipart("?voidedStatementId=" + statement.getId() + "&attachments=true");

    // Then Its Original Bytes And ID Are Returned
    assertArrayEquals(BINARY, result.parts().getFirst().bytes());
    assertThat(result.json().path("id").asText(), is(statement.getId().toString()));
  }

  @Test
  void whenGettingVoidedStatementByOrdinaryIdThenStatusIsNotFound() throws Exception {
    final var statement = withAttachments(attachment(BINARY));

    // Given A Voided Statement
    store(statement);
    voidStatement(statement);

    // When Getting It By Its Ordinary ID
    final var response = get("?statementId=" + statement.getId() + "&attachments=true");

    // Then The Statement Is Not Found
    assertThat(response.statusCode(), is(404));
  }

  @Test
  void whenGettingVoidedStatementWithoutAttachmentsThenJsonIsReturned() throws Exception {
    final var statement = withAttachments(attachment(BINARY));

    // Given A Voided Statement
    store(statement);
    voidStatement(statement);

    // When Getting It Without Requesting Attachments
    final var response = get("?voidedStatementId=" + statement.getId());

    // Then JSON Is Returned
    assertThat(
        response.headers().firstValue("Content-Type").orElseThrow(),
        startsWith("application/json"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "missing-hash.multipart",
        "wrong-hash.multipart",
        "missing-encoding.multipart",
        "wrong-encoding.multipart",
        "wrong-content-type.multipart",
        "wrong-content-length.multipart",
        "repeated-hash.multipart",
        "length-mismatch.multipart",
        "digest-mismatch.multipart",
        "unreferenced-part.multipart",
        "missing-bytes.multipart",
        "invalid-statement.multipart",
        "duplicate-ids.multipart",
        "truncated.multipart",
        "malformed-json.multipart",
        "non-json-first-part.multipart"
      })
  void whenMultipartIsInvalidThenTheEntireBatchIsRejected(String fixture) throws Exception {
    final var before = counts();

    // When Posting An Invalid Multipart Request
    final var response = postFixture(fixture);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenJsonAttachmentHasNeitherBytesNorFileUrlThenTheBatchIsRejected() throws Exception {
    final var body = List.of(statement(), withAttachments(attachment(BINARY).withContent(null)));
    final var before = counts();

    // When Posting JSON Without Required Attachment Bytes
    final var response = postJson(body);

    // Then The Batch Is Rejected Without Storing Statements
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  private static Attachment hexLengthAttachment(String content, int length) {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/attachment"))
        .addDisplay(Locale.ENGLISH, "Hex attachment")
        .contentType("image/jpeg")
        .length(length)
        .content(content.getBytes(StandardCharsets.US_ASCII))
        .build();
  }

  private static Attachment remoteAttachment() {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/file"))
        .addDisplay(Locale.ENGLISH, "Remote attachment")
        .contentType("text/plain")
        .length(123)
        .sha2("a".repeat(64))
        .fileUrl(URI.create("https://example.invalid/attachment"))
        .build();
  }

  private static byte[] allOctets() {
    final var bytes = new byte[32771];
    for (int i = 0; i < bytes.length; i++) {
      bytes[i] = (byte) i;
    }
    return bytes;
  }

  private static Attachment sha2Attachment(byte[] bytes, String algorithm) throws Exception {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/attachment"))
        .addDisplay(Locale.ENGLISH, "SHA-2 attachment")
        .contentType("application/octet-stream")
        .length(bytes.length)
        .sha2(HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(bytes)))
        .fileUrl(URI.create("https://example.invalid/data"))
        .build();
  }

  private Statement[] storePageStatements(UUID registration) throws Exception {
    final var values =
        Stream.generate(
                () ->
                    withAttachments(attachment(BINARY))
                        .withContext(Context.builder().registration(registration).build()))
            .limit(3)
            .toArray(Statement[]::new);
    store(values);
    return values;
  }

  private static Statement[] registered(UUID registration, Statement... values) {
    final var context = Context.builder().registration(registration).build();
    return Arrays.stream(values).map(value -> value.withContext(context)).toArray(Statement[]::new);
  }

  private String pageQuery(UUID registration) {
    return "?registration=" + registration + "&limit=1&ascending=true&attachments=true";
  }

  private List<Received> readPages(String next) throws Exception {
    final var pages = new ArrayList<Received>();
    do {
      assertTrue(pages.size() < 10, "The more link did not reach a final page");
      final var page = getMultipart(next);
      pages.add(page);
      next = page.json().path("more").asText();
    } while (!next.isEmpty());
    return pages;
  }

  private static List<String> pageIds(List<Received> pages) {
    return pages.stream()
        .map(page -> page.json().path("statements").get(0).path("id").asText())
        .toList();
  }

  private static String[] statementIds(Statement... values) {
    return Arrays.stream(values).map(value -> value.getId().toString()).toArray(String[]::new);
  }
}
