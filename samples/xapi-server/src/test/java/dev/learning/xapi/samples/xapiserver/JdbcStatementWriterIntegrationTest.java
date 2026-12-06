/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "xapi.experimental.jdbc-statement-writes=true")
class JdbcStatementWriterIntegrationTest extends StatementHttpTestSupport {

  @Autowired private JdbcTemplate jdbc;

  @Test
  void givenAConstraintOnMetadataWhenTheLastInsertFailsThenRollsBackEveryTable() throws Exception {
    final var accepted = statement();
    final var rejected = statement();
    final var tables =
        List.of(
            "statement_entity",
            "statement_agent",
            "statement_related_identity",
            "statement_resource_metadata");
    final var before = counts(tables);
    jdbc.execute(
        """
        alter table statement_resource_metadata add constraint reject_metadata
        check (statement_id <> cast('%s' as uuid))
        """
            .formatted(rejected.getId()));
    try {
      final var response = postJson(List.of(accepted, rejected));

      assertEquals(500, response.statusCode());
      assertEquals(before, counts(tables));
    } finally {
      jdbc.execute("alter table statement_resource_metadata drop constraint reject_metadata");
    }
  }

  private List<Long> counts(List<String> tables) {
    return tables.stream()
        .map(table -> jdbc.queryForObject("select count(*) from " + table, Long.class))
        .toList();
  }
}
