/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Actor;
import dev.learning.xapi.model.Statement;
import java.math.BigInteger;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/** Filters and continuation position for a statement list request. */
record StatementQuery(
    Actor agent,
    URI verb,
    URI activity,
    UUID registration,
    Instant since,
    Instant until,
    BigInteger limit,
    boolean ascending,
    Cursor cursor) {

  /** Identifies the last statement returned in either sort direction. */
  record Cursor(Instant stored, UUID id) {

    Cursor(Statement statement) {
      this(statement.getStored(), statement.getId());
    }

    /** Parses the URL parameter through Spring's String-to-object conversion. */
    public static Cursor from(String value) {
      final int separator = value.indexOf(',');
      if (separator < 0) {
        throw new IllegalArgumentException("Invalid statement cursor");
      }
      return new Cursor(
          Instant.parse(value.substring(0, separator)),
          UUID.fromString(value.substring(separator + 1)));
    }

    @Override
    public String toString() {
      return stored + "," + id;
    }
  }
}
