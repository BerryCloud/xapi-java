/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Polls the inbox head and commits the statements and completed position together. */
@Component
@ConditionalOnProperty(name = "xapi.ingestion.mode", havingValue = "fifo")
@ConditionalOnProperty(name = "xapi.ingestion.worker.enabled", havingValue = "true")
class StatementInboxWorker {

  private final StatementInbox inbox;
  private final StatementBatchCodec codec;
  private final StatementPersistence persistence;

  StatementInboxWorker(
      StatementInbox inbox, StatementBatchCodec codec, StatementPersistence persistence) {
    this.inbox = inbox;
    this.codec = codec;
    this.persistence = persistence;
  }

  @Scheduled(
      fixedDelayString = "${xapi.ingestion.worker.poll-interval:100ms}",
      initialDelayString = "${xapi.ingestion.worker.poll-interval:100ms}")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  void processNext() {
    final var completed = inbox.lockConsumer();
    final var batch = inbox.nextAfter(completed);
    if (batch == null) {
      inbox.heartbeat(completed);
    } else {
      persistence.insert(codec.decode(inbox.payload(batch)), batch.position().stored());
      inbox.complete(batch.position());
    }
  }
}
