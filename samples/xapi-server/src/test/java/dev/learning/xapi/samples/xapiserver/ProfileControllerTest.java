/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** HTTP integration tests for both Profile Resources using the sample's H2 database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class ProfileControllerTest {

  private static final String ACTIVITY = "https://example.com/new-activity";
  private static final String AGENT = "{\"mbox\":\"mailto:new-learner@example.com\"}";
  private static final String PROFILE_ID = "preferences";
  private static final String ORIGINAL = "{\"original\":true}";

  @Autowired private MockMvc mvc;
  @Autowired private StateRepository repository;
  @LocalServerPort private int port;

  @BeforeEach
  void clearDocuments() {
    repository.deleteAll();
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void putRoundTripsBinaryBytesAndHeadSharesGetMetadata(Resource resource) throws Exception {
    byte[] bytes = {0, -1, 42, 13, 10};
    String mediaType = "application/x-profile;purpose=example;charset=UTF-8";
    mvc.perform(
            resource
                .document(HttpMethod.PUT)
                .header(HttpHeaders.IF_NONE_MATCH, "*")
                .contentType(mediaType)
                .content(bytes))
        .andExpect(status().isNoContent());

    var get =
        mvc.perform(resource.document(HttpMethod.GET))
            .andExpect(status().isOk())
            .andExpect(content().bytes(bytes))
            .andExpect(content().contentType(mediaType))
            .andExpect(header().string(HttpHeaders.ETAG, matchesPattern("\"[0-9a-f]{40}\"")))
            .andExpect(header().exists(HttpHeaders.LAST_MODIFIED))
            .andReturn()
            .getResponse();
    mvc.perform(resource.document(HttpMethod.HEAD))
        .andExpect(status().isOk())
        .andExpect(content().bytes(new byte[0]))
        .andExpect(content().contentType(mediaType))
        .andExpect(header().string(HttpHeaders.ETAG, get.getHeader(HttpHeaders.ETAG)))
        .andExpect(
            header().string(HttpHeaders.LAST_MODIFIED, get.getHeader(HttpHeaders.LAST_MODIFIED)));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void putPreservesFormAndMultipartDocumentsOverHttp(Resource resource) throws Exception {
    var documents =
        Map.of(
            MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            "item=some%20value&item=another+value",
            "multipart/form-data;boundary=profile-test",
            "--profile-test\r\nContent-Disposition: form-data; name=\"item\"\r\n\r\nvalue\r\n--profile-test--\r\n");
    try (var client = HttpClient.newHttpClient()) {
      for (var document : documents.entrySet()) {
        String type = document.getKey();
        byte[] contents = document.getValue().getBytes(StandardCharsets.UTF_8);
        var uri =
            URI.create(
                "http://127.0.0.1:"
                    + port
                    + resource.path
                    + "?"
                    + resource.parameter
                    + "="
                    + URLEncoder.encode(resource.scope, StandardCharsets.UTF_8)
                    + "&profileId="
                    + URLEncoder.encode(type, StandardCharsets.UTF_8));
        var put =
            HttpRequest.newBuilder(uri)
                .header(HttpHeaders.IF_NONE_MATCH, "*")
                .header(HttpHeaders.CONTENT_TYPE, type)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(contents))
                .build();
        assertEquals(204, client.send(put, HttpResponse.BodyHandlers.discarding()).statusCode());
        var get =
            client.send(
                HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, get.statusCode());
        assertEquals(type, get.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow());
        assertArrayEquals(contents, get.body());
      }
    }
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void postCreatesAndShallowMergesJsonObjects(Resource resource) throws Exception {
    postJson(
        resource.document(HttpMethod.POST),
        """
        {"keep":true,"nested":{"old":1},"replace":1}
        """);
    postJson(
        resource.document(HttpMethod.POST),
        """
        {"nested":{"new":2},"replace":null,"add":[1,2]}
        """);
    mvc.perform(resource.document(HttpMethod.GET))
        .andExpect(
            content()
                .json(
                    """
            {"keep":true,"nested":{"new":2},"replace":null,"add":[1,2]}
            """,
                    JsonCompareMode.STRICT));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void postCanCreateBinaryDocumentButCannotMergeIt(Resource resource) throws Exception {
    byte[] bytes = {0, -1, 42};
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(bytes))
        .andExpect(status().isNoContent());
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET))
        .andExpect(content().bytes(bytes))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_OCTET_STREAM));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void invalidJsonMergesLeaveBothContentsAndMetadataIntact(Resource resource) throws Exception {
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{} []"))
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET)).andExpect(status().isNotFound());
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    var before = mvc.perform(resource.document(HttpMethod.GET)).andReturn().getResponse();
    for (String invalid : List.of("[]", "null", "42", "{", "{} {}")) {
      mvc.perform(
              resource
                  .document(HttpMethod.POST)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(invalid))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(resource.document(HttpMethod.POST).contentType(MediaType.TEXT_PLAIN).content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET))
        .andExpect(content().string(ORIGINAL))
        .andExpect(header().string(HttpHeaders.ETAG, before.getHeader(HttpHeaders.ETAG)))
        .andExpect(
            header()
                .string(HttpHeaders.LAST_MODIFIED, before.getHeader(HttpHeaders.LAST_MODIFIED)));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void listingsUseExclusiveSinceAndLatestMatchingModificationTime(Resource resource)
      throws Exception {
    postJson(resource.document(HttpMethod.POST), "{}");
    postJson(resource.scoped(HttpMethod.POST).param("profileId", "older"), "{}");
    Instant older = Instant.parse("2026-01-01T12:00:00Z");
    Instant newer = older.plusSeconds(1);
    for (StateEntity document : repository.findAll()) {
      document.setUpdated(document.getId().getStateId().equals("older") ? older : newer);
      repository.saveAndFlush(document);
    }
    mvc.perform(resource.scoped(HttpMethod.GET))
        .andExpect(content().json("[\"older\",\"preferences\"]"));
    var filtered =
        mvc.perform(resource.scoped(HttpMethod.GET).param("since", older.toString()))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(content().json("[\"preferences\"]"))
            .andExpect(header().dateValue(HttpHeaders.LAST_MODIFIED, newer.toEpochMilli()))
            .andExpect(header().string(HttpHeaders.ETAG, matchesPattern("\"[0-9a-f]{40}\"")))
            .andReturn()
            .getResponse();
    mvc.perform(resource.scoped(HttpMethod.HEAD).param("since", older.toString()))
        .andExpect(status().isOk())
        .andExpect(content().bytes(new byte[0]))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.ETAG, filtered.getHeader(HttpHeaders.ETAG)))
        .andExpect(header().dateValue(HttpHeaders.LAST_MODIFIED, newer.toEpochMilli()));
    mvc.perform(resource.scoped(HttpMethod.GET).param("since", newer.minusNanos(1).toString()))
        .andExpect(content().json("[\"preferences\"]"));
    mvc.perform(resource.scoped(HttpMethod.GET).param("since", newer.toString()))
        .andExpect(content().json("[]"))
        .andExpect(header().doesNotExist(HttpHeaders.LAST_MODIFIED));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void writesRequireProfileIdAndSinceIsOnlyForListings(Resource resource) throws Exception {
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.POST, HttpMethod.DELETE)) {
      mvc.perform(resource.scoped(method).contentType(MediaType.APPLICATION_JSON).content("{}"))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(resource.scoped(HttpMethod.GET).param("since", "bad timestamp"))
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.HEAD).param("since", "2026-01-01T00:00:00Z"))
        .andExpect(status().isBadRequest());
    mvc.perform(resource.scoped(HttpMethod.GET).param("ProfileId", PROFILE_ID))
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET)).andExpect(content().string(ORIGINAL));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void putDistinguishesMissingPreconditionsFromFailedPreconditions(Resource resource)
      throws Exception {
    mvc.perform(resource.document(HttpMethod.PUT).content("unconditional"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            resource.document(HttpMethod.PUT).header(HttpHeaders.IF_MATCH, "*").content("match"))
        .andExpect(status().isPreconditionFailed());
    mvc.perform(resource.document(HttpMethod.HEAD)).andExpect(status().isNotFound());

    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    String etag = etag(resource);
    mvc.perform(resource.document(HttpMethod.PUT).content("unconditional"))
        .andExpect(status().isConflict())
        .andExpect(
            jsonPath(
                "$.detail",
                allOf(containsString("GET"), containsString("ETag"), containsString("If-Match"))));
    mvc.perform(
            resource
                .document(HttpMethod.PUT)
                .header(HttpHeaders.IF_NONE_MATCH, "*")
                .content("duplicate"))
        .andExpect(status().isPreconditionFailed());
    for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.POST, HttpMethod.DELETE)) {
      mvc.perform(
              resource
                  .document(method)
                  .header(HttpHeaders.IF_MATCH, "\"stale\"")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{}"))
          .andExpect(status().isPreconditionFailed());
    }
    mvc.perform(resource.document(HttpMethod.GET))
        .andExpect(content().string(ORIGINAL))
        .andExpect(header().string(HttpHeaders.ETAG, etag));

    mvc.perform(
            resource
                .document(HttpMethod.PUT)
                .header(HttpHeaders.IF_MATCH, "\"other\"", etag)
                .contentType(MediaType.TEXT_PLAIN)
                .content("replacement"))
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET))
        .andExpect(content().string("replacement"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
    mvc.perform(resource.document(HttpMethod.DELETE).header(HttpHeaders.IF_MATCH, etag(resource)))
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.DELETE)).andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET)).andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void concurrentConditionalCreatesAndReplacementsAllowOnlyOneWinner(Resource resource)
      throws Exception {
    assertOneConcurrentWriteWins(resource, HttpHeaders.IF_NONE_MATCH, "*", "create");
    assertOneConcurrentWriteWins(resource, HttpHeaders.IF_MATCH, etag(resource), "replace");
  }

  @Test
  void documentsAreIsolatedByScopeAndResource() throws Exception {
    postJson(Resource.ACTIVITY.document(HttpMethod.POST), "{\"activity\":true}");
    postJson(Resource.AGENT.document(HttpMethod.POST), "{\"agent\":true}");
    String stateEndpoint = "/xapi/activities/state";
    postJson(
        request(HttpMethod.POST, stateEndpoint)
            .param("activityId", ACTIVITY)
            .param("agent", AGENT)
            .param("stateId", PROFILE_ID),
        "{\"state\":true}");
    mvc.perform(Resource.ACTIVITY.document(HttpMethod.GET))
        .andExpect(content().json("{\"activity\":true}"));
    mvc.perform(Resource.AGENT.document(HttpMethod.GET))
        .andExpect(content().json("{\"agent\":true}"));
    for (Resource resource : Resource.values()) {
      String otherScope =
          resource == Resource.ACTIVITY
              ? "urn:example:other"
              : "{\"mbox\":\"mailto:other@example.com\"}";
      mvc.perform(resource.scoped(HttpMethod.GET, otherScope)).andExpect(content().json("[]"));
      mvc.perform(resource.scoped(HttpMethod.GET, otherScope).param("profileId", PROFILE_ID))
          .andExpect(status().isNotFound());
      mvc.perform(resource.document(HttpMethod.DELETE)).andExpect(status().isNoContent());
    }
    mvc.perform(
            get(stateEndpoint)
                .param("activityId", ACTIVITY)
                .param("agent", AGENT)
                .param("stateId", PROFILE_ID))
        .andExpect(content().json("{\"state\":true}"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      textBlock =
          """
      {"mbox":"mailto:new-learner@example.com"};{"name":"New name","objectType":"Agent","mbox":"mailto:new-learner@example.com"}
      {"mbox_sha1sum":"d01b1ad5dd1b2182d44ea08e634e124b1cf4a6d4"};{"mbox_sha1sum":"d01b1ad5dd1b2182d44ea08e634e124b1cf4a6d4","name":"New name"}
      {"openid":"https://example.com/user"};{"openid":"https://example.com/user","name":"New name"}
      {"account":{"homePage":"https://example.com","name":"user"}};{"name":"New name","account":{"name":"user","homePage":"https://example.com"}}
      """)
  void agentProfilesUseOnlyTheInverseFunctionalIdentifier(String agent, String sameAgent)
      throws Exception {
    postJson(
        Resource.AGENT.scoped(HttpMethod.POST, agent).param("profileId", PROFILE_ID), ORIGINAL);
    mvc.perform(Resource.AGENT.scoped(HttpMethod.GET, sameAgent).param("profileId", PROFILE_ID))
        .andExpect(status().isOk())
        .andExpect(content().string(ORIGINAL));
  }

  @Test
  void invalidScopeParametersAreRejectedForEveryMethod() throws Exception {
    for (HttpMethod method :
        List.of(
            HttpMethod.GET, HttpMethod.HEAD, HttpMethod.PUT, HttpMethod.POST, HttpMethod.DELETE)) {
      mvc.perform(Resource.ACTIVITY.scoped(method, "relative").param("profileId", PROFILE_ID))
          .andExpect(status().isBadRequest());
      for (String invalidAgent :
          List.of(
              "{}",
              "null",
              "{",
              "{\"objectType\":\"Group\",\"mbox\":\"mailto:a@example.com\"}",
              "{\"mbox\":\"mailto:a@example.com\",\"openid\":\"https://example.com\"}")) {
        mvc.perform(Resource.AGENT.scoped(method, invalidAgent).param("profileId", PROFILE_ID))
            .andExpect(status().isBadRequest());
      }
      for (Resource resource : Resource.values()) {
        mvc.perform(request(method, resource.path).param("profileId", PROFILE_ID))
            .andExpect(status().isBadRequest());
      }
    }
  }

  private void postJson(MockHttpServletRequestBuilder request, String json) throws Exception {
    mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isNoContent());
  }

  private String etag(Resource resource) throws Exception {
    return mvc.perform(resource.document(HttpMethod.GET))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getHeader(HttpHeaders.ETAG);
  }

  private void assertOneConcurrentWriteWins(
      Resource resource, String header, String value, String operation) throws Exception {
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    String firstBody = operation + " first";
    String secondBody = operation + " second";
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var requests =
          List.of(
              executor.submit(
                  () -> concurrentPut(resource, header, value, firstBody, ready, start)),
              executor.submit(
                  () -> concurrentPut(resource, header, value, secondBody, ready, start)));
      try {
        assertTrue(ready.await(5, TimeUnit.SECONDS));
      } finally {
        start.countDown();
      }
      int first = requests.getFirst().get(10, TimeUnit.SECONDS);
      int second = requests.getLast().get(10, TimeUnit.SECONDS);
      assertEquals(List.of(204, 412), List.of(first, second).stream().sorted().toList());
      mvc.perform(resource.document(HttpMethod.GET))
          .andExpect(content().string(first == 204 ? firstBody : secondBody));
    }
  }

  private int concurrentPut(
      Resource resource,
      String header,
      String value,
      String body,
      CountDownLatch ready,
      CountDownLatch start)
      throws Exception {
    ready.countDown();
    start.await();
    return mvc.perform(resource.document(HttpMethod.PUT).header(header, value).content(body))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  private enum Resource {
    ACTIVITY("/xapi/activities/profile", "activityId", ProfileControllerTest.ACTIVITY),
    AGENT("/xapi/agents/profile", "agent", ProfileControllerTest.AGENT);

    private final String path;
    private final String parameter;
    private final String scope;

    Resource(String path, String parameter, String scope) {
      this.path = path;
      this.parameter = parameter;
      this.scope = scope;
    }

    MockHttpServletRequestBuilder scoped(HttpMethod method, String value) {
      return request(method, path).param(parameter, value);
    }

    MockHttpServletRequestBuilder scoped(HttpMethod method) {
      return scoped(method, scope);
    }

    MockHttpServletRequestBuilder document(HttpMethod method) {
      return scoped(method).param("profileId", PROFILE_ID);
    }
  }
}
