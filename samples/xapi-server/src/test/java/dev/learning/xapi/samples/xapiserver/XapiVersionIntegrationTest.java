/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class XapiVersionIntegrationTest {

  private static final String VERSION_HEADER = "X-Experience-API-Version";
  private static final String CONSISTENT_THROUGH = "X-Experience-API-Consistent-Through";
  private static final String ABOUT = "/xapi/about";
  private static final String STATEMENTS = "/xapi/statements";
  private static final String STATE =
      "/xapi/activities/state?activityId=https%3A%2F%2Fexample.com%2Factivity"
          + "&agent=%7B%22mbox%22%3A%22mailto%3Aversion%40example.com%22%7D";

  @LocalServerPort private int port;

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"1.0.3", "malformed", "2.0.0"})
  void whenRequestingAboutThenGetAndHeadMatchRegardlessOfVersion(String version) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var get = send(client, request(ABOUT, version).GET());
      var head =
          send(client, request(ABOUT, version).method("HEAD", HttpRequest.BodyPublishers.noBody()));

      assertEquals(200, get.statusCode());
      assertEquals("{\"version\":[\"1.0.3\"]}", get.body());
      assertEquals(get.statusCode(), head.statusCode());
      assertEquals("", head.body());
      assertEquals(
          "application/json", get.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow());
      assertEquals(
          get.body().length(),
          get.headers().firstValueAsLong(HttpHeaders.CONTENT_LENGTH).orElseThrow());
      for (String header :
          new String[] {HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_LENGTH, VERSION_HEADER}) {
        assertEquals(get.headers().allValues(header), head.headers().allValues(header));
      }
      assertVersionHeader(get);
      assertTrue(get.headers().allValues(CONSISTENT_THROUGH).isEmpty());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"1.0", "1.0.0", "1.0.3", "1.0.4", "1.0.12345678901234567890"})
  void whenUsingTheAliasOrANumericPatchVersionThenTheRequestSucceeds(String version)
      throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var response = send(client, request(STATEMENTS, version).GET());
      assertEquals(200, response.statusCode(), response.body());
      assertStatementHeaders(response);
    }
  }

  @ParameterizedTest
  @CsvSource({
    ", Missing",
    "'', Malformed",
    "1.0., Malformed",
    "1.0.03, Malformed",
    "1.0.3-beta, Malformed",
    "'1.0.3, 1.0.4', Malformed",
    "0.95, Unsupported",
    "1.1.0, Unsupported",
    "2.0.0, Unsupported"
  })
  void whenRequestingStateWithAnInvalidVersionThenTheRequestIsRejected(
      String version, String problem) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var response = send(client, request(STATE, version).GET());
      assertVersionError(response, problem);
      assertTrue(response.headers().allValues(CONSISTENT_THROUGH).isEmpty());
    }
  }

  @Test
  void whenSendingRepeatedVersionHeadersThenTheRequestIsRejected() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var response = send(client, request(STATEMENTS, "1.0.3").header(VERSION_HEADER, "1.0.4"));
      assertVersionError(response, "Malformed");
      assertStatementHeaders(response);
    }
  }

  @Test
  void whenRequestingPercentEncodedResourcePathsThenVersionRulesStillApply() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var about = send(client, request("/xapi/%61bout", null).GET());
      assertEquals(200, about.statusCode());
      assertVersionHeader(about);

      var statements = send(client, request("/%78api/statements", null).GET());
      assertVersionError(statements, "Missing");
      assertStatementHeaders(statements);
    }
  }

  @Test
  void whenSendingTheVersionInAnAlternateFormThenTheTranslatedRequestSucceeds() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var response = send(client, alternate(STATEMENTS, "GET", "x-experience-api-version=1.0.4"));
      assertEquals(200, response.statusCode(), response.body());
      assertStatementHeaders(response);

      var about = send(client, alternate(ABOUT, "HEAD", VERSION_HEADER + "=invalid"));
      assertEquals(200, about.statusCode());
      assertEquals("", about.body());
      assertVersionHeader(about);
    }
  }

  @Test
  void whenAnAlternateWriteIsRejectedThenBothHeadersAreSentAndNoStatementIsStored()
      throws Exception {
    var id = UUID.randomUUID();
    var statement =
        """
        {"actor":{"mbox":"mailto:version@example.com"},
         "verb":{"id":"http://adlnet.gov/expapi/verbs/completed"},
         "object":{"id":"https://example.com/version-test"}}
        """;
    var form =
        "statementId=" + id + "&content=" + URLEncoder.encode(statement, StandardCharsets.UTF_8);
    try (var client = HttpClient.newHttpClient()) {
      var missing = send(client, alternate(STATEMENTS, "PUT", form));
      assertVersionError(missing, "Missing");
      assertStatementHeaders(missing);

      var unsupported =
          send(
              client,
              alternate(STATEMENTS, "PUT", form + "&" + VERSION_HEADER + "=2.0.0")
                  .header(VERSION_HEADER, "1.0.3"));
      assertVersionError(unsupported, "Unsupported");
      assertStatementHeaders(unsupported);

      var lookup = request(STATEMENTS + "?statementId=" + id, "1.0.3");
      assertEquals(404, send(client, lookup.GET()).statusCode());
      var accepted =
          send(client, alternate(STATEMENTS, "PUT", form + "&" + VERSION_HEADER + "=1.0"));
      assertEquals(204, accepted.statusCode(), accepted.body());
      assertEquals(200, send(client, lookup.GET()).statusCode());
    }
  }

  private HttpRequest.Builder request(String path, String version) {
    var request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(10));
    if (version != null) {
      request.header(VERSION_HEADER, version);
    }
    return request;
  }

  private HttpRequest.Builder alternate(String path, String method, String form) {
    return request(path + "?method=" + method, null)
        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
        .POST(HttpRequest.BodyPublishers.ofString(form));
  }

  private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
      throws Exception {
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static void assertVersionHeader(HttpResponse<String> response) {
    assertEquals("1.0.3", response.headers().firstValue(VERSION_HEADER).orElseThrow());
  }

  private static void assertStatementHeaders(HttpResponse<String> response) {
    assertVersionHeader(response);
    Instant.parse(response.headers().firstValue(CONSISTENT_THROUGH).orElseThrow());
  }

  private static void assertVersionError(HttpResponse<String> response, String problem) {
    assertEquals(400, response.statusCode(), response.body());
    assertThat(response.body(), startsWith(problem));
    assertThat(response.body(), containsString(VERSION_HEADER));
    assertVersionHeader(response);
  }
}
