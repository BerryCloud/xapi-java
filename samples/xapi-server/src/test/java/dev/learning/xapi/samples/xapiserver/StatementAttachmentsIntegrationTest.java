/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.client.XapiClient;
import dev.learning.xapi.jackson.JjwtSerializer;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Result;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementReference;
import dev.learning.xapi.model.SubStatement;
import dev.learning.xapi.model.Verb;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SecureDigestAlgorithm;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class StatementAttachmentsIntegrationTest {

  private static final String BOUNDARY = "xapi-test-boundary";
  private static final byte[] BINARY = {0, 1, 13, 10, (byte) 0xff, (byte) 0x80, 42, 0, 13, 10};
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private static KeyPair signingKeys;
  private static X509Certificate signingCertificate;

  @BeforeAll
  static void generateSigningMaterial() throws Exception {
    final var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    signingKeys = generator.generateKeyPair();
    final var subject = new X500Name("CN=xAPI integration test");
    final var now = Instant.now();
    final var certificate =
        new JcaX509v3CertificateBuilder(
            subject,
            BigInteger.ONE,
            Date.from(now.minus(Duration.ofMinutes(1))),
            Date.from(now.plus(Duration.ofDays(1))),
            subject,
            signingKeys.getPublic());
    final var signer = new JcaContentSignerBuilder("SHA256withRSA").build(signingKeys.getPrivate());
    signingCertificate =
        new JcaX509CertificateConverter().getCertificate(certificate.build(signer));
    signingCertificate.verify(signingKeys.getPublic());
  }

  @LocalServerPort private int port;

  @Autowired
  @Qualifier("xapiJsonMapper")
  private ObjectMapper mapper;

  @Autowired private StatementRepository statements;
  @Autowired private AttachmentRepository attachments;

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT"})
  void preservesEveryBinaryOctetForPostAndPut(String method) throws Exception {
    final var attachment = attachment(BINARY);
    final var statement = statement().withAttachments(List.of(attachment));
    final var response = upload(method, statement, List.of(part(attachment)));
    assertEquals(method.equals("PUT") ? 204 : 200, response.statusCode());

    final var result = multipart(get("?statementId=" + statement.getId() + "&attachments=true"));
    assertThat(result.parts(), hasSize(1));
    assertArrayEquals(BINARY, result.parts().getFirst().bytes());
    assertTrue(result.parts().getFirst().headers().contains("Content-Transfer-Encoding: binary"));
    assertTrue(result.parts().getFirst().headers().contains(attachment.getSha2()));

    for (final var suffix : List.of("", "&attachments=false")) {
      final var json = get("?statementId=" + statement.getId() + suffix);
      assertTrue(
          json.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
      assertEquals(
          attachment.getSha2(),
          mapper.readTree(json.body()).path("attachments").get(0).path("sha2").asText());
      assertFalse(mapper.readTree(json.body()).path("attachments").get(0).has("content"));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"SHA-256", "SHA-384", "SHA-512"})
  void supportsSha2DigestsAndOptionalMatchingMetadataHeaders(String algorithm) throws Exception {
    final var bytes = new byte[32771];
    for (int i = 0; i < bytes.length; i++) {
      bytes[i] = (byte) i;
    }
    final var hash =
        java.util.HexFormat.of()
            .formatHex(java.security.MessageDigest.getInstance(algorithm).digest(bytes));
    final var metadata =
        Attachment.builder()
            .usageType(URI.create("https://example.com/attachment"))
            .addDisplay(Locale.ENGLISH, "SHA-2 attachment")
            .contentType("application/octet-stream")
            .length(bytes.length)
            .sha2(hash)
            .fileUrl(URI.create("https://example.invalid/data"))
            .build();
    final var statement = statement().withAttachments(List.of(metadata));
    final var headers =
        part(metadata).headers()
            + "Content-Length: "
            + bytes.length
            + "\r\nContent-Location: "
            + metadata.getFileUrl()
            + "\r\n";
    upload("POST", statement, List.of(new Part(headers, bytes)));
    final var result = multipart(get("?statementId=" + statement.getId() + "&attachments=true"));
    assertArrayEquals(bytes, result.parts().getFirst().bytes());
  }

  @Test
  void preservesAnEmptyBinaryAttachment() throws Exception {
    final var attachment = attachment(new byte[0]);
    final var statement = statement().withAttachments(List.of(attachment));
    upload("POST", statement, List.of(part(attachment)));
    final var result = multipart(get("?statementId=" + statement.getId() + "&attachments=true"));
    assertThat(result.parts(), hasSize(1));
    assertArrayEquals(new byte[0], result.parts().getFirst().bytes());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void retainsFileUrlOnlyMetadataWithoutFetchingBytes(boolean multipart) throws Exception {
    final var metadata =
        Attachment.builder()
            .usageType(URI.create("https://example.com/file"))
            .addDisplay(Locale.ENGLISH, "Remote attachment")
            .contentType("text/plain")
            .length(123)
            .sha2("a".repeat(64))
            .fileUrl(URI.create("https://example.invalid/attachment"))
            .build();
    final var statement = statement().withAttachments(List.of(metadata));
    final long before = attachments.count();
    final var response = multipart ? upload("POST", statement, List.of()) : jsonPost(statement);
    assertEquals(200, response.statusCode());
    assertEquals(before, attachments.count());
    final var result = multipart(get("?statementId=" + statement.getId() + "&attachments=true"));
    assertTrue(result.parts().isEmpty());
    assertEquals(mapper.valueToTree(metadata), result.json().path("attachments").get(0));
  }

  @Test
  void matchesSharedAndNestedReferencesByDigestInsteadOfPartOrder() throws Exception {
    final var shared = attachment(BINARY);
    final var other = attachment("second content".getBytes(StandardCharsets.UTF_8));
    final var first = statement().withAttachments(List.of(shared, other));
    final var nested =
        statement()
            .withObject(
                SubStatement.builder()
                    .actor(first.getActor())
                    .verb(first.getVerb())
                    .object((dev.learning.xapi.model.Activity) first.getObject())
                    .attachments(List.of(shared))
                    .build());
    final var second = statement().withAttachments(List.of(shared));
    final var group = UUID.randomUUID();
    final var batch =
        List.of(first, nested, second).stream()
            .map(value -> value.withContext(Context.builder().registration(group).build()))
            .toList();
    assertEquals(200, upload("POST", batch, List.of(part(other), part(shared))).statusCode());

    final var result = multipart(get("?registration=" + group + "&attachments=true"));
    assertThat(result.parts(), hasSize(2));
    assertTrue(result.parts().stream().anyMatch(value -> Arrays.equals(BINARY, value.bytes())));
    final var nestedResult = multipart(get("?statementId=" + nested.getId() + "&attachments=true"));
    assertThat(nestedResult.parts(), hasSize(1));
    assertArrayEquals(BINARY, nestedResult.parts().getFirst().bytes());
  }

  @Test
  void preservesMultipartMoreLinksThroughEveryPage() throws Exception {
    final var registration = UUID.randomUUID();
    final var attachment = attachment(BINARY);
    final var batch = new ArrayList<Statement>();
    for (int i = 0; i < 3; i++) {
      batch.add(
          statement()
              .withContext(Context.builder().registration(registration).build())
              .withAttachments(List.of(attachment)));
    }
    assertEquals(200, upload("POST", batch, List.of(part(attachment))).statusCode());
    String next = "?registration=" + registration + "&limit=1&ascending=true&attachments=true";
    final var ids = new ArrayList<String>();
    do {
      final var result = multipart(get(next));
      assertThat(result.parts(), hasSize(1));
      assertArrayEquals(BINARY, result.parts().getFirst().bytes());
      ids.add(result.json().path("statements").get(0).path("id").asText());
      next = result.json().path("more").asText();
      if (!next.isEmpty()) {
        assertTrue(next.contains("attachments=true"));
        assertTrue(next.contains("registration=" + registration));
      }
    } while (!next.isEmpty());
    assertEquals(3, ids.size());
    assertEquals(3, ids.stream().distinct().count());
  }

  @Test
  void returnsBinaryPartsForVoidedIdLookup() throws Exception {
    final var attachment = attachment(BINARY);
    final var original = statement().withAttachments(List.of(attachment));
    assertEquals(200, upload("POST", original, List.of(part(attachment))).statusCode());
    final var voiding =
        statement()
            .withVerb(
                Verb.builder().id(URI.create("http://adlnet.gov/expapi/verbs/voided")).build())
            .withObject(StatementReference.builder().id(original.getId()).build());
    assertEquals(200, jsonPost(voiding).statusCode());
    assertEquals(404, get("?statementId=" + original.getId() + "&attachments=true").statusCode());
    final var result =
        multipart(get("?voidedStatementId=" + original.getId() + "&attachments=true"));
    assertArrayEquals(BINARY, result.parts().getFirst().bytes());
    assertEquals(original.getId().toString(), result.json().path("id").asText());
    assertTrue(
        get("?voidedStatementId=" + original.getId())
            .headers()
            .firstValue("Content-Type")
            .orElseThrow()
            .startsWith("application/json"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "missingHash",
        "wrongHash",
        "missingEncoding",
        "wrongEncoding",
        "wrongType",
        "wrongLength",
        "metadataLength",
        "unreferenced",
        "missingPart",
        "truncated",
        "badJson",
        "badFirstType",
        "invalidStatement",
        "duplicateId",
        "repeatedHash"
      })
  void rejectsInvalidMultipartBatchesWithoutStoringStatementsOrBytes(String problem)
      throws Exception {
    final var unique = (problem + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
    final var attachment = attachment(unique);
    var second = statement().withAttachments(List.of(attachment));
    var part = part(attachment);
    var parts = List.of(part);
    Object json = List.of(statement(), second);
    switch (problem) {
      case "missingHash" ->
          part =
              new Part(
                  part.headers()
                      .replace("X-Experience-API-Hash: " + attachment.getSha2() + "\r\n", ""),
                  unique);
      case "wrongHash" ->
          part = new Part(part.headers().replace(attachment.getSha2(), "0".repeat(64)), unique);
      case "missingEncoding" ->
          part =
              new Part(part.headers().replace("Content-Transfer-Encoding: binary\r\n", ""), unique);
      case "wrongEncoding" -> part = new Part(part.headers().replace("binary", "base64"), unique);
      case "wrongType" ->
          part = new Part(part.headers().replace("application/octet-stream", "text/plain"), unique);
      case "wrongLength" -> part = new Part(part.headers() + "Content-Length: 1\r\n", unique);
      case "metadataLength" ->
          json =
              List.of(
                  statement(),
                  second.withAttachments(
                      List.of(
                          Attachment.builder()
                              .usageType(attachment.getUsageType())
                              .display(attachment.getDisplay())
                              .contentType(attachment.getContentType())
                              .sha2(attachment.getSha2())
                              .length(unique.length + 1)
                              .build())));
      case "unreferenced" -> json = List.of(statement(), statement());
      case "missingPart" -> parts = List.of();
      case "invalidStatement" -> json = List.of(statement(), second.withActor(null));
      case "duplicateId" -> json = List.of(second, second);
      case "repeatedHash" ->
          part =
              new Part(
                  part.headers() + "X-Experience-API-Hash: " + attachment.getSha2() + "\r\n",
                  unique);
      default -> {}
    }
    if (!problem.equals("missingPart")) {
      parts = List.of(part);
    }
    var body = multipartBytes(json, parts);
    if (problem.equals("truncated")) {
      body = Arrays.copyOf(body, body.length - BOUNDARY.length() - 8);
    } else if (problem.equals("badJson")) {
      body =
          "--xapi-test-boundary\r\nContent-Type: application/json\r\n\r\n{broken}\r\n--xapi-test-boundary--\r\n"
              .getBytes(StandardCharsets.US_ASCII);
    } else if (problem.equals("badFirstType")) {
      body =
          new String(body, StandardCharsets.ISO_8859_1)
              .replaceFirst("application/json", "text/plain")
              .getBytes(StandardCharsets.ISO_8859_1);
    }
    assertRejected(body);
    assertFalse(attachments.existsById(attachment.getSha2()));
  }

  @Test
  void rejectsJsonAttachmentsWithoutBytesAndRequiresSignatureBytesEvenWithFileUrl()
      throws Exception {
    for (final var usage :
        List.of(URI.create("https://example.com/attachment"), StatementAttachments.SIGNATURE)) {
      final var metadata =
          Attachment.builder()
              .usageType(usage)
              .addDisplay(Locale.ENGLISH, "Missing")
              .contentType("application/octet-stream")
              .length(1)
              .sha2("f".repeat(64))
              .fileUrl(
                  usage.equals(StatementAttachments.SIGNATURE)
                      ? URI.create("https://example.com/signature")
                      : null)
              .build();
      final long before = statements.count();
      assertEquals(
          400,
          jsonPost(List.of(statement(), statement().withAttachments(List.of(metadata))))
              .statusCode());
      assertEquals(before, statements.count());
    }
  }

  @ParameterizedTest
  @CsvSource({
    "RS256,false",
    "RS384,false",
    "RS512,false",
    "RS256,true",
    "RS384,true",
    "RS512,true"
  })
  void acceptsAllRsaAlgorithmsAndReturnsOriginalSignature(String algorithm, boolean certificate)
      throws Exception {
    final var original = statement();
    final var signed = sign(original, algorithm, certificate, signingKey());
    assertEquals(
        200,
        upload("POST", signed, signed.getAttachments().stream().map(this::part).toList())
            .statusCode());
    final var result = multipart(get("?statementId=" + original.getId() + "&attachments=true"));
    assertArrayEquals(
        signed.getAttachments().getFirst().getContent(), result.parts().getFirst().bytes());
  }

  @ParameterizedTest
  @ValueSource(strings = {"RS256", "RS384", "RS512"})
  void rejectsSignaturesMadeByAnotherCertificateKey(String algorithm) throws Exception {
    final var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    final var signed = sign(statement(), algorithm, true, generator.generateKeyPair().getPrivate());
    assertRejected(
        multipartBytes(
            List.of(statement(), signed),
            signed.getAttachments().stream().map(this::part).toList()));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "actor",
        "verb",
        "object",
        "result",
        "context",
        "duration",
        "extension",
        "malformed",
        "payloadJson",
        "incompletePayload",
        "unsupported",
        "none",
        "badCertificate",
        "wrongContentType"
      })
  void rejectsAlteredPayloadsAndMalformedOrUnsupportedSignaturesAtomically(String problem)
      throws Exception {
    final var original = statement();
    final ObjectNode payload = mapper.valueToTree(original);
    switch (problem) {
      case "actor" -> ((ObjectNode) payload.get("actor")).put("name", "Changed name");
      case "verb" -> ((ObjectNode) payload.get("verb")).put("id", "https://example.com/changed");
      case "object" ->
          ((ObjectNode) payload.get("object")).put("id", "https://example.com/changed");
      case "result" -> payload.putObject("result").put("success", false);
      case "duration" -> payload.putObject("result").put("duration", "PT60S");
      case "context" ->
          payload.putObject("context").put("registration", UUID.randomUUID().toString());
      case "extension" ->
          payload
              .putObject("context")
              .putObject("extensions")
              .put("https://example.com/result", "changed");
      case "incompletePayload" -> payload.remove("actor");
      default -> {}
    }
    var token = token(payload, "RS256", false, signingKey());
    switch (problem) {
      case "malformed" -> token = "not a JWS";
      case "payloadJson" -> token = token("{broken}", "RS256", false, signingKey());
      case "unsupported", "none", "badCertificate" -> {
        final var segments = token.split("\\.");
        final var header =
            mapper
                .createObjectNode()
                .put(
                    "alg",
                    problem.equals("unsupported")
                        ? "HS256"
                        : problem.equals("none") ? "none" : "RS256");
        if (problem.equals("badCertificate")) {
          header.putArray("x5c").add("invalid");
        }
        token =
            Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(header))
                + "."
                + segments[1]
                + "."
                + segments[2];
      }
      default -> {}
    }
    final var signature =
        signature(
            token, problem.equals("wrongContentType") ? "text/plain" : "application/octet-stream");
    final var signed = original.withAttachments(List.of(signature));
    assertRejected(multipartBytes(List.of(statement(), signed), List.of(part(signature))));
    assertFalse(attachments.existsById(signature.getSha2()));
  }

  @Test
  void appliesLogicalComparisonExceptionsWithoutIgnoringMeaningfulFields() throws Exception {
    final var original = statement();
    final ObjectNode payload = mapper.valueToTree(original);
    payload.put("id", UUID.randomUUID().toString());
    payload.put("stored", "2025-01-01T00:00:00Z");
    payload.put("timestamp", "2025-01-01T00:00:00Z");
    ((ObjectNode) payload.get("verb")).putObject("display").put("en", "Different display");
    ((ObjectNode) payload.get("object"))
        .putObject("definition")
        .putObject("name")
        .put("en", "Different name");
    final var signature =
        signature(token(payload, "RS256", false, signingKey()), "application/octet-stream");
    assertEquals(
        200,
        upload("POST", original.withAttachments(List.of(signature)), List.of(part(signature)))
            .statusCode());
  }

  @Test
  void acceptsReorderedGroupMembersAndCaseInsensitiveMailboxDomains() throws Exception {
    final var first = Agent.builder().name("First").mbox("mailto:first@example.com").build();
    final var second = Agent.builder().name("Second").mbox("mailto:second@example.com").build();
    final var original =
        statement().withActor(Group.builder().member(List.of(first, second)).build());
    final ObjectNode payload = mapper.valueToTree(original);
    final var members = ((ObjectNode) payload.get("actor")).putArray("member");
    members.add(mapper.valueToTree(second));
    final ObjectNode changedDomain = mapper.valueToTree(first);
    changedDomain.put("mbox", "mailto:first@EXAMPLE.COM");
    members.add(changedDomain);
    final var signature =
        signature(token(payload, "RS256", false, signingKey()), "application/octet-stream");
    upload("POST", original.withAttachments(List.of(signature)), List.of(part(signature)));
  }

  @Test
  void rejectsDurationReserializationAndExtensionArraysThatLookLikeGroups() throws Exception {
    final var original = statement().withResult(Result.builder().duration("PT1M").build());
    final ObjectNode payload = mapper.valueToTree(original);
    ((ObjectNode) payload.get("result")).put("duration", "PT60S");
    final var signature =
        signature(token(payload, "RS256", false, signingKey()), "application/octet-stream");
    assertRejected(
        multipartBytes(original.withAttachments(List.of(signature)), List.of(part(signature))));

    final ObjectNode submitted = mapper.valueToTree(statement());
    final var group =
        submitted
            .putObject("context")
            .putObject("extensions")
            .putObject("https://example.com/group");
    group.put("objectType", "Group");
    group.putArray("member").add("first").add("second");
    final var altered = submitted.deepCopy();
    ((ObjectNode) altered.path("context").path("extensions").path("https://example.com/group"))
        .putArray("member")
        .add("second")
        .add("first");
    final var extensionSignature =
        signature(token(altered, "RS256", false, signingKey()), "application/octet-stream");
    submitted.set("attachments", mapper.valueToTree(List.of(extensionSignature)));
    assertRejected(multipartBytes(submitted, List.of(part(extensionSignature))));
  }

  @Test
  void rejectsLateSignaturesWithoutPersistingEarlierAttachmentBytes() throws Exception {
    final var first = attachment(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
    final var valid = statement().withAttachments(List.of(first));
    final var signature = signature("malformed", "application/octet-stream");
    final var invalid = statement().withAttachments(List.of(signature));
    assertRejected(multipartBytes(List.of(valid, invalid), List.of(part(first), part(signature))));
    assertFalse(attachments.existsById(first.getSha2()));
    assertFalse(statements.existsById(valid.getId()));
  }

  @Test
  void roundTripsASignedStatementThroughTheExistingJavaClient() throws Exception {
    final var unsigned = statement().withAttachments(List.of(attachment(BINARY)));
    final var signed =
        Statement.builder()
            .id(unsigned.getId())
            .actor(unsigned.getActor())
            .verb(unsigned.getVerb())
            .object(unsigned.getObject())
            .attachments(unsigned.getAttachments())
            .signAndBuild(signingKey());
    final var client = new XapiClient(WebClient.builder().baseUrl(base() + "/xapi"));
    final var posted =
        client.postStatement(request -> request.statement(signed)).block(Duration.ofSeconds(20));
    assertNotNull(posted);
    assertEquals(signed.getId(), posted.getBody());
    final var retrieved =
        client
            .getStatement(request -> request.id(signed.getId()).attachments(true))
            .block(Duration.ofSeconds(20));
    assertNotNull(retrieved);
    assertNotNull(retrieved.getBody());
    assertThat(retrieved.getBody().getAttachments(), hasSize(2));
    for (int i = 0; i < 2; i++) {
      assertArrayEquals(
          signed.getAttachments().get(i).getContent(),
          retrieved.getBody().getAttachments().get(i).getContent());
    }
  }

  private Statement statement() {
    return Statement.builder()
        .id(UUID.randomUUID())
        .agentActor(actor -> actor.name("Learner").mbox("mailto:learner@example.com"))
        .verb(Verb.ATTEMPTED)
        .activityObject(activity -> activity.id("https://example.com/activity"))
        .build();
  }

  private Attachment attachment(byte[] bytes) {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/attachment"))
        .addDisplay(Locale.ENGLISH, "Binary content")
        .contentType("application/octet-stream")
        .length(bytes.length)
        .content(bytes)
        .build();
  }

  private Attachment signature(String token, String contentType) {
    final var bytes = token.getBytes(StandardCharsets.UTF_8);
    return Attachment.builder()
        .usageType(StatementAttachments.SIGNATURE)
        .addDisplay(Locale.ENGLISH, "Signature")
        .contentType(contentType)
        .length(bytes.length)
        .content(bytes)
        .build();
  }

  private Statement sign(Statement original, String algorithm, boolean certificate, PrivateKey key)
      throws Exception {
    return original.withAttachments(
        List.of(
            signature(
                token(mapper.valueToTree(original), algorithm, certificate, key),
                "application/octet-stream")));
  }

  private String token(Object payload, String algorithm, boolean certificate, PrivateKey key)
      throws Exception {
    final var builder =
        Jwts.builder()
            .json(new JjwtSerializer<>())
            .content(
                payload instanceof String text
                    ? text.getBytes(StandardCharsets.UTF_8)
                    : mapper.writeValueAsBytes(payload));
    if (certificate) {
      builder.header().x509Chain(List.of(signingCertificate)).add("cty", "application/json").and();
    }
    final SecureDigestAlgorithm<PrivateKey, ?> signingAlgorithm =
        switch (algorithm) {
          case "RS256" -> Jwts.SIG.RS256;
          case "RS384" -> Jwts.SIG.RS384;
          default -> Jwts.SIG.RS512;
        };
    return builder.signWith(key, signingAlgorithm).compact();
  }

  private PrivateKey signingKey() {
    return signingKeys.getPrivate();
  }

  private Part part(Attachment attachment) {
    return new Part(
        "Content-Type: "
            + attachment.getContentType()
            + "\r\nContent-Transfer-Encoding: binary\r\nX-Experience-API-Hash: "
            + attachment.getSha2()
            + "\r\n",
        attachment.getContent());
  }

  private byte[] multipartBytes(Object json, List<Part> parts) throws Exception {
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

  private HttpResponse<byte[]> upload(String method, Object body, List<Part> parts)
      throws Exception {
    final var response =
        send(
            method,
            method.equals("PUT") ? "?statementId=" + ((Statement) body).getId() : "",
            multipartBytes(body, parts),
            "multipart/mixed; boundary=\"" + BOUNDARY + "\"");
    assertEquals(
        method.equals("PUT") ? 204 : 200,
        response.statusCode(),
        () -> new String(response.body(), StandardCharsets.UTF_8));
    return response;
  }

  private HttpResponse<byte[]> jsonPost(Object value) throws Exception {
    return send("POST", "", mapper.writeValueAsBytes(value), "application/json");
  }

  private void assertRejected(byte[] body) throws Exception {
    final long statementCount = statements.count();
    final long attachmentCount = attachments.count();
    final var response = send("POST", "", body, "multipart/mixed; boundary=" + BOUNDARY);
    assertEquals(
        400, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
    assertEquals(statementCount, statements.count());
    assertEquals(attachmentCount, attachments.count());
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

  private HttpResponse<byte[]> get(String query) throws Exception {
    final var path = query.startsWith("?") ? "/xapi/statements" + query : query;
    return HTTP.send(
        HttpRequest.newBuilder(URI.create(base() + path)).GET().build(),
        HttpResponse.BodyHandlers.ofByteArray());
  }

  private Received multipart(HttpResponse<byte[]> response) {
    assertEquals(
        200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
    final var contentType =
        MediaType.parseMediaType(response.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(MediaType.MULTIPART_MIXED.isCompatibleWith(contentType));
    final var boundary = contentType.getParameter("boundary");
    final var raw = new String(response.body(), StandardCharsets.ISO_8859_1);
    final var chunks = raw.split(java.util.regex.Pattern.quote("--" + boundary));
    final var parts = new ArrayList<Part>();
    JsonNode json = null;
    for (int i = 1; i < chunks.length - 1; i++) {
      final int headerEnd = chunks[i].indexOf("\r\n\r\n");
      final var bytes =
          chunks[i]
              .substring(headerEnd + 4, chunks[i].length() - 2)
              .getBytes(StandardCharsets.ISO_8859_1);
      if (i == 1) {
        json = mapper.readTree(bytes);
      } else {
        parts.add(new Part(chunks[i].substring(2, headerEnd), bytes));
      }
    }
    assertNotNull(json);
    return new Received(json, parts);
  }

  private String base() {
    return "http://localhost:" + port;
  }

  private record Part(String headers, byte[] bytes) {}

  private record Received(JsonNode json, List<Part> parts) {}
}
