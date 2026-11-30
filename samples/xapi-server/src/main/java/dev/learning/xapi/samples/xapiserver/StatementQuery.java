/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.math.BigInteger;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/** Filters and continuation position for a statement list request. */
record StatementQuery(
    String agentIdentity,
    URI verb,
    URI activity,
    UUID registration,
    Instant since,
    Instant until,
    BigInteger limit,
    boolean ascending,
    Cursor cursor) {

  StatementQuery after(Instant stored, UUID id) {
    return new StatementQuery(
        agentIdentity,
        verb,
        activity,
        registration,
        since,
        until,
        limit,
        ascending,
        new Cursor(stored, id));
  }

  /** Identifies the last statement returned in either sort direction. */
  record Cursor(Instant stored, UUID id) {}
}
