/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.uniqueAttachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withAttachments;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.withNestedAttachment;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "xapi.ingestion.mode=fifo",
      "xapi.ingestion.worker.enabled=false",
      "xapi.ingestion.watermark-refresh-interval=25ms",
      "spring.jpa.hibernate.ddl-auto=update"
    })
class FifoStatementIngestionIntegrationTest extends StatementHttpTestSupport {

  private static final String CONSISTENT_THROUGH = "X-Experience-API-Consistent-Through";

  @TempDir static Path directory;

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", () -> "jdbc:h2:file:" + directory.resolve("fifo"));
  }

  @Autowired private JdbcClient db;
  @Autowired private StatementInbox inbox;

  @Value("${spring.datasource.url}")
  private String jdbcUrl;

  @Test
  void givenPendingBatchesWhenWorkerFailsAndRestartsThenOnlyContiguousCommitsAdvanceWatermark()
      throws Exception {
    final var expectedBytes = uniqueAttachment();
    final var original = withNestedAttachment(expectedBytes);
    final var skippedBytes = uniqueAttachment();
    final var duplicate = withAttachments(skippedBytes).withId(original.getId());
    final var following = statement();
    final var firstBatchMember = statement();

    final var before = header(get("?statementId=" + original.getId()));
    final var rejected = postJson(List.of(following, duplicate, following));
    assertThat(rejected.statusCode(), is(400));
    assertEquals(before, header(rejected));
    assertThat(pending(), is(0L));

    final var accepted = postMultipart(multipart(firstBatchMember, original));
    assertThat(accepted.statusCode(), is(200));
    assertEquals(
        mapper.valueToTree(List.of(firstBatchMember.getId(), original.getId())),
        mapper.readTree(accepted.body()));
    final var mixed = postMultipart(multipart(duplicate, following));
    assertThat(mixed.statusCode(), is(200));
    assertEquals(
        mapper.valueToTree(List.of(duplicate.getId(), following.getId())),
        mapper.readTree(mixed.body()));
    final var missing = get("?statementId=" + original.getId());
    assertThat(missing.statusCode(), is(404));
    assertEquals(before, header(missing));
    assertThat(pending(), is(2L));
    assertFalse(attachmentExists(expectedBytes));

    // Fail the transaction after statement writes and inbox removal, on watermark update.
    db.sql(
            """
            ALTER TABLE statement_ingestion_position ADD CONSTRAINT prevent_completion
            CHECK (slot <> 'consumer' OR batch_number <= %d)
            """
                .formatted(completedNumber()))
        .update();
    try (var worker = startWorker()) {
      final var consumer = worker.getBean(StatementInboxWorker.class);
      assertThrows(DataIntegrityViolationException.class, consumer::processNext);
      assertThrows(DataIntegrityViolationException.class, consumer::processNext);
      assertEquals(before, inbox.watermark());
      assertThat(pending(), is(2L));
      assertThat(get("?statementId=" + firstBatchMember.getId()).statusCode(), is(404));
      assertThat(get("?statementId=" + following.getId()).statusCode(), is(404));
      assertFalse(attachmentExists(expectedBytes));
    }
    db.sql("ALTER TABLE statement_ingestion_position DROP CONSTRAINT prevent_completion").update();

    // Restart with two eligible workers and let them compete for the same head.
    try (var first = startWorker();
        var second = startWorker();
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      final var one = executor.submit(first.getBean(StatementInboxWorker.class)::processNext);
      final var two = executor.submit(second.getBean(StatementInboxWorker.class)::processNext);
      one.get();
      two.get();

      final var stored = getMultipart(original.getId());
      assertArrayEquals(expectedBytes.getContent(), stored.parts().getFirst().bytes());
      assertEquals(
          mapper.valueToTree(TestBasicAuthentication.AUTHORITY), stored.json().get("authority"));
      assertFalse(attachmentExists(skippedBytes));
      final var originalTime = Instant.parse(stored.json().get("stored").asText());
      assertEquals(originalTime, Instant.parse(stored.json().get("timestamp").asText()));
      final var nextTime =
          Instant.parse(
              mapper
                  .readTree(get("?statementId=" + following.getId()).body())
                  .get("stored")
                  .asText());
      assertTrue(nextTime.isAfter(originalTime));
      assertEquals(nextTime, inbox.watermark());
      assertThat(pending(), is(0L));
      awaitHeader(nextTime);

      // Replaying a committed statement via a newly delivered batch preserves its original data.
      assertThat(upload("PUT", duplicate).statusCode(), is(204));
      first.getBean(StatementInboxWorker.class).processNext();
      assertEquals(stored.json(), getMultipart(original.getId()).json());
      assertFalse(attachmentExists(skippedBytes));
      assertThat(pending(), is(0L));

      final var replayWatermark = inbox.watermark();
      first.getBean(StatementInboxWorker.class).processNext();
      final var idleWatermark = inbox.watermark();
      assertTrue(idleWatermark.isAfter(replayWatermark));
      awaitHeader(idleWatermark);
    }
  }

  @Test
  void whenApiReplicasEnqueueConcurrentlyThenAcceptanceOrderDeterminesTheWinner() throws Exception {
    final var earlier = withAttachments(uniqueAttachment());
    final var other = withAttachments(uniqueAttachment()).withId(earlier.getId());

    final var passwordHash = new BCryptPasswordEncoder(4).encode(TestBasicAuthentication.PASSWORD);

    try (var replica =
            new SpringApplicationBuilder(XapiServerApplication.class)
                .run(
                    "--server.port=0",
                    "--spring.datasource.url=" + jdbcUrl,
                    "--spring.jpa.hibernate.ddl-auto=validate",
                    "--xapi.ingestion.mode=fifo",
                    "--xapi.security.basic.users[0].username=" + TestBasicAuthentication.USERNAME,
                    "--xapi.security.basic.users[0].password-hash=" + passwordHash);
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      final int port = ((ServletWebServerApplicationContext) replica).getWebServer().getPort();
      assertEquals(
          inbox.watermark(), replica.getBean(StatementWatermark.class).consistentThrough());
      final var a = executor.submit(() -> upload("PUT", earlier).statusCode());
      final var b =
          executor.submit(() -> upload("http://localhost:" + port, "PUT", other).statusCode());
      assertThat(a.get(), is(204));
      assertThat(b.get(), is(204));

      final var positions =
          db.sql("SELECT stored FROM statement_ingestion_batch ORDER BY batch_number")
              .query(OffsetDateTime.class)
              .list();
      assertEquals(2, positions.size());
      assertTrue(positions.getLast().isAfter(positions.getFirst()));

      try (var worker = startWorker()) {
        final var consumer = worker.getBean(StatementInboxWorker.class);
        consumer.processNext();
        final var first = getMultipart(earlier.getId());
        consumer.processNext();
        final var second = getMultipart(earlier.getId());
        assertEquals(
            positions.getFirst().toInstant(), Instant.parse(first.json().get("stored").asText()));
        assertEquals(first.json(), second.json());
        assertArrayEquals(first.parts().getFirst().bytes(), second.parts().getFirst().bytes());
        assertThat(pending(), is(0L));
      }
    }
  }

  private ConfigurableApplicationContext startWorker() {
    return new SpringApplicationBuilder(XapiServerApplication.class)
        .web(WebApplicationType.NONE)
        .run(
            "--spring.datasource.url=" + jdbcUrl,
            "--spring.jpa.hibernate.ddl-auto=validate",
            "--xapi.ingestion.mode=fifo",
            "--xapi.ingestion.worker.enabled=true",
            "--xapi.ingestion.worker.poll-interval=1h");
  }

  private long completedNumber() {
    return db.sql("SELECT batch_number FROM statement_ingestion_position WHERE slot = 'consumer'")
        .query(Long.class)
        .single();
  }

  private long pending() {
    return db.sql("SELECT COUNT(*) FROM statement_ingestion_batch").query(Long.class).single();
  }

  private void awaitHeader(Instant expected) throws Exception {
    final var deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    Instant actual;
    do {
      actual = header(get("?statementId=" + UUID.randomUUID()));
      if (actual.equals(expected)) {
        return;
      }
      Thread.sleep(25);
    } while (System.nanoTime() < deadline);
    assertEquals(expected, actual);
  }

  private static Instant header(HttpResponse<?> response) {
    return Instant.parse(response.headers().firstValue(CONSISTENT_THROUGH).orElseThrow());
  }
}
