/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reads the committed watermark in the background and serves it from local memory. */
@Component
@ConditionalOnProperty(name = "xapi.ingestion.mode", havingValue = "fifo")
@ConditionalOnWebApplication
class FifoStatementWatermark implements StatementWatermark {

  private static final Logger LOG = LoggerFactory.getLogger(FifoStatementWatermark.class);

  private final StatementInbox inbox;
  private volatile Instant cached;

  FifoStatementWatermark(StatementInbox inbox) {
    this.inbox = inbox;
  }

  @PostConstruct
  void load() {
    cached = inbox.watermark();
  }

  @Scheduled(fixedDelayString = "${xapi.ingestion.watermark-refresh-interval:250ms}")
  void refresh() {
    try {
      cached = inbox.watermark();
    } catch (RuntimeException e) {
      LOG.warn("Could not refresh the committed statement watermark", e);
    }
  }

  @Override
  public Instant consistentThrough() {
    return cached;
  }
}
