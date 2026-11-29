/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */
package dev.learning.xapi.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** Regression tests for pagination through empty statement pages. */
class StatementIteratorRegressionTests {

  private static final String FIRST = "c0aaea0b-252b-4d9d-b7ad-46c541572570";
  private static final String SECOND = "4ed0209a-f50f-4f57-8602-ba5f981d211a";

  @ParameterizedTest
  @CsvSource({"false,false", "false,true", "true,false", "true,true"})
  void emptyPaginationCyclesFailInsteadOfLooping(boolean cyclic, boolean directNext) {
    final var firstPage = page(null, "/statements/more/1");
    final var iterator =
        (cyclic
                ? client(firstPage, page(null, "/statements/more/2"), firstPage, page(FIRST, ""))
                : client(firstPage, firstPage, page(FIRST, "")))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    final var error =
        assertThrows(
            IllegalStateException.class,
            () -> {
              if (directNext) {
                iterator.next();
              } else {
                iterator.hasNext();
              }
            });
    assertEquals("Statement pagination cycle without returning statements", error.getMessage());
  }

  @Test
  void moreLinkMayBeReusedAfterReturningStatements() {
    final var iterator =
        client(
                page(FIRST, "/statements/more/1"),
                page(SECOND, "/statements/more/1"),
                page(null, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertEquals(UUID.fromString(FIRST), iterator.next().getId());
    assertTrue(iterator.hasNext());
    assertEquals(UUID.fromString(SECOND), iterator.next().getId());
    assertFalse(iterator.hasNext());
  }

  @Test
  void nextSkipsEmptyIntermediatePages() {
    final var iterator =
        client(
                page(FIRST, "/statements/more/1"),
                page(null, "/statements/more/2"),
                page(SECOND, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertEquals(UUID.fromString(FIRST), iterator.next().getId());
    assertEquals(UUID.fromString(SECOND), iterator.next().getId());
    assertFalse(iterator.hasNext());
  }

  @Test
  void hasNextReturnsFalseWhenRemainingPageIsEmpty() {
    final var iterator =
        client(page(FIRST, "/statements/more/1"), page(null, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertEquals(UUID.fromString(FIRST), iterator.next().getId());
    assertFalse(iterator.hasNext());
    assertThrows(NoSuchElementException.class, iterator::next);
  }

  @Test
  void repeatedHasNextSkipsEmptyInitialPagesWithoutConsumingStatements() {
    final var iterator =
        client(page(null, "/statements/more/1"), page(null, "/statements/more/2"), page(FIRST, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertTrue(iterator.hasNext());
    assertTrue(iterator.hasNext());
    assertEquals(UUID.fromString(FIRST), iterator.next().getId());
    assertFalse(iterator.hasNext());
  }

  @Test
  void directNextSkipsMultipleEmptyPages() {
    final var iterator =
        client(page(null, "/statements/more/1"), page(null, "/statements/more/2"), page(FIRST, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertEquals(UUID.fromString(FIRST), iterator.next().getId());
    assertThrows(NoSuchElementException.class, iterator::next);
  }

  @Test
  void emptyPageChainIsExhausted() {
    final var iterator =
        client(page(null, "/statements/more/1"), page(null, "/statements/more/2"), page(null, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertFalse(iterator.hasNext());
    assertFalse(iterator.hasNext());
    assertThrows(NoSuchElementException.class, iterator::next);
  }

  @Test
  void streamTraversesEmptyIntermediateAndFinalPages() {
    final var iterator =
        client(
                page(FIRST, "/statements/more/1"),
                page(null, "/statements/more/2"),
                page(SECOND, "/statements/more/3"),
                page(null, ""))
            .getStatementIterator()
            .block(Duration.ofSeconds(5));

    assertEquals(
        List.of(UUID.fromString(FIRST), UUID.fromString(SECOND)),
        iterator.toStream().map(statement -> statement.getId()).toList());
  }

  private static XapiClient client(String... pages) {
    final var responses = new ArrayDeque<>(Arrays.asList(pages));
    return new XapiClient(
        WebClient.builder()
            .baseUrl("https://lrs.example")
            .exchangeFunction(
                request ->
                    Mono.just(
                        ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", "application/json")
                            .body(responses.removeFirst())
                            .build())));
  }

  private static String page(String id, String more) {
    final var statements = id == null ? "[]" : "[{\"id\":\"" + id + "\"}]";
    return "{\"statements\":" + statements + ",\"more\":\"" + more + "\"}";
  }
}
