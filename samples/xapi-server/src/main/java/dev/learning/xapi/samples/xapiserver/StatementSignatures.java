/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementAttachments.badRequest;

import dev.learning.xapi.jackson.JjwtDeserializer;
import dev.learning.xapi.model.Statement;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import jakarta.validation.Validator;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Checks xAPI signature structure, payload equivalence and optional certificate-backed signing. */
@Component
class StatementSignatures {

  private final ObjectMapper mapper;
  private final Validator validator;
  private final StatementComparison comparison;

  StatementSignatures(
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      Validator validator,
      StatementComparison comparison) {
    this.mapper = mapper;
    this.validator = validator;
    this.comparison = comparison;
  }

  void validate(Statement statement) {
    StatementAttachments.references(statement)
        .filter(attachment -> StatementAttachments.SIGNATURE.equals(attachment.getUsageType()))
        .forEach(
            attachment -> {
              if (!"application/octet-stream".equals(attachment.getContentType())
                  || !attachment.hasContent()) {
                throw badRequest("A signature requires application/octet-stream bytes");
              }
              validate(statement, attachment.getContent());
            });
  }

  private void validate(Statement statement, byte[] content) {
    try {
      final var token = new String(content, StandardCharsets.US_ASCII);
      if (!token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")) {
        throw badRequest("Malformed compact JWS");
      }
      final var segments = token.split("\\.");
      final var decoder = Base64.getUrlDecoder();
      final var header = mapper.readTree(decoder.decode(segments[0]));
      if (!header.isObject()
          || !Set.of("RS256", "RS384", "RS512").contains(header.path("alg").asText())
          || header.has("crit")
          || (header.has("b64") && !header.path("b64").isBoolean())
          || (header.has("b64") && !header.path("b64").asBoolean())
          || decoder.decode(segments[2]).length < 256) {
        throw badRequest("Unsupported or malformed JWS header or RSA signature");
      }
      final var payload = mapper.readValue(decoder.decode(segments[1]), Statement.class);
      if (!validator.validate(payload).isEmpty()) {
        throw badRequest("The JWS payload must be a complete valid statement");
      }
      if (!comparison.equivalent(statement, payload)) {
        throw badRequest("The JWS payload does not match the submitted statement");
      }
      if (header.has("x5c")) {
        verifyCertificate(token, header.get("x5c"));
      }
      // xAPI 1.0.3 permits signatures without x5c. No trusted key can be inferred for them.
    } catch (GeneralSecurityException
        | JacksonException
        | JwtException
        | IllegalArgumentException e) {
      throw badRequest("Invalid signed statement: " + e.getMessage());
    }
  }

  private void verifyCertificate(String token, JsonNode chain) throws GeneralSecurityException {
    if (!chain.isArray() || chain.isEmpty()) {
      throw badRequest("x5c must contain a signing certificate");
    }
    final var factory = CertificateFactory.getInstance("X.509");
    final List<X509Certificate> certificates = new ArrayList<>();
    for (final var entry : chain) {
      if (!entry.isTextual()) {
        throw badRequest("Invalid x5c certificate");
      }
      certificates.add(
          (X509Certificate)
              factory.generateCertificate(
                  new ByteArrayInputStream(Base64.getDecoder().decode(entry.asText()))));
    }
    Jwts.parser()
        .json(new JjwtDeserializer())
        .verifyWith(certificates.getFirst().getPublicKey())
        .build()
        .parse(token);
  }
}
