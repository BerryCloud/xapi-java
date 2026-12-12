/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Import(TestBasicAuthentication.class)
@SpringBootTest
@AutoConfigureMockMvc
class AlternateRequestSyntaxIntegrationTest {

  private static final String STATEMENT =
      """
      {"actor":{"mbox":"mailto:alternate@example.com"},
       "verb":{"id":"https://example.com/verb"},
       "object":{"id":"https://example.com/activity"}}
      """;
  private static final String STATE_ENDPOINT = "/xapi/activities/state";
  private static final String STATE_BODY = "{\"text\":\"café + 日本語 & = %\"}";

  @Autowired private MockMvc mvc;

  @Test
  void whenPuttingAlternateStatementThenBothRequestSyntaxesRetrieveStatement() throws Exception {
    var id = UUID.randomUUID();
    var body =
        "statementId=" + id + "&Content-Type=application%2Fjson&content=" + encode(STATEMENT);

    // When Putting Alternate Statement
    mvc.perform(alternate("/xapi/statements", "PUT", body))

        // Then Both Request Syntaxes Retrieve Statement
        .andExpect(status().isNoContent());
    mvc.perform(alternate("/xapi/statements", "GET", "statementId=" + id))

        // Then Both Request Syntaxes Retrieve Statement
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id.toString()));
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", id.toString()))

        // Then Both Request Syntaxes Retrieve Statement
        .andExpect(status().isOk());
  }

  @Test
  void whenPostingAlternateStatementThenReturnsGeneratedId() throws Exception {
    var body = "content=" + encode(STATEMENT);

    // When Posting Alternate Statement
    mvc.perform(alternate("/xapi/statements", "POST", body))

        // Then Returns Generated Id
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0]").isString());
  }

  @Test
  void givenStoredStateWhenGettingAlternateStateThenReturnsUtf8ContentAndMediaType()
      throws Exception {
    var parameters = stateParameters();
    // Given Stored State
    putState(parameters);

    // When Getting Alternate State
    mvc.perform(alternate(STATE_ENDPOINT, "GET", parameters))

        // Then Returns Utf8 Content And Media Type
        .andExpect(status().isOk())
        .andExpect(content().bytes(STATE_BODY.getBytes(StandardCharsets.UTF_8)))
        .andExpect(content().contentType("application/json"));
  }

  @Test
  void givenStoredStateWhenPuttingAlternateStateWithStaleTagThenPreconditionFails()
      throws Exception {
    var parameters = stateParameters();
    // Given Stored State
    putState(parameters);

    // When Putting Alternate State With Stale Tag
    mvc.perform(
            alternate(
                STATE_ENDPOINT, "PUT", parameters + "&If-Match=%22wrong%22&content=replacement"))

        // Then Precondition Fails
        .andExpect(status().isPreconditionFailed());
  }

  @Test
  void givenStoredStateWhenPostingAlternateStateWithCurrentTagThenMergesJsonContent()
      throws Exception {
    var parameters = stateParameters();
    // Given Stored State
    putState(parameters);
    var etag =
        mvc.perform(alternate(STATE_ENDPOINT, "GET", parameters))
            .andExpect(status().isOk())
            .andExpect(header().exists(HttpHeaders.ETAG))
            .andReturn()
            .getResponse()
            .getHeader(HttpHeaders.ETAG);
    var body =
        parameters
            + "&Content-Type=application%2Fjson&If-Match="
            + encode(etag)
            + "&content="
            + encode("{\"updated\":true}");

    // When Posting Alternate State With Current Tag
    mvc.perform(alternate(STATE_ENDPOINT, "POST", body))

        // Then Merges Json Content
        .andExpect(status().isNoContent());
    mvc.perform(alternate(STATE_ENDPOINT, "GET", parameters))

        // Then Merges Json Content
        .andExpect(jsonPath("$.text").value("café + 日本語 & = %"))
        .andExpect(jsonPath("$.updated").value(true));
  }

  @Test
  void givenStoredStateWhenDeletingAlternateStateThenStateIsNotFound() throws Exception {
    var parameters = stateParameters();
    // Given Stored State
    putState(parameters);

    // When Deleting Alternate State
    mvc.perform(alternate(STATE_ENDPOINT, "DELETE", parameters))

        // Then State Is Not Found
        .andExpect(status().isNoContent());
    mvc.perform(alternate(STATE_ENDPOINT, "GET", parameters))

        // Then State Is Not Found
        .andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "&content=%7B%7D"})
  void whenPuttingAlternateStatementWithInvalidContentThenStatusIsBadRequest(String content)
      throws Exception {
    var body = "statementId=" + UUID.randomUUID() + content;

    // When Putting Alternate Statement With Invalid Content
    mvc.perform(alternate("/xapi/statements", "PUT", body))

        // Then Status Is Bad Request
        .andExpect(status().isBadRequest());
  }

  @Test
  void whenPostingAlternateRequestWithoutFormMediaTypeThenRejectsWithXapiHeaders()
      throws Exception {

    // When Posting Alternate Request Without Form Media Type
    mvc.perform(post("/xapi/statements?method=GET&limit=1"))

        // Then Rejects With Xapi Headers
        .andExpect(status().isBadRequest())
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().exists("X-Experience-API-Consistent-Through"));
  }

  // Fixtures and requests

  private static String stateParameters() {
    return "activityId="
        + encode("https://example.com/alternate")
        + "&agent="
        + encode("{\"mbox\":\"mailto:alternate@example.com\"}")
        + "&stateId="
        + UUID.randomUUID();
  }

  private void putState(String parameters) throws Exception {
    mvc.perform(
            alternate(
                STATE_ENDPOINT,
                "PUT",
                parameters + "&Content-Type=application%2Fjson&content=" + encode(STATE_BODY)))
        .andExpect(status().isNoContent());
  }

  private static MockHttpServletRequestBuilder alternate(String path, String method, String body) {
    return post(path + "?method=" + method)
        .contentType("application/x-www-form-urlencoded")
        .content(
            (body
                    + "&X-Experience-API-Version=1.0.3&Authorization="
                    + encode(TestBasicAuthentication.AUTHORIZATION))
                .getBytes(StandardCharsets.UTF_8));
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
