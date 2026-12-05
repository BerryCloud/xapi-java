/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

/**
 * Statement Repository.
 *
 * @author Thomas Turrell-Croft
 */
public interface StatementRepository
    extends CrudRepository<StatementEntity, UUID>, StatementPageRepository {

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
}
