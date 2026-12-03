/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** H2 inbox and its two independently locked positions. */
@Repository
@ConditionalOnProperty(name = "xapi.ingestion.mode", havingValue = "fifo")
class StatementInbox {

  private final JdbcClient db;

  StatementInbox(JdbcClient db) {
    this.db = db;
  }

  @PostConstruct
  void initialize() {
    db.sql(
            """
            CREATE TABLE IF NOT EXISTS statement_ingestion_position (
              slot VARCHAR PRIMARY KEY,
              batch_number BIGINT NOT NULL,
              stored TIMESTAMP(9) WITH TIME ZONE NOT NULL
            )
            """)
        .update();
    initializePosition("consumer");
    if (!db.sql("SELECT DATABASE_PATH() IS NOT NULL").query(Boolean.class).single()) {
      throw new IllegalStateException("FIFO ingestion requires a file-backed H2 database");
    }
    // Flush accepted batches and completed statements to disk at commit.
    db.sql("SET WRITE_DELAY 0").update();
    db.sql(
            """
            CREATE TABLE IF NOT EXISTS statement_ingestion_batch (
              batch_number BIGINT PRIMARY KEY,
              stored TIMESTAMP(9) WITH TIME ZONE NOT NULL,
              payload BLOB NOT NULL
            )
            """)
        .update();
    db.sql(
            """
            CREATE TABLE IF NOT EXISTS statement_ingestion_attachment (
              batch_number BIGINT NOT NULL REFERENCES statement_ingestion_batch ON DELETE CASCADE,
              digest VARCHAR NOT NULL,
              content BLOB NOT NULL,
              PRIMARY KEY (batch_number, digest)
            )
            """)
        .update();
    initializePosition("producer");
  }

  private void initializePosition(String slot) {
    try {
      db.sql(
              """
              INSERT INTO statement_ingestion_position (slot, batch_number, stored)
              SELECT :slot, 0, TIMESTAMP WITH TIME ZONE '0001-01-01 00:00:00+00'
              WHERE NOT EXISTS (SELECT 1 FROM statement_ingestion_position WHERE slot = :slot)
              """)
          .param("slot", slot)
          .update();
    } catch (DuplicateKeyException ignored) {
      // Another process inserted the initial row. Preserve its position.
    }
  }

  Position lockConsumer() {
    return position("consumer", true);
  }

  Instant watermark() {
    return position("consumer", false).stored();
  }

  void append(StatementBatchCodec.Payload payload) {
    final var tail = position("producer", true);
    final var next = new Position(tail.number() + 1, nextTimestamp(tail.stored()));
    db.sql(
            """
            INSERT INTO statement_ingestion_batch (batch_number, stored, payload)
            VALUES (:number, :stored, :payload)
            """)
        .param("number", next.number())
        .param("stored", next.stored().atOffset(ZoneOffset.UTC))
        .param("payload", payload.documents())
        .update();
    for (final var attachment : payload.contents().entrySet()) {
      db.sql(
              """
              INSERT INTO statement_ingestion_attachment (batch_number, digest, content)
              VALUES (:number, :digest, :content)
              """)
          .param("number", next.number())
          .param("digest", attachment.getKey())
          .param("content", attachment.getValue())
          .update();
    }
    updatePosition("producer", next);
  }

  Batch nextAfter(Position completed) {
    return db.sql(
            """
            SELECT batch_number, stored, payload FROM statement_ingestion_batch
            WHERE batch_number = :number
            """)
        .param("number", completed.number() + 1)
        .query(
            (row, index) ->
                new Batch(
                    new Position(
                        row.getLong(1), row.getObject(2, OffsetDateTime.class).toInstant()),
                    row.getBytes(3)))
        .optional()
        .orElse(null);
  }

  StatementBatchCodec.Payload payload(Batch batch) {
    final Map<String, byte[]> contents = new HashMap<>();
    db.sql(
            """
            SELECT digest, content FROM statement_ingestion_attachment WHERE batch_number = :number
            """)
        .param("number", batch.position().number())
        .query(
            row -> {
              contents.put(row.getString(1), row.getBytes(2));
            });
    return new StatementBatchCodec.Payload(batch.documents(), contents);
  }

  void complete(Position position) {
    db.sql("DELETE FROM statement_ingestion_batch WHERE batch_number = :number")
        .param("number", position.number())
        .update();
    updatePosition("consumer", position);
  }

  void heartbeat(Position completed) {
    // Recheck after acquiring the producer lock: a new batch could have arrived since
    // the consumer looked for the next entry. No producer can assign a timestamp until commit.
    final var tail = position("producer", true);
    if (tail.number() == completed.number()) {
      final var now = databaseTime();
      if (now.isAfter(tail.stored())) {
        final var heartbeat = new Position(tail.number(), now);
        updatePosition("producer", heartbeat);
        updatePosition("consumer", heartbeat);
      }
    }
  }

  private Position position(String slot, boolean lock) {
    return db.sql(
            "SELECT batch_number, stored FROM statement_ingestion_position WHERE slot = :slot"
                + (lock ? " FOR UPDATE" : ""))
        .param("slot", slot)
        .query(
            (row, index) ->
                new Position(row.getLong(1), row.getObject(2, OffsetDateTime.class).toInstant()))
        .single();
  }

  private Instant nextTimestamp(Instant previous) {
    final var now = databaseTime();
    // Database time can repeat or regress, including when a transaction waits for the lock.
    return now.isAfter(previous) ? now : previous.plusNanos(1);
  }

  private Instant databaseTime() {
    return db.sql("SELECT CURRENT_TIMESTAMP(9)").query(OffsetDateTime.class).single().toInstant();
  }

  private void updatePosition(String slot, Position position) {
    db.sql(
            """
            UPDATE statement_ingestion_position SET batch_number = :number, stored = :stored
            WHERE slot = :slot
            """)
        .param("slot", slot)
        .param("number", position.number())
        .param("stored", position.stored().atOffset(ZoneOffset.UTC))
        .update();
  }

  record Position(long number, Instant stored) {}

  record Batch(Position position, byte[] documents) {}
}
