/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import jakarta.persistence.EntityManager;
import java.math.BigInteger;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import org.hibernate.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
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
  private final EntityManager entityManager;
  private final ObjectMapper mapper;
  private final StatementConsistency consistency;
  private final StatementAttachments attachments;
  private final StatementComparison comparison;
  private final boolean jdbcStatementWrites;
  private final Map<UUID, WriteLock> writeLocks = new ConcurrentHashMap<>();

  /**
   * StatementService Constructor.
   *
   * @param repository the statement repository
   * @param entityManager the entity manager for inserting new statements
   * @param mapper the configured xAPI mapper
   * @param consistency the statement retrieval boundary tracker
   * @param attachments the attachment validator and storage
   * @param comparison the logical statement comparator
   */
  public StatementService(
      StatementRepository repository,
      EntityManager entityManager,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      StatementConsistency consistency,
      StatementAttachments attachments,
      StatementComparison comparison) {
    this(repository, entityManager, mapper, consistency, attachments, comparison, false);
  }

  @Autowired
  StatementService(
      StatementRepository repository,
      EntityManager entityManager,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      StatementConsistency consistency,
      StatementAttachments attachments,
      StatementComparison comparison,
      @Value("${xapi.experimental.jdbc-statement-writes:false}") boolean jdbcStatementWrites) {

    this.repository = repository;
    this.entityManager = entityManager;
    this.mapper = mapper;
    this.consistency = consistency;
    this.attachments = attachments;
    this.comparison = comparison;
    this.jdbcStatementWrites = jdbcStatementWrites;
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
    final var rows = repository.findMatchingPage(query, pageSize + 1);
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

    if (statement.getId() != null && !statementId.equals(statement.getId())) {
      throw StatementAttachments.badRequest("Statement ID differs from statementId");
    }
    attachments.validate(List.of(statement));
    store(List.of(statement.withId(statementId)), List.of(statementId), authority);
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
    final var ids = new HashSet<UUID>();
    final List<UUID> suppliedIds = new ArrayList<>();
    final List<Statement> identified = new ArrayList<>();
    for (final var statement : statements) {
      final var suppliedId = statement.getId();
      final var identifiedStatement =
          suppliedId == null ? statement.withId(UUID.randomUUID()) : statement;
      if (!ids.add(identifiedStatement.getId())) {
        throw StatementAttachments.badRequest(
            "Repeated statement ID: " + identifiedStatement.getId());
      }
      if (suppliedId != null) {
        suppliedIds.add(suppliedId);
      }
      identified.add(identifiedStatement);
    }

    store(identified, suppliedIds, authority);
    return identified.stream().map(Statement::getId).toList();
  }

  private void store(List<Statement> statements, List<UUID> suppliedIds, Agent authority) {
    final var ids = statements.stream().map(Statement::getId).toList();
    lockUntilCompletion(ids);
    // Client retries need comparison. The primary key guards generated IDs at insert time.
    final Map<UUID, StatementEntity> existing = new HashMap<>();
    if (!suppliedIds.isEmpty()) {
      repository.findAllById(suppliedIds).forEach(row -> existing.put(row.getId(), row));
    }
    final List<Statement> newStatements = new ArrayList<>();
    for (final var statement : statements) {
      final var stored = existing.get(statement.getId());
      if (stored == null) {
        newStatements.add(statement);
      } else if (!comparison.equivalent(statement, convertToStatement(stored))) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Statement already exists with ID " + statement.getId());
      }
    }

    if (!newStatements.isEmpty()) {
      consistency.write(
          stored -> {
            final var rows =
                newStatements.stream()
                    .map(
                        statement ->
                            new StatementEntity(
                                statement
                                    .withStored(stored)
                                    .withAuthority(authority)
                                    .withTimestamp(
                                        statement.getTimestamp() == null
                                            ? stored
                                            : statement.getTimestamp()),
                                mapper));
            if (jdbcStatementWrites) {
              entityManager
                  .unwrap(Session.class)
                  .doWork(
                      connection -> JdbcStatementWriter.insert(connection, rows.toList(), mapper));
            } else {
              rows.forEach(entityManager::persist);
            }
            attachments.save(newStatements);
            return null;
          });
    }
  }

  private void lockUntilCompletion(List<UUID> ids) {
    // Serialize overlapping writes through commit, including IDs that do not exist yet.
    // Disjoint batches can commit concurrently. Sort IDs to keep lock acquisition ordered.
    final var locks = ids.stream().sorted().map(this::retainWriteLock).toList();
    locks.forEach(entry -> entry.lock.lock());
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            locks.reversed().forEach(StatementService.this::releaseWriteLock);
          }
        });
  }

  private WriteLock retainWriteLock(UUID id) {
    return writeLocks.compute(
        id,
        (key, existing) -> {
          final var entry = existing == null ? new WriteLock(key) : existing;
          entry.users++;
          return entry;
        });
  }

  private void releaseWriteLock(WriteLock entry) {
    entry.lock.unlock();
    writeLocks.computeIfPresent(entry.id, (id, current) -> --current.users == 0 ? null : current);
  }

  private static final class WriteLock {

    private final UUID id;
    private final ReentrantLock lock = new ReentrantLock();
    private int users;

    private WriteLock(UUID id) {
      this.id = id;
    }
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
