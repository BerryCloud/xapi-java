/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Result;
import dev.learning.xapi.model.Statement;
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
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

class StatementMutationIntegrationTest extends StatementHttpTestSupport {

  @Test
  void whenPostingStatementsWithoutIdsThenInsertsWithoutLookupsAndReturnsIdsInOrder()
      throws Exception {
    final var first = statement().withId(null);
    final var second =
        first.withObject(Activity.builder().id("https://example.com/second").build());

    final var post = postWithSql(List.of(first, second));

    assertEquals(List.of(), post.selects());
    assertEquals(2, post.statementInserts());
    assertEquals(2, post.ids().size());
    final var firstId = UUID.fromString(post.ids().get(0).asText());
    final var secondId = UUID.fromString(post.ids().get(1).asText());
    assertNotEquals(firstId, secondId);
    assertEquals(
        "https://example.com/activity",
        getJson("?statementId=" + firstId).at("/object/id").asText());
    assertEquals(
        "https://example.com/second",
        getJson("?statementId=" + secondId).at("/object/id").asText());
  }

  @Test
  void whenPostingGeneratedAndSuppliedIdsThenLooksUpOnlyTheSuppliedId() throws Exception {
    final var supplied = statement();
    final var generated = supplied.withId(null);

    final var post = postWithSql(List.of(generated, supplied));

    final var selects = post.selects();
    assertEquals(1, selects.size());
    final var lookup = selects.getFirst();
    assertThat(lookup, containsString(".id in (?)"));
    assertThat(
        post.sqlAndBindings().get(post.sqlAndBindings().indexOf(lookup) + 1),
        containsString(supplied.getId().toString()));
    assertEquals(2, post.statementInserts());
    assertEquals(2, post.ids().size());
    final var generatedId = UUID.fromString(post.ids().get(0).asText());
    assertNotEquals(supplied.getId(), generatedId);
    assertEquals(supplied.getId().toString(), post.ids().get(1).asText());
    assertEquals(200, get("?statementId=" + generatedId).statusCode());
    assertEquals(200, get("?statementId=" + supplied.getId()).statusCode());
  }

  @Test
  void givenAStoredStatementWhenPostingAnEquivalentReplayThenReturnsItsIdWithoutInserting()
      throws Exception {
    final var original = statement();
    final var query = "?statementId=" + original.getId();
    store(original);
    final var before = getJson(query);

    final var post = postWithSql(original);

    assertEquals(1, post.selects().size());
    assertEquals(0, post.statementInserts());
    assertEquals(1, post.ids().size());
    assertEquals(original.getId().toString(), post.ids().get(0).asText());
    assertEquals(before, getJson(query));
  }

  @Test
  void givenAStoredStatementWhenPutOmitsTheBodyIdThenTheQueryIdControlsReplayAndConflict()
      throws Exception {
    final var original = statement();
    final var id = original.getId();
    final var replay = original.withId(null);
    final var conflict = replay.withResult(Result.builder().success(true).build());
    store(original);
    final var before = getJson("?statementId=" + id);

    final var equivalent = putJson(id, replay);
    final var conflicting = putJson(id, conflict);

    assertEquals(204, equivalent.statusCode());
    assertEquals(409, conflicting.statusCode());
    assertEquals(before, getJson("?statementId=" + id));
  }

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
  void givenAStoredStatementWhenWritingConflictingOrRepeatedIdsThenRejectsWholeBatch()
      throws Exception {
    final var original = statement();
    final var conflict = original.withResult(Result.builder().success(true).build());
    final var attachment = uniqueAttachment();
    final var first = withAttachments(attachment);
    final var generated = statement().withId(null);

    // Given a Stored Statement
    store(original);
    final var before = counts();

    // When Writing a Conflict and Posting Batches With Conflicting or Repeated IDs
    final var put = putJson(conflict);
    final var post = postMultipart(multipart(first, generated, conflict));
    final var repeated = postJson(List.of(first.withAttachments(null), original, original));

    // Then No Statement or Bytes From the Rejected Writes Are Stored
    assertEquals(409, put.statusCode());
    assertEquals(409, post.statusCode());
    assertEquals(400, repeated.statusCode());
    assertEquals(before, counts());
    assertEquals(404, get("?statementId=" + first.getId()).statusCode());
    assertFalse(attachmentExists(attachment));
    assertFalse(getJson("?statementId=" + original.getId()).has("result"));
  }

  @Test
  void whenConcurrentBatchesWriteTheSameNewIdThenOnlyTheWinningBatchCommits() throws Exception {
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

    // Then Only the Winning Batch's Statements and Attachment Bytes Exist
    assertThat(List.of(status1, status2), containsInAnyOrder(200, 409));
    assertBatchVisibility(first, status1 == 200);
    assertBatchVisibility(second, status2 == 200);
    assertEquals(status2 == 200, getJson("?statementId=" + shared.getId()).has("result"));
  }

  private void assertBatchVisibility(Statement unique, boolean committed) throws Exception {
    assertEquals(committed ? 200 : 404, get("?statementId=" + unique.getId()).statusCode());
    assertEquals(committed, attachmentExists(unique.getAttachments().getFirst()));
  }

  private CapturedPost postWithSql(Object body) throws Exception {
    final var sqlLogger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
    final var bindLogger = (Logger) LoggerFactory.getLogger("org.hibernate.orm.jdbc.bind");
    final var sqlLevel = sqlLogger.getLevel();
    final var bindLevel = bindLogger.getLevel();
    final var capture = new ListAppender<ILoggingEvent>();
    capture.start();
    sqlLogger.addAppender(capture);
    bindLogger.addAppender(capture);
    sqlLogger.setLevel(Level.DEBUG);
    bindLogger.setLevel(Level.TRACE);
    try {
      final var response = postJson(body);
      assertEquals(200, response.statusCode());
      return new CapturedPost(
          mapper.readTree(response.body()),
          capture.list.stream()
              .map(event -> event.getFormattedMessage().toLowerCase(Locale.ROOT))
              .toList());
    } finally {
      sqlLogger.detachAppender(capture);
      bindLogger.detachAppender(capture);
      sqlLogger.setLevel(sqlLevel);
      bindLogger.setLevel(bindLevel);
      capture.stop();
    }
  }

  private record CapturedPost(JsonNode ids, List<String> sqlAndBindings) {

    List<String> selects() {
      return sqlAndBindings.stream().filter(sql -> sql.startsWith("select ")).toList();
    }

    long statementInserts() {
      return sqlAndBindings.stream()
          .filter(sql -> sql.startsWith("insert into statement_entity "))
          .count();
    }
  }
}
