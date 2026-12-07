/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.learning.xapi.samples.xapiserver.TestBasicAuthentication;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** State Resource integration tests using the sample's H2 persistence. */
@Import(TestBasicAuthentication.class)
@SpringBootTest
@AutoConfigureMockMvc
class StateControllerTest {

  private static final String ENDPOINT = "/xapi/activities/state";
  private static final String ACTIVITY = "https://example.com/activity";
  private static final String AGENT = "{\"mbox\":\"mailto:learner@example.com\"}";
  private static final String REGISTRATION = "8c902759-7f8d-4b24-8649-318ea3ecf139";

  @Autowired private MockMvc mvc;
  @Autowired private StateRepository repository;

  @BeforeEach
  void clearStates() {
    repository.deleteAll();
  }

  // Document contents

  @ParameterizedTest
  @MethodSource("stateContents")
  void whenPuttingStateThenPreservesContentsAndMediaType(
      byte[] bytes, String type, String expectedType) throws Exception {
    var request = document(put(ENDPOINT)).content(bytes);
    if (type != null) {
      request.contentType(type);
    }

    // When Putting State
    mvc.perform(request)

        // Then Preserves Contents And Media Type
        .andExpect(status().isNoContent());
    mvc.perform(document(get(ENDPOINT)))

        // Then Preserves Contents And Media Type
        .andExpect(status().isOk())
        .andExpect(content().bytes(bytes))
        .andExpect(content().contentType(expectedType))
        .andExpect(header().string(HttpHeaders.ETAG, StateService.etag(bytes)))
        .andExpect(header().exists(HttpHeaders.LAST_MODIFIED));
  }

  @Test
  void givenStoredStateWhenPuttingWithoutPreconditionsThenReplacesDocument() throws Exception {
    // Given Stored State
    putJson("{\"old\":true}");

    // When Putting Without Preconditions
    putJson("{\"new\":true}");
    mvc.perform(document(get(ENDPOINT)))

        // Then Replaces Document
        .andExpect(jsonPath("$.new", is(true)))
        .andExpect(jsonPath("$.old").doesNotExist());
    assertEquals(1, repository.count());
  }

  @Test
  void givenStoredJsonStateWhenPostingJsonThenMergesOnlyTopLevelProperties() throws Exception {
    // Given Stored Json State
    mvc.perform(
            document(post(ENDPOINT))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"keep\":1,\"nested\":{\"old\":true},\"change\":1}"))
        .andExpect(status().isNoContent());

    // When Posting Json
    mvc.perform(
            document(post(ENDPOINT))
                .contentType("application/json;charset=UTF-8")
                .content("{\"nested\":{\"new\":true},\"change\":2,\"added\":null}"))

