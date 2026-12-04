/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import java.util.List;

/** Write strategy for an xAPI statement batch. */
public interface StatementIngestion {

  /**
   * Accepts a validated batch with assigned IDs, authenticated authorities and attachment content.
   *
   * @param batch statements in request order, with attachment bytes when supplied
   */
  void accept(List<Statement> batch);
}
