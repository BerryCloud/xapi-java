/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/** Keeps the original filters and position for each continuation link in the sample instance. */
@Component
class StatementContinuations {

  private static final long RETENTION_NANOS = Duration.ofHours(24).toNanos();

  private final LinkedHashMap<UUID, Entry> entries = new LinkedHashMap<>();
  private final LongSupplier nanoTime;

  StatementContinuations() {
    this(System::nanoTime);
  }

  StatementContinuations(LongSupplier nanoTime) {
    this.nanoTime = nanoTime;
  }

  synchronized UUID create(StatementQuery query) {
    final long now = nanoTime.getAsLong();
    removeExpired(now);
    final var id = UUID.randomUUID();
    entries.put(id, new Entry(query, now));
    return id;
  }

  synchronized Optional<StatementQuery> find(UUID id) {
    removeExpired(nanoTime.getAsLong());
    return Optional.ofNullable(entries.get(id)).map(Entry::query);
  }

  private void removeExpired(long now) {
    // Insertion order puts expired entries at the front. The clock is monotonic.
    while (!entries.isEmpty()
        && now - entries.firstEntry().getValue().createdAt() >= RETENTION_NANOS) {
      entries.pollFirstEntry();
    }
  }

  private record Entry(StatementQuery query, long createdAt) {}
}