        // Then Merges Only Top Level Properties
        .andExpect(status().isNoContent());
    mvc.perform(document(get(ENDPOINT)))
        // Then Merges Only Top Level Properties
        .andExpect(jsonPath("$.keep", is(1)))
        .andExpect(jsonPath("$.change", is(2)))
        .andExpect(jsonPath("$.nested.new", is(true)))
        .andExpect(jsonPath("$.nested.old").doesNotExist())
        .andExpect(
            content().json("{\"keep\":1,\"nested\":{\"new\":true},\"change\":2,\"added\":null}"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      textBlock =
          """
      application/json;[]
      application/json;null
      application/json;42
      application/json;{
      application/json;{} {}
      text/plain;{}
      """)
  void givenStoredStateWhenPostingInvalidMergeThenRejectsAndPreservesDocument(
      String type, String body) throws Exception {
    String original = "{\"keep\":true}";
    // Given Stored State
    putJson(original);

    // When Posting Invalid Merge
    mvc.perform(document(post(ENDPOINT)).contentType(type).content(body))

        // Then Rejects And Preserves Document
        .andExpect(status().isBadRequest());
    mvc.perform(document(get(ENDPOINT)))

        // Then Rejects And Preserves Document
        .andExpect(content().string(original));
  }

  @Test
  void givenStoredTextStateWhenPostingJsonThenRejectsAndPreservesDocument() throws Exception {
    // Given Stored Text State
    mvc.perform(document(put(ENDPOINT)).contentType(MediaType.TEXT_PLAIN).content("original"))
        .andExpect(status().isNoContent());

    // When Posting Json
    mvc.perform(document(post(ENDPOINT)).contentType(MediaType.APPLICATION_JSON).content("{}"))

        // Then Rejects And Preserves Document
        .andExpect(status().isBadRequest());
    mvc.perform(document(get(ENDPOINT)))
        // Then Rejects And Preserves Document
        .andExpect(content().string("original"));
  }

  @Test
  void whenGettingMissingStateThenStatusIsNotFound() throws Exception {

    // When Getting Missing State
    mvc.perform(document(get(ENDPOINT)))

        // Then Status Is Not Found
        .andExpect(status().isNotFound());
  }

  @Test
  void whenDeletingMissingStateThenStatusIsNoContent() throws Exception {

    // When Deleting Missing State
    mvc.perform(document(delete(ENDPOINT)))

        // Then Status Is No Content
        .andExpect(status().isNoContent());
  }

  @Test
  void givenStoredStateWhenDeletingStateThenStateIsNotFound() throws Exception {
    // Given Stored State
    putJson("{}");

    // When Deleting State
    mvc.perform(document(delete(ENDPOINT)))

        // Then State Is Not Found
        .andExpect(status().isNoContent());
    mvc.perform(document(get(ENDPOINT)))

        // Then State Is Not Found
        .andExpect(status().isNotFound());
  }

  // State identity and registration

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      textBlock =
          """
      {"mbox":"mailto:learner@example.com"};{"name":"Renamed learner","objectType":"Agent","mbox":"mailto:learner@example.com"};{"saved":true}
      {"account":{"homePage":"https://example.com","name":"user"}};{"name":"Display name","account":{"name":"user","homePage":"https://example.com"}};{}
      """)
  void givenStoredStateWhenGettingWithEquivalentAgentThenReturnsDocument(
      String storedAgent, String queryAgent, String body) throws Exception {
    // Given Stored State
    mvc.perform(
            put(ENDPOINT)
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", ACTIVITY)
                .param("agent", storedAgent)
                .param("stateId", "progress")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isNoContent());

    // When Getting With Equivalent Agent
    mvc.perform(
            get(ENDPOINT)
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", ACTIVITY)
                .param("agent", queryAgent)
                .param("stateId", "progress"))

        // Then Returns Document
        .andExpect(status().isOk())
        .andExpect(content().json(body));
  }

  @Test
  void givenStatesInDifferentContextsWhenGettingStateThenReturnsOnlyMatchingDocument()
      throws Exception {
    // Given States In Different Contexts
    putJson("{\"unregistered\":true}");
    mvc.perform(
            document(put(ENDPOINT))
                .param("registration", REGISTRATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"registered\":true}"))
        .andExpect(status().isNoContent());

    // When Getting State
    mvc.perform(document(get(ENDPOINT)))
        // Then Returns Only Matching Document
        .andExpect(jsonPath("$.unregistered", is(true)));
    mvc.perform(document(get(ENDPOINT)).param("registration", REGISTRATION))

        // Then Returns Only Matching Document
        .andExpect(jsonPath("$.registered", is(true)));
    mvc.perform(
            get(ENDPOINT)
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", "https://example.com/other")
                .param("agent", AGENT)
                .param("stateId", "progress"))
        // Then Returns Only Matching Document
        .andExpect(status().isNotFound());
    mvc.perform(
            get(ENDPOINT)
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", ACTIVITY)
                .param("agent", "{\"mbox\":\"mailto:other@example.com\"}")
                .param("stateId", "progress"))
        // Then Returns Only Matching Document
        .andExpect(status().isNotFound());
  }

