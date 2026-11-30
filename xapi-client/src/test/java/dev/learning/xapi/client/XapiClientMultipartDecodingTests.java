/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */
package dev.learning.xapi.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import dev.learning.xapi.model.SubStatement;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.NettyDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.mock.http.client.reactive.MockClientHttpResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

class XapiClientMultipartDecodingTests {

  private static final UUID ID = UUID.fromString("183aabbe-ef9e-49c9-82a3-16ce5135b25b");
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String MULTIPART = "multipart/mixed; boundary=\"boundary\"";
  private static final String JSON_PART = "--boundary\r\nContent-Type: application/json\r\n\r\n";
  private static final String END = "\r\n--boundary--\r\n";

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void configuredJsonMemoryLimitAppliesToBothFormats(boolean result) throws Exception {
    final var template =
        responseJson(
            result,
            "{\"actor\":{\"objectType\":\"Agent\",\"mbox\":\"mailto:test@example.com\",\"name\":\"%s\"}}");
    final var name = "a".repeat(270 * 1024 - template.formatted("").length());
    final var json = template.formatted(name);
    try (var server = new MockWebServer()) {
      final var client =
          new XapiClient(
              WebClient.builder()
                  .baseUrl(server.url("/").toString())
                  .codecs(c -> c.defaultCodecs().maxInMemorySize(1024 * 1024)));
      enqueueBothFormats(server, json);

      assertThat(getFirstStatement(client, result).block(TIMEOUT).getActor().getName())
          .isEqualTo(name);
      assertThat(getFirstStatement(client, result).block(TIMEOUT).getActor().getName())
          .isEqualTo(name);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void configuredJsonDecoderAppliesToBothFormats(boolean result) throws Exception {
    final var mapper =
        JsonMapper.builder().enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES).build();
    final var json = responseJson(result, "{\"ID\":\"" + ID + "\"}");
    try (var server = new MockWebServer()) {
      final var client =
          new XapiClient(
              WebClient.builder()
                  .baseUrl(server.url("/").toString())
                  .codecs(c -> c.customCodecs().register(new JacksonJsonDecoder(mapper))));
      enqueueBothFormats(server, json);

      assertThat(getFirstStatement(client, result).block(TIMEOUT).getId()).isEqualTo(ID);
      assertThat(getFirstStatement(client, result).block(TIMEOUT).getId()).isEqualTo(ID);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void attachmentLimitsApplyToActualBytesAcrossBuffers(boolean result) throws Exception {
    final var binary = new byte[300 * 1024];
    Arrays.fill(binary, (byte) 0xff);
    final var first = Attachment.builder().content(binary).build();
    final var second = Attachment.builder().content("text".repeat(70 * 1024)).build();
    final var total = binary.length + second.getContent().length;
    final var body =
        new Buffer()
            .writeUtf8(JSON_PART + attachmentJson(result, first, second))
            .writeUtf8(attachmentHeader(first, "application/octet-stream"))
            .write(binary)
            .writeUtf8(attachmentHeader(second, "text/plain"))
            .write(second.getContent())
            .writeUtf8(END);

    try (var server = new MockWebServer()) {
      final var builder = WebClient.builder().baseUrl(server.url("/").toString());
      final var withinLimits = new XapiClient(builder, binary.length, total);
      final var overPartLimit = new XapiClient(builder, binary.length - 1, total);
      final var overTotalLimit = new XapiClient(builder, binary.length, total - 1);

      enqueueMultipart(server, body.clone());
      final var statement = getFirstStatement(withinLimits, result).block(TIMEOUT);
      assertThat(statement.getAttachments()).hasSize(2);
      assertThat(statement.getAttachments().get(0).getContent()).containsExactly(binary);
      assertThat(statement.getAttachments().get(1).getContent())
          .containsExactly(second.getContent());

      enqueueMultipart(server, body.clone());
      assertLimitFailure(
          overPartLimit, result, "Attachment exceeded the limit of " + (binary.length - 1));

      enqueueMultipart(server, body);
      assertLimitFailure(
          overTotalLimit, result, "attachments exceeded the total limit of " + (total - 1));
    }
  }

  @Test
  void totalAttachmentLimitCountsCopiesInEachStatement() throws Exception {
    final var attachment = Attachment.builder().content("shared attachment".repeat(256)).build();
    final var bytes = attachment.getContent();
    final var statement = attachmentJson(false, attachment);
    final var more = URI.create("/statements?cursor=next");
    final var json =
        "{\"statements\":[%s,%s],\"more\":\"%s\"}".formatted(statement, statement, more);
    final var body =
        new Buffer()
            .writeUtf8(JSON_PART + json + attachmentHeader(attachment, "application/octet-stream"))
            .write(bytes)
            .writeUtf8(END);
    final var total = 2 * bytes.length;

    try (var server = new MockWebServer()) {
      final var builder = WebClient.builder().baseUrl(server.url("/").toString());
      final var withinLimits = new XapiClient(builder, bytes.length, total);
      final var overTotalLimit = new XapiClient(builder, bytes.length, total - 1);

      enqueueMultipart(server, body.clone());
      final var result =
          withinLimits.getStatements(r -> r.attachments(true)).block(TIMEOUT).getBody();
      assertThat(result.getMore()).isEqualTo(more);
      assertThat(result.getStatements())
          .hasSize(2)
          .allSatisfy(
              s -> assertThat(s.getAttachments().getFirst().getContent()).containsExactly(bytes));

      enqueueMultipart(server, body);
      assertLimitFailure(
          overTotalLimit, true, "attachments exceeded the total limit of " + (total - 1));
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void hydratesNestedAttachmentsAndKeepsUrlOnlyReferences(boolean result) throws Exception {
    final byte[] bytes = {0, (byte) 0xff, 3};
    final var attachment = Attachment.builder().content(bytes).length(bytes.length).build();
    final var fileUrl = URI.create("https://example.com/attachment");
    final var remote =
        Attachment.builder().content("available separately").length(20).fileUrl(fileUrl).build();
    final var json = nestedAttachmentJson(result, "", attachment, remote);

    try (var server = new MockWebServer()) {
      final var client = new XapiClient(WebClient.builder().baseUrl(server.url("/").toString()));
      enqueueMultipart(server, attachmentBody(json, attachment, "application/octet-stream", bytes));

      final var statement = getFirstStatement(client, result).block(TIMEOUT);
      final var nested = (SubStatement) statement.getObject();
      assertThat(nested.getTimestamp()).hasToString("2023-03-29T12:42:27Z");
      assertThat(nested.getAttachments()).hasSize(2);
      assertThat(nested.getAttachments().getFirst().getContent()).containsExactly(bytes);
      assertThat(nested.getAttachments().getLast().getFileUrl()).isEqualTo(fileUrl);
      assertThat(nested.getAttachments().getLast().hasContent()).isFalse();
      assertThatThrownBy(nested.getAttachments()::clear)
          .isInstanceOf(UnsupportedOperationException.class);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void sharesVerifiedPartAndCountsBothCopiesInTheResponseLimit(boolean result) throws Exception {
    final var bytes = "shared attachment".repeat(256).getBytes(StandardCharsets.UTF_8);
    final var attachment = Attachment.builder().content(bytes).length(bytes.length).build();
    final var json = nestedAttachmentJson(result, attachmentEntry(attachment), attachment);
    final var body = attachmentBody(json, attachment, "application/octet-stream", bytes);
    final var total = 2 * bytes.length;

    try (var server = new MockWebServer()) {
      final var builder = WebClient.builder().baseUrl(server.url("/").toString());
      final var withinLimits = new XapiClient(builder, bytes.length, total);
      enqueueMultipart(server, body.clone());

      final var statement = getFirstStatement(withinLimits, result).block(TIMEOUT);
      final var topLevel = statement.getAttachments().getFirst();
      final var nested = ((SubStatement) statement.getObject()).getAttachments().getFirst();
      assertThat(topLevel.getContent()).containsExactly(bytes);
      final var copy = topLevel.getContent();
      copy[0] = 0;
      assertThat(topLevel.getContent()).containsExactly(bytes);
      assertThat(nested.getContent()).containsExactly(bytes);

      enqueueMultipart(server, body);
      final var overTotalLimit = new XapiClient(builder, bytes.length, total - 1);
      assertLimitFailure(
          overTotalLimit, result, "attachments exceeded the total limit of " + (total - 1));
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void rejectsDigestMismatchAndReleasesBuffers(boolean result) {
    final var attachment = Attachment.builder().content("b".repeat(4096)).length(4096).build();
    final var allocated = new ArrayList<ByteBuf>();
    final var headers =
        JSON_PART
            + attachmentJson(result, attachment)
            + attachmentHeader(attachment, "application/octet-stream");
    final var client = clientWithPooledResponse(pooledBody(headers, allocated, true), 4096);

    assertDecodingFailure(getFirstStatement(client, result), "SHA-256 digest does not match");
    assertReleased(allocated);
  }

  @Test
  void hashesTextPartsUsingReceivedOctets() throws Exception {
    // The UTF-16 decoder consumes this explicit little-endian BOM.
    final byte[] bytes = {(byte) 0xff, (byte) 0xfe, 'A', 0};
    final var attachment = Attachment.builder().content(bytes).length(bytes.length).build();
    final var json = attachmentJson(false, attachment);

    try (var server = new MockWebServer()) {
      final var client = new XapiClient(WebClient.builder().baseUrl(server.url("/").toString()));
      enqueueMultipart(
          server, attachmentBody(json, attachment, "text/plain; charset=UTF-16", bytes));

      final var statement = getFirstStatement(client, false).block(TIMEOUT);
      assertThat(statement.getAttachments().getFirst().getContent()).containsExactly(bytes);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void validatesLengthOfEveryMatchingReference(boolean result) throws Exception {
    final var bytes = "attachment".getBytes(StandardCharsets.UTF_8);
    final var attachment = Attachment.builder().content(bytes).length(bytes.length).build();
    final var wrongLength = Attachment.builder().content(bytes).length(bytes.length - 1).build();
    final var json = nestedAttachmentJson(result, attachmentEntry(attachment), wrongLength);

    try (var server = new MockWebServer()) {
      final var client = new XapiClient(WebClient.builder().baseUrl(server.url("/").toString()));
      enqueueMultipart(server, attachmentBody(json, attachment, "application/octet-stream", bytes));

      assertDecodingFailure(getFirstStatement(client, result), "Attachment length mismatch");
    }
  }

  @Test
  void hydratesAnEmptyPartAtTheZeroByteLimit() throws Exception {
    final var bytes = new byte[0];
    final var attachment = Attachment.builder().content(bytes).length(0).build();
    final var json = attachmentJson(false, attachment);

    try (var server = new MockWebServer()) {
      final var client =
          new XapiClient(WebClient.builder().baseUrl(server.url("/").toString()), 0, 0);
      enqueueMultipart(server, attachmentBody(json, attachment, "application/octet-stream", bytes));

      final var statement = getFirstStatement(client, false).block(TIMEOUT);
      assertThat(statement.getAttachments().getFirst().getContent()).isEmpty();
    }
  }

  @Test
  void rejectsTruncatedMultipartAndReleasesBuffers() {
    final var attachment = Attachment.builder().content("a".repeat(4096)).build();
    final var allocated = new ArrayList<ByteBuf>();
    final var body = pooledAttachmentBody(attachment, allocated, false);
    final var client = clientWithPooledResponse(body, 4096);

    assertDecodingFailure(getFirstStatement(client, false), "Invalid multipart response");
    assertReleased(allocated);
  }

  @Test
  void rejectsMalformedMultipartAndReleasesBuffers() {
    final var allocated = new ArrayList<ByteBuf>();
    final var body = pooledBody("--boundary!\r\n", allocated, false);
    final var client = clientWithPooledResponse(body, 4096);

    assertDecodingFailure(getFirstStatement(client, false), "Invalid multipart response");
    assertReleased(allocated);
  }

  @Test
  void readingACompleteAttachmentReleasesBuffers() {
    final var attachment = Attachment.builder().content("a".repeat(4096)).build();
    final var allocated = new ArrayList<ByteBuf>();
    final var client =
        clientWithPooledResponse(pooledAttachmentBody(attachment, allocated, true), 4096);

    final var statement = getFirstStatement(client, false).block(TIMEOUT);

    assertThat(statement.getAttachments().getFirst().getContent())
        .containsExactly(attachment.getContent());
    assertReleased(allocated);
  }

  @Test
  void attachmentLimitFailsBeforeTheResponseFinishesAndReleasesBuffers() {
    final var attachment = Attachment.builder().content("a".repeat(4096)).build();
    final var allocated = new ArrayList<ByteBuf>();
    final var cancelled = new AtomicBoolean();
    final var body =
        pooledAttachmentBody(attachment, allocated, false)
            .concatWith(Flux.never())
            .doOnCancel(() -> cancelled.set(true));
    final var client = clientWithPooledResponse(body, 2048);

    assertLimitFailure(client, false, "Attachment exceeded the limit of 2048");
    assertThat(cancelled).isTrue();
    assertReleased(allocated);
  }

  @Test
  void attachmentLimitStopsParsingWithinALargeInputBuffer() {
    final var payload = "a".repeat(64 * 1024);
    final var attachment = Attachment.builder().content(payload).build();
    final var malformedResponse =
        JSON_PART
            + attachmentJson(false, attachment)
            + attachmentHeader(attachment, "application/octet-stream")
            + payload
            + "\r\n--boundary!\r\n";
    final var allocated = new ArrayList<ByteBuf>();
    final var body = pooledBody(malformedResponse, allocated, false).take(1);
    final var client = clientWithPooledResponse(body, 1024);

    assertLimitFailure(client, false, "Attachment exceeded the limit of 1024");
    assertReleased(allocated);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void cancellingAnUnfinishedPartReleasesBuffers(boolean jsonPart) {
    final var allocated = new ArrayList<ByteBuf>();
    final var waiting = new AtomicBoolean();
    final var partialBody =
        jsonPart
            ? pooledBody(JSON_PART + "{\"actor\":{\"name\":\"", allocated, false)
            : pooledAttachmentBody(
                Attachment.builder().content("a".repeat(4096)).build(), allocated, false);
    final var body =
        partialBody.concatWith(Flux.<DataBuffer>never().doOnSubscribe(s -> waiting.set(true)));
    final var client = clientWithPooledResponse(body, 8192);

    final var subscription = getFirstStatement(client, false).subscribe();
    try {
      assertThat(waiting).isTrue();
    } finally {
      subscription.dispose();
    }
    assertReleased(allocated);
  }

  private static Flux<DataBuffer> pooledAttachmentBody(
      Attachment attachment, List<ByteBuf> allocated, boolean complete) {
    final var headers =
        JSON_PART
            + attachmentJson(false, attachment)
            + attachmentHeader(attachment, "application/octet-stream");
    return pooledBody(headers, allocated, complete);
  }

  private static Flux<DataBuffer> pooledBody(
      String start, List<ByteBuf> allocated, boolean complete) {
    final var factory = new NettyDataBufferFactory(PooledByteBufAllocator.DEFAULT);
    final var contents =
        Flux.just(start, "a".repeat(1024), "a".repeat(1024), "a".repeat(1024), "a".repeat(1024));
    return (complete ? contents.concatWithValues(END) : contents)
        .map(
            chunk -> {
              final var buffer = factory.allocateBuffer(chunk.length());
              buffer.write(chunk, StandardCharsets.UTF_8);
              // Keep a separate reference to detect releases beyond the reader's ownership.
              allocated.add(buffer.getNativeBuffer().retain());
              return buffer;
            });
  }

  private static XapiClient clientWithPooledResponse(Flux<DataBuffer> body, int limit) {
    final var response = new MockClientHttpResponse(200);
    response.getHeaders().setContentType(MediaType.parseMediaType(MULTIPART));
    response.setBody(body);
    return new XapiClient(
        WebClient.builder()
            .baseUrl("http://example.com")
            .clientConnector((method, uri, request) -> Mono.just(response)),
        limit,
        limit);
  }

  private static void assertReleased(List<ByteBuf> allocated) {
    try {
      assertThat(allocated).isNotEmpty().allSatisfy(buffer -> assertThat(buffer.refCnt()).isOne());
    } finally {
      allocated.stream().filter(buffer -> buffer.refCnt() > 0).forEach(ByteBuf::release);
    }
  }

  private static void assertLimitFailure(XapiClient client, boolean result, String message) {
    final var statement = getFirstStatement(client, result);
    assertThatThrownBy(() -> statement.block(TIMEOUT))
        .isInstanceOf(DecodingException.class)
        .hasMessageContaining(message)
        .hasCauseInstanceOf(DataBufferLimitException.class);
  }

  private static void assertDecodingFailure(Mono<Statement> statement, String message) {
    assertThatThrownBy(() -> statement.block(TIMEOUT))
        .isInstanceOf(DecodingException.class)
        .hasMessageContaining(message);
  }

  private static Mono<Statement> getFirstStatement(XapiClient client, boolean result) {
    return result
        ? client
            .getStatements(r -> r.attachments(true))
            .map(ResponseEntity::getBody)
            .map(StatementResult::getStatements)
            .map(List::getFirst)
        : client.getStatement(r -> r.id(ID).attachments(true)).map(ResponseEntity::getBody);
  }

  private static String responseJson(boolean result, String statement) {
    return result ? "{\"statements\":[" + statement + "]}" : statement;
  }

  private static String attachmentJson(boolean result, Attachment... attachments) {
    return responseJson(result, "{\"attachments\":[" + attachmentEntries(attachments) + "]}");
  }

  private static String nestedAttachmentJson(
      boolean result, String topLevelEntries, Attachment... nested) {
    return responseJson(
        result,
        """
        {"attachments":[%s],"object":{"objectType":"SubStatement",
         "timestamp":"2023-03-29T12:42:27Z","attachments":[%s]}}
        """
            .formatted(topLevelEntries, attachmentEntries(nested)));
  }

  private static String attachmentEntries(Attachment... attachments) {
    final var entries =
        Arrays.stream(attachments).map(XapiClientMultipartDecodingTests::attachmentEntry).toList();
    return String.join(",", entries);
  }

  private static String attachmentEntry(Attachment attachment) {
    return "{\"sha2\":\"%s\",\"length\":%s,\"fileUrl\":%s}"
        .formatted(
            attachment.getSha2(),
            attachment.getLength(),
            attachment.getFileUrl() == null ? "null" : "\"" + attachment.getFileUrl() + "\"");
  }

  private static Buffer attachmentBody(
      String json, Attachment attachment, String contentType, byte[] bytes) {
    return new Buffer()
        .writeUtf8(JSON_PART + json + attachmentHeader(attachment, contentType))
        .write(bytes)
        .writeUtf8(END);
  }

  private static String attachmentHeader(Attachment attachment, String contentType) {
    return "\r\n--boundary\r\nContent-Type: "
        + contentType
        + "\r\nX-Experience-API-Hash: "
        + attachment.getSha2()
        + "\r\n\r\n";
  }

  private static void enqueueBothFormats(MockWebServer server, String json) {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setChunkedBody(new Buffer().writeUtf8(json), 1024));
    enqueueMultipart(server, new Buffer().writeUtf8(JSON_PART + json + END));
  }

  private static void enqueueMultipart(MockWebServer server, Buffer body) {
    server.enqueue(
        new MockResponse().setHeader("Content-Type", MULTIPART).setChunkedBody(body, 1024));
  }
}
