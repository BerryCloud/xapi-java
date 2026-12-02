/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.learning.xapi.model.Account;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Statement;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestBasicAuthentication.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthenticationIntegrationTest {

  private static final String STATEMENTS = "/xapi/statements";
  private static final String AUDIENCE = "https://example.com/lrs";
  private static final String SUBJECT = "sso-client-id";
  private static final RSAKey SIGNING_KEY = signingKey();
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final HttpServer IDENTITY_PROVIDER = identityProvider();
  private static final String ISSUER =
      "http://127.0.0.1:" + IDENTITY_PROVIDER.getAddress().getPort();

  @LocalServerPort private int port;
  @Autowired private ObjectMapper mapper;

  @DynamicPropertySource
  static void tokenConfiguration(DynamicPropertyRegistry registry) {
    registry.add("xapi.security.jwt.issuer-uri", () -> ISSUER);
    registry.add("xapi.security.jwt.audience", () -> AUDIENCE);
  }

  @AfterAll
  static void stopIdentityProvider() {
    IDENTITY_PROVIDER.stop(0);
    HTTP.close();
  }

  @Test
  void whenGettingOrHeadingAboutWithoutCredentialsThenItIsPublic() throws Exception {
    var get = send(request("/xapi/about"));
    var head = send(request("/xapi/about").method("HEAD", HttpRequest.BodyPublishers.noBody()));

    assertThat(get.statusCode(), is(200));
    assertThat(mapper.readTree(get.body()).path("version").path(0).asText(), is("1.0.3"));
    assertThat(head.statusCode(), is(200));
    assertThat(head.body(), is(""));
    assertThat(head.headers().firstValue("X-Experience-API-Version").orElseThrow(), is("1.0.3"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/xapi/activities/state",
        "/xapi/activities/profile",
        "/xapi/agents/profile",
        "/xapi/agents",
        "/xapi/activities"
      })
  void whenGettingProtectedResourcesWithoutCredentialsThenReturnsUnauthorized(String path)
      throws Exception {
    var response = send(request(path));

    assertThat(response.statusCode(), is(401));
    assertThat(
        response.headers().firstValue("X-Experience-API-Version").orElseThrow(), is("1.0.3"));
    assertThat(
        response.headers().firstValue("WWW-Authenticate").orElseThrow(), startsWith("Basic"));
  }

  @Test
  void whenPostingToAboutWithoutCredentialsThenReturnsUnauthorized() throws Exception {
    var response = send(request("/xapi/about").POST(HttpRequest.BodyPublishers.noBody()));

    assertThat(response.statusCode(), is(401));
  }

  @Test
  void whenGettingStatementsWithoutCredentialsThenReturnsUnauthorizedWithStatementHeaders()
      throws Exception {
    var response = send(request(STATEMENTS));

    assertStatementUnauthorized(response, "Basic");
  }

  @Test
  void whenUsingTheWrongBasicPasswordThenReturnsUnauthorizedWithStatementHeaders()
      throws Exception {
    var response =
        send(
            request(STATEMENTS)
                .header(
                    HttpHeaders.AUTHORIZATION,
                    TestBasicAuthentication.authorization("wrong-password")));

    assertStatementUnauthorized(response, "Basic");
  }

  @Test
  void whenUsingBasicCredentialsThenStoresTheBasicAccountAsAuthority() throws Exception {
    assertWritesStoreAuthority(
        TestBasicAuthentication.AUTHORIZATION, TestBasicAuthentication.AUTHORITY);
  }

  @Test
  void whenUsingABearerTokenThenStoresTheIssuerAndSubjectAsAuthority() throws Exception {
    var expected =
        Agent.builder()
            .account(Account.builder().homePage(URI.create(ISSUER)).name(SUBJECT).build())
            .build();

    assertWritesStoreAuthority(bearer(claims().build(), SIGNING_KEY), expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "expired",
        "not yet valid",
        "missing expiry",
        "wrong issuer",
        "wrong audience",
        "missing audience",
        "missing subject",
        "invalid signature"
      })
  void whenUsingAnInvalidBearerTokenThenReturnsUnauthorizedWithStatementHeaders(String problem)
      throws Exception {
    var claims = claims();
    switch (problem) {
      case "expired" -> claims.expirationTime(Date.from(Instant.now().minusSeconds(1)));
      case "not yet valid" -> claims.notBeforeTime(Date.from(Instant.now().plusSeconds(60)));
      case "missing expiry" -> claims.expirationTime(null);
      case "wrong issuer" -> claims.issuer("https://other-issuer.example.com");
      case "wrong audience" -> claims.audience("https://other-api.example.com");
      case "missing audience" -> claims.audience(List.of());
      case "missing subject" -> claims.subject(null);
      case "invalid signature" -> {}
      default -> throw new IllegalArgumentException(problem);
    }
    var token =
        bearer(claims.build(), problem.equals("invalid signature") ? signingKey() : SIGNING_KEY);

    var response = send(request(STATEMENTS).header(HttpHeaders.AUTHORIZATION, token));

    assertStatementUnauthorized(response, "Bearer");
  }

  @ParameterizedTest
  @ValueSource(strings = {"Basic", "Bearer"})
  void whenUsingAlternateWriteWithFormAuthorizationThenAuthenticates(String scheme)
      throws Exception {
    var authorization =
        scheme.equals("Basic")
            ? TestBasicAuthentication.AUTHORIZATION
            : bearer(claims().build(), SIGNING_KEY);
    var form =
        alternateStatementForm(statement())
            + "&aUtHoRiZaTiOn="
            + URLEncoder.encode(authorization, StandardCharsets.UTF_8);

    var response = send(alternateWrite(form));

    assertThat(response.statusCode(), is(204));
  }

  @Test
  void whenAlternateWriteUsesOnlyAmbientBasicAndFormVersionThenRejectsWithoutStoring()
      throws Exception {
    var submitted = statement();
    var form = alternateStatementForm(submitted);

    var response =
        send(
            alternateWrite(form)
                .header(HttpHeaders.AUTHORIZATION, TestBasicAuthentication.AUTHORIZATION)
                .header(HttpHeaders.ORIGIN, "https://other.example.com"));

    assertThat(response.statusCode(), is(403));
    var stored =
        send(
            request(STATEMENTS + "?statementId=" + submitted.getId())
                .header(HttpHeaders.AUTHORIZATION, TestBasicAuthentication.AUTHORIZATION));
    assertThat(stored.statusCode(), is(404));
  }

  @Test
  void whenAlternateWriteUsesBasicAndHttpVersionHeaderThenAccepts() throws Exception {
    var form = alternateStatementForm(statement());

    var response =
        send(
            alternateWrite(form)
                .header(HttpHeaders.AUTHORIZATION, TestBasicAuthentication.AUTHORIZATION)
                .header("X-Experience-API-Version", "1.0.3"));

    assertThat(response.statusCode(), is(204));
  }

  @Test
  void whenAlternateWriteHasNoCredentialsThenReturnsUnauthorized() throws Exception {
    var form = alternateStatementForm(statement());

    var response = send(alternateWrite(form));

    assertStatementUnauthorized(response, "Basic");
  }

  private HttpRequest.Builder alternateWrite(String form) {
    return HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + port + STATEMENTS + "?method=PUT"))
        .timeout(Duration.ofSeconds(10))
        .header(HttpHeaders.CONTENT_TYPE, "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString(form));
  }

  private String alternateStatementForm(Statement statement) {
    return "X-Experience-API-Version=1.0.3&statementId="
        + statement.getId()
        + "&content="
        + URLEncoder.encode(mapper.writeValueAsString(statement), StandardCharsets.UTF_8);
  }

  private void assertWritesStoreAuthority(String authorization, Agent expected) throws Exception {
    var supplied =
        statement().withAuthority(Agent.builder().mbox("mailto:untrusted@example.com").build());
    var post = statement();

    var putResponse = send(writeRequest(supplied, "PUT", authorization));
    var postResponse = send(writeRequest(post, "POST", authorization));

    assertThat(putResponse.statusCode(), is(204));
    assertThat(postResponse.statusCode(), is(200));
    JsonNode expectedAuthority = mapper.valueToTree(expected);
    for (var id : List.of(supplied.getId(), post.getId())) {
      var stored =
          send(
              request(STATEMENTS + "?statementId=" + id)
                  .header(HttpHeaders.AUTHORIZATION, authorization));
      assertThat(stored.statusCode(), is(200));
      assertThat(mapper.readTree(stored.body()).path("authority"), is(expectedAuthority));
    }
  }

  private HttpRequest.Builder writeRequest(
      Statement statement, String method, String authorization) {
    var path = method.equals("PUT") ? STATEMENTS + "?statementId=" + statement.getId() : STATEMENTS;
    return request(path)
        .header(HttpHeaders.AUTHORIZATION, authorization)
        .header(HttpHeaders.CONTENT_TYPE, "application/json")
        .method(
            method, HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(statement)));
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .timeout(Duration.ofSeconds(10))
        .header("X-Experience-API-Version", "1.0.3");
  }

  private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static void assertStatementUnauthorized(HttpResponse<String> response, String scheme) {
    assertThat(response.statusCode(), is(401));
    assertThat(response.headers().firstValue("WWW-Authenticate").orElseThrow(), startsWith(scheme));
    assertThat(
        response.headers().firstValue("X-Experience-API-Version").orElseThrow(), is("1.0.3"));
    Instant.parse(
        response.headers().firstValue("X-Experience-API-Consistent-Through").orElseThrow());
  }

  private static JWTClaimsSet.Builder claims() {
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(SUBJECT)
        .audience(AUDIENCE)
        .expirationTime(Date.from(Instant.now().plusSeconds(120)));
  }

  private static String bearer(JWTClaimsSet claims, RSAKey key) throws Exception {
    var token =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID("lrs-test-key")
                .type(new JOSEObjectType("at+jwt"))
                .build(),
            claims);
    token.sign(new RSASSASigner(key));
    return "Bearer " + token.serialize();
  }

  private static RSAKey signingKey() {
    try {
      return new RSAKeyGenerator(2048).keyID("lrs-test-key").generate();
    } catch (Exception e) {
      throw new IllegalStateException("Unable to create a test signing key", e);
    }
  }

  private static HttpServer identityProvider() {
    try {
      var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      var issuer = "http://127.0.0.1:" + server.getAddress().getPort();
      server.createContext(
          "/.well-known/openid-configuration",
          exchange ->
              json(
                  exchange,
                  """
              {"issuer":"%s","jwks_uri":"%s/jwks"}
              """
                      .formatted(issuer, issuer)));
      server.createContext(
          "/jwks",
          exchange ->
              json(exchange, "{\"keys\":[" + SIGNING_KEY.toPublicJWK().toJSONString() + "]}"));
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException("Unable to start the test issuer", e);
    }
  }

  private static void json(HttpExchange exchange, String body) throws IOException {
    try (exchange) {
      var bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
    }
  }
}
