/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.learning.xapi.model.Verb;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class ImmediateStatementIngestionIntegrationTest extends StatementHttpTestSupport {

  @Autowired private StatementService service;

  @Test
  void whenPostingRepeatedIdsThenTheEntireBatchIsRejected() throws Exception {
    final var value = statement();
    final var other = statement();
    final var batch = List.of(value, other, value.withVerb(Verb.COMPLETED));

    assertThat(postJson(batch).statusCode(), is(400));
    assertThat(get("?statementId=" + value.getId()).statusCode(), is(404));
    assertThat(get("?statementId=" + other.getId()).statusCode(), is(404));
    assertThrows(
        ResponseStatusException.class,
        () -> service.processStatements(batch, TestBasicAuthentication.AUTHORITY));
  }

  @Test
  void givenStoredStatementWhenPostingMixedBatchThenOnlyFreshStatementAndBytesAreSaved()
      throws Exception {
    final var originalBytes = uniqueAttachment();
    final var original = withAttachments(originalBytes);
    assertThat(upload("PUT", original).statusCode(), is(204));
    final var before = getMultipart(original.getId());
    final var skippedBytes = uniqueAttachment();
    final var skipped = withAttachments(skippedBytes).withId(original.getId());
    final var fresh = statement();

    final var response = postMultipart(multipart(fresh, skipped));

    assertThat(response.statusCode(), is(200));
    assertEquals(
        mapper.valueToTree(List.of(fresh.getId(), skipped.getId())),
        mapper.readTree(response.body()));
    final var after = getMultipart(original.getId());
    assertEquals(before.json(), after.json());
    assertArrayEquals(originalBytes.getContent(), after.parts().getFirst().bytes());
    assertFalse(attachmentExists(skippedBytes));
    assertThat(get("?statementId=" + fresh.getId()).statusCode(), is(200));
  }

  @Test
  void whenSubmittingTheSameIdConcurrentlyThenBothSucceedAndOnlyOneAttachmentIsWritten()
      throws Exception {
    final var first = withAttachments(uniqueAttachment());
    final var second = withAttachments(uniqueAttachment()).withId(first.getId());

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      final var a = executor.submit(() -> upload("PUT", first).statusCode());
      final var b = executor.submit(() -> upload("PUT", second).statusCode());
      assertThat(a.get(), is(204));
      assertThat(b.get(), is(204));
    }

    final var winner = getMultipart(first.getId());
    assertEquals(1, winner.parts().size());
    assertThat(
        attachmentExists(first.getAttachments().getFirst())
            ^ attachmentExists(second.getAttachments().getFirst()),
        is(true));
  }
}
