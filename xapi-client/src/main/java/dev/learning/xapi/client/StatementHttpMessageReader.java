/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client;

import dev.learning.xapi.client.MultipartPartReader.PartChunk;
import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import dev.learning.xapi.model.SubStatement;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
          return MultipartPartReader.read(inputMessage)
              .windowUntil(PartChunk::last, false, 1)
              .concatMap(part -> readPart(elementType, response, part))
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
          final var headers = first.get().headers();
          final var content = chunks.map(PartChunk::content);
          if (!response.readJsonPart) {
            response.readJsonPart = true;
            return readJson(elementType, headers, content).doOnNext(response::setBody).then();
          }
          if (response.body == null) {
            return chunks.then();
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
    final var hashHeader = headers.getFirst("X-Experience-API-Hash");
    if (hashHeader == null) {
      return Mono.error(new DecodingException("Attachment part is missing X-Experience-API-Hash"));
    }
    final var sha2 = hashHeader.toLowerCase(Locale.ROOT);
    final var references = response.attachmentReferences.getOrDefault(sha2, List.of());
    // Hydration creates a defensive copy for every matching reference.
    final long copies = Math.max(1, references.size());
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
              verifyAttachment(sha2, bytes, references);
              response.attachmentBytes += copies * bytes.length;
              response.attachmentContents.put(sha2, bytes);
            })
        .then();
  }

  private static void verifyAttachment(String sha2, byte[] bytes, List<Attachment> references) {
    final byte[] digest;
    try {
      digest = MessageDigest.getInstance("SHA-256").digest(bytes);
    } catch (NoSuchAlgorithmException cause) {
      throw new IllegalStateException("SHA-256 is unavailable", cause);
    }
    if (!HexFormat.of().formatHex(digest).equals(sha2)) {
      throw new DecodingException("Attachment SHA-256 digest does not match X-Experience-API-Hash");
    }
    for (final var attachment : references) {
      final var length = attachment.getLength();
      if (length != null && length != bytes.length) {
        throw new DecodingException(
            "Attachment length mismatch for "
                + sha2
                + ": expected "
                + length
                + " bytes, received "
                + bytes.length);
      }
    }
  }

  private static Stream<Attachment> attachmentReferences(Statement statement) {
    final var attachments = streamOf(statement.getAttachments());
    if (statement.getObject() instanceof SubStatement subStatement) {
      return Stream.concat(attachments, streamOf(subStatement.getAttachments()));
    }
    return attachments;
  }

  private static <T> Stream<T> streamOf(List<T> values) {
    return values == null ? Stream.empty() : values.stream();
  }

  private static DecodingException limitError(DataBufferLimitException cause) {
    // Classify limits as codec errors so WebClient propagates them immediately.
    return new DecodingException(cause.getMessage(), cause);
  }

  private static final class MultipartResponse {
    private final Map<String, byte[]> attachmentContents = new HashMap<>();
    private Map<String, List<Attachment>> attachmentReferences = Map.of();
    private boolean readJsonPart;
    private Object body;
    private long attachmentBytes;

    private void setBody(Object body) {
      this.body = body;
      final var statements =
          body instanceof Statement statement
              ? Stream.of(statement)
              : streamOf(((StatementResult) body).getStatements());
      attachmentReferences =
          statements
              .flatMap(StatementHttpMessageReader::attachmentReferences)
              .filter(attachment -> attachment.getSha2() != null)
              .collect(
                  Collectors.groupingBy(
                      attachment -> attachment.getSha2().toLowerCase(Locale.ROOT)));
    }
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
    if (statement.getObject() instanceof SubStatement subStatement) {
      final var attachments = subStatement.getAttachments();
      final var hydrated = hydrateAttachments(attachments, contents);
      if (hydrated != attachments) {
        statement = statement.withObject(subStatement.withAttachments(hydrated));
      }
    }
    return statement.withAttachments(hydrateAttachments(statement.getAttachments(), contents));
  }

  private List<Attachment> hydrateAttachments(
      List<Attachment> attachments, Map<String, byte[]> contents) {
    if (attachments == null) {
      return attachments;
    }

    List<Attachment> hydrated = null;
    for (int index = 0; index < attachments.size(); index++) {
      final var attachment = attachments.get(index);
      final var sha2 = attachment.getSha2();
      final var content = sha2 == null ? null : contents.get(sha2.toLowerCase(Locale.ROOT));
      if (content != null) {
        if (hydrated == null) {
          hydrated = new ArrayList<>(attachments);
        }
        hydrated.set(index, attachment.withContent(content));
      }
    }
    return hydrated == null ? attachments : hydrated;
  }
}
