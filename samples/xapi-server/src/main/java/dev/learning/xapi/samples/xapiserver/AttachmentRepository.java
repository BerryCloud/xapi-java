/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import org.springframework.data.repository.CrudRepository;

/** Stores attachment bytes in the statement transaction. */
interface AttachmentRepository extends CrudRepository<AttachmentEntity, String> {}
