/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Persists fresh statements and their associated data in the caller's write transaction. */
@Component
class StatementPersistence {

  private static final Logger LOG = LoggerFactory.getLogger(StatementPersistence.class);

  private final StatementRepository repository;
  private final JdbcClient db;
  private final EntityManager entities;
  private final ObjectMapper mapper;
  private final StatementAttachments attachments;

  StatementPersistence(
      StatementRepository repository,
      JdbcClient db,
      EntityManager entities,
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      StatementAttachments attachments) {
    this.repository = repository;
    this.db = db;
    this.entities = entities;
    this.mapper = mapper;
    this.attachments = attachments;
  }

  @PostConstruct
  void initialize() {
    db.sql("CREATE TABLE IF NOT EXISTS statement_id_claim (id UUID PRIMARY KEY)").update();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  void insert(List<Statement> batch, Instant stored) {
    final List<Statement> inserted = new ArrayList<>();
    // Acquire ID claims in a consistent order across batches before taking attachment locks.
    final var ordered = batch.stream().sorted(Comparator.comparing(Statement::getId)).toList();
    for (final var statement : ordered) {
      if (!claim(statement.getId())) {
        LOG.info("Skipping previously recorded statement {}", statement.getId());
        continue;
      }
      final var value =
          statement
              .withStored(stored)
              .withTimestamp(statement.getTimestamp() == null ? stored : statement.getTimestamp());
      entities.persist(new StatementEntity(value, mapper));
      inserted.add(value);
    }
    attachments.save(inserted);
  }

  private boolean claim(UUID id) {
    // Statements stored before this schema was introduced have no claim row.
    if (repository.existsById(id)) {
      return false;
    }
    try {
      db.sql("INSERT INTO statement_id_claim (id) VALUES (:id)").param("id", id).update();
      return true;
    } catch (DuplicateKeyException ignored) {
      // A concurrent writer won the claim and committed it with the immutable statement.
      return false;
    }
  }
}
