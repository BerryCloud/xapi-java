/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementAttachments.badRequest;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.SubStatement;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.eclipse.jetty.http.MultiPart;
import org.eclipse.jetty.io.Content;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractGenericHttpMessageConverter;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Uses the client's Jetty multipart parser to preserve binary content on the servlet stack. */
@Component
class StatementMultipart extends AbstractGenericHttpMessageConverter<Object> {

  private static final String HASH = "X-Experience-API-Hash";
  private static final String TRANSFER_ENCODING = "Content-Transfer-Encoding";
  private static final int MAX_REQUEST_BYTES = 64 * 1024 * 1024;
  private final ObjectMapper mapper;
  private final boolean allowHexAttachmentLengthMismatch;

  StatementMultipart(
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      @Value("${xapi.server.allow-hex-attachment-length-mismatch:true}")
          boolean allowHexAttachmentLengthMismatch) {
    super(MediaType.MULTIPART_MIXED);
    this.mapper = mapper;
    this.allowHexAttachmentLengthMismatch = allowHexAttachmentLengthMismatch;
  }

  @Override
  protected boolean supports(Class<?> type) {
    return type == Statement.class || type == List.class || type == Body.class;
  }

  @Override
  public boolean canWrite(Class<?> type, MediaType mediaType) {
    return type == Body.class && super.canWrite(type, mediaType);
  }

  @Override
  protected Object readInternal(Class<?> type, HttpInputMessage input) throws IOException {
    return read(type, null, input);
  }

  @Override
  public Object read(Type type, Class<?> context, HttpInputMessage input) throws IOException {
    try {
      final var parts = parse(input);
      if (parts.isEmpty()
          || !MediaType.APPLICATION_JSON.isCompatibleWith(
              MediaType.parseMediaType(
                  onlyHeader(parts.getFirst().headers(), HttpHeaders.CONTENT_TYPE, true)))) {
        throw badRequest("The first multipart part must be application/json");
      }
      final boolean single = type == Statement.class;
      final List<Statement> statements =
          single
              ? Collections.singletonList(
                  mapper.readValue(parts.getFirst().bytes(), Statement.class))
              : mapper.readValue(parts.getFirst().bytes(), new TypeReference<List<Statement>>() {});
      if (statements == null || statements.stream().anyMatch(Objects::isNull)) {
        throw badRequest("Expected statements in the JSON part");
      }
      final Map<String, List<Attachment>> references = new HashMap<>();
      statements.stream()
          .flatMap(StatementAttachments::references)
          .forEach(
              attachment ->
                  references
                      .computeIfAbsent(
                          StatementAttachments.key(attachment), key -> new ArrayList<>())
                      .add(attachment));
      final Map<String, byte[]> contents = new HashMap<>();
      for (final var part : parts.subList(1, parts.size())) {
        final var hash = onlyHeader(part.headers(), HASH, true).toLowerCase(Locale.ROOT);
        if (!"binary".equalsIgnoreCase(onlyHeader(part.headers(), TRANSFER_ENCODING, true))) {
          throw badRequest("Attachment Content-Transfer-Encoding must be binary");
        }
        final var matches = references.get(hash);
        if (matches == null) {
          throw badRequest("Unreferenced attachment part");
        }
        final var contentType = onlyHeader(part.headers(), HttpHeaders.CONTENT_TYPE, false);
        final var length = onlyHeader(part.headers(), HttpHeaders.CONTENT_LENGTH, false);
        final var location = onlyHeader(part.headers(), HttpHeaders.CONTENT_LOCATION, false);
        for (final var attachment : matches) {
          if ((contentType != null
                  && !MediaType.parseMediaType(contentType)
                      .equals(MediaType.parseMediaType(attachment.getContentType())))
              || (length != null
                  && (!length.matches("[0-9]+")
                      || attachment.getLength() == null
                      || Long.parseLong(length) != attachment.getLength()
                      || attachment.getLength() != part.bytes().length))
              || (location != null
                  && attachment.getFileUrl() != null
                  && !location.equals(attachment.getFileUrl().toString()))) {
            throw badRequest("Attachment part headers do not match its metadata");
          }
        }
        // Validate each part, including duplicate parts, before deduplicating it.
        final var actualHash =
            HexFormat.of()
                .formatHex(
                    MessageDigest.getInstance("SHA-" + hash.length() * 4).digest(part.bytes()));
        if (!hash.equals(actualHash)) {
          throw badRequest("Attachment part digest mismatch");
        }
        contents.put(hash, part.bytes());
      }
      final var hydrated =
          statements.stream().map(statement -> hydrate(statement, contents)).toList();
      return single ? hydrated.getFirst() : hydrated;
    } catch (JacksonException | IllegalArgumentException | NoSuchAlgorithmException e) {
      throw badRequest("Invalid multipart statement: " + e.getMessage());
    }
  }

  private static String onlyHeader(HttpHeaders headers, String name, boolean required) {
    final var values = headers.get(name);
    if (values == null && !required) {
      return null;
    }
    if (values == null || values.size() != 1 || values.getFirst().isBlank()) {
      throw badRequest("Missing or repeated " + name + " header");
    }
    return values.getFirst();
  }

