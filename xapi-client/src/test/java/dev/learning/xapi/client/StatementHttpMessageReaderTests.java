/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */
package dev.learning.xapi.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.ResolvableType;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Flux;

/** Regression tests for multipart attachment bodies spanning multiple buffers. */
class StatementHttpMessageReaderTests {

  @ParameterizedTest
  @CsvSource(
      value = {"false,MISSING", "true,MISSING", "false,text/plain", "true,text/plain"},
      nullValues = "MISSING")
  void missingOrNonJsonContentTypeProducesDecodingError(boolean result, String contentType) {
    final var header = contentType == null ? "" : "Content-Type: " + contentType + "\r\n";
    final var request =
        MockServerHttpRequest.post("/")
            .contentType(MediaType.parseMediaType("multipart/mixed; boundary=boundary"))
            .body("--boundary\r\n" + header + "\r\n{}\r\n--boundary--\r\n");
    final var type = result ? StatementResult.class : Statement.class;
    final var decoded =
        new StatementHttpMessageReader().readMono(ResolvableType.forClass(type), request, Map.of());
    final var timeout = Duration.ofSeconds(5);

    final var error = assertThrows(DecodingException.class, () -> decoded.block(timeout));

    assertEquals("The first multipart part must be JSON", error.getMessage());
  }

  @Test
  void missingAttachmentHashProducesDecodingError() {
    final var attachment = Attachment.builder().content("attachment").build();
    final var body =
        "--boundary\r\nContent-Type: application/json\r\n\r\n"
            + "{\"attachments\":[{\"sha2\":\""
            + attachment.getSha2()
            + "\"}]}"
            + "\r\n--boundary\r\nContent-Type: application/octet-stream\r\n\r\n"
            + "attachment\r\n--boundary--\r\n";
    final var request =
        MockServerHttpRequest.post("/")
            .contentType(MediaType.parseMediaType("multipart/mixed; boundary=boundary"))
            .body(body);
    final var decoded =
        new StatementHttpMessageReader()
            .readMono(ResolvableType.forClass(Statement.class), request, Map.of());
    final var timeout = Duration.ofSeconds(5);

    final var error = assertThrows(DecodingException.class, () -> decoded.block(timeout));

    assertEquals("Attachment part is missing X-Experience-API-Hash", error.getMessage());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenAttachmentSpansBuffersThenAllBytesAreAssignedToTheMatchingHash(boolean result) {
    // Exceed the part reader's in-memory limit so the attachment is streamed from disk.
    final var firstContent = "first attachment".repeat(25000);
    final var secondContent = "second attachment".repeat(1000);
    final var first = Attachment.builder().content(firstContent).build();
    final var second = Attachment.builder().content(secondContent).build();
    final var fileUrl = URI.create("https://example.com/remote");
    final var more = URI.create("/xapi/statements?cursor=next");
    final var statementJson =
        "{\"attachments\":[{\"sha2\":\""
            + first.getSha2()
            + "\"},{\"sha2\":\""
            + second.getSha2()
            + "\"},{\"sha2\":\"remote\",\"fileUrl\":\""
            + fileUrl
            + "\"}]}";
    final var json =
        result
            ? "{\"statements\":[" + statementJson + "],\"more\":\"" + more + "\"}"
            : statementJson;
    final var body =
        "--boundary\r\nContent-Type: application/json\r\n\r\n"
            + json
            + "\r\n--boundary\r\nContent-Type: application/octet-stream\r\n"
            + "X-Experience-API-Hash: "
            + first.getSha2()
            + "\r\n\r\n"
            + firstContent
            + "\r\n--boundary\r\nContent-Type: application/octet-stream\r\n"
            + "X-Experience-API-Hash: "
            + second.getSha2()
            + "\r\n\r\n"
            + secondContent
            + "\r\n--boundary--\r\n";
    final var bytes = body.getBytes(StandardCharsets.UTF_8);
    final var factory = DefaultDataBufferFactory.sharedInstance;
    final var buffers =
        Flux.range(0, (bytes.length + 1023) / 1024)
            .map(
                i ->
                    factory.wrap(
                        ByteBuffer.wrap(bytes, i * 1024, Math.min(1024, bytes.length - i * 1024))));
    final var request =
        MockServerHttpRequest.post("/")
            .contentType(MediaType.parseMediaType("multipart/mixed; boundary=boundary"))
            .body(buffers);
    final var type = result ? StatementResult.class : Statement.class;

    final var decoded =
        new StatementHttpMessageReader()
            .readMono(ResolvableType.forClass(type), request, Map.of())
            .block(Duration.ofSeconds(10));
    final var statements =
        decoded instanceof Statement s ? List.of(s) : ((StatementResult) decoded).getStatements();

    final var attachments = statements.getFirst().getAttachments();
    assertArrayEquals(first.getContent(), attachments.get(0).getContent());
    assertArrayEquals(second.getContent(), attachments.get(1).getContent());
    assertEquals(fileUrl, attachments.get(2).getFileUrl());
    assertNull(attachments.get(2).getContent());
    assertThrows(UnsupportedOperationException.class, () -> attachments.set(0, first));
    if (decoded instanceof StatementResult statementResult) {
      assertEquals(more, statementResult.getMore());
    }
  }
}
