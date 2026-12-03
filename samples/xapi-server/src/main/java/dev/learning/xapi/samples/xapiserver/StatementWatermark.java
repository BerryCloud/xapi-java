/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.time.Instant;

/** Supplies the local retrieval boundary for the Statements Resource. */
public interface StatementWatermark {

  /**
   * Returns a safe boundary without accessing the database.
   *
   * @return the retrieval boundary
   */
  Instant consistentThrough();
}
