/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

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

import dev.learning.xapi.samples.xapiserver.TestBasicAuthentication;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** HTTP integration tests for both Profile Resources using the sample's H2 database. */
@Import(TestBasicAuthentication.class)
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

  // Document contents

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenPuttingBinaryProfileThenGetAndHeadPreserveBytesAndMetadata(Resource resource)
      throws Exception {
    byte[] bytes = {0, -1, 42, 13, 10};
    String mediaType = "application/x-profile;purpose=example;charset=UTF-8";

    // When Putting Binary Profile
    mvc.perform(
            resource
                .document(HttpMethod.PUT)
                .header(HttpHeaders.IF_NONE_MATCH, "*")
                .contentType(mediaType)
                .content(bytes))

        // Then Get And Head Preserve Bytes And Metadata
        .andExpect(status().isNoContent());

    var get =
        mvc.perform(resource.document(HttpMethod.GET))
            // Then Get And Head Preserve Bytes And Metadata
            .andExpect(status().isOk())
            .andExpect(content().bytes(bytes))
            .andExpect(content().contentType(mediaType))
            .andExpect(header().string(HttpHeaders.ETAG, matchesPattern("\"[0-9a-f]{40}\"")))
            .andExpect(header().exists(HttpHeaders.LAST_MODIFIED))
            .andReturn()
            .getResponse();
    mvc.perform(resource.document(HttpMethod.HEAD))
        // Then Get And Head Preserve Bytes And Metadata
        .andExpect(status().isOk())
        .andExpect(content().bytes(new byte[0]))
        .andExpect(content().contentType(mediaType))
        .andExpect(header().string(HttpHeaders.ETAG, get.getHeader(HttpHeaders.ETAG)))
        .andExpect(
            header().string(HttpHeaders.LAST_MODIFIED, get.getHeader(HttpHeaders.LAST_MODIFIED)));
  }

  @ParameterizedTest
  @MethodSource("formDocuments")
  void whenPuttingFormOrMultipartProfileOverHttpThenPreservesBytesAndMediaType(
      Resource resource, String type, String body, boolean alternate) throws Exception {
    byte[] contents = body.getBytes(StandardCharsets.UTF_8);
    String parameters =
        resource.parameter + "=" + encode(resource.scope) + "&profileId=" + encode(type);
    String endpoint = "http://127.0.0.1:" + port + resource.path;
    var uri = URI.create(endpoint + "?" + parameters);
    var upload =
        alternate
            ? HttpRequest.newBuilder(URI.create(endpoint + "?method=PUT"))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        parameters
                            + "&If-None-Match=*&Content-Type="
                            + encode(type)
                            + "&content="
                            + encode(body)))
            : HttpRequest.newBuilder(uri)
                .header(HttpHeaders.CONTENT_TYPE, type)
                .header(HttpHeaders.IF_NONE_MATCH, "*")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(contents));
    var put =
        upload
            .header(HttpHeaders.AUTHORIZATION, TestBasicAuthentication.AUTHORIZATION)
            .header("X-Experience-API-Version", "1.0.3")
            .build();
    try (var client = HttpClient.newHttpClient()) {
      // When Putting Form Or Multipart Profile Over Http
      var response = client.send(put, HttpResponse.BodyHandlers.discarding());
      // Then Preserves Bytes And Media Type
      assertEquals(204, response.statusCode());
      var get =
          client.send(
              HttpRequest.newBuilder(uri)
                  .header(HttpHeaders.AUTHORIZATION, TestBasicAuthentication.AUTHORIZATION)
                  .header("X-Experience-API-Version", "1.0.3")
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
      assertEquals(200, get.statusCode());
      assertEquals(type, get.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow());
      assertArrayEquals(contents, get.body());
    }
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenPostingNewJsonProfileThenCreatesDocument(Resource resource) throws Exception {
    String body = "{\"keep\":true,\"nested\":{\"old\":1},\"replace\":1}";

    // When Posting New Json Profile
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))

        // Then Creates Document
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Creates Document
        .andExpect(content().json(body, JsonCompareMode.STRICT));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenStoredJsonProfileWhenPostingJsonThenShallowMergesProperties(Resource resource)
      throws Exception {
    String changes = "{\"nested\":{\"new\":2},\"replace\":null,\"add\":[1,2]}";
    // Given Stored Json Profile
    postJson(
        resource.document(HttpMethod.POST), "{\"keep\":true,\"nested\":{\"old\":1},\"replace\":1}");

    // When Posting Json
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_JSON)
                .content(changes))

        // Then Shallow Merges Properties
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Shallow Merges Properties
        .andExpect(
            content()
                .json(
                    "{\"keep\":true,\"nested\":{\"new\":2},\"replace\":null,\"add\":[1,2]}",
                    JsonCompareMode.STRICT));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenPostingBinaryProfileThenPreservesBytesAndMediaType(Resource resource) throws Exception {
    byte[] bytes = {0, -1, 42};

    // When Posting Binary Profile
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(bytes))

        // Then Preserves Bytes And Media Type
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Preserves Bytes And Media Type
        .andExpect(content().bytes(bytes))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_OCTET_STREAM));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenBinaryProfileWhenPostingJsonThenRejectsAndPreservesDocument(Resource resource)
      throws Exception {
    byte[] bytes = {0, -1, 42};
    // Given Binary Profile
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(bytes))
        .andExpect(status().isNoContent());

    // When Posting Json
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))

        // Then Rejects And Preserves Document
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Rejects And Preserves Document
        .andExpect(content().bytes(bytes))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_OCTET_STREAM));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenPostingMalformedNewProfileThenRejectsWithoutCreatingDocument(Resource resource)
      throws Exception {

    // When Posting Malformed New Profile
    mvc.perform(
            resource
                .document(HttpMethod.POST)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{} []"))

        // Then Rejects Without Creating Document
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Rejects Without Creating Document
        .andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @MethodSource("invalidMerges")
  void givenStoredProfileWhenPostingInvalidMergeThenPreservesContentsAndMetadata(
      Resource resource, String type, String body) throws Exception {
    // Given Stored Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    var before = mvc.perform(resource.document(HttpMethod.GET)).andReturn().getResponse();

    // When Posting Invalid Merge
    mvc.perform(resource.document(HttpMethod.POST).contentType(type).content(body))

        // Then Preserves Contents And Metadata
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Preserves Contents And Metadata
        .andExpect(content().string(ORIGINAL))
        .andExpect(header().string(HttpHeaders.ETAG, before.getHeader(HttpHeaders.ETAG)))
        .andExpect(
            header()
                .string(HttpHeaders.LAST_MODIFIED, before.getHeader(HttpHeaders.LAST_MODIFIED)));
  }

  // Profile listings

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenProfilesWithKnownUpdateTimesWhenListingSinceBoundaryThenReturnsNewerProfilesAndMetadata(
      Resource resource) throws Exception {
    // Given Profiles With Known Update Times
    Instant newer = storeProfilesWithKnownUpdateTimes(resource);
    Instant older = newer.minusSeconds(1);

    mvc.perform(resource.scoped(HttpMethod.GET))
        .andExpect(content().json("[\"older\",\"preferences\"]"));

    // When Listing Since Boundary
    var filtered =
        mvc.perform(resource.scoped(HttpMethod.GET).param("since", older.toString()))
            // Then Returns Newer Profiles And Metadata
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(content().json("[\"preferences\"]"))
            .andExpect(header().dateValue(HttpHeaders.LAST_MODIFIED, newer.toEpochMilli()))
            .andExpect(header().string(HttpHeaders.ETAG, matchesPattern("\"[0-9a-f]{40}\"")))
            .andReturn()
            .getResponse();
    mvc.perform(resource.scoped(HttpMethod.HEAD).param("since", older.toString()))
        // Then Returns Newer Profiles And Metadata
        .andExpect(status().isOk())
        .andExpect(content().bytes(new byte[0]))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.ETAG, filtered.getHeader(HttpHeaders.ETAG)))
        .andExpect(header().dateValue(HttpHeaders.LAST_MODIFIED, newer.toEpochMilli()));
  }

  @ParameterizedTest
  @MethodSource("invalidProfileRequests")
  void givenStoredProfileWhenRequestingInvalidParametersThenRejectsAndPreservesDocument(
      Resource resource, HttpMethod method, String profileId, String parameter, String value)
      throws Exception {
    var request = resource.scoped(method).contentType(MediaType.APPLICATION_JSON).content("{}");
    if (profileId != null) {
      request.param("profileId", profileId);
    }
    if (parameter != null) {
      request.param(parameter, value);
    }
    // Given Stored Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);

    // When Requesting Invalid Parameters
    mvc.perform(request)

        // Then Rejects And Preserves Document
        .andExpect(status().isBadRequest());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Rejects And Preserves Document
        .andExpect(content().string(ORIGINAL));
  }

  // Conditional requests

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenPuttingNewProfileWithoutPreconditionThenStatusIsBadRequest(Resource resource)
      throws Exception {

    // When Putting New Profile Without Precondition
    mvc.perform(resource.document(HttpMethod.PUT).content("unconditional"))

        // Then Status Is Bad Request
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenPuttingMissingProfileWithWildcardMatchThenPreconditionFailsWithoutCreatingDocument(
      Resource resource) throws Exception {

    // When Putting Missing Profile With Wildcard Match
    mvc.perform(
            resource.document(HttpMethod.PUT).header(HttpHeaders.IF_MATCH, "*").content("match"))

        // Then Precondition Fails Without Creating Document
        .andExpect(status().isPreconditionFailed());
    mvc.perform(resource.document(HttpMethod.HEAD))

        // Then Precondition Fails Without Creating Document
        .andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenStoredProfileWhenPuttingWithoutPreconditionThenConflictExplainsConditionalUpdate(
      Resource resource) throws Exception {
    // Given Stored Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);

    // When Putting Without Precondition
    mvc.perform(resource.document(HttpMethod.PUT).content("unconditional"))

        // Then Conflict Explains Conditional Update
        .andExpect(status().isConflict())
        .andExpect(
            jsonPath(
                "$.detail",
                allOf(containsString("GET"), containsString("ETag"), containsString("If-Match"))));
  }

  @ParameterizedTest
  @MethodSource("failedPreconditions")
  void givenStoredProfileWhenWritingWithFailedPreconditionThenRejectsAndPreservesDocument(
      Resource resource, HttpMethod method, String header, String value) throws Exception {
    // Given Stored Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    String etag = etag(resource);

    // When Writing With Failed Precondition
    mvc.perform(
            resource
                .document(method)
                .header(header, value)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))

        // Then Rejects And Preserves Document
        .andExpect(status().isPreconditionFailed());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Rejects And Preserves Document
        .andExpect(content().string(ORIGINAL))
        .andExpect(header().string(HttpHeaders.ETAG, etag));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenStoredProfileWhenPuttingWithMatchingTagInListThenReplacesContentsAndMediaType(
      Resource resource) throws Exception {
    // Given Stored Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    String etag = etag(resource);

    // When Putting With Matching Tag In List
    mvc.perform(
            resource
                .document(HttpMethod.PUT)
                .header(HttpHeaders.IF_MATCH, "\"other\"", etag)
                .contentType(MediaType.TEXT_PLAIN)
                .content("replacement"))

        // Then Replaces Contents And Media Type
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Replaces Contents And Media Type
        .andExpect(content().string("replacement"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenReplacedProfileWhenDeletingWithCurrentTagThenDocumentIsNotFound(Resource resource)
      throws Exception {
    // Given Replaced Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    mvc.perform(
            resource
                .document(HttpMethod.PUT)
                .header(HttpHeaders.IF_MATCH, etag(resource))
                .contentType(MediaType.TEXT_PLAIN)
                .content("replacement"))
        .andExpect(status().isNoContent());
    String etag = etag(resource);

    // When Deleting With Current Tag
    mvc.perform(resource.document(HttpMethod.DELETE).header(HttpHeaders.IF_MATCH, etag))

        // Then Document Is Not Found
        .andExpect(status().isNoContent());
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Document Is Not Found
        .andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenDeletedProfileWhenDeletingAgainThenStatusIsNoContent(Resource resource)
      throws Exception {
    // Given Deleted Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    mvc.perform(resource.document(HttpMethod.DELETE)).andExpect(status().isNoContent());

    // When Deleting Again
    mvc.perform(resource.document(HttpMethod.DELETE))

        // Then Status Is No Content
        .andExpect(status().isNoContent());
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void whenConcurrentlyCreatingProfileThenOnlyOneWriteWins(Resource resource) throws Exception {

    // When Concurrently Creating Profile
    var results = concurrentWrites(resource, HttpHeaders.IF_NONE_MATCH, "*", "create");

    // Then Only One Write Wins
    assertEquals(
        List.of(204, 412), results.stream().map(ConcurrentWrite::status).sorted().toList());
    String winner =
        results.stream().filter(result -> result.status() == 204).findFirst().orElseThrow().body();
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Only One Write Wins
        .andExpect(content().string(winner));
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenStoredProfileWhenConcurrentlyReplacingWithCurrentTagThenOnlyOneWriteWins(
      Resource resource) throws Exception {
    // Given Stored Profile
    postJson(resource.document(HttpMethod.POST), ORIGINAL);
    String tag = etag(resource);

    // When Concurrently Replacing With Current Tag
    var results = concurrentWrites(resource, HttpHeaders.IF_MATCH, tag, "replace");

    // Then Only One Write Wins
    assertEquals(
        List.of(204, 412), results.stream().map(ConcurrentWrite::status).sorted().toList());
    String winner =
        results.stream().filter(result -> result.status() == 204).findFirst().orElseThrow().body();
    mvc.perform(resource.document(HttpMethod.GET))

        // Then Only One Write Wins
        .andExpect(content().string(winner));
  }

  // Resource scopes and agent identity

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenDocumentsInDifferentResourcesWhenGettingProfileThenReturnsOnlyMatchingScopeAndResource(
      Resource resource) throws Exception {
    String expected = resource == Resource.ACTIVITY ? "{\"activity\":true}" : "{\"agent\":true}";
    String otherScope =
        resource == Resource.ACTIVITY
            ? "urn:example:other"
            : "{\"mbox\":\"mailto:other@example.com\"}";
    // Given Documents In Different Resources
    storeDocumentsInDifferentResources();

    // When Getting Profile
    mvc.perform(resource.document(HttpMethod.GET))
        // Then Returns Only Matching Scope And Resource
        .andExpect(content().json(expected));
    mvc.perform(resource.scoped(HttpMethod.GET, otherScope))
        // Then Returns Only Matching Scope And Resource
        .andExpect(content().json("[]"));
    mvc.perform(resource.scoped(HttpMethod.GET, otherScope).param("profileId", PROFILE_ID))
        // Then Returns Only Matching Scope And Resource
        .andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @EnumSource(Resource.class)
  void givenDocumentsInDifferentResourcesWhenDeletingProfileThenPreservesOtherResources(
      Resource resource) throws Exception {
    Resource other = resource == Resource.ACTIVITY ? Resource.AGENT : Resource.ACTIVITY;
    String expected = other == Resource.ACTIVITY ? "{\"activity\":true}" : "{\"agent\":true}";
    // Given Documents In Different Resources
    storeDocumentsInDifferentResources();

    // When Deleting Profile
    mvc.perform(resource.document(HttpMethod.DELETE))
        // Then Preserves Other Resources
        .andExpect(status().isNoContent());
    mvc.perform(other.document(HttpMethod.GET))
        // Then Preserves Other Resources
        .andExpect(content().json(expected));
    mvc.perform(
            get("/xapi/activities/state")
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", ACTIVITY)
                .param("agent", AGENT)
                .param("stateId", PROFILE_ID))
        // Then Preserves Other Resources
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
  void givenStoredAgentProfileWhenGettingEquivalentAgentThenReturnsSameDocument(
      String agent, String sameAgent) throws Exception {
    // Given Stored Agent Profile
    postJson(
        Resource.AGENT.scoped(HttpMethod.POST, agent).param("profileId", PROFILE_ID), ORIGINAL);

    // When Getting Equivalent Agent
    mvc.perform(Resource.AGENT.scoped(HttpMethod.GET, sameAgent).param("profileId", PROFILE_ID))

        // Then Returns Same Document
        .andExpect(status().isOk())
        .andExpect(content().string(ORIGINAL));
  }

  @ParameterizedTest
  @MethodSource("invalidScopes")
  void whenRequestingProfileWithInvalidScopeThenStatusIsBadRequest(
      Resource resource, HttpMethod method, String scope) throws Exception {
    var request =
        scope == null
            ? request(method, resource.path).header("X-Experience-API-Version", "1.0.3")
            : resource.scoped(method, scope);
    request.param("profileId", PROFILE_ID);

    // When Requesting Profile With Invalid Scope
    mvc.perform(request)

        // Then Status Is Bad Request
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @MethodSource("listingBoundaries")
  void
      givenProfilesWithKnownUpdateTimesWhenListingSinceLatestBoundaryThenUsesExclusiveNanosecondPrecision(
          Resource resource, int offset, String expected) throws Exception {
    // Given Profiles With Known Update Times
    Instant newer = storeProfilesWithKnownUpdateTimes(resource);
    var request =
        resource.scoped(HttpMethod.GET).param("since", newer.plusNanos(offset).toString());

    // When Listing Since Latest Boundary
    mvc.perform(request)

        // Then Uses Exclusive Nanosecond Precision
        .andExpect(content().json(expected));
    if (offset == 0) {
      mvc.perform(resource.scoped(HttpMethod.GET).param("since", newer.toString()))

          // Then Uses Exclusive Nanosecond Precision
          .andExpect(header().doesNotExist(HttpHeaders.LAST_MODIFIED));
    }
  }

  // Fixtures and requests

  private static Stream<Arguments> invalidMerges() {
    return Stream.of(Resource.values())
        .flatMap(
            resource ->
                Stream.concat(
                    Stream.of("[]", "null", "42", "{", "{} {}")
                        .map(body -> Arguments.of(resource, "application/json", body)),
                    Stream.of(Arguments.of(resource, "text/plain", "{}"))));
  }

  private static Stream<Arguments> invalidProfileRequests() {
    return Stream.of(Resource.values())
        .flatMap(
            resource ->
                Stream.of(
                    Arguments.of(resource, HttpMethod.PUT, null, null, null),
                    Arguments.of(resource, HttpMethod.POST, null, null, null),
                    Arguments.of(resource, HttpMethod.DELETE, null, null, null),
                    Arguments.of(resource, HttpMethod.GET, null, "since", "bad timestamp"),
                    Arguments.of(
                        resource, HttpMethod.HEAD, PROFILE_ID, "since", "2026-01-01T00:00:00Z"),
                    Arguments.of(resource, HttpMethod.GET, null, "ProfileId", PROFILE_ID)));
  }

  private static Stream<Arguments> failedPreconditions() {
    return Stream.of(Resource.values())
        .flatMap(
            resource ->
                Stream.of(
                    Arguments.of(resource, HttpMethod.PUT, HttpHeaders.IF_NONE_MATCH, "*"),
                    Arguments.of(resource, HttpMethod.PUT, HttpHeaders.IF_MATCH, "\"stale\""),
                    Arguments.of(resource, HttpMethod.POST, HttpHeaders.IF_MATCH, "\"stale\""),
                    Arguments.of(resource, HttpMethod.DELETE, HttpHeaders.IF_MATCH, "\"stale\"")));
  }

  private static Stream<Arguments> invalidScopes() {
    return Stream.of(
            HttpMethod.GET, HttpMethod.HEAD, HttpMethod.PUT, HttpMethod.POST, HttpMethod.DELETE)
        .flatMap(
            method ->
                Stream.concat(
                    Stream.of(
                        Arguments.of(Resource.ACTIVITY, method, "relative"),
                        Arguments.of(Resource.ACTIVITY, method, null),
                        Arguments.of(Resource.AGENT, method, null)),
                    Stream.of(
                            "{}",
                            "null",
                            "{",
                            "{\"objectType\":\"Group\",\"mbox\":\"mailto:a@example.com\"}",
                            "{\"mbox\":\"mailto:a@example.com\",\"openid\":\"https://example.com\"}")
                        .map(agent -> Arguments.of(Resource.AGENT, method, agent))));
  }

  private static Stream<Arguments> listingBoundaries() {
    return Stream.of(Resource.values())
        .flatMap(
            resource ->
                Stream.of(
                    Arguments.of(resource, -1, "[\"preferences\"]"),
                    Arguments.of(resource, 0, "[]")));
  }

  private static Stream<Arguments> formDocuments() {
    return Stream.of(Resource.values())
        .flatMap(
            resource ->
                Stream.of(false, true)
                    .flatMap(
                        alternate ->
                            Stream.of(
                                Arguments.of(
                                    resource,
                                    MediaType.APPLICATION_FORM_URLENCODED_VALUE,
                                    "item=some%20value&item=another+value",
                                    alternate),
                                Arguments.of(
                                    resource,
                                    "multipart/form-data;boundary=profile-test",
                                    "--profile-test\r\nContent-Disposition: form-data; name=\"item\"\r\n\r\nvalue\r\n--profile-test--\r\n",
                                    alternate))));
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private Instant storeProfilesWithKnownUpdateTimes(Resource resource) throws Exception {
    postJson(resource.document(HttpMethod.POST), "{}");
    postJson(resource.scoped(HttpMethod.POST).param("profileId", "older"), "{}");
    Instant older = Instant.parse("2026-01-01T12:00:00Z");
    Instant newer = older.plusSeconds(1);
    for (StateEntity document : repository.findAll()) {
      document.setUpdated(document.getId().getStateId().equals("older") ? older : newer);
      repository.saveAndFlush(document);
    }
    return newer;
  }

  private void storeDocumentsInDifferentResources() throws Exception {
    postJson(Resource.ACTIVITY.document(HttpMethod.POST), "{\"activity\":true}");
    postJson(Resource.AGENT.document(HttpMethod.POST), "{\"agent\":true}");
    postJson(
        request(HttpMethod.POST, "/xapi/activities/state")
            .header("X-Experience-API-Version", "1.0.3")
            .param("activityId", ACTIVITY)
            .param("agent", AGENT)
            .param("stateId", PROFILE_ID),
        "{\"state\":true}");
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

  private List<ConcurrentWrite> concurrentWrites(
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
      return List.of(
          requests.getFirst().get(10, TimeUnit.SECONDS),
          requests.getLast().get(10, TimeUnit.SECONDS));
    }
  }

  private ConcurrentWrite concurrentPut(
      Resource resource,
      String header,
      String value,
      String body,
      CountDownLatch ready,
      CountDownLatch start)
      throws Exception {
    ready.countDown();
    start.await();
    int status =
        mvc.perform(resource.document(HttpMethod.PUT).header(header, value).content(body))
            .andReturn()
            .getResponse()
            .getStatus();
    return new ConcurrentWrite(status, body);
  }

  private record ConcurrentWrite(int status, String body) {}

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
      return request(method, path)
          .header("X-Experience-API-Version", "1.0.3")
          .param(parameter, value);
    }

    MockHttpServletRequestBuilder scoped(HttpMethod method) {
      return scoped(method, scope);
    }

    MockHttpServletRequestBuilder document(HttpMethod method) {
      return scoped(method).param("profileId", PROFILE_ID);
    }
  }
}
