/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

/**
 * Statement Repository.
 *
 * @author Thomas Turrell-Croft
 */
public interface StatementRepository extends CrudRepository<StatementEntity, UUID> {

  /**
   * Queries the stored JSON directly so existing documents can participate in filtered retrieval.
   *
   * @param agent the serialized agent or identified group filter
   * @param verb the verb IRI
   * @param activity the object activity IRI
   * @param registration the context registration UUID
   * @param since the exclusive lower bound
   * @param until the inclusive upper bound
   * @param ascending whether the oldest statements come first
   * @param cursorStored the last stored timestamp, or null on the first page
   * @param cursorId the last statement ID, or null on the first page
   * @param fetchSize the maximum number of rows to fetch, including one lookahead row
   * @return the matching rows in retrieval order
   */
  @Query(
      nativeQuery = true,
      value =
          """
          WITH documents AS (
            SELECT id, statement, statement FORMAT JSON AS document FROM statement_entity
          ), statements AS (
            SELECT id, statement, document,
                   CAST(TRIM(BOTH '"' FROM (document)."stored") AS TIMESTAMP(9) WITH TIME ZONE)
                     AS stored,
                   (document)."object" AS object
            FROM documents
          )
          SELECT id, statement
          FROM statements
          WHERE (:since IS NULL OR stored > CAST(:since AS TIMESTAMP(9) WITH TIME ZONE))
            AND (:until IS NULL OR stored <= CAST(:until AS TIMESTAMP(9) WITH TIME ZONE))
            AND (:verb IS NULL OR ((document)."verb")."id" = CAST(:verb AS JSON))
            AND (:activity IS NULL OR (
                COALESCE((object)."objectType", JSON '"Activity"') = JSON '"Activity"'
                AND (object)."id" = CAST(:activity AS JSON)
            ))
            AND (:registration IS NULL
                 OR ((document)."context")."registration" = CAST(:registration AS JSON))
            AND (:agent IS NULL OR XAPI_AGENT_MATCH(CAST(document AS VARCHAR), :agent))
            AND (:cursorStored IS NULL
                 OR (:ascending AND (stored, id) >
                    (CAST(:cursorStored AS TIMESTAMP(9) WITH TIME ZONE), :cursorId))
                 OR (NOT :ascending AND (stored, id) <
                    (CAST(:cursorStored AS TIMESTAMP(9) WITH TIME ZONE), :cursorId)))
          ORDER BY CASE WHEN :ascending THEN stored END ASC,
                   CASE WHEN :ascending THEN id END ASC,
                   CASE WHEN NOT :ascending THEN stored END DESC,
                   CASE WHEN NOT :ascending THEN id END DESC
          FETCH FIRST :fetchSize ROWS ONLY
          """)
  List<StatementEntity> findMatchingPage(
      String agent,
      String verb,
      String activity,
      String registration,
      String since,
      String until,
      boolean ascending,
      String cursorStored,
      UUID cursorId,
      int fetchSize);
}
