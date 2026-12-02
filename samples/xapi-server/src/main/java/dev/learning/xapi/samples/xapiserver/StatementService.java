/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
  private final StatementAttachments attachments;

  /**
   * StatementService Constructor.
   *
   * @param repository the statement repository
   * @param mapper the configured xAPI mapper
   * @param consistency the statement retrieval boundary tracker
   * @param attachments the attachment validator and storage
   */
  public StatementService(
      StatementRepository repository,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      StatementConsistency consistency,
      StatementAttachments attachments) {

    this.repository = repository;
    this.mapper = mapper;
    this.consistency = consistency;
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
            Objects.toString(query.verb(), null),
            Objects.toString(query.activity(), null),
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
  @Transactional
  public void processStatement(UUID statementId, Statement statement, Agent authority) {

    log.info("Processing statement {}", statementId);

    attachments.validate(List.of(statement));
    if (statement.getId() != null && !statementId.equals(statement.getId())) {
      throw StatementAttachments.badRequest("Statement ID differs from statementId");
    }
    consistency.write(
        stored ->
            repository.save(
                toEntity(
                    statement.withId(statementId).withStored(stored).withAuthority(authority))));
    attachments.save(List.of(statement));
  }

  /**
   * Processes multiple Statements.
   *
   * @param statements the Statements to process
   * @param authority the authenticated client
   * @return the statement id's that were processed
   */
  @Transactional
  public Collection<UUID> processStatements(List<Statement> statements, Agent authority) {

    attachments.validate(statements);
    return consistency.write(
        stored -> {
          final List<Statement> processedStatements = new ArrayList<>();

          for (final Statement statement : statements) {
            final var id = statement.getId() == null ? UUID.randomUUID() : statement.getId();
            log.info("Processing statement {}", id);
            processedStatements.add(
                statement.withId(id).withStored(stored).withAuthority(authority));
          }

          repository.saveAll(processedStatements.stream().map(this::toEntity).toList());
          attachments.save(statements);

          return processedStatements.stream().map(s -> s.getId()).toList();
        });
  }

  private StatementEntity toEntity(Statement statement) {
    return new StatementEntity(
        statement,
        mapper.valueToTree(statement),
        StatementResourceMetadata.from(statement, mapper));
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
