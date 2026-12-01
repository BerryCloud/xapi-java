/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class StatementAttachmentsIntegrationTest extends StatementHttpTestSupport {

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT"})
  void whenUploadingMultipartStatementThenStatusIsSuccessful(String method) throws Exception {
    final var statement = withAttachments(attachment(BINARY));

    // When Uploading A Multipart Statement
    final var response = upload(method, statement);

    // Then Status Is Successful
    assertThat(response.statusCode(), is(method.equals("PUT") ? 204 : 200));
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
        new Part(part(attachment).headers(), bytes)
            .withHeader("Content-Length", Integer.toString(bytes.length))
            .withHeader("Content-Location", attachment.getFileUrl().toString());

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

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidPartHeaders")
  void whenPartHeadersAreInvalidThenTheEntireBatchIsRejected(
      String description, UnaryOperator<Part> change) throws Exception {
    final var attachment = uniqueAttachment();
    final var body =
        multipartBody(
            List.of(statement(), withAttachments(attachment)), change.apply(part(attachment)));
    final var before = counts();

    // When Posting Invalid Attachment Headers
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenDeclaredLengthDiffersFromBytesThenTheEntireBatchIsRejected() throws Exception {
    final var attachment = uniqueAttachment();
    final var invalid = withAttachments(withLength(attachment, attachment.getLength() + 1));
    final var body = multipartBody(List.of(statement(), invalid), part(attachment));
    final var before = counts();

    // When Posting Incorrect Attachment Length Metadata
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenPartDigestDiffersFromBytesThenTheEntireBatchIsRejected() throws Exception {
    final var attachment = uniqueAttachment();
    final var bytes = attachment.getContent();
    bytes[0] ^= 1;
    final var body =
        multipartBody(
            List.of(statement(), withAttachments(attachment)),
            new Part(part(attachment).headers(), bytes));
    final var before = counts();

    // When Posting Altered Bytes With The Original Digest And Length
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenPartIsUnreferencedThenTheEntireBatchIsRejected() throws Exception {
    final var body = multipartBody(List.of(statement(), statement()), part(uniqueAttachment()));
    final var before = counts();

    // When Posting An Unreferenced Binary Part
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenAttachmentBytesAreMissingThenTheEntireBatchIsRejected() throws Exception {
    final var body = multipartBody(List.of(statement(), withAttachments(uniqueAttachment())));
    final var before = counts();

    // When Posting Metadata Without Required Attachment Bytes
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenStatementIsInvalidThenTheEntireBatchIsRejected() throws Exception {
    final var body = multipart(statement(), withAttachments(uniqueAttachment()).withActor(null));
    final var before = counts();

    // When Posting A Batch Containing An Invalid Statement
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenIdsAreDuplicatedThenTheEntireBatchIsRejected() throws Exception {
    final var statement = withAttachments(uniqueAttachment());
    final var body = multipart(statement, statement);
    final var before = counts();

    // When Posting Duplicate Statement IDs
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenMultipartBodyIsTruncatedThenNothingIsStored() throws Exception {
    final var body = multipart(statement(), withAttachments(uniqueAttachment()));
    final var truncated = Arrays.copyOf(body, body.length - BOUNDARY.length() - 8);
    final var before = counts();

    // When Posting A Truncated Multipart Body
    final var response = postMultipart(truncated);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenFirstPartHasMalformedJsonThenNothingIsStored() throws Exception {
    final var body = malformedJsonBody();
    final var before = counts();

    // When Posting Malformed JSON In The First Part
    final var response = postMultipart(body);

    // Then Neither Statements Nor Bytes Are Stored
    assertThat(response.statusCode(), is(400));
    assertThat(counts(), is(before));
  }

  @Test
  void whenFirstPartIsNotJsonThenNothingIsStored() throws Exception {
    final var body =
        replace(multipart(withAttachments(uniqueAttachment())), "application/json", "text/plain");
    final var before = counts();

    // When Posting A First Part With The Wrong Content Type
    final var response = postMultipart(body);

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

  private static Stream<Arguments> invalidPartHeaders() {
    return Stream.of(
        invalidPart("missing hash", part -> part.withoutHeader("X-Experience-API-Hash")),
        invalidPart("wrong hash", part -> part.withHeader("X-Experience-API-Hash", "0".repeat(64))),
        invalidPart("missing encoding", part -> part.withoutHeader("Content-Transfer-Encoding")),
        invalidPart(
            "wrong encoding", part -> part.withHeader("Content-Transfer-Encoding", "base64")),
        invalidPart("wrong content type", part -> part.withHeader("Content-Type", "text/plain")),
        invalidPart("wrong content length", part -> part.withHeader("Content-Length", "1")),
        invalidPart(
            "repeated hash", part -> part.addHeader("X-Experience-API-Hash", "0".repeat(64))));
  }

  private static Arguments invalidPart(String description, UnaryOperator<Part> change) {
    return Arguments.of(description, change);
  }
}
