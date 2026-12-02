/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class StatementConsistencyTest {

  private static final Instant START = Instant.parse("2026-10-15T12:00:00Z");
  private final MutableClock clock = new MutableClock();
  private final StatementConsistency consistency = new StatementConsistency(clock);

  @Test
  void whenAdvancingIdleClockThenBoundaryAdvances() {
    assertEquals(START, consistency.consistentThrough());

    // When Advancing Idle Clock
    clock.now = START.plusSeconds(10);
    final var boundary = consistency.consistentThrough();

    // Then Boundary Advances
    assertEquals(clock.now, boundary);
  }

  @Test
  void givenEstablishedBoundaryWhenClockRegressesThenBoundaryAndWritesKeepEstablishedTime() {
    // Given Established Boundary
    assertEquals(START, consistency.consistentThrough());
    clock.now = START.plusSeconds(10);
    assertEquals(clock.now, consistency.consistentThrough());

    // When Clock Regresses
    clock.now = START.minusSeconds(10);
    final var boundary = consistency.consistentThrough();
    final var stored = consistency.write(time -> time);

    // Then Boundary And Writes Keep Established Time
    assertEquals(START.plusSeconds(10), boundary);
    assertEquals(START.plusSeconds(10), stored);
  }

  @Test
  void givenEarlierPendingWriteWhenLaterWriteCompletesThenBoundaryWaitsForEarlierWrite()
      throws Exception {
    final var started = new CountDownLatch(1);
    final var finish = new CountDownLatch(1);
    try (var executor = Executors.newSingleThreadExecutor()) {
      // Given Earlier Pending Write
      final var first =
          executor.submit(
              () ->
                  consistency.write(
                      stored -> {
                        started.countDown();
                        try {
                          assertTrue(finish.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                          throw new IllegalStateException(e);
                        }
                        return stored;
                      }));
      try {
        assertTrue(started.await(5, TimeUnit.SECONDS));
        clock.now = START.plusSeconds(1);

        // When Later Write Completes
        final var later = consistency.write(stored -> stored);

        // Then Boundary Waits For Earlier Write
        assertEquals(clock.now, later);
        assertEquals(START, consistency.consistentThrough());
      } finally {
        finish.countDown();
      }
      assertEquals(START, first.get(5, TimeUnit.SECONDS));

      assertEquals(clock.now, consistency.consistentThrough());
    }
  }

  @Test
  void givenPendingWriteWhenSameTimestampWriteCompletesThenBoundaryWaitsForPendingWrite() {
    // Given Pending Write
    consistency.write(
        first -> {

          // When Same Timestamp Write Completes
          consistency.write(second -> null);
          clock.now = START.plusSeconds(1);

          // Then Boundary Waits For Pending Write
          assertEquals(START, consistency.consistentThrough());
          return null;
        });
    assertEquals(clock.now, consistency.consistentThrough());
  }

  @Test
  void whenWriteFailsThenBoundaryAdvancesAfterFailure() {
    Function<Instant, Void> failedWrite =
        stored -> {
          clock.now = START.plusSeconds(1);
          assertEquals(START, consistency.consistentThrough());
          throw new IllegalStateException("Storage failed");
        };

    // When Write Fails
    // Then Boundary Advances After Failure
    assertThrows(IllegalStateException.class, () -> consistency.write(failedWrite));
    assertEquals(clock.now, consistency.consistentThrough());
  }

  @ParameterizedTest
  @ValueSource(
      ints = {
        TransactionSynchronization.STATUS_COMMITTED,
        TransactionSynchronization.STATUS_ROLLED_BACK
      })
  void givenPendingTransactionWhenTransactionCompletesThenBoundaryAdvances(int status) {
    // Given Pending Transaction
    TransactionSynchronizationManager.initSynchronization();
    try {
      consistency.write(stored -> null);
      clock.now = START.plusSeconds(1);
      assertEquals(START, consistency.consistentThrough());

      // When Transaction Completes
      TransactionSynchronizationManager.getSynchronizations()
          .forEach(synchronization -> synchronization.afterCompletion(status));

      // Then Boundary Advances
      assertEquals(clock.now, consistency.consistentThrough());
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  private static class MutableClock extends Clock {
    private volatile Instant now = START;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(now, zone);
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
