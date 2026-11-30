/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import java.math.BigInteger;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Sample Statement Service.
 *
 * @author István Rátkai (Selindek)
 * @author Thomas Turrell-Croft
 */
@Service
public class StatementService {

  private static final int MAX_PAGE_SIZE = 10;

  private final Logger log = LoggerFactory.getLogger(StatementService.class);

  private final StatementRepository repository;
  private final ObjectMapper mapper;
  private final StatementConsistency consistency;

  /**
   * StatementService Constructor.
   *
   * @param repository the statement repository
   * @param mapper the configured xAPI mapper
   * @param consistency the statement retrieval boundary tracker
   */
  public StatementService(
      StatementRepository repository,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      StatementConsistency consistency) {

    this.repository = repository;
    this.mapper = mapper;
    this.consistency = consistency;
  }

  /**
   * Get a single Statement.
   *
   * @param statementId the id of the Statement to get
   * @return the statement with the given id or Optional#empty() no statement was found.
   */
  public Optional<Statement> getStatement(UUID statementId) {

    log.info("get statement: {}", statementId);

    // add custom logic here...

    return repository.findById(statementId).map(e -> convertToStatement(e));
  }

  /**
   * Gets one page of statements matching the query.
   *
   * @param query the filters, ordering and continuation position
   * @param moreLink constructs the URL for the next page
   * @return the result page
   */
  public StatementResult getStatements(
      StatementQuery query, Function<StatementQuery.Cursor, URI> moreLink) {
    final int pageSize =
        query.limit().signum() == 0
            ? MAX_PAGE_SIZE
            : query.limit().min(BigInteger.valueOf(MAX_PAGE_SIZE)).intValueExact();
    final var cursor = query.cursor();
    final var rows =
        repository.findMatchingPage(
            query.agent() == null ? null : mapper.writeValueAsString(query.agent()),
            Objects.toString(query.verb(), null),
            Objects.toString(query.activity(), null),
            Objects.toString(query.registration(), null),
            Objects.toString(query.since(), null),
            Objects.toString(query.until(), null),
            query.ascending(),
            cursor == null ? null : cursor.stored().toString(),
            cursor == null ? null : cursor.id(),
            pageSize + 1);
    final var statements = rows.stream().limit(pageSize).map(this::convertToStatement).toList();
    final var more =
        rows.size() > pageSize
            ? moreLink.apply(new StatementQuery.Cursor(statements.getLast()))
            : URI.create("");
    return StatementResult.builder().statements(statements).more(more).build();
  }

  /**
   * Processes a single Statement.
   *
   * @param statementId the id of the Statement
   * @param statement the Statement to process
   */
  public void processStatement(UUID statementId, Statement statement) {

    log.info("processing statement: {}", statement);

    // add custom logic here...

    consistency.write(
        stored ->
            repository.save(
                new StatementEntity(
                    statementId,
                    mapper.valueToTree(statement.withId(statementId).withStored(stored)))));
  }

  /**
   * Processes multiple Statements.
   *
   * @param statements the Statements to process
   * @return the statement id's that were processed
   */
  public Collection<UUID> processStatements(List<Statement> statements) {

    return consistency.write(
        stored -> {
          final List<Statement> processedStatements = new ArrayList<>();

          for (final Statement statement : statements) {
            log.info("processing statement: {}", statement);
            final var id = statement.getId() == null ? UUID.randomUUID() : statement.getId();
            processedStatements.add(statement.withId(id).withStored(stored));
          }

          repository.saveAll(
              processedStatements.stream()
                  .map(s -> new StatementEntity(s.getId(), mapper.valueToTree(s)))
                  .toList());

          return processedStatements.stream().map(s -> s.getId()).toList();
        });
  }

  private Statement convertToStatement(StatementEntity statementEntity) {

    try {
      final var statement = mapper.treeToValue(statementEntity.getStatement(), Statement.class);

      return statement;
    } catch (final JacksonException e) {
      log.error("Error processing stored Statement", e);

      return null;
    }
  }
}
