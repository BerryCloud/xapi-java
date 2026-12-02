/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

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
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

@Import(TestBasicAuthentication.class)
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

  @Test
  void whenPreflightingWithNoOriginsConfiguredThenCrossOriginAccessIsDenied() throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + STATEMENTS))
            .timeout(Duration.ofSeconds(10))
            .header(HttpHeaders.ORIGIN, "https://lms.example.com")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody());

    try (var client = HttpClient.newHttpClient()) {
      var response = send(client, request);

      assertThat(response.statusCode(), is(403));
      assertThat(
          response.headers().allValues(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN), is(empty()));
      assertVersionHeader(response);
    }
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"1.0.3", "malformed", "2.0.0"})
  void whenRequestingAboutThenGetAndHeadMatchRegardlessOfVersion(String version) throws Exception {
    var getRequest = request(ABOUT, version).GET();
    var headRequest = request(ABOUT, version).method("HEAD", HttpRequest.BodyPublishers.noBody());

    try (var client = HttpClient.newHttpClient()) {
      // When requesting About with GET and HEAD
      var get = send(client, getRequest);
      var head = send(client, headRequest);

      // Then both responses describe the same representation and HEAD has an empty body
      assertThat(get.statusCode(), is(200));
      assertThat(get.body(), is("{\"version\":[\"1.0.3\"]}"));
      assertThat(head.statusCode(), is(get.statusCode()));
      assertThat(head.body(), is(""));
      assertThat(
          get.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow(), is("application/json"));
      assertThat(
          get.headers().firstValueAsLong(HttpHeaders.CONTENT_LENGTH).orElseThrow(),
          is((long) get.body().length()));
      for (String header :
          new String[] {HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_LENGTH, VERSION_HEADER}) {
        assertThat(head.headers().allValues(header), is(get.headers().allValues(header)));
      }
      assertVersionHeader(get);
      assertThat(get.headers().allValues(CONSISTENT_THROUGH), is(empty()));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"1.0", "1.0.0", "1.0.3", "1.0.4", "1.0.12345678901234567890"})
  void whenUsingTheAliasOrANumericPatchVersionThenTheRequestSucceeds(String version)
      throws Exception {
    var request = request(STATEMENTS, version).GET();

    try (var client = HttpClient.newHttpClient()) {
      // When requesting statements with the supplied version
      var response = send(client, request);

      // Then the request succeeds with both xAPI response headers
      assertThat(response.body(), response.statusCode(), is(200));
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
    var request = request(STATE, version).GET();

    try (var client = HttpClient.newHttpClient()) {
      // When requesting state with an invalid version
      var response = send(client, request);

      // Then the response explains the rejection and advertises the supported version
      assertVersionError(response, problem);
      assertVersionHeader(response);
      assertThat(response.headers().allValues(CONSISTENT_THROUGH), is(empty()));
    }
  }

  @Test
  void whenSendingRepeatedVersionHeadersThenTheRequestIsRejected() throws Exception {
    var request = request(STATEMENTS, "1.0.3").header(VERSION_HEADER, "1.0.4").GET();

    try (var client = HttpClient.newHttpClient()) {
      // When sending repeated version headers
      var response = send(client, request);

      // Then the response rejects the malformed header and includes both xAPI headers
      assertVersionError(response, "Malformed");
      assertStatementHeaders(response);
    }
  }

  @Test
  void whenRequestingPercentEncodedAboutWithoutAVersionThenTheRequestSucceeds() throws Exception {
    var request = request("/xapi/%61bout", null).GET();

    try (var client = HttpClient.newHttpClient()) {
      // When requesting a percent-encoded About path without a version
      var response = send(client, request);

      // Then About responds successfully and advertises the supported version
      assertThat(response.statusCode(), is(200));
      assertVersionHeader(response);
    }
  }

  @Test
  void whenRequestingPercentEncodedStatementsWithoutAVersionThenTheRequestIsRejected()
      throws Exception {
    var request = request("/%78api/statements", null).GET();

    try (var client = HttpClient.newHttpClient()) {
      // When requesting a percent-encoded Statement Resource path without a version
      var response = send(client, request);

      // Then the request is rejected with both xAPI response headers
      assertVersionError(response, "Missing");
      assertStatementHeaders(response);
    }
  }

  @Test
  void whenSendingTheVersionInAnAlternateFormThenTheTranslatedRequestSucceeds() throws Exception {
    var request = alternate(STATEMENTS, "GET", "x-experience-api-version=1.0.4");

    try (var client = HttpClient.newHttpClient()) {
      // When sending the version in an alternate form
      var response = send(client, request);

      // Then the translated statement request succeeds with both xAPI response headers
      assertThat(response.body(), response.statusCode(), is(200));
      assertStatementHeaders(response);
    }
  }

  @Test
  void whenSendingAnInvalidVersionInAnAlternateAboutHeadThenTheResponseIsOkAndEmpty()
      throws Exception {
    var request = alternate(ABOUT, "HEAD", VERSION_HEADER + "=invalid");

    try (var client = HttpClient.newHttpClient()) {
      // When sending an invalid version in an alternate About HEAD request
      var response = send(client, request);

      // Then the response succeeds with the version header and an empty body
      assertThat(response.statusCode(), is(200));
      assertThat(response.body(), is(""));
      assertVersionHeader(response);
    }
  }

  @ParameterizedTest
  @CsvSource({", Missing", "2.0.0, Unsupported"})
  void whenPuttingAnAlternateStatementWithAnInvalidVersionThenRejectsAndStoresNothing(
      String version, String problem) throws Exception {
    var id = UUID.randomUUID();
    var form = statementForm(id);
    var request =
        version == null
            ? alternate(STATEMENTS, "PUT", form)
            : alternate(STATEMENTS, "PUT", form + "&" + VERSION_HEADER + "=" + version)
                .header(VERSION_HEADER, "1.0.3");
    var lookup = request(STATEMENTS + "?statementId=" + id, "1.0.3").GET();

    try (var client = HttpClient.newHttpClient()) {
      // When putting a statement with an invalid alternate request version
      var response = send(client, request);

      // Then the write is rejected with both headers and the statement is absent
      assertVersionError(response, problem);
      assertStatementHeaders(response);
      assertThat(send(client, lookup).statusCode(), is(404));
    }
  }

  @Test
  void whenPuttingAnAlternateStatementWithTheVersionAliasThenStoresTheStatement() throws Exception {
    var id = UUID.randomUUID();
    var request = alternate(STATEMENTS, "PUT", statementForm(id) + "&" + VERSION_HEADER + "=1.0");
    var lookup = request(STATEMENTS + "?statementId=" + id, "1.0.3").GET();

    try (var client = HttpClient.newHttpClient()) {
      // When putting a statement with the version alias in the form
      var response = send(client, request);

      // Then the statement is stored and can be retrieved
      assertThat(response.body(), response.statusCode(), is(204));
      assertThat(send(client, lookup).statusCode(), is(200));
    }
  }

  private static String statementForm(UUID id) {
    var statement =
        """
        {"actor":{"mbox":"mailto:version@example.com"},
         "verb":{"id":"http://adlnet.gov/expapi/verbs/completed"},
         "object":{"id":"https://example.com/version-test"}}
        """;
    return "statementId=" + id + "&content=" + URLEncoder.encode(statement, StandardCharsets.UTF_8);
  }

  private HttpRequest.Builder request(String path, String version) {
    var request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
            .timeout(Duration.ofSeconds(10));
    if (version != null) {
      request.header(VERSION_HEADER, version);
    }
    return request;
  }

  private HttpRequest.Builder alternate(String path, String method, String form) {
    return request(path + "?method=" + method, null)
        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
        .POST(
            HttpRequest.BodyPublishers.ofString(
                form
                    + "&Authorization="
                    + URLEncoder.encode(
                        TestBasicAuthentication.AUTHORIZATION, StandardCharsets.UTF_8)));
  }

  private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
      throws Exception {
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static void assertVersionHeader(HttpResponse<String> response) {
    assertThat(response.headers().firstValue(VERSION_HEADER).orElseThrow(), is("1.0.3"));
  }

  private static void assertStatementHeaders(HttpResponse<String> response) {
    assertVersionHeader(response);
    Instant.parse(response.headers().firstValue(CONSISTENT_THROUGH).orElseThrow());
  }

  private static void assertVersionError(HttpResponse<String> response, String problem) {
    assertThat(response.body(), response.statusCode(), is(400));
    assertThat(response.body(), startsWith(problem));
    assertThat(response.body(), containsString(VERSION_HEADER));
  }
}