  private static List<Part> parse(HttpInputMessage input) throws IOException {
    final var type = input.getHeaders().getContentType();
    var boundary = type == null ? null : type.getParameter("boundary");
    if (boundary != null && boundary.startsWith("\"") && boundary.endsWith("\"")) {
      boundary = boundary.substring(1, boundary.length() - 1);
    }
    if (boundary == null || boundary.isBlank() || boundary.length() > 70) {
      throw badRequest("Invalid multipart boundary");
    }
    final var listener = new Parts();
    final var parser = new MultiPart.Parser(boundary, listener);
    parser.setMaxParts(100);
    parser.setPartHeadersMaxLength(10 * 1024);
    final var buffer = new byte[8192];
    int total = 0;
    int length;
    while ((length = input.getBody().read(buffer)) != -1) {
      total += length;
      if (total > MAX_REQUEST_BYTES) {
        throw badRequest("Multipart request exceeds 64 MiB");
      }
      parser.parse(Content.Chunk.from(ByteBuffer.wrap(buffer, 0, length), false));
      listener.check();
    }
    parser.parse(Content.Chunk.EOF);
    listener.check();
    if (!listener.complete) {
      throw badRequest("Incomplete multipart body");
    }
    return listener.parts;
  }

  private Statement hydrate(Statement statement, Map<String, byte[]> contents) {
    if (statement.getObject() instanceof SubStatement sub) {
      statement =
          statement.withObject(sub.withAttachments(hydrate(sub.getAttachments(), contents)));
    }
    return statement.withAttachments(hydrate(statement.getAttachments(), contents));
  }

  private List<Attachment> hydrate(List<Attachment> values, Map<String, byte[]> contents) {
    return values == null
        ? null
        : values.stream()
            .map(
                attachment ->
                    hydrate(attachment, contents.get(StatementAttachments.key(attachment))))
            .toList();
  }

  private Attachment hydrate(Attachment attachment, byte[] bytes) {
    // ADL XAPI-00127 hashes the hex text on the wire but declares the decoded byte count.
    if (allowHexAttachmentLengthMismatch
        && bytes != null
        && bytes.length > 0
        && attachment.getLength() != null
        && bytes.length == 2L * attachment.getLength()
        && isAsciiHex(bytes)) {
      attachment =
          Attachment.builder()
              .usageType(attachment.getUsageType())
              .display(attachment.getDisplay())
              .description(attachment.getDescription())
              .contentType(attachment.getContentType())
              .length(bytes.length)
              .sha2(attachment.getSha2())
              .fileUrl(attachment.getFileUrl())
              .build();
    }
    return attachment.withContent(bytes);
  }

  private static boolean isAsciiHex(byte[] bytes) {
    for (byte value : bytes) {
      if (!HexFormat.isHexDigit(value)) {
        return false;
      }
    }
    return true;
  }

  @Override
  protected void writeInternal(Object value, Type type, HttpOutputMessage output)
      throws IOException {
    final var body = (Body) value;
    final var boundary = UUID.randomUUID().toString();
    output
        .getHeaders()
        .setContentType(MediaType.parseMediaType("multipart/mixed; boundary=" + boundary));
    final var stream = output.getBody();
    stream.write(
        ("--" + boundary + "\r\nContent-Type: application/json\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    stream.write(mapper.writeValueAsBytes(body.json()));
    for (final var attachment : body.attachments()) {
      stream.write(
          ("\r\n--"
                  + boundary
                  + "\r\nContent-Type: "
                  + attachment.getContentType()
                  + "\r\nContent-Transfer-Encoding: binary\r\n"
                  + HASH
                  + ": "
                  + attachment.getSha2()
                  + "\r\nContent-Length: "
                  + attachment.getLength()
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      stream.write(attachment.getContent());
    }
    stream.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
  }

  record Body(Object json, List<Attachment> attachments) {}

  private record Part(HttpHeaders headers, byte[] bytes) {}

  private static final class Parts implements MultiPart.Parser.Listener {
    private final List<Part> parts = new ArrayList<>();
    private HttpHeaders headers;
    private ByteArrayOutputStream bytes;
    private Throwable failure;
    private boolean complete;

    @Override
    public void onPartBegin() {
      headers = new HttpHeaders();
      bytes = new ByteArrayOutputStream();
    }

    @Override
    public void onPartHeader(String name, String value) {
      headers.add(name, value);
    }

    @Override
    public void onPartContent(Content.Chunk chunk) {
      final var copy = new byte[chunk.remaining()];
      chunk.getByteBuffer().duplicate().get(copy);
      bytes.writeBytes(copy);
    }

    @Override
    public void onPartEnd() {
      parts.add(new Part(headers, bytes.toByteArray()));
    }

    @Override
    public void onComplete() {
      complete = true;
    }

    @Override
    public void onFailure(Throwable cause) {
      failure = cause;
    }

    private void check() {
      if (failure != null) {
        throw badRequest("Malformed multipart body");
      }
    }
  }
}
