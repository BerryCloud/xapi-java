/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** Experimental direct writer for the sample's Hibernate-managed H2 schema. */
final class JdbcStatementWriter {

  private JdbcStatementWriter() {}

  static void insert(Connection connection, List<StatementEntity> rows, ObjectMapper mapper)
      throws SQLException {
    try (var insert =
        connection.prepareStatement(
            """
            insert into statement_entity
              (id, stored, verb, activity, registration, reference_id, voiding, statement)
            values (?, ?, ?, ?, ?, ?, ?, ?)
            """)) {
      for (final var row : rows) {
        insert.setObject(1, row.getId());
        insert.setObject(2, row.getStored().atOffset(ZoneOffset.UTC));
        insert.setString(3, row.getVerb());
        insert.setString(4, row.getActivity());
        insert.setObject(5, row.getRegistration());
        insert.setObject(6, row.getReferenceId());
        insert.setBoolean(7, row.isVoiding());
        insert.setBytes(8, mapper.writeValueAsBytes(row.getStatement()));
        insert.addBatch();
      }
      insert.executeBatch();
    }

    try (var agents =
            connection.prepareStatement(
                "insert into statement_agent (statement_id, identity) values (?, ?)");
        var related =
            connection.prepareStatement(
                "insert into statement_related_identity (statement_id, identity) values (?, ?)");
        var metadata =
            connection.prepareStatement(
                """
                insert into statement_resource_metadata
                  (statement_id, observation_order, identity, metadata)
                values (?, ?, ?, ?)
                """)) {
      for (final var row : rows) {
        for (final var identity : row.getAgentIdentities()) {
          agents.setObject(1, row.getId());
          agents.setString(2, identity);
          agents.addBatch();
        }
        for (final var identity : row.getRelatedIdentities()) {
          related.setObject(1, row.getId());
          related.setString(2, identity);
          related.addBatch();
        }
        int order = 0;
        for (final var observation : row.getResourceMetadata()) {
          metadata.setObject(1, row.getId());
          metadata.setInt(2, order++);
          metadata.setString(3, observation.getIdentity());
          metadata.setBytes(4, mapper.writeValueAsBytes(observation.getMetadata()));
          metadata.addBatch();
        }
      }
      agents.executeBatch();
      related.executeBatch();
      metadata.executeBatch();
    }
  }
}
