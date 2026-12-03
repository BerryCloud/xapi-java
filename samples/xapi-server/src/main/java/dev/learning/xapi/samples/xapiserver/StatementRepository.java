/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
   * Finds Agent, Activity and Verb observations, including those from voided statements, in stored
   * order.
   *
   * @param identity the Agent identifier, Activity IRI or Verb IRI key
   * @return observations from persisted statements
   */
  @Query(
      """
      select m from StatementEntity s join s.resourceMetadata m
      where m.identity = :identity
      order by s.stored, s.id, index(m)
      """)
  List<StatementResourceMetadata> findResourceMetadata(String identity);

  /** Returns statements whose related identities have yet to be indexed. */
  @Query("select s from StatementEntity s where s.relatedIdentities is empty")
  List<StatementEntity> findUnindexed();

  /**
   * Finds a statement with the requested voided status, derived from stored voiding statements.
   *
   * @param id the statement ID
   * @param voided whether the statement must be voided
   * @return the statement, if its visibility matches
   */
  @Query(
      """
      select s from StatementEntity s
      where s.id = :id
        and (case when s.voiding = false and exists (
          select 1 from StatementEntity v where v.voiding = true and v.referenceId = s.id
        ) then true else false end) = :voided
      """)
  Optional<StatementEntity> findByIdAndVoided(UUID id, boolean voided);

  /**
   * Finds visible statements by their own or recursively referenced non-time query fields.
   *
   * <p>Referenced targets may be voided. Time bounds, order and paging apply to the referring
   * statement. Cycle detection terminates self references and circular reference chains.
   *
   * @param agent the agent or identified group identity
   * @param relatedAgents whether to match agents beyond the outer actor and object
   * @param verb the verb IRI
   * @param activity the object activity IRI
   * @param relatedActivity the related activity key, or null for an object-only filter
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
      with referenceChain as (
        select s.id as source, s.id as target from StatementEntity s
        union all
        select r.source as source, t.referenceId as target
        from referenceChain r join StatementEntity t on t.id = r.target
        where t.referenceId is not null
      ) cycle target set cycleMark
      select s from StatementEntity s
      where (:since is null or s.stored > :since)
        and (:until is null or s.stored <= :until)
        and (s.voiding = true or not exists (
          select 1 from StatementEntity v where v.voiding = true and v.referenceId = s.id
        ))
        and (:verb is null or exists (
          select 1 from referenceChain r join StatementEntity t on t.id = r.target
          where r.source = s.id and t.verb = :verb
        ))
        and (:activity is null or exists (
          select 1 from referenceChain r join StatementEntity t on t.id = r.target
          where r.source = s.id and (
            t.activity = :activity or :relatedActivity member of t.relatedIdentities
          )
        ))
        and (:registration is null or exists (
          select 1 from referenceChain r join StatementEntity t on t.id = r.target
          where r.source = s.id and t.registration = :registration
        ))
        and (:agent is null or exists (
          select 1 from referenceChain r join StatementEntity t on t.id = r.target
          where r.source = s.id and (
            :agent member of t.agentIdentities
            or (:relatedAgents = true and :agent member of t.relatedIdentities)
          )
        ))
        and (:cursorStored is null
             or (:ascending = true and (s.stored, s.id) > (:cursorStored, :cursorId))
             or (:ascending = false and (s.stored, s.id) < (:cursorStored, :cursorId)))
      """)
  List<StatementEntity> findMatchingPage(
      String agent,
      boolean relatedAgents,
      String verb,
      String activity,
      String relatedActivity,
      UUID registration,
      Instant since,
      Instant until,
      boolean ascending,
      Instant cursorStored,
      UUID cursorId,
      Pageable page);
}
