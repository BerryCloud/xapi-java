/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:response-headers;DB_CLOSE_DELAY=-1",
      "spring.jackson.property-naming-strategy=SNAKE_CASE"
    })
@AutoConfigureMockMvc
@Import({ResponseHeadersIntegrationTest.PlainController.class, TestBasicAuthentication.class})
class ResponseHeadersIntegrationTest {

  private static final String STATEMENT =
      """
      {"actor":{"mbox":"mailto:headers@example.com"},
       "verb":{"id":"http://adlnet.gov/expapi/verbs/completed"},
       "object":{"id":"https://example.com/header-test"}}
      """;

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private StatementRepository repository;

  @BeforeEach
  void clearStatements() {
    repository.deleteAll();
  }

  @ParameterizedTest
  @ValueSource(strings = {"PUT", "POST"})
  void whenStoringStatementThenCommittedStatementIsWithinLaterConsistencyBoundary(String method)
      throws Exception {
    var id = UUID.randomUUID();
    var request =
        method.equals("PUT")
            ? put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", id.toString())
                .content(STATEMENT)
            : post("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .content("[" + STATEMENT + "]");

    // When Storing Statement
    var result =
        mvc.perform(request.contentType(MediaType.APPLICATION_JSON))

            // Then Committed Statement Is Within Later Consistency Boundary
            .andExpect(status().is(method.equals("PUT") ? 204 : 200))
            .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
            .andReturn();
    if (method.equals("POST")) {
      id =
          UUID.fromString(
              mapper.readTree(result.getResponse().getContentAsString()).get(0).asText());
    }
    assertRetrievableThroughBoundary(id);
  }

  @Test
  void givenPutAndPostStatementsWhenListingWithFiltersThenReturnsBothCommittedStatements()
      throws Exception {
    var putId = UUID.randomUUID();
    // Given Put And Post Statements
    mvc.perform(
            put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", putId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(STATEMENT))
        .andExpect(status().isNoContent());
    var result =
        mvc.perform(
                post("/xapi/statements")
                    .header("X-Experience-API-Version", "1.0.3")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("[" + STATEMENT + "]"))
            .andExpect(status().isOk())
            .andReturn();
    var postId = mapper.readTree(result.getResponse().getContentAsString()).get(0).asText();

    // When Listing With Filters
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("agent", "{\"mbox\":\"mailto:headers@example.com\"}")
                .param("verb", "http://adlnet.gov/expapi/verbs/completed")
                .param("activity", "https://example.com/header-test"))

        // Then Returns Both Committed Statements
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.statements[*].id", containsInAnyOrder(putId.toString(), postId)));
  }

  @Test
  void whenPostingPlainRequestWithExplicitNullThenReturnsNullUsingApplicationMapper()
      throws Exception {

    // When Posting Plain Request With Explicit Null
    mvc.perform(
            post("/plain")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nullable_value\":null}"))

        // Then Returns Null Using Application Mapper
        .andExpect(status().isOk())
        .andExpect(content().json("{\"nullable_value\":null}"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"PUT", "POST"})
  void whenStoringStatementWithExplicitNullThenRejectsWithNullValidationError(String method)
      throws Exception {
    var statement = STATEMENT.replace("\"object\"", "\"result\":null,\"object\"");
    var request =
        method.equals("PUT")
            ? put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", UUID.randomUUID().toString())
                .content(statement)
            : post("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .content("[" + statement + "]");

    // When Storing Statement With Explicit Null
    mvc.perform(request.contentType(MediaType.APPLICATION_JSON))

        // Then Rejects With Null Validation Error
        .andExpect(status().isBadRequest())
        .andExpect(
            result -> {
              var exception =
                  assertInstanceOf(
                      HttpMessageNotReadableException.class, result.getResolvedException());
              assertTrue(exception.getMessage().contains("null literal is not allowed"));
            });
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenRequestingInvalidOrMissingStatementThenErrorIncludesBothXapiHeaders(boolean missing)
      throws Exception {
    var request =
        missing
            ? get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", UUID.randomUUID().toString())
            : put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", "invalid")
                .contentType(MediaType.APPLICATION_JSON)
                .content(STATEMENT);

    // When Requesting Invalid Or Missing Statement
    mvc.perform(request)

        // Then Error Includes Both Xapi Headers
        .andExpect(status().is(missing ? 404 : 400))
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().exists("X-Experience-API-Consistent-Through"));
  }

  @Test
  void whenGettingStateWithoutRequiredParametersThenErrorIncludesOnlyVersionHeader()
      throws Exception {

    // When Getting State Without Required Parameters
    mvc.perform(get("/xapi/activities/state").header("X-Experience-API-Version", "1.0.3"))

        // Then Error Includes Only Version Header
        .andExpect(status().isBadRequest())
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().doesNotExist("X-Experience-API-Consistent-Through"));
  }

  // Fixtures and requests

  private void assertRetrievableThroughBoundary(UUID id) throws Exception {
    final var response =
        mvc.perform(
                get("/xapi/statements")
                    .header("X-Experience-API-Version", "1.0.3")
                    .param("statementId", id.toString()))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
            .andReturn()
            .getResponse();
    final var stored =
        Instant.parse(mapper.readTree(response.getContentAsString()).get("stored").asText());
    final var boundary = Instant.parse(response.getHeader("X-Experience-API-Consistent-Through"));
    assertFalse(stored.isAfter(boundary));
  }

  @TestComponent
  @RestController
  static class PlainController {

    @PostMapping("/plain")
    PlainRecord echo(@RequestBody PlainRecord record) {
      return record;
    }
  }

  record PlainRecord(String nullableValue) {}
}