  @Test
  void givenStatesWithDifferentRegistrationsWhenListingStatesThenReturnsOnlyMatchingRegistration()
      throws Exception {
    // Given States With Different Registrations
    putRegisteredAndUnregisteredStates();

    // When Listing States
    mvc.perform(context(get(ENDPOINT)))

        // Then Returns Only Matching Registration
        .andExpect(content().json("[\"progress\"]"))
        .andExpect(header().exists(HttpHeaders.ETAG))
        .andExpect(header().exists(HttpHeaders.LAST_MODIFIED));
    mvc.perform(context(get(ENDPOINT)).param("registration", REGISTRATION))

        // Then Returns Only Matching Registration
        .andExpect(content().json("[\"registered\"]"));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {StateKey.DEFAULT_REGISTRATION})
  void
      givenStatesWithDifferentRegistrationsWhenBulkDeletingDefaultRegistrationThenPreservesRegisteredState(
          String registration) throws Exception {
    var request = context(delete(ENDPOINT));
    if (registration != null) {
      request.param("registration", registration);
    }
    // Given States With Different Registrations
    putRegisteredAndUnregisteredStates();

    // When Bulk Deleting Default Registration
    mvc.perform(request)

        // Then Preserves Registered State
        .andExpect(status().isNoContent());
    mvc.perform(context(get(ENDPOINT)))

        // Then Preserves Registered State
        .andExpect(content().json("[]"));
    mvc.perform(context(get(ENDPOINT)).param("registration", REGISTRATION))

        // Then Preserves Registered State
        .andExpect(content().json("[\"registered\"]"));
  }

  @Test
  void givenRegisteredStateWhenBulkDeletingRegistrationThenListingIsEmpty() throws Exception {
    // Given Registered State
    mvc.perform(
            context(put(ENDPOINT))
                .param("stateId", "registered")
                .param("registration", REGISTRATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isNoContent());

    // When Bulk Deleting Registration
    mvc.perform(context(delete(ENDPOINT)).param("registration", REGISTRATION))

        // Then Listing Is Empty
        .andExpect(status().isNoContent());
    mvc.perform(context(get(ENDPOINT)).param("registration", REGISTRATION))

        // Then Listing Is Empty
        .andExpect(content().json("[]"));
  }

  @Test
  void whenPuttingStateWithEmptyRegistrationThenStoresNilRegistration() throws Exception {

    // When Putting State With Empty Registration
    mvc.perform(
            document(put(ENDPOINT))
                .param("registration", "")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"original\":true}"))

        // Then Stores Nil Registration
        .andExpect(status().isNoContent());
    assertEquals(
        StateKey.NIL_REGISTRATION, repository.findAll().getFirst().getId().getRegistration());
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {StateKey.DEFAULT_REGISTRATION})
  void givenStateWithEmptyRegistrationWhenGettingDefaultRegistrationThenReturnsSameDocument(
      String registration) throws Exception {
    var request = document(get(ENDPOINT));
    if (registration != null) {
      request.param("registration", registration);
    }
    // Given State With Empty Registration
    putEmptyRegistrationState();

    // When Getting Default Registration
    mvc.perform(request)

        // Then Returns Same Document
        .andExpect(content().json("{\"original\":true}"));
  }

  @Test
  void givenStateWithEmptyRegistrationWhenPostingNilRegistrationThenMergesSameDocument()
      throws Exception {
    // Given State With Empty Registration
    putEmptyRegistrationState();

    // When Posting Nil Registration
    mvc.perform(
            document(post(ENDPOINT))
                .param("registration", StateKey.DEFAULT_REGISTRATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"merged\":true}"))

        // Then Merges Same Document
        .andExpect(status().isNoContent());
    mvc.perform(document(get(ENDPOINT)).param("registration", ""))

        // Then Merges Same Document
        .andExpect(content().json("{\"original\":true,\"merged\":true}"));
  }

  @Test
  void givenMergedDefaultStateWhenPuttingNilRegistrationThenReplacesSameDocument()
      throws Exception {
    // Given Merged Default State
    putEmptyRegistrationState();
    mvc.perform(
            document(post(ENDPOINT))
                .param("registration", StateKey.DEFAULT_REGISTRATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"merged\":true}"))
        .andExpect(status().isNoContent());

    // When Putting Nil Registration
    mvc.perform(
            document(put(ENDPOINT))
                .param("registration", StateKey.DEFAULT_REGISTRATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"replaced\":true}"))

        // Then Replaces Same Document
        .andExpect(status().isNoContent());
    assertEquals(1, repository.count());
    mvc.perform(document(get(ENDPOINT)))

        // Then Replaces Same Document
        .andExpect(content().json("{\"replaced\":true}"));
  }

  @Test
  void givenStateWithEmptyRegistrationWhenListingNilRegistrationThenReturnsDefaultStateId()
      throws Exception {
    // Given State With Empty Registration
    putEmptyRegistrationState();

    // When Listing Nil Registration
    mvc.perform(context(get(ENDPOINT)).param("registration", StateKey.DEFAULT_REGISTRATION))

        // Then Returns Default State Id
        .andExpect(content().json("[\"progress\"]"));
  }

