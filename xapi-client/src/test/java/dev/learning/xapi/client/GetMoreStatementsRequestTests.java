/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */
package dev.learning.xapi.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * GetMoreStatementsRequest Tests.
 *
 * @author Thomas Turrell-Croft
 * @author István Rátkai (Selindek)
 */
@DisplayName("GetMoreStatementsRequest Tests")
class GetMoreStatementsRequestTests {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/xapi/statements?cursor=a%26b%3Dc",
        "/xapi/statements/a%2Fb?cursor=a%2Bb%25c%20d",
        "/xapi/statements?cursor=%7Btoken%7D&cursor=second",
        "/xapi/statements?cursor=%E2%9C%93",
        "/xapi/statements?cursor=plain"
      })
  void whenFollowingMoreThenPreserveEncodedPathAndQuery(String more) {
    final var requestedUri = new AtomicReference<URI>();
    final var client =
        new XapiClient(
            WebClient.builder()
                .baseUrl("https://lrs.example/original/base?old=value")
                .exchangeFunction(
                    request -> {
                      requestedUri.set(request.url());
                      return Mono.just(
                          ClientResponse.create(HttpStatus.OK)
                              .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                              .body("{\"statements\":[]}")
                              .build());
                    }));

    client.getMoreStatements(r -> r.more(more)).block(Duration.ofSeconds(5));

    assertEquals(URI.create("https://lrs.example" + more), requestedUri.get());
  }

  @Test
  void whenBuildingGetMoreStatementsRequestWithUriParameterThenNoExceptionIsThrown() {

    // When Building GetMoreStatementsRequest With Uri Parameter
    GetMoreStatementsRequest.Builder builder =
        GetMoreStatementsRequest.builder()
            .more(
                URI.create(
                    "https://example.com/xapi/statements/869cc589-76fa-4283-8e96-eea86f9124e1"));

    // Then No Exception Is Thrown
    assertDoesNotThrow(builder::build);
  }

  @Test
  void whenBuildingGetMoreStatementsRequestWithStringParameterThenNoExceptionIsThrown() {

    // When Building GetMoreStatementsRequest With String Parameter
    GetMoreStatementsRequest.Builder builder =
        GetMoreStatementsRequest.builder()
            .more("https://example.com/xapi/statements/869cc589-76fa-4283-8e96-eea86f9124e1");

    // Then No Exception Is Thrown
    assertDoesNotThrow(builder::build);
  }

  @Test
  void whenBuildingGetMoreStatementsRequestWithoutMoreThenNullPointerExceptionIsThrown() {

    // When Building GetMoreStatementsRequest Without More
    GetMoreStatementsRequest.Builder builder = GetMoreStatementsRequest.builder();

    // Then NullPointerException Is Thrown
    assertThrows(NullPointerException.class, builder::build);
  }
}
