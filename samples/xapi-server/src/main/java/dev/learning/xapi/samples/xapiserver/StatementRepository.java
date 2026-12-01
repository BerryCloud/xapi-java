/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

/**
 * Statement Repository.
 *
 * @author Thomas Turrell-Croft
 */
public interface StatementRepository extends CrudRepository<StatementEntity, UUID> {

  /**
   * Finds a page of statements by their stored query fields.
   *
   * @param agent the agent or identified group identity
   * @param verb the verb IRI
   * @param activity the object activity IRI
   * @param registration the context registration UUID
   * @param since the exclusive lower bound
   * @param until the inclusive upper bound
   * @param ascending whether the oldest statements come first
   * @param cursorStored the last stored timestamp, or null on the first page
   * @param cursorId the last statement ID, or null on the first page
   * @param page the page size and matching sort order
   * @return the matching rows in retrieval order
   */
  @Query(
      """
      select s from StatementEntity s
      where (:since is null or s.stored > :since)
        and (:until is null or s.stored <= :until)
        and (:verb is null or s.verb = :verb)
        and (:activity is null or s.activity = :activity)
        and (:registration is null or s.registration = :registration)
        and (:agent is null or :agent member of s.agentIdentities)
        and (:cursorStored is null
             or (:ascending = true and (s.stored, s.id) > (:cursorStored, :cursorId))
             or (:ascending = false and (s.stored, s.id) < (:cursorStored, :cursorId)))
      """)
  List<StatementEntity> findMatchingPage(
      String agent,
      String verb,
      String activity,
      UUID registration,
      Instant since,
      Instant until,
      boolean ascending,
      Instant cursorStored,
      UUID cursorId,
      Pageable page);
}
