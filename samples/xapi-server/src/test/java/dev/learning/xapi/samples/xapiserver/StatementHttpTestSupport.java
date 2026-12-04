/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementReference;
import dev.learning.xapi.model.SubStatement;
import dev.learning.xapi.model.Verb;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** HTTP transport and persistence checks shared by statement integration tests. */
@Import(TestBasicAuthentication.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
abstract class StatementHttpTestSupport {

  static final String BOUNDARY = "xapi-test-boundary";
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort private int port;

  @Autowired
  @Qualifier("xapiJsonMapper")
  ObjectMapper mapper;

  @Autowired private StatementRepository statements;
  @Autowired private AttachmentRepository attachments;

  Counts counts() {
    return new Counts(statements.count(), attachments.count());
  }

  boolean attachmentExists(Attachment value) {
    return attachments.existsById(value.getSha2());
  }

  void store(Statement... values) throws Exception {
    assertThat(postMultipart(multipart(values)).statusCode(), is(200));
  }

  void voidStatement(Statement target) throws Exception {
    final var voiding =
        statement()
            .withVerb(Verb.VOIDED)
            .withObject(StatementReference.builder().id(target.getId()).build());
    assertThat(postJson(voiding).statusCode(), is(200));
  }

  HttpResponse<byte[]> upload(String method, Statement value) throws Exception {
    return upload(base(), method, value);
  }

  HttpResponse<byte[]> upload(String server, String method, Statement value) throws Exception {
    return send(
        server,
        method,
        method.equals("PUT") ? "?statementId=" + value.getId() : "",
        multipart(value),
        multipartType());
  }

  HttpResponse<byte[]> postMultipart(byte[] body) throws Exception {
    return send("POST", "", body, multipartType());
  }

  HttpResponse<byte[]> postFixture(String name) throws Exception {
    try (final var input = new ClassPathResource("statements/multipart/" + name).getInputStream()) {
      return postMultipart(input.readAllBytes());
    }
  }

  HttpResponse<byte[]> postJson(Object body) throws Exception {
    return send("POST", "", mapper.writeValueAsBytes(body), "application/json");
  }

  HttpResponse<byte[]> putJson(Statement value) throws Exception {
    return send(
        "PUT",
        "?statementId=" + value.getId(),
        mapper.writeValueAsBytes(value),
        "application/json");
  }

  HttpResponse<byte[]> postMetadata(Statement value, boolean multipart) throws Exception {
    return multipart ? postMultipart(multipart(value)) : postJson(value);
  }

  HttpResponse<byte[]> get(String query) throws Exception {
    return get(query, null);
  }

  HttpResponse<byte[]> get(String query, String acceptLanguage) throws Exception {
    final var path = query.startsWith("?") ? "/xapi/statements" + query : query;
    final var request =
        HttpRequest.newBuilder(URI.create(base() + path))
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
            .header("X-Experience-API-Version", "1.0.3");
    if (acceptLanguage != null) {
      request.header("Accept-Language", acceptLanguage);
    }
    return HTTP.send(request.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  JsonNode getJson(String query) throws Exception {
    return getJson(query, null);
  }

  JsonNode getJson(String query, String acceptLanguage) throws Exception {
    final var response = get(query, acceptLanguage);
    assertEquals(
        200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
    return mapper.readTree(response.body());
  }

  Received getMultipart(UUID id) throws Exception {
    return getMultipart("?statementId=" + id + "&attachments=true");
  }

  Received getMultipart(String query) throws Exception {
    final var response = get(query);
    assertEquals(
        200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
    final var type =
        MediaType.parseMediaType(response.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(MediaType.MULTIPART_MIXED.isCompatibleWith(type));
    final var chunks =
        new String(response.body(), StandardCharsets.ISO_8859_1)
            .split(java.util.regex.Pattern.quote("--" + type.getParameter("boundary")));
    final var parts = new ArrayList<Part>();
    JsonNode json = null;
    for (int i = 1; i < chunks.length - 1; i++) {
      final int end = chunks[i].indexOf("\r\n\r\n");
      final var bytes =
          chunks[i]
              .substring(end + 4, chunks[i].length() - 2)
              .getBytes(StandardCharsets.ISO_8859_1);
      if (i == 1) {
        json = mapper.readTree(bytes);
      } else {
        parts.add(new Part(chunks[i].substring(2, end) + "\r\n", bytes));
      }
    }
    assertNotNull(json);
    return new Received(json, parts);
  }

  byte[] multipart(Statement... values) throws Exception {
    final var contents = new LinkedHashMap<String, Attachment>();
    Arrays.stream(values)
        .flatMap(StatementHttpTestSupport::references)
        .filter(Attachment::hasContent)
        .forEach(value -> contents.putIfAbsent(value.getSha2(), value));
    return multipartBody(
        values.length == 1 ? values[0] : List.of(values),
        contents.values().stream().map(StatementHttpTestSupport::part).toArray(Part[]::new));
  }

  byte[] multipartBody(Object json, Part... parts) throws Exception {
    final var output = new ByteArrayOutputStream();
    output.write(
        ("--" + BOUNDARY + "\r\nContent-Type: application/json\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    output.write(mapper.writeValueAsBytes(json));
    for (final var part : parts) {
      output.write(
          ("\r\n--" + BOUNDARY + "\r\n" + part.headers() + "\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      output.write(part.bytes());
    }
    output.write(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    return output.toByteArray();
  }

  static Part part(Attachment value) {
    return new Part(
        "Content-Type: "
            + value.getContentType()
            + "\r\nContent-Transfer-Encoding: binary\r\nX-Experience-API-Hash: "
            + value.getSha2()
            + "\r\n",
        value.getContent());
  }

  private static Stream<Attachment> references(Statement value) {
    final var outer =
        value.getAttachments() == null
            ? Stream.<Attachment>empty()
            : value.getAttachments().stream();
    return value.getObject() instanceof SubStatement sub && sub.getAttachments() != null
        ? Stream.concat(outer, sub.getAttachments().stream())
        : outer;
  }

  private HttpResponse<byte[]> send(String method, String query, byte[] body, String contentType)
      throws Exception {
    return send(base(), method, query, body, contentType);
  }

  private HttpResponse<byte[]> send(
      String server, String method, String query, byte[] body, String contentType)
      throws Exception {
    return HTTP.send(
        HttpRequest.newBuilder(URI.create(server + "/xapi/statements" + query))
            .header("Authorization", TestBasicAuthentication.AUTHORIZATION)
            .header("Content-Type", contentType)
            .header("X-Experience-API-Version", "1.0.3")
            .method(method, HttpRequest.BodyPublishers.ofByteArray(body))
            .build(),
        HttpResponse.BodyHandlers.ofByteArray());
  }

  private static String multipartType() {
    return "multipart/mixed; boundary=\"" + BOUNDARY + "\"";
  }

  String base() {
    return "http://localhost:" + port;
  }

  record Counts(long statements, long attachments) {}

  record Received(JsonNode json, List<Part> parts) {}

  record Part(String headers, byte[] bytes) {}
}
