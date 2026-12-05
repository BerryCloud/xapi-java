/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.learning.xapi.model.Result;
import dev.learning.xapi.model.Verb;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class StatementWriteIntegrationTest extends StatementHttpTestSupport {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void whenPostingOneNewStatementWithASuppliedIdThenLooksUpTheIdOnceBeforeInserting()
      throws Exception {
    final var original = statement();

    final var posted = postWithSql(original);

    assertThat(posted.ids(), contains(original.getId().toString()));
    assertThat(posted.lookups(), hasSize(1));
    assertThat(posted.bindsBeforeInsert(), contains(endsWith("[" + original.getId() + "]")));
    assertEquals(1, posted.inserts());
  }

  @Test
  void whenPostingOnlyGeneratedIdsThenInsertsInRequestOrderWithoutStatementLookups()
      throws Exception {
    final var first = statement().withId(null);
    final var second = statement().withId(null).withVerb(Verb.EXPERIENCED);

    final var posted = postWithSql(List.of(first, second));

    assertThat(posted.ids(), hasSize(2));
    assertNotEquals(posted.ids().getFirst(), posted.ids().getLast());
    assertThat(posted.lookups(), hasSize(0));
    assertEquals(2, posted.inserts());
    assertEquals(
        first.getVerb().getId().toString(),
        getJson("?statementId=" + posted.ids().getFirst()).at("/verb/id").asText());
    assertEquals(
        second.getVerb().getId().toString(),
        getJson("?statementId=" + posted.ids().getLast()).at("/verb/id").asText());
  }

  @Test
  void whenPostingGeneratedAndSuppliedIdsThenLooksUpOnlySuppliedIds() throws Exception {
    final var firstSupplied = statement();
    final var secondSupplied = statement();
    final var generated = statement().withId(null);

    final var posted = postWithSql(List.of(firstSupplied, generated, secondSupplied));

    assertThat(posted.ids(), hasSize(3));
    assertEquals(firstSupplied.getId().toString(), posted.ids().getFirst());
    assertEquals(secondSupplied.getId().toString(), posted.ids().getLast());
    assertEquals(
        posted.ids().get(1), getJson("?statementId=" + posted.ids().get(1)).path("id").asText());
    assertEquals(3, posted.inserts());
    assertThat(posted.lookups(), hasSize(1));
    assertThat(
        posted.bindsBeforeInsert(),
        containsInAnyOrder(
            endsWith("[" + firstSupplied.getId() + "]"),
            endsWith("[" + secondSupplied.getId() + "]")));
  }

  @Test
  void givenAStoredStatementWhenPostingAnEquivalentRetryThenReturnsItsIdWithoutRewriting()
      throws Exception {
    final var original = statement();
    final var query = "?statementId=" + original.getId();
    store(original);
    final var before = getJson(query);

    final var retry = postWithSql(List.of(original));

    assertThat(retry.ids(), contains(original.getId().toString()));
    assertThat(retry.lookups(), hasSize(1));
    assertEquals(0, retry.inserts());
    assertEquals(before, getJson(query));
  }

  @Test
  void givenAStoredStatementWhenPostingAConflictWithANewStatementThenRejectsTheWholeBatch()
      throws Exception {
    final var original = statement();
    final var conflict = original.withResult(Result.builder().success(true).build());
    final var query = "?statementId=" + original.getId();
    store(original);
    final var before = getJson(query);
    final var countsBefore = counts();

    final var rejected = postJson(List.of(statement().withId(null), conflict));

    assertEquals(409, rejected.statusCode());
    assertEquals(countsBefore, counts());
    assertEquals(before, getJson(query));
  }

  @Test
  void givenAStoredStatementWhenPuttingWithoutABodyIdThenUsesTheQueryIdForRetryAndConflict()
      throws Exception {
    final var original = statement();
    final var retry = original.withId(null);
    final var conflict = retry.withResult(Result.builder().success(true).build());
    store(original);

    final var retried = putJson(original.getId(), retry);
    final var rejected = putJson(original.getId(), conflict);

    assertEquals(204, retried.statusCode());
    assertEquals(409, rejected.statusCode());
  }

  @Test
  void givenAStoredStatementWhenInsertingItsIdDirectlyThenThePrimaryKeyRejectsTheDuplicate()
      throws Exception {
    final var original = statement();
    final var newId = UUID.randomUUID();
    store(original);
    final var primaryKey =
        jdbc.queryForMap(
            """
            SELECT c.enforced, i.column_name, i.is_unique
            FROM information_schema.table_constraints c
            JOIN information_schema.index_columns i
              ON i.index_schema = c.index_schema AND i.index_name = c.index_name
            WHERE c.table_schema = CURRENT_SCHEMA AND c.table_name = 'STATEMENT_ENTITY'
              AND c.constraint_type = 'PRIMARY KEY'
            """);
    final var copyStatement =
        """
        INSERT INTO statement_entity (id, stored, verb, activity, registration, reference_id, voiding, statement)
        SELECT ?, stored, verb, activity, registration, reference_id, voiding, statement
        FROM statement_entity WHERE id = ?
        """;
    final var transaction = new TransactionTemplate(transactionManager);

    final var duplicate =
        assertThrows(
            DuplicateKeyException.class,
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      assertEquals(1, jdbc.update(copyStatement, newId, original.getId()));
                      jdbc.update(copyStatement, original.getId(), original.getId());
                    }));

    assertEquals("YES", primaryKey.get("enforced"));
    assertEquals("ID", primaryKey.get("column_name"));
    assertEquals(true, primaryKey.get("is_unique"));
    assertEquals(
        "23505",
        assertInstanceOf(SQLException.class, duplicate.getMostSpecificCause()).getSQLState());
    assertEquals(404, get("?statementId=" + newId).statusCode());
    assertEquals(200, get("?statementId=" + original.getId()).statusCode());
  }

  private PostedBatch postWithSql(Object body) throws Exception {
    final var sql = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
    final var bind = (Logger) LoggerFactory.getLogger("org.hibernate.orm.jdbc.bind");
    final var sqlLevel = sql.getLevel();
    final var bindLevel = bind.getLevel();
    final var capture = new ListAppender<ILoggingEvent>();
    capture.start();
    sql.addAppender(capture);
    bind.addAppender(capture);
    sql.setLevel(Level.DEBUG);
    bind.setLevel(Level.TRACE);
    final HttpResponse<byte[]> response;
    try {
      response = postJson(body);
    } finally {
      sql.detachAppender(capture);
      bind.detachAppender(capture);
      sql.setLevel(sqlLevel);
      bind.setLevel(bindLevel);
      capture.stop();
    }
    assertEquals(200, response.statusCode());
    final var ids = mapper.readTree(response.body()).valueStream().map(JsonNode::asText).toList();
    return new PostedBatch(
        ids, capture.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
  }

  private record PostedBatch(List<String> ids, List<String> sql) {

    List<String> lookups() {
      return sql.stream()
          .filter(line -> line.startsWith("select ") && line.contains(" from statement_entity "))
          .toList();
    }

    long inserts() {
      return sql.stream().filter(line -> line.startsWith("insert into statement_entity ")).count();
    }

    List<String> bindsBeforeInsert() {
      return sql.stream()
          .takeWhile(line -> !line.startsWith("insert "))
          .filter(line -> line.startsWith("binding parameter"))
          .toList();
    }
  }
}
