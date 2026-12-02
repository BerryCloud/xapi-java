/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import dev.learning.xapi.model.Statement;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.h2.api.Trigger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class AttachmentConcurrencyIntegrationTest extends StatementHttpTestSupport {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private StatementService service;
  @Autowired private PlatformTransactionManager transactions;

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT"})
  void whenUploadingTheSameNewDigestConcurrentlyThenBothStatementsAreStored(String method)
      throws Exception {
    final var shared = uniqueAttachment();
    final var first = withAttachments(shared);
    final var second = withAttachments(shared);
    final var before = counts();

    // When Uploading Two Statements With The Same New Attachment Concurrently
    final var statuses = overlappingUploads(method, shared.getSha2(), first, second);

    // Then Both Statements Commit With One Copy Of The Original Attachment
    assertThat(statuses, everyItem(is(method.equals("PUT") ? 204 : 200)));
    assertThat(counts(), is(new Counts(before.statements() + 2, before.attachments() + 1)));
    assertArrayEquals(shared.getContent(), getMultipart(first.getId()).parts().getFirst().bytes());
    assertArrayEquals(shared.getContent(), getMultipart(second.getId()).parts().getFirst().bytes());
  }

  @Test
  void whenStatementTransactionRollsBackThenAttachmentBytesAreRolledBack() {
    final var statement = withAttachments(uniqueAttachment());
    final var before = counts();

    // When Rolling Back A Transaction After Writing Statements And Attachment Bytes
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            transaction -> {
              service.processStatements(List.of(statement), TestBasicAuthentication.AUTHORITY);
              transaction.setRollbackOnly();
            });

    // Then Neither Statements Nor Bytes Are Committed
    assertThat(counts(), is(before));
  }

  private List<Integer> overlappingUploads(
      String method, String digest, Statement first, Statement second) throws Exception {
    InsertBarrier.prepare(digest);
    jdbc.execute(
        "CREATE TRIGGER attachment_insert_race BEFORE INSERT ON attachment_entity "
            + "FOR EACH ROW CALL '"
            + InsertBarrier.class.getName()
            + "'");
    try (final var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      final var one = executor.submit(() -> upload(method, first).statusCode());
      final var two = executor.submit(() -> upload(method, second).statusCode());
      final var statuses = List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
      assertThat(InsertBarrier.arrivals.get(), greaterThanOrEqualTo(2));
      return statuses;
    } finally {
      jdbc.execute("DROP TRIGGER attachment_insert_race");
    }
  }

  /** Holds the first two inserts before the primary-key check to force overlapping transactions. */
  public static final class InsertBarrier implements Trigger {

    private static final AtomicInteger arrivals = new AtomicInteger();
    private static volatile String digest;
    private static volatile CyclicBarrier barrier;

    static void prepare(String hash) {
      digest = hash;
      barrier = new CyclicBarrier(2);
      arrivals.set(0);
    }

    @Override
    public void fire(Connection connection, Object[] oldRow, Object[] newRow) throws SQLException {
      if (Arrays.asList(newRow).contains(digest) && arrivals.getAndIncrement() < 2) {
        try {
          barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new SQLException("Interrupted while coordinating attachment inserts", e);
        } catch (BrokenBarrierException | TimeoutException e) {
          throw new SQLException("Attachment inserts did not overlap", e);
        }
      }
    }
  }
}
