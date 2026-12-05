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
import dev.learning.xapi.model.StatementReference;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.target.HotSwappableTargetSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestBasicAuthentication.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class StatementRetrievalIntegrationTest {

  private static final String MBOX = "mailto:learner+page@example.com";
  private static final URI VERB = URI.create("https://example.com/verbs/complete");
  private static final URI ACTIVITY = URI.create("https://example.com/activities/café?x=a+b&y=%2F");
  private static final String CONSISTENT_THROUGH = "X-Experience-API-Consistent-Through";

  private final UUID registration = UUID.randomUUID();

  @LocalServerPort private int port;
  @Autowired private TestClock clock;
  @Autowired private StatementRepository repository;

  @Autowired
  @Qualifier("xapiJsonMapper")
  private ObjectMapper mapper;

  @BeforeEach
  void resetScenario() {
    repository.deleteAll();
    clock.reset();
  }

  // Filters and pagination

  @Test
  void givenStatementsWithDifferentFieldsWhenCombiningFiltersThenLimitsOnlyMatchingStatements()
      throws Exception {
    // Given Statements With Different Fields
    final var match = statement(1);
    store(match);
    clock.advance();
    store(
        statement(2).withActor(Agent.builder().mbox("mailto:other@example.com").build()),
        statement(3).withVerb(Verb.builder().id(URI.create("https://example.com/other")).build()),
        statement(4)
            .withObject(Activity.builder().id(URI.create("https://example.com/other")).build()),
        statement(5).withContext(Context.builder().registration(UUID.randomUUID()).build()));

    // When Combining Filters
    final var result = get(combinedQuery(query().queryParam("limit", "1")));

    // Then Limits Only Matching Statements
    assertThat(ids(result), contains(match.getId().toString()));
    assertEquals("", more(result).toString());
  }

  @Test
  void
      givenStatementsAtNanosecondBoundariesWhenGettingTimeRangeThenSinceIsExclusiveAndUntilIsInclusive()
          throws Exception {
    // Given Statements At Nanosecond Boundaries
    final var lower = clock.advance();
    store(statement(1));
    final var upper = clock.advance();
    store(statement(2));
    store(statement(3)); // The same instant is valid across separate writes, too.
    clock.advance();
    store(statement(4));

    // When Getting Time Range
    final var result =
        get(query().queryParam("since", lower).queryParam("until", upper).build().encode().toUri());

    // Then Since Is Exclusive And Until Is Inclusive
    assertThat(ids(result), contains(statementId(3), statementId(2)));
    assertEquals(upper.toString(), result.path("statements").get(0).path("stored").asText());
    assertEquals("", more(result).toString());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void givenStatementsWithTiedTimestampsWhenFollowingMoreThenPreservesFilterAndSortOrder(
      boolean ascending) throws Exception {
    // Given Statements With Tied Timestamps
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

    // When Following More
    var page = get(combinedQuery(query));

    // Then Preserves Filter And Sort Order
    assertEquals(ordered.subList(0, 2), ids(page));
    page = next(page);
    assertEquals(ordered.subList(2, 4), ids(page));
    page = next(page);
    assertEquals(ordered.subList(4, 6), ids(page));
    assertEquals("", more(page).toString());
  }

  @Test
  void whenGettingStatementsWithoutMatchesThenReturnsEmptyStatementsAndMore() throws Exception {

    // When Getting Statements Without Matches
    final var result = get(query().build().toUri());

    // Then Returns Empty Statements And More
    assertTrue(result.path("statements").isArray());
    assertTrue(result.path("statements").isEmpty());
    assertEquals("", more(result).toString());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void givenUnfilteredStatementsWhenFollowingMoreThenAppliesBoundsVisibilityAndTieBreaker(
      boolean ascending) throws Exception {
    final var since = clock.advance();
    store(statement(1));
    final var until = clock.advance();
    store(statement(4), statement(2), statement(3));
    clock.advance();
    store(voiding(5, UUID.fromString(statementId(3))), statement(6));
    final var uri =
        UriComponentsBuilder.fromUri(endpoint())
            .queryParam("since", since)
            .queryParam("until", until)
            .queryParam("ascending", ascending)
            .queryParam("limit", 1)
            .build()
            .encode()
            .toUri();

    final var first = get(uri);
    final var second = next(first);

    assertThat(ids(first), contains(statementId(ascending ? 2 : 4)));
    assertThat(ids(second), contains(statementId(ascending ? 4 : 2)));
    assertEquals("", more(second).toString());
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"0", "2147483648"})
  void
      givenMoreStatementsThanPageMaximumWhenGettingDefaultOrUnboundedLimitThenUsesMaximumAndProvidesRemainingPage(
          String limit) throws Exception {
    // Given More Statements Than Page Maximum
    store(IntStream.rangeClosed(21, 32).mapToObj(this::statement).toArray(Statement[]::new));
    var query = query();
    if (limit != null) {
      query.queryParam("limit", limit);
    }

    // When Getting Default Or Unbounded Limit
    var firstPage = get(query.build().toUri());

    // Then Uses Maximum And Provides Remaining Page
    assertThat(ids(firstPage), hasSize(10));
    assertEquals(
        IntStream.iterate(32, n -> n - 1).limit(10).mapToObj(this::statementId).toList(),
        ids(firstPage));
    var lastPage = next(firstPage);
    assertThat(ids(lastPage), contains(statementId(22), statementId(21)));
    assertEquals("", more(lastPage).toString());
  }

  @ParameterizedTest
  @MethodSource("agentQueries")
  void givenAgentObjectsAndGroupMembersWhenFilteringByAgentThenMatchesObjectsAndMembers(
      String agent, List<Integer> expected) throws Exception {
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
    // Given Agent Objects And Group Members
    store(
        statement(41)
            .withActor(Agent.builder().mbox("mailto:other@example.com").build())
            .withObject(objectAgent),
        statement(42).withActor(group));

    var uri = query().queryParam("agent", "{agent}").encode().build(agent);

    // When Filtering By Agent
    final var result = get(uri);

    // Then Matches Objects And Members
    assertEquals(expected.stream().map(this::statementId).toList(), ids(result));
  }

  // Statement voiding

  @ParameterizedTest
  @ValueSource(strings = {"PUT", "POST"})
  void givenStoredStatementWhenVoidingThenPreservesTargetAndChangesLookupAndListVisibility(
      String method) throws Exception {
    final var target = statement(1);
    // Given Stored Statement
    write(method, target);
    final var original = mapper.readTree(lookup("statementId", target.getId(), 200).body());
    lookup("voidedStatementId", target.getId(), 404);
    final var voiding =
        reference(2, target.getId(), URI.create("http://adlnet.gov/expapi/verbs/voided"));

    // POST also exercises the server-generated statement ID path.

    // When Voiding
    final var voidingId = write(method, method.equals("POST") ? voiding.withId(null) : voiding);

    // Then Preserves Target And Changes Lookup And List Visibility
    lookup("statementId", target.getId(), 404);
    final var preserved = mapper.readTree(lookup("voidedStatementId", target.getId(), 200).body());

    assertEquals(original, preserved);
    lookup("statementId", voidingId, 200);
    lookup("voidedStatementId", voidingId, 404);
    lookup("voidedStatementId", UUID.randomUUID(), 404);
    lookup("statementId", UUID.randomUUID(), 404);
    assertThat(ids(get(query().build().toUri())), contains(voidingId.toString()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"PUT", "POST"})
  void givenStoredVoidingStatementWhenTargetArrivesThenTargetIsAlreadyVoided(String method)
      throws Exception {
    final var target = statement(1);
    final var voiding = voiding(2, target.getId());
    // Given Stored Voiding Statement
    write(method, voiding);
    lookup("voidedStatementId", target.getId(), 404);

    // When Target Arrives
    write(method, target);

    // Then Target Is Already Voided
    lookup("statementId", target.getId(), 404);

    assertEquals(
        target.getId().toString(),
        mapper
            .readTree(lookup("voidedStatementId", target.getId(), 200).body())
            .path("id")
            .asText());
    assertThat(ids(get(query().build().toUri())), contains(voiding.getId().toString()));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenPostingTargetAndVoidingStatementInEitherOrderThenTargetIsVoided(boolean targetFirst)
      throws Exception {
    final var target = statement(1);
    final var voiding = voiding(2, target.getId());

    // When Posting Target And Voiding Statement In Either Order
    store(targetFirst ? new Statement[] {target, voiding} : new Statement[] {voiding, target});

    // Then Target Is Voided
    lookup("statementId", target.getId(), 404);
    lookup("voidedStatementId", target.getId(), 200);
    lookup("statementId", voiding.getId(), 200);

    assertThat(ids(get(query().build().toUri())), contains(voiding.getId().toString()));
  }

  @ParameterizedTest
  @CsvSource({"PUT,false", "PUT,true", "POST,false", "POST,true"})
  void givenStoredTargetWhenWritingVoidingChainInEitherOrderThenVoidingStatementRemainsVisible(
      String method, boolean originalFirst) throws Exception {
    final var target = statement(1);
    final var original = voiding(2, target.getId());
    final var attempt = voiding(3, original.getId());
    // Given Stored Target
    write(method, target);

    // When Writing Voiding Chain In Either Order
    write(method, originalFirst ? original : attempt);
    write(method, originalFirst ? attempt : original);

    // Then Voiding Statement Remains Visible
    lookup("statementId", target.getId(), 404);
    lookup("voidedStatementId", target.getId(), 200);
    lookup("statementId", original.getId(), 200);
    lookup("voidedStatementId", original.getId(), 404);
    lookup("statementId", attempt.getId(), 200);

    assertThat(ids(get(query().build().toUri())), contains(statementId(3), statementId(2)));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenPostingVoidingChainInEitherOrderThenVoidingStatementRemainsVisible(boolean originalFirst)
      throws Exception {
    final var target = statement(1);
    final var original = voiding(2, target.getId());
    final var attempt = voiding(3, original.getId());

    // When Posting Voiding Chain In Either Order
    store(
        originalFirst
            ? new Statement[] {target, original, attempt}
            : new Statement[] {attempt, original, target});

    // Then Voiding Statement Remains Visible
    lookup("statementId", target.getId(), 404);
    lookup("voidedStatementId", target.getId(), 200);
    lookup("statementId", original.getId(), 200);
    lookup("voidedStatementId", original.getId(), 404);

    assertThat(ids(get(query().build().toUri())), contains(statementId(3), statementId(2)));
  }

  // Statement references

  @Test
  void givenFiltersOnDifferentNodesWhenFilteringThenOnlyChainsWithEveryMatchAreReturned()
      throws Exception {
    final var otherVerb = URI.create("https://example.com/verbs/confirmed");
    final var learner = Agent.builder().mbox(MBOX).build();
    final var target =
        statement(1)
            .withActor(Agent.builder().mbox("mailto:other@example.com").build())
            .withVerb(Verb.builder().id(otherVerb).build());
    final var middle = reference(2, target.getId(), VERB);
    final var outer = reference(3, middle.getId(), otherVerb).withActor(learner);
    final var sibling = reference(4, target.getId(), otherVerb).withActor(learner);
    final var last = reference(5, outer.getId(), VERB);
    store(target, middle, outer, sibling, last);

    final var firstPage = get(combinedQuery(query().queryParam("limit", 1)));
    final var secondPage = next(firstPage);

    assertThat(ids(firstPage), contains(statementId(5)));
    assertThat(ids(secondPage), contains(statementId(3)));
    assertEquals("", more(secondPage).toString());
  }

  @Test
  void givenStoredReferencesWhenTargetArrivesThenBothHopsMatchTheTargetsVerb() throws Exception {
    final var target = statement(1);
    final var otherVerb = URI.create("https://example.com/verbs/confirmed");
    final var middle = reference(2, target.getId(), otherVerb);
    store(middle, reference(3, middle.getId(), otherVerb));
    final var uri =
        UriComponentsBuilder.fromUri(endpoint()).queryParam("verb", VERB).build().toUri();
    final var before = get(uri);
    assertThat(ids(before), hasSize(0));
    assertEquals("", more(before).toString());

    clock.advance();
    store(target);

    assertThat(ids(get(uri)), contains(statementId(1), statementId(3), statementId(2)));
  }

  @ParameterizedTest
  @MethodSource("referenceTimeRanges")
  void givenReferencesToVoidedTargetWhenFilteringRecursivelyThenUsesReferenceStoredTimes(
      Integer since, Integer until, List<Integer> expected) throws Exception {
    // Given References To Voided Target
    final var targetTime = clock.advance();
    store(statement(1));
    clock.advance();
    final var otherVerb = URI.create("https://example.com/verbs/confirmed");
    // These references have none of the target's non-time fields themselves.
    store(reference(2, UUID.fromString(statementId(1)), otherVerb));
    clock.advance();
    store(reference(3, UUID.fromString(statementId(2)), otherVerb));
    clock.advance();
    store(voiding(4, UUID.fromString(statementId(1))));

    var query = query();
    if (since != null) {
      query.queryParam("since", targetTime.plusNanos(since));
      query.queryParam("until", targetTime.plusNanos(until));
    }

    // When Filtering Recursively
    final var result = get(combinedQuery(query));

    // Then Uses Reference Stored Times
    assertEquals(expected.stream().map(this::statementId).toList(), ids(result));
    if (since != null) {
      assertEquals(
          targetTime.plusNanos(until).toString(),
          result.path("statements").get(0).path("stored").asText());
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void givenReferencesAndVoidedTargetsWhenFollowingFilteredPagesThenReturnsVisibleMatchesInOrder(
      boolean ascending) throws Exception {
    // Given References And Voided Targets
    store(statement(1));
    clock.advance();
    final var target = UUID.fromString(statementId(1));
    store(voiding(2, target));
    clock.advance();
    final var references =
        IntStream.rangeClosed(10, 23)
            .mapToObj(n -> reference(n, target, URI.create("https://example.com/verbs/confirmed")))
            .toArray(Statement[]::new);
    store(references);
    clock.advance();
    // These voiding statements also match through the references they target.
    store(
        voiding(30, UUID.fromString(statementId(10))),
        voiding(31, UUID.fromString(statementId(15))),
        voiding(32, UUID.fromString(statementId(23))),
        statement(40).withVerb(Verb.builder().id(URI.create("https://example.com/other")).build()));
    final var expected = new ArrayList<String>();
    expected.add(statementId(2));
    IntStream.rangeClosed(10, 23)
        .filter(n -> n != 10 && n != 15 && n != 23)
        .mapToObj(this::statementId)
        .forEach(expected::add);
    expected.addAll(List.of(statementId(30), statementId(31), statementId(32)));
    final var ordered = ascending ? expected : expected.reversed();

    // When Following Filtered Pages
    var page =
        get(combinedQuery(query().queryParam("limit", "2").queryParam("ascending", ascending)));
    final var actual = new ArrayList<String>();
    while (true) {

      // Then Returns Visible Matches In Order
      assertEquals(
          ordered.subList(actual.size(), Math.min(actual.size() + 2, ordered.size())), ids(page));
      actual.addAll(ids(page));
      if (more(page).toString().isEmpty()) {
        break;
      }
      page = next(page);
    }
    assertEquals(ordered, actual);
  }

  @Test
  void givenMissingAndCyclicReferencesWhenFilteringStatementsThenTerminatesAndMatchesOwnFields()
      throws Exception {
    final var verb = URI.create("https://example.com/verbs/" + registration);
    final var first = reference(1, UUID.fromString(statementId(2)), verb);
    final var second =
        reference(2, first.getId(), URI.create("https://example.com/verbs/confirmed"));
    final var self = reference(3, UUID.fromString(statementId(3)), verb);
    final var missing = reference(4, UUID.randomUUID(), verb);
    // Given Missing And Cyclic References
    store(first, second, self, missing, voiding(5, UUID.fromString(statementId(5))));

    // When Filtering Statements
    final var result =
        get(UriComponentsBuilder.fromUri(endpoint()).queryParam("verb", verb).build().toUri());

    // Then Terminates And Matches Own Fields
    assertThat(
        ids(result), contains(statementId(4), statementId(3), statementId(2), statementId(1)));
    lookup("statementId", UUID.fromString(statementId(5)), 200);
    lookup("voidedStatementId", UUID.fromString(statementId(5)), 404);
  }

  @Test
  void givenContextReferenceWhenFilteringStatementsThenDoesNotInheritTargetFields()
      throws Exception {
    final var target = statement(1);
    final var contextReference =
        statement(2)
            .withVerb(Verb.builder().id(URI.create("https://example.com/verbs/confirmed")).build())
            .withContext(
                Context.builder()
                    .registration(registration)
                    .statement(StatementReference.builder().id(target.getId()).build())
                    .build());
    // Given Context Reference
    store(target, contextReference);

    // When Filtering Statements
    // Then Does Not Inherit Target Fields
    assertThat(ids(get(combinedQuery(query()))), contains(statementId(1)));
  }

  @Test
  void givenStoredStatementWhenPostingInvalidVoidingBatchThenRejectsWithoutVoidingTarget()
      throws Exception {
    final var target = statement(1);
    // Given Stored Statement
    store(target);
    final var invalid =
        statement(3)
            .withVerb(
                Verb.builder().id(URI.create("http://adlnet.gov/expapi/verbs/voided")).build());
    final var request =
        HttpRequest.newBuilder(endpoint())
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
            .header("X-Experience-API-Version", "1.0.3")
            .header("Content-Type", "application/json")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    mapper.writeValueAsString(List.of(voiding(2, target.getId()), invalid))))
            .build();
    try (var client = HttpClient.newHttpClient()) {

      // When Posting Invalid Voiding Batch
      final var response = client.send(request, HttpResponse.BodyHandlers.ofString());

      // Then Rejects Without Voiding Target
      assertEquals(400, response.statusCode(), response.body());
    }

    lookup("statementId", target.getId(), 200);
    lookup("voidedStatementId", target.getId(), 404);
    lookup("statementId", UUID.fromString(statementId(2)), 404);
  }

  @Test
  void givenReferenceChainWhenGettingReferenceByIdThenReturnsReferenceWithoutExpandingTarget()
      throws Exception {
    var otherVerb = URI.create("https://example.com/verbs/confirmed");
    // Given Reference Chain
    store(statement(1));
    store(reference(2, UUID.fromString(statementId(1)), otherVerb));
    store(reference(3, UUID.fromString(statementId(2)), otherVerb));
    store(voiding(4, UUID.fromString(statementId(1))));

    // When Getting Reference By Id
    var response = lookup("statementId", UUID.fromString(statementId(3)), 200);

    // Then Returns Reference Without Expanding Target
    assertEquals(
        statementId(2), mapper.readTree(response.body()).path("object").path("id").asText());
  }

  // Fixtures and requests

  private static Stream<Arguments> referenceTimeRanges() {
    return Stream.of(
        Arguments.of(1, 2, List.of(3)),
        Arguments.of(0, 1, List.of(2)),
        Arguments.of(null, null, List.of(4, 3, 2)));
  }

  private static Stream<Arguments> agentQueries() {
    return Stream.of(
        Arguments.of("{\"mbox\":\"" + MBOX + "\"}", List.of(42, 41)),
        Arguments.of(
            "{\"objectType\":\"Group\",\"mbox\":\"mailto:team@example.com\"}", List.of(42)),
        Arguments.of(
            "{\"account\":{\"homePage\":\"https://example.com/accounts\",\"name\":\"team+learner\"}}",
            List.of(42)));
  }

  private Statement reference(int number, UUID target, URI verb) {
    return statement(number)
        .withActor(Agent.builder().mbox("mailto:reviewer@example.com").build())
        .withVerb(Verb.builder().id(verb).build())
        .withObject(StatementReference.builder().id(target).build())
        .withContext(null);
  }

  private Statement voiding(int number, UUID target) {
    return reference(number, target, URI.create("http://adlnet.gov/expapi/verbs/voided"));
  }

  private UUID write(String method, Statement statement) throws Exception {
    final var uri =
        method.equals("PUT")
            ? UriComponentsBuilder.fromUri(endpoint())
                .queryParam("statementId", statement.getId())
                .build()
                .toUri()
            : endpoint();
    final var request =
        HttpRequest.newBuilder(uri)
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
            .header("X-Experience-API-Version", "1.0.3")
            .header("Content-Type", "application/json")
            .method(
                method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(statement)))
            .build();
    try (var client = HttpClient.newHttpClient()) {
      final var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(method.equals("PUT") ? 204 : 200, response.statusCode(), response.body());
      assertTrue(response.headers().firstValue(CONSISTENT_THROUGH).isPresent());
      return method.equals("PUT")
          ? statement.getId()
          : UUID.fromString(mapper.readTree(response.body()).get(0).asText());
    }
  }

  private HttpResponse<String> lookup(String parameter, UUID id, int status) throws Exception {
    final var uri =
        UriComponentsBuilder.fromUri(endpoint()).queryParam(parameter, id).build().toUri();
    try (var client = HttpClient.newHttpClient()) {
      final var response =
          client.send(
              HttpRequest.newBuilder(uri)
                  .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
                  .header("X-Experience-API-Version", "1.0.3")
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertEquals(status, response.statusCode(), response.body());
      assertTrue(response.headers().firstValue(CONSISTENT_THROUGH).isPresent());
      return response;
    }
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
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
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
    final var request =
        HttpRequest.newBuilder(uri)
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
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

    private static final Instant START = Instant.parse("2026-01-01T12:34:56.123456789Z");
    private final AtomicReference<Instant> time = new AtomicReference<>(START);
    private final HotSwappableTargetSource consistency =
        new HotSwappableTargetSource(new StatementConsistency(withZone(ZoneOffset.UTC)));

    @Bean
    @Primary
    StatementConsistency testStatementConsistency() {
      final var proxy = new ProxyFactory();
      proxy.setTargetSource(consistency);
      proxy.setProxyTargetClass(true);
      return (StatementConsistency) proxy.getProxy();
    }

    void reset() {
      time.set(START);
      // Keep the injected bean while replacing its real tracker for each scenario.
      consistency.swap(new StatementConsistency(withZone(ZoneOffset.UTC)));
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
