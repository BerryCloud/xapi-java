/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Durably queues the accepted batch for the FIFO worker. */
@Component
@ConditionalOnProperty(name = "xapi.ingestion.mode", havingValue = "fifo")
class FifoStatementIngestion implements StatementIngestion {

  private final StatementBatchCodec codec;
  private final StatementInbox inbox;

  FifoStatementIngestion(StatementBatchCodec codec, StatementInbox inbox) {
    this.codec = codec;
    this.inbox = inbox;
  }

  @Override
  @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
  public void accept(List<Statement> batch) {
    inbox.append(codec.encode(batch));
  }
}