  @Test
  void givenStateWithEmptyRegistrationWhenDeletingNilRegistrationThenDefaultStateIsNotFound()
      throws Exception {
    // Given State With Empty Registration
    putEmptyRegistrationState();

    // When Deleting Nil Registration
    mvc.perform(document(delete(ENDPOINT)).param("registration", StateKey.DEFAULT_REGISTRATION))

        // Then Default State Is Not Found
        .andExpect(status().isNoContent());
    mvc.perform(document(get(ENDPOINT)))

        // Then Default State Is Not Found
        .andExpect(status().isNotFound());
  }

  @Test
  void givenStatesWithLongDistinctIdsWhenGettingStatesThenReturnsBothDocuments() throws Exception {
    String prefix = "state".repeat(256);
    // Given States With Long Distinct Ids
    for (String suffix : new String[] {"first", "second"}) {
      mvc.perform(
              context(put(ENDPOINT))
                  .param("stateId", prefix + suffix)
                  .contentType(MediaType.TEXT_PLAIN)
                  .content(suffix))
          .andExpect(status().isNoContent());
    }

    assertEquals(2, repository.count());

    // When Getting States
    for (String suffix : new String[] {"first", "second"}) {
      mvc.perform(context(get(ENDPOINT)).param("stateId", prefix + suffix))
          // Then Returns Both Documents
          .andExpect(status().isOk())
          .andExpect(content().string(suffix));
    }
    mvc.perform(context(get(ENDPOINT)))
        // Then Returns Both Documents
        .andExpect(jsonPath("$", hasSize(2)));
  }

  // Persistence queries

