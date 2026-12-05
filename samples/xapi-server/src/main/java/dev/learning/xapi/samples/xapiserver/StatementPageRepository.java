/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.util.List;

interface StatementPageRepository {

  /**
   * Finds a page using each filter's own matches and their referring statements. Referenced
   * statements can contribute values regardless of their visibility or stored timestamp.
   *
   * @param query the filters, ordering and continuation position
   * @param maxRows the maximum number of rows to retrieve
   * @return the matching statements in retrieval order
   */
  List<StatementEntity> findMatchingPage(StatementQuery query, int maxRows);
}
