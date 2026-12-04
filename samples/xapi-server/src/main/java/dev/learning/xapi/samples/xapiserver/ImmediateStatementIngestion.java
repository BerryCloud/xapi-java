/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Stores the validated batch within the request transaction. */
@Component
@ConditionalOnProperty(
    name = "xapi.ingestion.mode",
    havingValue = "immediate",
    matchIfMissing = true)
class ImmediateStatementIngestion implements StatementIngestion {

  private final StatementConsistency consistency;
  private final StatementPersistence persistence;

  ImmediateStatementIngestion(StatementConsistency consistency, StatementPersistence persistence) {
    this.consistency = consistency;
    this.persistence = persistence;
  }

  @Override
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void accept(List<Statement> batch) {
    consistency.write(
        stored -> {
          persistence.insert(batch, stored);
          return null;
        });
  }
}
