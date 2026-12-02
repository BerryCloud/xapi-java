/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Statement;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** HTTP integration tests for the Agents and Activities Resources. */
@Import(TestBasicAuthentication.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentAndActivityResourcesIntegrationTest {

  private static final String ACTIVITY = "https://example.com/activities/café?x=a+b&y=%2F";
  private static final String AGENT = "{\"mbox\":\"mailto:learner@example.com\"}";

  @LocalServerPort private int port;
  @Autowired private StatementRepository repository;
  @Autowired private StatementService statements;
  @Autowired private PlatformTransactionManager transactions;

  @Autowired
  @Qualifier("xapiJsonMapper")
  private ObjectMapper mapper;

  @BeforeEach
  void clearStatements() {
    repository.deleteAll();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"mbox\":\"mailto:unknown@example.com\"}",
        "{\"mbox_sha1sum\":\"e0e33664cba39a5e44afbbad301fdb9f4fc91e96\"}",
        "{\"openid\":\"https://example.com/unknown\"}",
        "{\"account\":{\"homePage\":\"https://example.com\",\"name\":\"unknown\"}}"
      })
  void knownAndUnknownAgentsUseArrayValuedPersonProperties(String identity) throws Exception {
    var agent = (ObjectNode) mapper.readTree(identity);
    agent.put("name", "Requested name");
    var expected = mapper.createObjectNode().put("objectType", "Person");
    agent.properties().forEach(entry -> expected.putArray(entry.getKey()).add(entry.getValue()));
    URI uri = resourceUri("agents", "agent", agent.toString());

    var unknown = send("GET", uri);
    assertEquals(200, unknown.statusCode());
    assertEquals(expected, mapper.readTree(unknown.body()));

    store(statement(agent.toString(), minimalActivity()));
    var known = send("GET", uri);
    assertEquals(200, known.statusCode());
    assertEquals(expected, mapper.readTree(known.body()));

    agent.put("name", "Observed name");
    store(statement(agent.toString(), minimalActivity()));
    expected.withArray("name").add("Observed name");
    assertEquals(expected, getJson(uri));
  }

  @Test
  void agentIdentityIgnoresNamesObjectTypeAndPropertyOrderAndDeduplicatesNames() throws Exception {
    store(
        statement(
            "{\"name\":\"Original\",\"mbox\":\"mailto:learner@example.com\"}", minimalActivity()));
    store(
        statement(
            "{\"mbox\":\"mailto:learner@example.com\",\"objectType\":\"Agent\",\"name\":\"Later\"}",
            minimalActivity()));
    store(
        statement(
            "{\"name\":\"Original\",\"mbox\":\"mailto:learner@example.com\"}", minimalActivity()));
    store(
        statement(
            "{\"name\":\"Unrelated\",\"mbox\":\"mailto:other@example.com\"}", minimalActivity()));
    var query =
        "{\"objectType\":\"Agent\",\"name\":\"Later\",\"mbox\":\"mailto:learner@example.com\"}";

    var person = getJson(resourceUri("agents", "agent", query));
    assertThat(names(person), containsInAnyOrder("Original", "Later"));
    assertEquals(mapper.readTree("[\"mailto:learner@example.com\"]"), person.get("mbox"));

    var renamed = getJson(resourceUri("agents", "agent", query.replace("Later", "Requested")));
    assertThat(names(renamed), containsInAnyOrder("Requested", "Original", "Later"));
  }

  @Test
  void accountIdentityUsesBothFieldsAndExcludesGroupNames() throws Exception {
    var agent =
        "{\"name\":\"Learner\",\"account\":{\"homePage\":\"https://example.com\",\"name\":\"one\"}}";
    store(statement(agent, minimalActivity()));
    store(
        statement(
            agent
                .replace("Learner", "Other homepage")
                .replace("https://example.com", "https://other.example.com"),
            minimalActivity()));
    store(
        statement(
            agent.replace("Learner", "Other account").replace("\"one\"", "\"two\""),
            minimalActivity()));
    store(
        statement(
            agent.replace(
                "\"name\":\"Learner\"", "\"objectType\":\"Group\",\"name\":\"Group name\""),
            minimalActivity()));

    var query = "{\"account\":{\"name\":\"one\",\"homePage\":\"https://example.com\"}}";
    assertThat(
        names(getJson(resourceUri("agents", "agent", query))), containsInAnyOrder("Learner"));
  }

  @Test
  void collectsAgentsAndActivitiesInGroupsContextAndSubStatements() throws Exception {
    var document =
        statement(
            "{\"objectType\":\"Group\",\"member\":[{\"name\":\"Member\",\"mbox\":\"mailto:learner@example.com\"}]}",
            """
        {"objectType":"SubStatement","actor":{"name":"Nested","mbox":"mailto:learner@example.com"},
         "verb":{"id":"https://example.com/verb"},
         "object":{"id":"https://example.com/nested","definition":{"name":{"en":"Nested activity"}}}}
        """);
    var context = mapper.createObjectNode();
    context.set(
        "instructor",
        mapper.readTree("{\"name\":\"Instructor\",\"mbox\":\"mailto:learner@example.com\"}"));
    context.set(
        "contextActivities",
        mapper.readTree(
            "{\"parent\":[{\"id\":\"https://example.com/parent\",\"definition\":{\"description\":{\"en\":\"Parent activity\"}}}]}"));
    document.set("context", context);
    store(document);

    assertThat(
        names(getJson(resourceUri("agents", "agent", AGENT))),
        containsInAnyOrder("Member", "Nested", "Instructor"));
    assertEquals(
        "Nested activity",
        getJson(resourceUri("activities", "activityId", "https://example.com/nested"))
            .at("/definition/name/en")
            .asText());
    assertEquals(
        "Parent activity",
        getJson(resourceUri("activities", "activityId", "https://example.com/parent"))
            .at("/definition/description/en")
            .asText());
  }

  @Test
  void activityDefinitionsMergeLanguagesAcrossPutAndPostWithoutChangingStatements()
      throws Exception {
    var english =
        statement(
            AGENT,
            """
        {"id":"%s","definition":{"name":{"en":"English name"},
         "description":{"en":"English description"},"type":"https://example.com/type"}}
        """
                .formatted(ACTIVITY));
    store(english);
    var firstRead = getJson(statementUri(english));
    var french =
        statement(
            AGENT,
            """
        {"id":"%s","definition":{"name":{"fr":"Nom français"},
         "description":{"fr":"Description française"}}}
        """
                .formatted(ACTIVITY));
    post(mapper.writeValueAsString(List.of(french, statement(AGENT, minimalActivity()))), 200);

    var activity = getJson(resourceUri("activities", "activityId", ACTIVITY));
    assertEquals("Activity", activity.path("objectType").asText());
    assertEquals(ACTIVITY, activity.path("id").asText());
    assertEquals(
        mapper.readTree("{\"en\":\"English name\",\"fr\":\"Nom français\"}"),
        activity.at("/definition/name"));
    assertEquals(
        mapper.readTree("{\"en\":\"English description\",\"fr\":\"Description française\"}"),
        activity.at("/definition/description"));
    assertEquals("https://example.com/type", activity.at("/definition/type").asText());
    assertEquals(firstRead, getJson(statementUri(english)));
    assertEquals(french.get("object"), getJson(statementUri(french)).get("object"));

    var update =
        statement(
            AGENT, "{\"id\":\"" + ACTIVITY + "\",\"definition\":{\"name\":{\"en\":\"Updated\"}}}");
    store(update);
    var updated = getJson(resourceUri("activities", "activityId", ACTIVITY));
    assertEquals("Updated", updated.at("/definition/name/en").asText());
    assertEquals("Nom français", updated.at("/definition/name/fr").asText());
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://example.com/unknown", "urn:example:unknown"})
  void unknownActivitiesAndActivitiesWithoutDefinitionsReturnTheRequestedId(String id)
      throws Exception {
    URI uri = resourceUri("activities", "activityId", id);
    assertMinimalActivity(id, getJson(uri));
    store(statement(AGENT, "{\"id\":\"" + id + "\"}"));
    assertMinimalActivity(id, getJson(uri));
  }

  @Test
  void rolledBackAndInvalidStatementWritesDoNotContributeResourceMetadata() throws Exception {
    var document =
        statement(
            "{\"name\":\"Rolled back\",\"mbox\":\"mailto:learner@example.com\"}",
            "{\"id\":\"" + ACTIVITY + "\",\"definition\":{\"name\":{\"en\":\"Rolled back\"}}}");
    var statement = mapper.treeToValue(document, Statement.class);
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            transaction -> {
              statements.processStatement(
                  statement.getId(), statement, TestBasicAuthentication.AUTHORITY);
              transaction.setRollbackOnly();
            });
    var invalid = statement(AGENT, minimalActivity());
    invalid.remove("verb");
    post(mapper.writeValueAsString(List.of(document, invalid)), 400);

    assertFalse(getJson(resourceUri("agents", "agent", AGENT)).has("name"));
    assertMinimalActivity(ACTIVITY, getJson(resourceUri("activities", "activityId", ACTIVITY)));
  }

  @ParameterizedTest
  @CsvSource({"agents,agent", "activities,activityId"})
  void headMatchesGetStatusAndHeadersForKnownAndUnknownResources(String resource, String parameter)
      throws Exception {
    URI uri = resourceUri(resource, parameter, resource.equals("agents") ? AGENT : ACTIVITY);
    assertHeadMatches(uri);
    store(
        statement(
            AGENT,
            "{\"id\":\"" + ACTIVITY + "\",\"definition\":{\"name\":{\"en\":\"Activity\"}}}"));
    assertHeadMatches(uri);
  }

  @ParameterizedTest
  @CsvSource({"agents,agent", "activities,activityId"})
  void rejectsDuplicateUnknownAndIncorrectlyCapitalisedParameters(String resource, String parameter)
      throws Exception {
    var value = resource.equals("agents") ? AGENT : ACTIVITY;
    var uri = resourceUri(resource, parameter, value);
    assertBadRequest(URI.create(uri + "&" + uri.getRawQuery()));
    assertBadRequest(URI.create(uri + "&unknown=value"));
    assertBadRequest(resourceUri(resource, parameter.toUpperCase(java.util.Locale.ROOT), value));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "null",
        "{}",
        "[]",
        "not json",
        "{} {}",
        "{\"name\":\"No identifier\"}",
        "{\"mbox\":\"not-an-email\"}",
        "{\"mbox\":[\"mailto:test@example.com\"]}",
        "{\"mbox\":\"mailto:test@example.com\",\"openid\":\"https://example.com/user\"}",
        "{\"objectType\":\"Group\",\"mbox\":\"mailto:test@example.com\"}",
        "{\"objectType\":\"Person\",\"mbox\":\"mailto:test@example.com\"}",
        "{\"account\":{\"name\":\"incomplete\"}}",
        "{\"account\":{\"homePage\":\"https://example.com\"}}",
        "{\"openid\":\"relative\"}"
      })
  void invalidAgentParametersReturn400ForGetAndHead(String agent) throws Exception {
    assertBadRequest(resourceUri("agents", "agent", agent));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"", "relative", "/relative", "https://invalid iri", "[]", "{}", "42", ":bad"})
  void invalidActivityParametersReturn400ForGetAndHead(String id) throws Exception {
    assertBadRequest(resourceUri("activities", "activityId", id));
  }

  @ParameterizedTest
  @ValueSource(strings = {"agents", "activities"})
  void missingParametersReturn400ForGetAndHead(String resource) throws Exception {
    assertBadRequest(URI.create(base() + "/xapi/" + resource));
  }

  private void assertBadRequest(URI uri) throws Exception {
    assertEquals(400, send("GET", uri).statusCode());
    var head = send("HEAD", uri);
    assertEquals(400, head.statusCode());
    assertEquals(0, head.body().length);
    assertEquals("1.0.3", head.headers().firstValue("X-Experience-API-Version").orElseThrow());
  }

  private void assertHeadMatches(URI uri) throws Exception {
    var get = send("GET", uri);
    var head = send("HEAD", uri);
    assertEquals(200, get.statusCode());
    assertEquals(get.statusCode(), head.statusCode());
    assertEquals(0, head.body().length);
    for (String header : List.of("Content-Type", "Content-Length", "X-Experience-API-Version")) {
      assertTrue(get.headers().firstValue(header).isPresent());
      assertEquals(get.headers().allValues(header), head.headers().allValues(header));
    }
  }

  private void assertMinimalActivity(String id, JsonNode activity) {
    assertEquals(mapper.createObjectNode().put("objectType", "Activity").put("id", id), activity);
  }

  private List<String> names(JsonNode person) {
    return person.path("name").valueStream().map(JsonNode::asText).toList();
  }

  private String minimalActivity() {
    return "{\"id\":\"" + ACTIVITY + "\"}";
  }

  private ObjectNode statement(String actor, String object) {
    return (ObjectNode)
        mapper.readTree(
            "{\"id\":\""
                + UUID.randomUUID()
                + "\",\"actor\":"
                + actor
                + ",\"verb\":{\"id\":\"https://example.com/verb\"},\"object\":"
                + object
                + "}");
  }

  private void store(ObjectNode statement) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var request =
          HttpRequest.newBuilder(statementUri(statement))
              .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
              .header("X-Experience-API-Version", "1.0.3")
              .header("Content-Type", "application/json")
              .PUT(HttpRequest.BodyPublishers.ofString(statement.toString()))
              .build();
      assertEquals(204, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
    }
  }

  private void post(String document, int expectedStatus) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var request =
          HttpRequest.newBuilder(URI.create(base() + "/xapi/statements"))
              .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
              .header("X-Experience-API-Version", "1.0.3")
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(document))
              .build();
      assertEquals(
          expectedStatus,
          client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
    }
  }

  private URI statementUri(ObjectNode statement) {
    return resourceUri("statements", "statementId", statement.path("id").asText());
  }

  private JsonNode getJson(URI uri) throws Exception {
    var response = send("GET", uri);
    assertEquals(200, response.statusCode());
    return mapper.readTree(response.body());
  }

  private HttpResponse<byte[]> send(String method, URI uri) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      return client.send(
          HttpRequest.newBuilder(uri)
              .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
              .header("X-Experience-API-Version", "1.0.3")
              .method(method, HttpRequest.BodyPublishers.noBody())
              .build(),
          HttpResponse.BodyHandlers.ofByteArray());
    }
  }

  private URI resourceUri(String resource, String parameter, String value) {
    return URI.create(
        base()
            + "/xapi/"
            + resource
            + "?"
            + parameter
            + "="
            + URLEncoder.encode(value, StandardCharsets.UTF_8));
  }

  private String base() {
    return "http://127.0.0.1:" + port;
  }
}
