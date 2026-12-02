/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;

/** Stores attachment bytes in the statement transaction. */
interface AttachmentRepository extends CrudRepository<AttachmentEntity, String> {

  /**
   * Atomically stores validated content using H2's merge in the caller's transaction.
   *
   * @param sha2 the validated attachment digest
   * @param content the bytes matching that digest
   */
  @Modifying(flushAutomatically = true)
  @Query(
      value = "MERGE INTO attachment_entity (sha2, content) KEY (sha2) VALUES (:sha2, :content)",
      nativeQuery = true)
  void upsert(@Param("sha2") String sha2, @Param("content") byte[] content);
}
