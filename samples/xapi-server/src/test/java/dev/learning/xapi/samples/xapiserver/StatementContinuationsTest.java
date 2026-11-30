/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigInteger;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class StatementContinuationsTest {

  @Test
  void retainsEachLinkForTwentyFourHoursFromItsCreation() {
    final var now = new AtomicLong();
    final var continuations = new StatementContinuations(now::get);
    final var query =
        new StatementQuery(
            null,
            URI.create("https://example.com/verb"),
            null,
            null,
            null,
            null,
            BigInteger.ONE,
            false,
            null);
    final var firstPage = query.after(Instant.EPOCH, UUID.randomUUID());
    final var first = continuations.create(firstPage);
    final long retention = Duration.ofHours(24).toNanos();

    now.set(retention - 1);
    assertEquals(Optional.of(firstPage), continuations.find(first));
    final var secondPage = query.after(Instant.EPOCH.plusSeconds(1), UUID.randomUUID());
    final var second = continuations.create(secondPage);

    now.set(retention);
    assertEquals(Optional.empty(), continuations.find(first));
    assertEquals(Optional.of(secondPage), continuations.find(second));
  }
}
