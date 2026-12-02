/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestBasicAuthentication.class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties =
        "xapi.security.cors.allowed-origins="
            + CorsIntegrationTest.LMS
            + ","
            + CorsIntegrationTest.CDN)
class CorsIntegrationTest {

  static final String LMS = "https://lms.example.com";
  static final String CDN = "https://courses.example-cdn.com:8443";

  private static final String STATEMENTS = "/xapi/statements";
  private static final String STATE = "/xapi/activities/state";
  private static final String CONSISTENT_THROUGH = "X-Experience-API-Consistent-Through";
  private static final String FORM_VERSION =
      XapiProtocol.VERSION_HEADER + "=" + XapiProtocol.VERSION;
  private static final String FORM_AUTHORIZATION =
      "&Authorization=" + encode(TestBasicAuthentication.AUTHORIZATION);
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort private int port;
  @Autowired private ObjectMapper mapper;

  @AfterAll
  static void closeClient() {
    HTTP.close();
  }

  @ParameterizedTest
  @ValueSource(strings = {LMS, CDN})
  void whenAnAllowedOriginPreflightsThenItSucceedsWithoutCredentialsOrVersion(String origin)
      throws Exception {
    var request = preflight(STATEMENTS + "?method=PUT", origin);

    var response = send(request);

    assertThat(response.statusCode(), is(200));
    assertCorsHeaders(response, origin);
    assertThat(response.headers().allValues(XapiProtocol.VERSION_HEADER), is(List.of("1.0.3")));
    assertThat(
        headerValues(response, HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS),
        containsInAnyOrder("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS"));
    assertThat(
        headerValues(response, HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS),
        containsInAnyOrder(
            "Authorization",
            "Content-Type",
            XapiProtocol.VERSION_HEADER,
            "If-Match",
            "If-None-Match"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"https://lms.example.com.evil.example", "https://courses.example-cdn.com", "null"})
  void whenAnUnlistedOriginPreflightsThenItIsDenied(String origin) throws Exception {
    var response = send(preflight(STATEMENTS, origin));

    assertThat(response.statusCode(), is(403));
    assertThat(response.headers().allValues(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN), is(empty()));
    assertThat(headerValues(response, HttpHeaders.VARY), hasItem(HttpHeaders.ORIGIN));
  }

  @Test
  void whenAnAllowedOriginPreflightsOutsideXapiThenItReceivesNoCorsAccess() throws Exception {
    var response = send(preflight("/xapi-other/statements", LMS));

    assertThat(response.headers().allValues(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN), is(empty()));
  }

  @Test
  void whenAnAllowedOriginOmitsCredentialsThenTheErrorIncludesCorsHeaders() throws Exception {
    var request = request(STATEMENTS, LMS).header(XapiProtocol.VERSION_HEADER, "1.0.3");

    var response = send(request);

    assertThat(response.statusCode(), is(401));
    assertThat(
        response.headers().firstValue(HttpHeaders.WWW_AUTHENTICATE).orElseThrow(),
        startsWith("Basic"));
    assertCorsHeaders(response, LMS);
  }

  @Test
  void whenAnAllowedOriginOmitsTheVersionThenTheErrorIncludesCorsHeaders() throws Exception {
    var response = send(request(STATEMENTS, LMS));

    assertThat(response.statusCode(), is(400));
    assertCorsHeaders(response, LMS);
  }

  @Test
  void whenAnAllowedCourseWritesAnAlternateStatementThenItCanReadTheAuthenticatedStatement()
      throws Exception {
    var statement = statement();
    var form =
        "statementId="
            + statement.getId()
            + "&content="
            + encode(mapper.writeValueAsString(statement));

    var write = send(alternate(STATEMENTS, "PUT", form + FORM_AUTHORIZATION));
    var read =
        send(alternate(STATEMENTS, "GET", "statementId=" + statement.getId() + FORM_AUTHORIZATION));

    assertThat(write.statusCode(), is(204));
    assertCorsHeaders(write, LMS);
    assertThat(read.statusCode(), is(200));
    assertCorsHeaders(read, LMS);
    var stored = mapper.readTree(read.body());
    assertThat(stored.path("id").asText(), is(statement.getId().toString()));
    JsonNode expectedAuthority = mapper.valueToTree(TestBasicAuthentication.AUTHORITY);
    assertThat(stored.path("authority"), is(expectedAuthority));
    assertThat(read.headers().firstValue(CONSISTENT_THROUGH).isPresent(), is(true));
  }

  @Test
  void whenAnAllowedCourseSavesAnAlternateBookmarkThenItCanResumeFromThatBookmark()
      throws Exception {
    var parameters =
        "activityId="
            + encode("https://example.com/course")
            + "&agent="
            + encode("{\"mbox\":\"mailto:learner@example.com\"}")
            + "&stateId=bookmark-"
            + UUID.randomUUID()
            + FORM_AUTHORIZATION;
    var bookmark = "{\"slide\":\"café + 3\"}";

    var save = send(alternate(STATE, "PUT", parameters + "&content=" + encode(bookmark)));
    var resume = send(alternate(STATE, "GET", parameters));

    assertThat(save.statusCode(), is(204));
    assertCorsHeaders(save, LMS);
    assertThat(resume.statusCode(), is(200));
    assertThat(resume.body(), is(bookmark));
    assertThat(
        resume.headers().firstValue(HttpHeaders.ETAG).orElseThrow(),
        is(StateService.etag(bookmark.getBytes(StandardCharsets.UTF_8))));
    assertCorsHeaders(resume, LMS);
  }

  @Test
  void whenAnAllowedOriginUsesHttpBasicAndOnlyAFormVersionThenCsrfRejectsTheWrite()
      throws Exception {
    var statement = statement();
    var parameters = "statementId=" + statement.getId();
    var form = parameters + "&content=" + encode(mapper.writeValueAsString(statement));
    var request =
        alternate(STATEMENTS, "PUT", form)
            .header(HttpHeaders.AUTHORIZATION, TestBasicAuthentication.AUTHORIZATION);

    var response = send(request);

    assertThat(response.statusCode(), is(403));
    assertCorsHeaders(response, LMS);
    assertThat(
        send(alternate(STATEMENTS, "GET", parameters + FORM_AUTHORIZATION)).statusCode(), is(404));
  }

  private HttpRequest.Builder preflight(String path, String origin) {
    return request(path, origin)
        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
        .header(
            HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
            "Authorization, Content-Type, X-Experience-API-Version, If-Match, If-None-Match");
  }

  private HttpRequest.Builder alternate(String path, String method, String form) {
    return request(path + "?method=" + method, LMS)
        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
        .POST(HttpRequest.BodyPublishers.ofString(FORM_VERSION + "&" + form));
  }

  private HttpRequest.Builder request(String path, String origin) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .timeout(Duration.ofSeconds(10))
        .header(HttpHeaders.ORIGIN, origin);
  }

  private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static void assertCorsHeaders(HttpResponse<String> response, String origin) {
    assertThat(
        response.headers().allValues(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN), is(List.of(origin)));
    assertThat(
        response.headers().allValues(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS), is(empty()));
    assertThat(headerValues(response, HttpHeaders.VARY), hasItem(HttpHeaders.ORIGIN));
    assertThat(
        headerValues(response, HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS),
        containsInAnyOrder(
            HttpHeaders.ETAG,
            HttpHeaders.LOCATION,
            XapiProtocol.VERSION_HEADER,
            CONSISTENT_THROUGH));
  }

  private static List<String> headerValues(HttpResponse<String> response, String header) {
    return response.headers().allValues(header).stream()
        .flatMap(value -> Arrays.stream(value.split(",\\s*")))
        .toList();
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
