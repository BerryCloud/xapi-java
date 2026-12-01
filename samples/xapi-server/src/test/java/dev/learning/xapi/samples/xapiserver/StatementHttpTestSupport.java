/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.client.XapiClient;
import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Group;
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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Shared HTTP fixtures and byte-preserving multipart transport for statement integration tests. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
abstract class StatementHttpTestSupport {

  static final String BOUNDARY = "xapi-test-boundary";
  static final byte[] BINARY = {0, 1, 13, 10, (byte) 0xff, (byte) 0x80, 42, 0, 13, 10};
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort private int port;

  @Autowired
  @Qualifier("xapiJsonMapper")
  ObjectMapper mapper;

  @Autowired private StatementRepository statements;
  @Autowired private AttachmentRepository attachments;

  static Statement statement() {
    return Statement.builder()
        .id(UUID.randomUUID())
        .agentActor(actor -> actor.name("Learner").mbox("mailto:learner@example.com"))
        .verb(Verb.ATTEMPTED)
        .activityObject(activity -> activity.id("https://example.com/activity"))
        .build();
  }

  static Attachment attachment(byte[] bytes) {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/attachment"))
        .addDisplay(Locale.ENGLISH, "Binary content")
        .contentType("application/octet-stream")
        .length(bytes.length)
        .content(bytes)
        .build();
  }

  static Attachment uniqueAttachment() {
    return attachment(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
  }

  static Statement withAttachments(Attachment... values) {
    return statement().withAttachments(List.of(values));
  }

  static Statement withNestedAttachment(Attachment value) {
    final var outer = statement();
    return outer.withObject(
        SubStatement.builder()
            .actor(outer.getActor())
            .verb(outer.getVerb())
            .object((Activity) outer.getObject())
            .attachments(List.of(value))
            .build());
  }

  static Attachment remoteAttachment() {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/file"))
        .addDisplay(Locale.ENGLISH, "Remote attachment")
        .contentType("text/plain")
        .length(123)
        .sha2("a".repeat(64))
        .fileUrl(URI.create("https://example.invalid/attachment"))
        .build();
  }

  static Attachment withLength(Attachment original, int length) {
    return Attachment.builder()
        .usageType(original.getUsageType())
        .display(original.getDisplay())
        .contentType(original.getContentType())
        .sha2(original.getSha2())
        .length(length)
        .build();
  }

  static byte[] allOctets() {
    final var bytes = new byte[32771];
    for (int i = 0; i < bytes.length; i++) {
      bytes[i] = (byte) i;
    }
    return bytes;
  }

  static Attachment sha2Attachment(byte[] bytes, String algorithm) throws Exception {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/attachment"))
        .addDisplay(Locale.ENGLISH, "SHA-2 attachment")
        .contentType("application/octet-stream")
        .length(bytes.length)
        .sha2(HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(bytes)))
        .fileUrl(URI.create("https://example.invalid/data"))
        .build();
  }

  static Statement groupStatement(boolean reversed) {
    final var first =
        Agent.builder()
            .name("First")
            .mbox(reversed ? "mailto:first@EXAMPLE.COM" : "mailto:first@example.com")
            .build();
    final var second = Agent.builder().name("Second").mbox("mailto:second@example.com").build();
    return statement()
        .withActor(
            Group.builder()
                .member(reversed ? List.of(second, first) : List.of(first, second))
                .build());
  }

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

  Statement[] storePageStatements(UUID registration) throws Exception {
    final var values =
        Stream.generate(
                () ->
                    withAttachments(attachment(BINARY))
                        .withContext(Context.builder().registration(registration).build()))
            .limit(3)
            .toArray(Statement[]::new);
    store(values);
    return values;
  }

  static Statement[] registered(UUID registration, Statement... values) {
    final var context = Context.builder().registration(registration).build();
    return Arrays.stream(values).map(value -> value.withContext(context)).toArray(Statement[]::new);
  }

  String pageQuery(UUID registration) {
    return "?registration=" + registration + "&limit=1&ascending=true&attachments=true";
  }

  List<Received> readPages(String next) throws Exception {
    final var pages = new ArrayList<Received>();
    do {
      assertTrue(pages.size() < 10, "The more link did not reach a final page");
      final var page = getMultipart(next);
      pages.add(page);
      next = page.json().path("more").asText();
    } while (!next.isEmpty());
    return pages;
  }

  static List<String> pageIds(List<Received> pages) {
    return pages.stream()
        .map(page -> page.json().path("statements").get(0).path("id").asText())
        .toList();
  }

  static String[] statementIds(Statement... values) {
    return Arrays.stream(values).map(value -> value.getId().toString()).toArray(String[]::new);
  }

  HttpResponse<byte[]> upload(String method, Statement value) throws Exception {
    return send(
        method,
        method.equals("PUT") ? "?statementId=" + value.getId() : "",
        multipart(value),
        multipartType());
  }

  HttpResponse<byte[]> postMultipart(byte[] body) throws Exception {
    return send("POST", "", body, multipartType());
  }

  HttpResponse<byte[]> postJson(Object body) throws Exception {
    return send("POST", "", mapper.writeValueAsBytes(body), "application/json");
  }

  HttpResponse<byte[]> postMetadata(Statement value, boolean multipart) throws Exception {
    return multipart ? postMultipart(multipart(value)) : postJson(value);
  }

  HttpResponse<byte[]> get(String query) throws Exception {
    final var path = query.startsWith("?") ? "/xapi/statements" + query : query;
    return HTTP.send(
        HttpRequest.newBuilder(URI.create(base() + path)).GET().build(),
        HttpResponse.BodyHandlers.ofByteArray());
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

  static byte[] malformedJsonBody() {
    return ("--"
            + BOUNDARY
            + "\r\nContent-Type: application/json\r\n\r\n{broken}\r\n--"
            + BOUNDARY
            + "--\r\n")
        .getBytes(StandardCharsets.US_ASCII);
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

  static byte[] replace(byte[] bytes, String original, String replacement) {
    return new String(bytes, StandardCharsets.ISO_8859_1)
        .replace(original, replacement)
        .getBytes(StandardCharsets.ISO_8859_1);
  }

  XapiClient client() {
    return new XapiClient(WebClient.builder().baseUrl(base() + "/xapi"));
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
    return HTTP.send(
        HttpRequest.newBuilder(URI.create(base() + "/xapi/statements" + query))
            .header("Content-Type", contentType)
            .header("X-Experience-API-Version", "1.0.3")
            .method(method, HttpRequest.BodyPublishers.ofByteArray(body))
            .build(),
        HttpResponse.BodyHandlers.ofByteArray());
  }

  private static String multipartType() {
    return "multipart/mixed; boundary=\"" + BOUNDARY + "\"";
  }

  private String base() {
    return "http://localhost:" + port;
  }

  record Counts(long statements, long attachments) {}

  record Received(JsonNode json, List<Part> parts) {}

  record Part(String headers, byte[] bytes) {
    Part withoutHeader(String name) {
      return new Part(
          headers
              .lines()
              .filter(line -> !line.regionMatches(true, 0, name + ":", 0, name.length() + 1))
              .collect(Collectors.joining("\r\n", "", "\r\n")),
          bytes);
    }

    Part withHeader(String name, String value) {
      return withoutHeader(name).addHeader(name, value);
    }

    Part addHeader(String name, String value) {
      return new Part(headers + name + ": " + value + "\r\n", bytes);
    }
  }
}
