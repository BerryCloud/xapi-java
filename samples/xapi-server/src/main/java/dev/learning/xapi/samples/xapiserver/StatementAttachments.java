/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import dev.learning.xapi.model.SubStatement;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Validates and persists attachment content independently of JSON serialization. */
@Component
class StatementAttachments {

  static final URI SIGNATURE = URI.create("http://adlnet.gov/expapi/attachments/signature");

  private final AttachmentRepository repository;
  private final StatementSignatures signatures;

  StatementAttachments(AttachmentRepository repository, StatementSignatures signatures) {
    this.repository = repository;
    this.signatures = signatures;
  }

  void validate(List<Statement> statements) {
    for (final var statement : statements) {
      references(statement).forEach(StatementAttachments::validate);
      signatures.validate(statement);
    }
  }

  private static void validate(Attachment attachment) {
    if (attachment == null) {
      throw badRequest("Invalid null attachment");
    }
    final var contentType = attachment.getContentType();
    if (contentType == null || contentType.indexOf('\r') >= 0 || contentType.indexOf('\n') >= 0) {
      throw badRequest("Invalid attachment contentType");
    }
    try {
      MediaType.parseMediaType(contentType);
    } catch (IllegalArgumentException e) {
      throw badRequest("Invalid attachment contentType");
    }
    final var hash = key(attachment);
    if (!hash.matches("(?:[0-9a-f]{64}|[0-9a-f]{96}|[0-9a-f]{128})")
        || attachment.getLength() == null
        || attachment.getLength() < 0) {
      throw badRequest("Invalid attachment digest or length");
    }
    if (!attachment.hasContent()) {
      if (attachment.getFileUrl() == null || SIGNATURE.equals(attachment.getUsageType())) {
        throw badRequest("Missing attachment bytes for " + hash);
      }
      return;
    }
    final var bytes = attachment.getContent();
    if (bytes.length != attachment.getLength() || !digest(bytes, hash.length()).equals(hash)) {
      throw badRequest("Attachment digest or length mismatch for " + hash);
    }
  }

  void save(List<Statement> statements) {
    // Acquire shared digest row locks in a consistent order across statement batches.
    final Map<String, Attachment> contents = new TreeMap<>();
    statements.stream()
        .flatMap(StatementAttachments::references)
        .filter(Attachment::hasContent)
        .forEach(attachment -> contents.putIfAbsent(key(attachment), attachment));
    contents.forEach((hash, attachment) -> repository.upsert(hash, attachment.getContent()));
  }

  StatementMultipart.Body response(Object json) {
    final var statements =
        json instanceof Statement statement
            ? Stream.of(statement)
            : ((StatementResult) json).getStatements().stream();
    final Map<String, Attachment> contents = new LinkedHashMap<>();
    statements
        .flatMap(StatementAttachments::references)
        .forEach(
            attachment -> {
              final var hash = key(attachment);
              if (!contents.containsKey(hash)) {
                repository
                    .findById(hash)
                    .ifPresent(
                        entity -> contents.put(hash, attachment.withContent(entity.getContent())));
              }
            });
    return new StatementMultipart.Body(json, List.copyOf(contents.values()));
  }

  static Statement hydrate(Statement statement, Function<String, byte[]> contents) {
    if (statement.getObject() instanceof SubStatement sub) {
      statement =
          statement.withObject(sub.withAttachments(hydrate(sub.getAttachments(), contents)));
    }
    return statement.withAttachments(hydrate(statement.getAttachments(), contents));
  }

  private static List<Attachment> hydrate(
      List<Attachment> values, Function<String, byte[]> contents) {
    return values == null
        ? null
        : values.stream()
            .map(attachment -> attachment.withContent(contents.apply(key(attachment))))
            .toList();
  }

  static Stream<Attachment> references(Statement statement) {
    if (statement == null) {
      throw badRequest("Invalid null statement");
    }
    final var attachments = stream(statement.getAttachments());
    return statement.getObject() instanceof SubStatement sub
        ? Stream.concat(attachments, stream(sub.getAttachments()))
        : attachments;
  }

  static <T> Stream<T> stream(List<T> values) {
    return values == null ? Stream.empty() : values.stream();
  }

  static String key(Attachment attachment) {
    if (attachment == null) {
      throw badRequest("Invalid null attachment");
    }
    return attachment.getSha2() == null ? "" : attachment.getSha2().toLowerCase(Locale.ROOT);
  }

  private static String digest(byte[] bytes, int hexLength) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-" + hexLength * 4).digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-2 is unavailable", e);
    }
  }

  static ResponseStatusException badRequest(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }
}
