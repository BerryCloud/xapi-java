/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.learning.xapi.model.Statement;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Subscription;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Mono;

class StatementFluxTests {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final UUID FIRST = UUID.fromString("c0aaea0b-252b-4d9d-b7ad-46c541572570");
  private static final UUID SECOND = UUID.fromString("4ed0209a-f50f-4f57-8602-ba5f981d211a");
  private static final UUID THIRD = UUID.fromString("940a3f5c-1f31-47c7-82fc-5979e2786c02");
  private static final String MORE = "/xapi/statements/more?cursor=a%2Bb%26c%3D";

  @Test
  void followsTheEncodedMoreLinkAndPreservesResponseOrder() throws Exception {
    try (var server = new MockWebServer()) {
      server.enqueue(httpPage(page(MORE, FIRST)));
      server.enqueue(httpPage(page("", SECOND)));
      final var client =
          new XapiClient(WebClient.builder().baseUrl(server.url("/xapi/").toString()));

      final var ids =
          client
              .getStatementFlux(r -> r.limit(1).ascending(true))
              .map(Statement::getId)
              .collectList()
              .block(TIMEOUT);

      assertThat(ids, contains(FIRST, SECOND));
      assertThat(server.getRequestCount(), is(2));
      assertThat(
          server.takeRequest(5, TimeUnit.SECONDS).getPath(),
          is("/xapi/statements?limit=1&ascending=true"));
      assertThat(server.takeRequest(5, TimeUnit.SECONDS).getPath(), is(MORE));
    }
  }

  @Test
  void requestsPagesOnlyWhenThereIsOutstandingDemand() {
    final var requests = new ArrayList<String>();
    final var statements = client(requests, page(MORE, FIRST, SECOND), page("", THIRD));

    final var subscriber = new StatementSubscriber();
    try {
      statements.getStatementFlux().subscribe(subscriber);
      assertThat(requests.size(), is(0));

      subscriber.request(1);
      assertThat(requests, contains("/statements"));
      assertThat(subscriber.ids, contains(FIRST));

      subscriber.request(1);
      assertThat(requests, contains("/statements"));
      assertThat(subscriber.ids, contains(FIRST, SECOND));
      assertThat(subscriber.completed, is(false));

      subscriber.request(1);
      assertThat(requests, contains("/statements", MORE));
      assertThat(subscriber.ids, contains(FIRST, SECOND, THIRD));
      assertThat(subscriber.completed, is(true));
    } finally {
      subscriber.dispose();
    }
  }

  @Test
  void takeDoesNotRequestAnotherPageAfterReachingItsLimit() {
    final var requests = new ArrayList<String>();
    final var client = client(requests, page(MORE, FIRST), page("/xapi/statements/next", SECOND));

    final var ids =
        client.getStatementFlux().take(2).map(Statement::getId).collectList().block(TIMEOUT);

    assertThat(ids, contains(FIRST, SECOND));
    assertThat(requests, contains("/statements", MORE));
  }

  @Test
  void cancellingTheFluxCancelsAnInFlightRequest() {
    final var requestedMore = new AtomicBoolean();
    final var cancelledMore = new AtomicBoolean();
    final var client =
        new XapiClient(
            WebClient.builder()
                .baseUrl("https://lrs.example")
                .exchangeFunction(
                    request -> {
                      if (request.url().getPath().equals("/statements")) {
                        return Mono.just(response(page(MORE, FIRST)));
                      }
                      requestedMore.set(true);
                      return Mono.<ClientResponse>never().doOnCancel(() -> cancelledMore.set(true));
                    }));

    final var subscription = client.getStatementFlux().subscribe();
    try {
      assertThat(requestedMore.get(), is(true));
      assertThat(cancelledMore.get(), is(false));
    } finally {
      subscription.dispose();
    }
    assertThat(cancelledMore.get(), is(true));
  }

  @Test
  void skipsEmptyPagesAndAllowsARepeatedLinkAfterProgress() {
    final var requests = new ArrayList<String>();
    final var client =
        client(
            requests,
            page(MORE),
            page("/xapi/statements/next"),
            page(MORE, FIRST),
            page("", SECOND));

    final var ids = client.getStatementFlux().map(Statement::getId).collectList().block(TIMEOUT);

    assertThat(ids, contains(FIRST, SECOND));
    assertThat(requests, contains("/statements", MORE, "/xapi/statements/next", MORE));
  }

  @Test
  void signalsAnErrorForAnEmptyPaginationCycle() {
    final var requests = new ArrayList<String>();
    final var client = client(requests, page(MORE), page(MORE));
    final var statements = client.getStatementFlux();

    final var error =
        assertThrows(IllegalStateException.class, () -> statements.blockLast(TIMEOUT));

    assertThat(error.getMessage(), is("Statement pagination cycle without returning statements"));
    assertThat(requests, contains("/statements", MORE));
  }

  @Test
  void startsAFreshQueryForEachSubscription() {
    final var requests = new ArrayList<String>();
    final var client =
        client(requests, page(MORE, FIRST), page("", SECOND), page(MORE, SECOND), page("", THIRD));
    final var ids =
        client.getStatementFlux(GetStatementsRequest.builder().build()).map(Statement::getId);

    assertThat(ids.collectList().block(TIMEOUT), contains(FIRST, SECOND));
    assertThat(ids.collectList().block(TIMEOUT), contains(SECOND, THIRD));
    assertThat(requests, contains("/statements", MORE, "/statements", MORE));
  }

  @Test
  void signalsAnErrorWhenAResponseBodyIsMissing() {
    final var requests = new ArrayList<String>();
    final var client = client(requests, page(MORE, FIRST), "");
    final var statements = client.getStatementFlux();

    assertThrows(MissingResponseBodyException.class, () -> statements.blockLast(TIMEOUT));
    assertThat(requests, contains("/statements", MORE));
  }

  private static XapiClient client(List<String> requests, String... pages) {
    final var responses = new ArrayDeque<>(Arrays.asList(pages));
    return new XapiClient(
        WebClient.builder()
            .baseUrl("https://lrs.example")
            .exchangeFunction(
                request -> {
                  requests.add(
                      request.url().getRawPath()
                          + (request.url().getRawQuery() == null
                              ? ""
                              : "?" + request.url().getRawQuery()));
                  return Mono.just(response(responses.removeFirst()));
                }));
  }

  private static ClientResponse response(String page) {
    final var response =
        ClientResponse.create(HttpStatus.OK).header("Content-Type", "application/json");
    return (page.isEmpty() ? response : response.body(page)).build();
  }

  private static MockResponse httpPage(String page) {
    return new MockResponse().addHeader("Content-Type", "application/json").setBody(page);
  }

  private static String page(String more, UUID... ids) {
    final var statements =
        Arrays.stream(ids).map(id -> "{\"id\":\"" + id + "\"}").collect(Collectors.joining(","));
    return "{\"statements\":[" + statements + "],\"more\":\"" + more + "\"}";
  }

  private static final class StatementSubscriber extends BaseSubscriber<Statement> {
    private final List<UUID> ids = new ArrayList<>();
    private boolean completed;

    @Override
    protected void hookOnSubscribe(Subscription subscription) {
      // The test controls demand explicitly.
    }

    @Override
    protected void hookOnNext(Statement statement) {
      ids.add(statement.getId());
    }

    @Override
    protected void hookOnComplete() {
      completed = true;
    }
  }
}