  @Test
  void givenLargeStateWhenListingStatesThenQueriesMetadataWithoutContents() throws Exception {
    byte[] contents = new byte[1024 * 1024];
    // Given Large State
    mvc.perform(
            document(put(ENDPOINT))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(contents))
        .andExpect(status().isNoContent());

    // When Listing States
    var selects =
        sqlFor(
                context(get(ENDPOINT)),
                status().isOk(),
                content().json("[\"progress\"]"),
                header().exists(HttpHeaders.ETAG),
                header().exists(HttpHeaders.LAST_MODIFIED))
            .stream()
            .filter(sql -> sql.contains("select"))
            .toList();

    // Then Queries Metadata Without Contents
    assertFalse(selects.isEmpty(), "Listing must execute a database query");
    assertTrue(
        selects.stream().noneMatch(sql -> sql.contains("contents")),
        "Listing must not select document contents or load full entities");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void
      givenStatesWithDifferentRegistrationsWhenBulkDeletingThenUsesSingleDeleteWithoutReadingDocuments(
          boolean registered) throws Exception {
    byte[] contents = new byte[1024 * 1024];
    // Given States With Different Registrations
    for (String stateId : new String[] {"first", "second"}) {
      mvc.perform(
              context(put(ENDPOINT))
                  .param("stateId", stateId)
                  .param("registration", REGISTRATION)
                  .contentType(MediaType.APPLICATION_OCTET_STREAM)
                  .content(contents))
          .andExpect(status().isNoContent());
    }
    putJson("{}");
    var request = context(delete(ENDPOINT));
    if (registered) {
      request.param("registration", REGISTRATION);
    } else {
      mvc.perform(context(delete(ENDPOINT)).param("registration", REGISTRATION))
          .andExpect(status().isNoContent());
    }

    // When Bulk Deleting
    var statements = sqlFor(request, status().isNoContent());

    // Then Uses Single Delete Without Reading Documents
    assertEquals(1, statements.size(), "Bulk deletion must use a single database statement");
    assertTrue(statements.getFirst().contains("delete"));
    assertFalse(statements.getFirst().contains("select"));
    mvc.perform(context(get(ENDPOINT)))

        // Then Uses Single Delete Without Reading Documents
        .andExpect(content().json(registered ? "[\"progress\"]" : "[]"));
  }

  @ParameterizedTest
  @ValueSource(strings = {HttpHeaders.IF_MATCH, HttpHeaders.IF_NONE_MATCH})
  void givenStoredStateWhenBulkDeletingWithPreconditionThenRejectsWithoutAccessingDatabase(
      String header) throws Exception {
    // Given Stored State
    putJson("{}");

    // When Bulk Deleting With Precondition
    var statements = sqlFor(context(delete(ENDPOINT)).header(header, "*"), status().isBadRequest());

    // Then Rejects Without Accessing Database
    assertTrue(statements.isEmpty(), "Invalid bulk deletion must not access stored documents");
    mvc.perform(document(get(ENDPOINT)))
        // Then Rejects Without Accessing Database
        .andExpect(content().json("{}"));
  }

  @Test
  void givenStatesInDifferentContextsWhenBulkDeletingThenPreservesOtherContexts() throws Exception {
    // Given States In Different Contexts
    putJson("{}");
    mvc.perform(
            put(ENDPOINT)
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", "https://example.com/other")
                .param("agent", AGENT)
                .param("stateId", "progress")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isNoContent());
    mvc.perform(
            put(ENDPOINT)
                .header("X-Experience-API-Version", "1.0.3")
                .param("activityId", ACTIVITY)
                .param("agent", "{\"mbox\":\"mailto:other@example.com\"}")
                .param("stateId", "progress")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isNoContent());

    // When Bulk Deleting
    mvc.perform(context(delete(ENDPOINT)))
        // Then Preserves Other Contexts
        .andExpect(status().isNoContent());

    assertEquals(2, repository.count());
  }

  @ParameterizedTest
  @CsvSource({"0,0", "-1,1"})
  void givenStateWithKnownUpdateTimeWhenListingSinceBoundaryThenUsesExclusiveNanosecondPrecision(
      int offset, int count) throws Exception {
    // Given State With Known Update Time
    putJson("{}");
    Instant updated = Instant.parse("2026-01-01T12:00:00Z");
    var state = repository.findAll().getFirst();
    state.setUpdated(updated);
    repository.saveAndFlush(state);
    var request = context(get(ENDPOINT)).param("since", updated.plusNanos(offset).toString());

    // When Listing Since Boundary
    mvc.perform(request)

        // Then Uses Exclusive Nanosecond Precision
        .andExpect(jsonPath("$", hasSize(count)))
        .andExpect(content().json(count == 0 ? "[]" : "[\"progress\"]"));
  }

  // Conditional requests

  @ParameterizedTest
  @CsvSource({"PUT,If-Match", "POST,If-Match", "DELETE,If-Match", "PUT,If-None-Match"})
  void givenStoredStateWhenWritingWithFailedPreconditionThenRejectsAndPreservesDocument(
      String method, String header) throws Exception {
    var value = header.equals(HttpHeaders.IF_MATCH) ? "\"stale\"" : "*";
    // Given Stored State
    putJson("{\"original\":true}");

    // When Writing With Failed Precondition
    mvc.perform(
            document(request(HttpMethod.valueOf(method), ENDPOINT))
                .header(header, value)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))

        // Then Rejects And Preserves Document
        .andExpect(status().isPreconditionFailed());
    mvc.perform(document(get(ENDPOINT)))

        // Then Rejects And Preserves Document
        .andExpect(jsonPath("$.original", is(true)));
  }

  @Test
  void whenConditionallyCreatingStateThenStatusIsNoContent() throws Exception {

    // When Conditionally Creating State
    mvc.perform(
            document(put(ENDPOINT))
                .header(HttpHeaders.IF_NONE_MATCH, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))

        // Then Status Is No Content
        .andExpect(status().isNoContent());
  }

  @Test
  void givenStoredStateWhenPuttingWithMatchingTagInListThenUpdatesDocument() throws Exception {
    // Given Stored State
    putJson("{}");
    String tag =
        mvc.perform(document(get(ENDPOINT))).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

    // When Putting With Matching Tag In List
    mvc.perform(
            document(put(ENDPOINT))
                .header(HttpHeaders.IF_MATCH, "\"other\", " + tag)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"updated\":true}"))

        // Then Updates Document
        .andExpect(status().isNoContent());
    mvc.perform(document(get(ENDPOINT)))

