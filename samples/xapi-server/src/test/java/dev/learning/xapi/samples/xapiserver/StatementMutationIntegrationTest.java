/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Result;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StatementMutationIntegrationTest extends StatementHttpTestSupport {

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void whenWritingStatementsThenDefaultsAnOmittedTimestampAndPreservesAnExplicitOne(boolean put)
      throws Exception {
    final var omitted = statement().withStored(Instant.EPOCH);
    final var timestamp = Instant.parse("2025-10-15T18:00:00.123456789Z");
    final var explicit = statement().withTimestamp(timestamp).withStored(Instant.EPOCH);

    // When Writing Statements With Omitted and Explicit Timestamps
    if (put) {
      assertEquals(204, putJson(omitted).statusCode());
      assertEquals(204, putJson(explicit).statusCode());
    } else {
      assertEquals(200, postJson(List.of(omitted, explicit)).statusCode());
    }

    // Then Only the Omitted Timestamp Uses the LRS Stored Time
    final var defaulted = getJson("?statementId=" + omitted.getId());
    assertEquals(defaulted.path("stored").asText(), defaulted.path("timestamp").asText());
    assertFalse(Instant.EPOCH.equals(Instant.parse(defaulted.path("stored").asText())));
    assertEquals(
        timestamp.toString(),
        getJson("?statementId=" + explicit.getId()).path("timestamp").asText());
  }

  @Test
  void givenAStoredStatementWhenRetryingEquivalentWritesThenPreservesDocumentBytesAndMetadata()
      throws Exception {
    final var id = UUID.randomUUID();
    final var iri = URI.create("https://example.com/retry/" + id);
    final var group =
        Group.builder()
            .addMember(member -> member.mbox("mailto:one@EXAMPLE.com"))
            .addMember(member -> member.mbox("mailto:two@example.com"))
            .build();
    final var attachment = uniqueAttachment();
    final var original =
        withAttachments(attachment)
            .withId(id)
            .withActor(group)
            .withVerb(Verb.builder().id(iri).addDisplay(Locale.ENGLISH, "Original verb").build())
            .withObject(
                Activity.builder()
                    .id(iri)
                    .definition(definition -> definition.addName(Locale.ENGLISH, "Original title"))
                    .build());
    final var replacement = uniqueAttachment();
    final var retry =
        original
            .withTimestamp(Instant.EPOCH)
            .withAttachments(List.of(replacement))
            .withActor(
                Group.builder()
                    .addMember(member -> member.mbox("mailto:two@example.com"))
                    .addMember(member -> member.mbox("mailto:one@example.com"))
                    .build())
            .withVerb(Verb.builder().id(iri).addDisplay(Locale.ENGLISH, "Replacement verb").build())
            .withObject(
                Activity.builder()
                    .id(iri)
                    .definition(
                        definition -> definition.addName(Locale.ENGLISH, "Replacement title"))
                    .build());
    final var created = statement();
    final var query = "?statementId=" + id;

    // Given a Stored Statement With Metadata and an Attachment
    store(original);
    final var before = getJson(query);

    // When Retrying by PUT and in a POST Batch With New Statements
    assertEquals(204, upload("PUT", retry).statusCode());
    final var posted = postMultipart(multipart(created, retry, statement().withId(null)));

    // Then the Original Is Preserved and Returned POST IDs Follow the Request Order
    assertEquals(200, posted.statusCode());
    final var ids = mapper.readTree(posted.body());
    assertEquals(3, ids.size());
    assertEquals(created.getId().toString(), ids.get(0).asText());
    assertEquals(id.toString(), ids.get(1).asText());
    assertEquals(
        ids.get(2).asText(), getJson("?statementId=" + ids.get(2).asText()).path("id").asText());
    final var retrieved = getMultipart(id);
    assertEquals(before, retrieved.json());
    assertArrayEquals(attachment.getContent(), retrieved.parts().getFirst().bytes());
    assertFalse(attachmentExists(replacement));
    final var canonical = getJson(query + "&format=canonical");
    assertEquals("Original verb", canonical.at("/verb/display/en").asText());
    assertEquals("Original title", canonical.at("/object/definition/name/en").asText());
  }

  @Test
  void givenAStoredStatementWhenPuttingDifferentContentThenPreservesTheOriginal() throws Exception {
    final var original = statement();
    final var conflict = original.withResult(Result.builder().success(true).build());

    // Given a Stored Statement
    store(original);
    final var query = "?statementId=" + original.getId();
    final var before = getJson(query);

    // When Putting Different Content for the Same ID
    final var put = putJson(conflict);

    // Then the Request Succeeds and the Original Is Preserved
    assertEquals(204, put.statusCode());
    assertEquals(before, getJson(query));
  }

  @Test
  void whenConcurrentBatchesShareAnIdThenBothCommitTheirUniqueStatements() throws Exception {
    final var shared = statement();
    final var changed = shared.withResult(Result.builder().completion(true).build());
    final var first = withAttachments(uniqueAttachment());
    final var second = withAttachments(uniqueAttachment());
    final var body1 = multipart(first, shared);
    final var body2 = multipart(second, changed);
    final var start = new CyclicBarrier(2);

    // When Posting Concurrent Batches That Conflict on One ID
    final int status1;
    final int status2;
    try (final var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      final var request1 =
          executor.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return postMultipart(body1).statusCode();
              });
      final var request2 =
          executor.submit(
              () -> {
                start.await(10, TimeUnit.SECONDS);
                return postMultipart(body2).statusCode();
              });
      status1 = request1.get(15, TimeUnit.SECONDS);
      status2 = request2.get(15, TimeUnit.SECONDS);
    }

    // Then Both Batches' Unique Statements and Attachment Bytes Exist
    assertEquals(200, status1);
    assertEquals(200, status2);
    assertEquals(200, get("?statementId=" + shared.getId()).statusCode());
    for (final var unique : List.of(first, second)) {
      assertEquals(200, get("?statementId=" + unique.getId()).statusCode());
      assertTrue(attachmentExists(unique.getAttachments().getFirst()));
    }
  }
}
