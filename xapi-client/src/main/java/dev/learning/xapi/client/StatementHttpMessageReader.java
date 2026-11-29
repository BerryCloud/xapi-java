/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client;

import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.springframework.core.ResolvableType;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DataBuffers;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ReactiveHttpInputMessage;
import org.springframework.http.codec.HttpMessageReader;
import org.springframework.http.codec.LoggingCodecSupport;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.http.codec.multipart.PartEventHttpMessageReader;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * {@link HttpMessageReader} for reading {@code "multipart/mixed"} responses into a {@link
 * Statement} or {@link StatementResult}.
 *
 * @author István Rátkai (Selindek)
 */
public class StatementHttpMessageReader extends LoggingCodecSupport
    implements HttpMessageReader<Object> {

  static final List<MediaType> MIME_TYPES = List.of(MediaType.MULTIPART_MIXED);

  private static final ResolvableType PART_EVENT_TYPE = ResolvableType.forClass(PartEvent.class);

  private final PartEventHttpMessageReader partReader = new PartEventHttpMessageReader();
  private final List<HttpMessageReader<?>> jsonReaders;
  private final int maxAttachmentBytes;
  private final long maxTotalAttachmentBytes;

  /** Creates a standalone reader using the default WebClient codecs and attachment limits. */
  public StatementHttpMessageReader() {
    this(
        ExchangeStrategies.withDefaults().messageReaders(),
        XapiClient.DEFAULT_MAX_ATTACHMENT_BYTES,
        XapiClient.DEFAULT_MAX_TOTAL_ATTACHMENT_BYTES);
  }

  StatementHttpMessageReader(
      List<HttpMessageReader<?>> jsonReaders,
      int maxAttachmentBytes,
      long maxTotalAttachmentBytes) {
    Assert.isTrue(maxAttachmentBytes >= 0, "The per-attachment byte limit must be non-negative");
    Assert.isTrue(
        maxTotalAttachmentBytes >= 0, "The total attachment byte limit must be non-negative");
    this.jsonReaders = List.copyOf(jsonReaders);
    this.maxAttachmentBytes = maxAttachmentBytes;
    this.maxTotalAttachmentBytes = maxTotalAttachmentBytes;
    // Spring buffers text/plain parts without a filename as form fields.
    this.partReader.setMaxInMemorySize((int) Math.min(maxAttachmentBytes, maxTotalAttachmentBytes));
    // Preserve the default part limit of Spring's previous multipart reader.
    this.partReader.setMaxParts(50);
  }

  /** {@inheritDoc} */
  @Override
  public List<MediaType> getReadableMediaTypes() {
    return MIME_TYPES;
  }

  /** {@inheritDoc} */
  @Override
  public boolean canRead(ResolvableType elementType, @Nullable MediaType mediaType) {
    if (Statement.class.equals(elementType.toClass())
        || StatementResult.class.equals(elementType.toClass())) {
      if (mediaType == null) {
        return true;
      }
      for (final MediaType supportedMediaType : MIME_TYPES) {
        if (supportedMediaType.isCompatibleWith(mediaType)) {
          return true;
        }
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public Flux<Object> read(
      ResolvableType elementType, ReactiveHttpInputMessage message, Map<String, Object> hints) {

    return Flux.from(readMono(elementType, message, hints));
  }

  /** {@inheritDoc} */
  @Override
  public Mono<Object> readMono(
      ResolvableType elementType,
      ReactiveHttpInputMessage inputMessage,
      Map<String, Object> hints) {

    return Mono.defer(
        () -> {
          final var response = new MultipartResponse();
          final var lastDeliveredEvent = new AtomicReference<PartEvent>();
          // Read one part at a time. Part events carry buffers directly from the HTTP body.
          return this.partReader
              .read(PART_EVENT_TYPE, inputMessage, hints)
              .onErrorMap(DataBufferLimitException.class, StatementHttpMessageReader::limitError)
              .doOnDiscard(
                  PartEvent.class,
                  event -> {
                    // The parser's concatMap can discard its last scalar event on cancellation
                    // even after delivery. Only release events that did not transfer ownership.
                    if (event != lastDeliveredEvent.get()) {
                      releasePartEvent(event);
                    }
                  })
              .map(
                  event -> {
                    lastDeliveredEvent.set(event);
                    return new PartChunk(event);
                  })
              .windowUntil(chunk -> chunk.event().isLast(), false, 1)
              .concatMap(part -> readPart(elementType, response, part))
              .doOnDiscard(PartChunk.class, PartChunk::release)
              .then(
                  Mono.defer(
                      () ->
                          Mono.justOrEmpty(response.body)
                              .map(body -> hydrateResponse(body, response.attachmentContents))));
        });
  }

  private Flux<Void> readPart(
      ResolvableType elementType, MultipartResponse response, Flux<PartChunk> part) {
    return part.switchOnFirst(
        (first, chunks) -> {
          if (!first.hasValue()) {
            return chunks.then();
          }
          final var headers = first.get().event().headers();
          final var content = chunks.map(chunk -> chunk.event().content());
          if (!response.readJsonPart) {
            response.readJsonPart = true;
            return readJson(elementType, headers, content)
                .doOnNext(body -> response.body = body)
                .then();
          }
          if (response.body == null) {
            return chunks.doOnNext(PartChunk::release).then();
          }
          return readAttachment(response, headers, content);
        });
  }

  private Mono<Object> readJson(
      ResolvableType elementType, HttpHeaders headers, Flux<DataBuffer> content) {
    if (!MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType())) {
      return Mono.error(new DecodingException("The first multipart part must be JSON"));
    }

    return ClientResponse.create(HttpStatus.OK, jsonReaders)
        .headers(partHeaders -> partHeaders.addAll(headers))
        .body(content)
        .build()
        .<Object>bodyToMono(elementType.toClass())
        .onErrorMap(DataBufferLimitException.class, StatementHttpMessageReader::limitError);
  }

  private Mono<Void> readAttachment(
      MultipartResponse response, HttpHeaders headers, Flux<DataBuffer> content) {
    final var sha2 = headers.getFirst("X-Experience-API-Hash");
    if (sha2 == null) {
      return Mono.error(new DecodingException("Attachment part is missing X-Experience-API-Hash"));
    }
    // Hydration creates a defensive copy for every matching reference.
    final var copies = countAttachmentCopies(response.body, sha2);
    final var remainingBytesPerCopy = (maxTotalAttachmentBytes - response.attachmentBytes) / copies;
    final var allowedBytes = (int) Math.min(maxAttachmentBytes, remainingBytesPerCopy);
    return DataBufferUtils.join(content, allowedBytes)
        .onErrorMap(
            DataBufferLimitException.class,
            cause -> {
              final var message =
                  maxAttachmentBytes <= remainingBytesPerCopy
                      ? "Attachment exceeded the limit of " + maxAttachmentBytes + " bytes"
                      : "Multipart response attachments exceeded the total limit of "
                          + maxTotalAttachmentBytes
                          + " bytes";
              return new DecodingException(message, cause);
            })
        .map(
            buffer -> {
              try {
                final var bytes = new byte[buffer.readableByteCount()];
                buffer.read(bytes);
                return bytes;
              } finally {
                DataBuffers.release(buffer);
              }
            })
        .defaultIfEmpty(new byte[0])
        .doOnNext(
            bytes -> {
              response.attachmentBytes += copies * bytes.length;
              response.attachmentContents.put(sha2, bytes);
            })
        .then();
  }

  private static long countAttachmentCopies(Object body, String sha2) {
    final var statements =
        body instanceof Statement statement
            ? List.of(statement)
            : ((StatementResult) body).getStatements();
    if (statements == null) {
      return 1;
    }
    return Math.max(
        1,
        statements.stream()
            .map(Statement::getAttachments)
            .filter(Objects::nonNull)
            .flatMap(List::stream)
            .filter(attachment -> sha2.equals(attachment.getSha2()))
            .count());
  }

  private static DecodingException limitError(DataBufferLimitException cause) {
    // Classify limits as codec errors so WebClient propagates them immediately.
    return new DecodingException(cause.getMessage(), cause);
  }

  private static void releasePartEvent(PartEvent event) {
    // A form field already holds a String. Calling content() would create a new buffer.
    if (!(event instanceof FormPartEvent)) {
      DataBuffers.release(event.content());
    }
  }

  private record PartChunk(PartEvent event) {
    void release() {
      releasePartEvent(event);
    }
  }

  private static final class MultipartResponse {
    private final Map<String, byte[]> attachmentContents = new HashMap<>();
    private boolean readJsonPart;
    private Object body;
    private long attachmentBytes;
  }

  private Object hydrateResponse(Object object, Map<String, byte[]> contents) {
    if (contents.isEmpty()) {
      return object;
    }
    if (object instanceof Statement statement) {
      return hydrateAttachments(statement, contents);
    }

    final var result = (StatementResult) object;
    if (result.getStatements() == null) {
      return result;
    }
    return StatementResult.builder()
        .statements(
            result.getStatements().stream()
                .map(statement -> hydrateAttachments(statement, contents))
                .collect(Collectors.toCollection(ArrayList::new)))
        .more(result.getMore())
        .build();
  }

  private Statement hydrateAttachments(Statement statement, Map<String, byte[]> contents) {
    final var attachments = statement.getAttachments();
    if (attachments == null || attachments.isEmpty()) {
      return statement;
    }

    return statement.withAttachments(
        attachments.stream()
            .map(
                attachment -> {
                  final var content = contents.get(attachment.getSha2());
                  return content == null ? attachment : attachment.withContent(content);
                })
            .toList());
  }
}
