/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Account;
import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Agent.AgentObjectType;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class StatementRetrievalIntegrationTest {

  private static final String MBOX = "mailto:learner+page@example.com";
  private static final URI VERB = URI.create("https://example.com/verbs/complete");
  private static final URI ACTIVITY = URI.create("https://example.com/activities/café?x=a+b&y=%2F");
  private static final String CONSISTENT_THROUGH = "X-Experience-API-Consistent-Through";

  private final UUID registration = UUID.randomUUID();

  @LocalServerPort private int port;
  @Autowired private TestClock clock;

  @Autowired
  @Qualifier("xapiJsonMapper")
  private ObjectMapper mapper;

  @Test
  void combinesAllFiltersBeforeLimitingThePage() throws Exception {
    final var match = statement(1);
    store(match);
    clock.advance();
    store(
        statement(2).withActor(Agent.builder().mbox("mailto:other@example.com").build()),
        statement(3).withVerb(Verb.builder().id(URI.create("https://example.com/other")).build()),
        statement(4)
            .withObject(Activity.builder().id(URI.create("https://example.com/other")).build()),
        statement(5).withContext(Context.builder().registration(UUID.randomUUID()).build()));

    final var result = get(combinedQuery(query().queryParam("limit", "1")));

    assertThat(ids(result), contains(match.getId().toString()));
    assertEquals("", more(result).toString());
  }

  @Test
  void sinceIsExclusiveAndUntilIsInclusiveAtStoredNanosecondPrecision() throws Exception {
    final var lower = clock.advance();
    store(statement(1));
    final var upper = clock.advance();
    store(statement(2));
    store(statement(3)); // The same instant is valid across separate writes, too.
    clock.advance();
    store(statement(4));

    final var result =
        get(query().queryParam("since", lower).queryParam("until", upper).build().encode().toUri());

    assertThat(ids(result), contains(statementId(3), statementId(2)));
    assertEquals(upper.toString(), result.path("statements").get(0).path("stored").asText());
    assertEquals("", more(result).toString());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void followsMoreAcrossBothSortDirectionsAndTiedTimestamps(boolean ascending) throws Exception {
    final var since = clock.advance();
    store(statement(6));
    clock.advance();
    store(statement(5));
    clock.advance();
    store(
        statement(4),
        statement(1),
        statement(3),
        statement(2),
        statement(9).withActor(Agent.builder().mbox("mailto:other@example.com").build()),
        statement(10).withVerb(Verb.builder().id(URI.create("https://example.com/other")).build()),
        statement(11)
            .withObject(Activity.builder().id(URI.create("https://example.com/other")).build()),
        statement(12).withContext(Context.builder().registration(UUID.randomUUID()).build()));
    final var until = clock.advance();
    store(statement(7));
    clock.advance();
    store(statement(8));

    final var query =
        query().queryParam("since", since).queryParam("until", until).queryParam("limit", "2");
    if (ascending) {
      query.queryParam("ascending", "true");
    }
    final var expected =
        List.of(
            statementId(5),
            statementId(1),
            statementId(2),
            statementId(3),
            statementId(4),
            statementId(7));
    final var ordered = ascending ? expected : expected.reversed();

    var page = get(combinedQuery(query));
    assertEquals(ordered.subList(0, 2), ids(page));
    page = next(page);
    assertEquals(ordered.subList(2, 4), ids(page));
    page = next(page);
    assertEquals(ordered.subList(4, 6), ids(page));
    assertEquals("", more(page).toString());
  }

  @Test
  void returnsAnEmptyArrayAndEmptyMoreWhenNothingMatches() throws Exception {
    final var result = get(query().build().toUri());

    assertTrue(result.path("statements").isArray());
    assertTrue(result.path("statements").isEmpty());
    assertEquals("", more(result).toString());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void followsShortMoreLinksForLongQueries(boolean alternate) throws Exception {
    store(
        statement(1),
        statement(2).withActor(Agent.builder().mbox("mailto:other@example.com").build()),
        statement(3));
    final var agent =
        Agent.builder().mbox(MBOX).name("a".repeat(alternate ? 8_300 : 7_890)).build();
    final var uri =
        query()
            .queryParam("agent", "{agent}")
            .queryParam("limit", "1")
            .encode()
            .build(mapper.writeValueAsString(agent));
    final var first =
        alternate
            ? readPage(
                HttpRequest.newBuilder(URI.create(endpoint() + "?method=GET"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(uri.getRawQuery())))
            : get(uri);

    assertThat(ids(first), contains(statementId(3)));
    assertTrue(more(first).toASCIIString().length() < 128, "Continuation URL exceeded 127 bytes");
    final var last = next(first);
    assertThat(ids(last), contains(statementId(1)));
    assertEquals("", more(last).toString());
    assertEquals(last, next(first));
  }

  @Test
  void zeroUsesTheSameMaximumAsAnOmittedOrLargerLimit() throws Exception {
    store(IntStream.rangeClosed(21, 32).mapToObj(this::statement).toArray(Statement[]::new));
    final var defaultPage = get(query().build().toUri());
    final var zeroPage = get(query().queryParam("limit", "0").build().toUri());
    final var largePage = get(query().queryParam("limit", "2147483648").build().toUri());

    assertThat(ids(zeroPage), hasSize(10));
    assertEquals(ids(defaultPage), ids(zeroPage));
    assertEquals(ids(largePage), ids(zeroPage));
    final var lastPage = next(zeroPage);
    assertThat(ids(lastPage), contains(statementId(22), statementId(21)));
    assertEquals("", more(lastPage).toString());
  }

  @Test
  void agentMatchingIncludesTheObjectAndGroupMembers() throws Exception {
    final var objectAgent = Agent.builder().objectType(AgentObjectType.AGENT).mbox(MBOX).build();
    final var account =
        Account.builder()
            .homePage(URI.create("https://example.com/accounts"))
            .name("team+learner")
            .build();
    final var group =
        Group.builder()
            .mbox("mailto:team@example.com")
            .addMember(member -> member.mbox(MBOX))
            .addMember(member -> member.account(account))
            .build();
    store(
        statement(41)
            .withActor(Agent.builder().mbox("mailto:other@example.com").build())
            .withObject(objectAgent),
        statement(42).withActor(group));

    final var member =
        get(query().queryParam("agent", "{agent}").encode().build("{\"mbox\":\"" + MBOX + "\"}"));
    final var identifiedGroup =
        get(
            query()
                .queryParam("agent", "{agent}")
                .encode()
                .build("{\"objectType\":\"Group\",\"mbox\":\"mailto:team@example.com\"}"));
    final var accountMember =
        get(
            query()
                .queryParam("agent", "{agent}")
                .encode()
                .build(mapper.writeValueAsString(Agent.builder().account(account).build())));

    assertThat(ids(member), contains(statementId(42), statementId(41)));
    assertThat(ids(identifiedGroup), contains(statementId(42)));
    assertThat(ids(accountMember), contains(statementId(42)));
  }

  private URI endpoint() {
    return URI.create("http://localhost:" + port + "/xapi/statements");
  }

  private UriComponentsBuilder query() {
    return UriComponentsBuilder.fromUri(endpoint()).queryParam("registration", registration);
  }

  private URI combinedQuery(UriComponentsBuilder query) {
    return query
        .queryParam("verb", "{verb}")
        .queryParam("activity", "{activity}")
        .queryParam("agent", "{agent}")
        .encode()
        .build(VERB, ACTIVITY, "{\"name\":\"Query Name\",\"mbox\":\"" + MBOX + "\"}");
  }

  private String statementId(int number) {
    return new UUID(registration.getMostSignificantBits(), Long.MIN_VALUE + number).toString();
  }

  private Statement statement(int number) {
    return Statement.builder()
        .id(UUID.fromString(statementId(number)))
        .actor(Agent.builder().name("Stored Name").mbox(MBOX).build())
        .verb(Verb.builder().id(VERB).build())
        .activityObject(activity -> activity.id(ACTIVITY))
        .context(context -> context.registration(registration))
        .timestamp(Instant.EPOCH.plusSeconds(99 - number))
        .stored(Instant.EPOCH)
        .build();
  }

  private void store(Statement... statements) throws Exception {
    final var request =
        HttpRequest.newBuilder(endpoint())
            .header("X-Experience-API-Version", "1.0.3")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(statements)))
            .build();
    try (var client = HttpClient.newHttpClient()) {
      final var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(200, response.statusCode(), response.body());
    }
  }

  private JsonNode get(URI uri) throws Exception {
    return readPage(HttpRequest.newBuilder(uri));
  }

  private JsonNode readPage(HttpRequest.Builder builder) throws Exception {
    final var request =
        builder
            .version(HttpClient.Version.HTTP_1_1)
            .header("X-Experience-API-Version", "1.0.3")
            .build();
    try (var client = HttpClient.newHttpClient()) {
      final var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(200, response.statusCode(), response.body());
      assertTrue(response.headers().firstValue(CONSISTENT_THROUGH).isPresent());
      return mapper.readTree(response.body());
    }
  }

  private JsonNode next(JsonNode page) throws Exception {
    final var more = more(page);
    assertFalse(more.isAbsolute());
    assertFalse(more.toString().isEmpty());
    return get(endpoint().resolve(more));
  }

  private static URI more(JsonNode page) {
    assertTrue(page.path("more").isString());
    return URI.create(page.path("more").asText());
  }

  private static List<String> ids(JsonNode page) {
    return page.path("statements").valueStream().map(node -> node.path("id").asText()).toList();
  }

  @TestConfiguration
  static class TestClock implements InstantSource {

    private final AtomicReference<Instant> time =
        new AtomicReference<>(Instant.parse("2026-01-01T12:34:56.123456789Z"));

    @Bean
    @Primary
    StatementConsistency testStatementConsistency() {
      return new StatementConsistency(withZone(ZoneOffset.UTC));
    }

    @Override
    public Instant instant() {
      return time.get();
    }

    Instant advance() {
      return time.updateAndGet(instant -> instant.plusNanos(1));
    }
  }
}