        // Then Updates Document
        .andExpect(content().json("{\"updated\":true}"));
  }

  @Test
  void givenUpdatedStateWhenDeletingWithCurrentTagThenStatusIsNoContent() throws Exception {
    // Given Updated State
    putJson("{}");
    putJson("{\"updated\":true}");
    String tag =
        mvc.perform(document(get(ENDPOINT))).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

    // When Deleting With Current Tag
    mvc.perform(document(delete(ENDPOINT)).header(HttpHeaders.IF_MATCH, tag))

        // Then Status Is No Content
        .andExpect(status().isNoContent());
  }

  @Test
  void givenDeletedStateWhenPuttingWithWildcardMatchThenPreconditionFails() throws Exception {
    // Given Deleted State
    putJson("{}");
    mvc.perform(document(delete(ENDPOINT))).andExpect(status().isNoContent());

    // When Putting With Wildcard Match
    mvc.perform(
            document(put(ENDPOINT))
                .header(HttpHeaders.IF_MATCH, "*")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))

        // Then Precondition Fails
        .andExpect(status().isPreconditionFailed());
  }

  // Request validation

  @ParameterizedTest
  @MethodSource("invalidStateRequests")
  void whenRequestingStateWithInvalidContextThenStatusIsBadRequest(
      MockHttpServletRequestBuilder request) throws Exception {

    // When Requesting State With Invalid Context
    mvc.perform(request.header("X-Experience-API-Version", "1.0.3"))

        // Then Status Is Bad Request
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @MethodSource("invalidAgents")
  void givenStoredStateWhenRequestingStateWithInvalidAgentThenRejectsAndPreservesDocument(
      String method, String agent) throws Exception {
    var request =
        request(HttpMethod.valueOf(method), ENDPOINT)
            .header("X-Experience-API-Version", "1.0.3")
            .param("activityId", ACTIVITY)
            .param("agent", agent)
            .param("stateId", "progress");
    // Given Stored State
    putJson("{\"original\":true}");

    // When Requesting State With Invalid Agent
    mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content("{}"))

        // Then Rejects And Preserves Document
        .andExpect(status().isBadRequest());
    mvc.perform(document(get(ENDPOINT)))

        // Then Rejects And Preserves Document
        .andExpect(content().json("{\"original\":true}"));
  }

  @ParameterizedTest
  @MethodSource("invalidRegistrationsAndActivities")
  void
      givenStoredStateWhenRequestingStateWithInvalidRegistrationOrActivityThenRejectsAndPreservesDocument(
          String method, String parameter, String value) throws Exception {
    var request =
        request(HttpMethod.valueOf(method), ENDPOINT)
            .header("X-Experience-API-Version", "1.0.3")
            .param("activityId", parameter.equals("activityId") ? value : ACTIVITY)
            .param("agent", AGENT)
            .param("stateId", "progress");
    if (!parameter.equals("activityId")) {
      request.param(parameter, value);
    }
    // Given Stored State
    putJson("{\"original\":true}");

    // When Requesting State With Invalid Registration Or Activity
    mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content("{}"))

        // Then Rejects And Preserves Document
        .andExpect(status().isBadRequest());
    mvc.perform(document(get(ENDPOINT)))

        // Then Rejects And Preserves Document
        .andExpect(content().json("{\"original\":true}"));
  }

  @Test
  void givenStoredStateWhenPuttingStatementThenStatementRemainsRetrievable() throws Exception {
    String id = UUID.randomUUID().toString();

    // Given Stored State
    putJson("{}");

    // When Putting Statement
    mvc.perform(
            put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "actor": {"mbox": "mailto:learner@example.com"},
                      "verb": {"id": "http://adlnet.gov/expapi/verbs/experienced"},
                      "object": {"id": "https://example.com/activity"}
                    }
                    """))

        // Then Statement Remains Retrievable
        .andExpect(status().isNoContent());
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", id))
        // Then Statement Remains Retrievable
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id", is(id)))
        .andExpect(jsonPath("$.actor.mbox", is("mailto:learner@example.com")));
  }

  // Fixtures and requests

  private void putRegisteredAndUnregisteredStates() throws Exception {
    putJson("{}");
    mvc.perform(
            context(put(ENDPOINT))
                .param("stateId", "registered")
                .param("registration", REGISTRATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isNoContent());
  }

  private void putEmptyRegistrationState() throws Exception {
    mvc.perform(
            document(put(ENDPOINT))
                .param("registration", "")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"original\":true}"))
        .andExpect(status().isNoContent());
  }

  private static Stream<Arguments> stateContents() {
    return Stream.of(
        Arguments.of(
            new byte[] {0, 1, -1, 42},
            "application/octet-stream;charset=UTF-8",
            "application/octet-stream;charset=UTF-8"),
        Arguments.of(new byte[0], null, MediaType.APPLICATION_OCTET_STREAM_VALUE));
  }

  private static Stream<MockHttpServletRequestBuilder> invalidStateRequests() {
    return Stream.of(
        get(ENDPOINT).param("agent", AGENT),
        get(ENDPOINT).param("activityId", ACTIVITY),
        put(ENDPOINT).param("activityId", ACTIVITY).param("agent", AGENT).content("{}"),
        get(ENDPOINT).param("activityId", "relative").param("agent", AGENT),
        get(ENDPOINT).param("activityId", ACTIVITY).param("agent", "{"),
        get(ENDPOINT).param("activityId", ACTIVITY).param("agent", "null"),
        get(ENDPOINT).param("activityId", ACTIVITY).param("agent", "{}"),
        get(ENDPOINT).param("activityId", ACTIVITY).param("agent", "{\"name\":\"No identifier\"}"),
        get(ENDPOINT).param("activityId", ACTIVITY).param("agent", "{\"mbox\":\"invalid\"}"),
        get(ENDPOINT)
            .param("activityId", ACTIVITY)
            .param(
                "agent", "{\"mbox\":\"mailto:a@example.com\",\"openid\":\"https://example.com\"}"),
        get(ENDPOINT)
            .param("activityId", ACTIVITY)
            .param("agent", AGENT)
            .param("registration", "not-a-uuid"),
        get(ENDPOINT)
            .param("activityId", ACTIVITY)
            .param("agent", AGENT)
            .param("since", "not-a-timestamp"),
        get(ENDPOINT)
            .param("activityId", ACTIVITY)
            .param("agent", AGENT)
            .param("stateId", "progress")
            .param("since", "2026-01-01T00:00:00Z"));
  }

  private static Stream<Arguments> invalidAgents() {
    return Stream.of("GET", "PUT", "POST", "DELETE")
        .flatMap(
            method ->
                Stream.of(
                        "{",
                        "null",
                        "[]",
                        "{\"objectType\":\"Group\",\"mbox\":\"mailto:a@example.com\"}",
                        "{\"mbox\":\"mailto:a@example.com\",\"name\":null}",
                        "{}",
                        "{\"mbox\":\"invalid\"}",
                        "{\"mbox\":\"mailto:a@example.com\",\"openid\":\"https://example.com\"}")
                    .map(agent -> Arguments.of(method, agent)));
  }

  private static Stream<Arguments> invalidRegistrationsAndActivities() {
    return Stream.of("GET", "PUT", "POST", "DELETE")
        .flatMap(
            method ->
                Stream.of(
                    Arguments.of(method, "registration", "not-a-uuid"),
                    Arguments.of(method, "registration", "00000000-0000-0000-0000-000000000001"),
                    Arguments.of(method, "registration", "4c30eeb1-15ac-4833-cb0d-88613ba65267"),
                    Arguments.of(method, "activityId", "relative")));
  }

  private List<String> sqlFor(MockHttpServletRequestBuilder request, ResultMatcher... expectations)
      throws Exception {
    Logger sqlLogger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
    Level previousLevel = sqlLogger.getLevel();
    ListAppender<ILoggingEvent> statements = new ListAppender<>();
    statements.start();
    sqlLogger.addAppender(statements);
    sqlLogger.setLevel(Level.DEBUG);
    try {
      mvc.perform(request).andExpectAll(expectations);
    } finally {
      sqlLogger.detachAppender(statements);
      sqlLogger.setLevel(previousLevel);
      statements.stop();
    }
    return statements.list.stream()
        .map(event -> event.getFormattedMessage().toLowerCase(Locale.ROOT))
        .toList();
  }

  private MockHttpServletRequestBuilder context(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Experience-API-Version", "1.0.3")
        .param("activityId", ACTIVITY)
        .param("agent", AGENT);
  }

  private MockHttpServletRequestBuilder document(MockHttpServletRequestBuilder request) {
    return context(request).param("stateId", "progress");
  }

  private void putJson(String json) throws Exception {
    mvc.perform(document(put(ENDPOINT)).contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isNoContent());
  }
}
