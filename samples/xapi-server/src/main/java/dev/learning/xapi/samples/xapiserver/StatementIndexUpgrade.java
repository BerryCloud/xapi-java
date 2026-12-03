/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Builds the related query and Verb indexes for older rows before accepting requests. */
@Component
class StatementIndexUpgrade implements SmartInitializingSingleton {

  private final StatementRepository repository;
  private final ObjectMapper mapper;
  private final TransactionTemplate transaction;

  StatementIndexUpgrade(
      StatementRepository repository,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      TransactionTemplate transaction) {
    this.repository = repository;
    this.mapper = mapper;
    this.transaction = transaction;
  }

  @Override
  public void afterSingletonsInstantiated() {
    transaction.executeWithoutResult(
        status ->
            repository
                .findUnindexed()
                .forEach(
                    row ->
                        row.indexRelatedAndVerbs(
                            mapper.treeToValue(row.getStatement(), Statement.class), mapper)));
  }
}
