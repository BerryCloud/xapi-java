/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import dev.learning.xapi.model.validation.internal.validators.StatementsValidator;
import java.math.BigInteger;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort.Direction;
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
  private final StatementIngestion ingestion;
  private final StatementAttachments attachments;

  /**
   * StatementService Constructor.
   *
   * @param repository the statement repository
   * @param mapper the configured xAPI mapper
   * @param ingestion the write strategy
   * @param attachments the attachment validator and storage
   */
  public StatementService(
      StatementRepository repository,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      StatementIngestion ingestion,
      StatementAttachments attachments) {

    this.repository = repository;
    this.mapper = mapper;
    this.ingestion = ingestion;
    this.attachments = attachments;
  }

  /**
   * Gets a single statement that has not been voided, including voiding statements.
   *
   * @param statementId the id of the Statement to get
   * @return the statement with the given id or Optional#empty() no statement was found.
   */
  public Optional<Statement> getStatement(UUID statementId) {

    log.info("get statement: {}", statementId);

    return repository.findByIdAndVoided(statementId, false).map(this::convertToStatement);
  }

  /**
   * Gets a single voided statement without changing its stored document.
   *
   * @param statementId the ID of the voided statement
   * @return the statement, or empty if it is missing or not voided
   */
  public Optional<Statement> getVoidedStatement(UUID statementId) {
    return repository.findByIdAndVoided(statementId, true).map(this::convertToStatement);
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
    final var direction = query.ascending() ? Direction.ASC : Direction.DESC;
    final var rows =
        repository.findMatchingPage(
            query.agent() == null ? null : StatementAgentIdentity.key(query.agent()),
            query.relatedAgents(),
            Objects.toString(query.verb(), null),
            Objects.toString(query.activity(), null),
            query.relatedActivities() && query.activity() != null
                ? StatementRelatedIdentities.activityKey(query.activity())
                : null,
            query.registration(),
            query.since(),
            query.until(),
            query.ascending(),
            cursor == null ? null : cursor.stored(),
            cursor == null ? null : cursor.id(),
            PageRequest.of(0, pageSize + 1, direction, "stored", "id"));
    URI more = URI.create("");
    if (rows.size() > pageSize) {
      final var last = rows.get(pageSize - 1);
      more = moreLink.apply(new StatementQuery.Cursor(last.getStored(), last.getId()));
    }
    final var statements = rows.stream().limit(pageSize).map(this::convertToStatement).toList();
    return StatementResult.builder().statements(statements).more(more).build();
  }

  /**
   * Processes a single Statement.
   *
   * @param statementId the id of the Statement
   * @param statement the Statement to process
   * @param authority the authenticated client
   */
  public void processStatement(UUID statementId, Statement statement, Agent authority) {
    if (statement.getId() != null && !statementId.equals(statement.getId())) {
      throw StatementAttachments.badRequest("Statement ID differs from statementId");
    }
    attachments.validate(List.of(statement));
    ingestion.accept(List.of(statement.withId(statementId).withAuthority(authority)));
  }

  /**
   * Processes multiple Statements.
   *
   * @param statements the Statements to process
   * @param authority the authenticated client
   * @return the accepted statement IDs in request order
   */
  public Collection<UUID> processStatements(List<Statement> statements, Agent authority) {
    if (statements == null || statements.stream().anyMatch(Objects::isNull)) {
      throw StatementAttachments.badRequest("Expected statements");
    }
    // The controller uses @Statements. Apply the same rule to direct service callers,
    // including when the model's configurable constraint is disabled.
    if (!new StatementsValidator().isValidIfEnabled(statements, null)) {
      throw StatementAttachments.badRequest("Duplicate statement IDs");
    }
    attachments.validate(statements);
    final var batch =
        statements.stream()
            .map(
                statement ->
                    statement
                        .withId(statement.getId() == null ? UUID.randomUUID() : statement.getId())
                        .withAuthority(authority))
            .toList();
    ingestion.accept(batch);
    return batch.stream().map(Statement::getId).toList();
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
