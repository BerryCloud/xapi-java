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
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Checks xAPI signature structure, payload equivalence and optional certificate-backed signing. */
@Component
class StatementSignatures {

  private final ObjectMapper mapper;
  private final Validator validator;

  StatementSignatures(@Qualifier("xapiJsonMapper") ObjectMapper mapper, Validator validator) {
    this.mapper = mapper;
    this.validator = validator;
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
      if (!equivalent(normalize(statement), normalize(payload))) {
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

  private JsonNode normalize(Statement statement) {
    final ObjectNode json = mapper.valueToTree(statement);
    // These fields may be assigned by an LRS (Data 2.3.1). Attachment data is independently
    // checked.
    for (final var field : List.of("id", "authority", "stored", "timestamp", "version")) {
      json.remove(field);
    }
    normalizeStatement(json);
    return json;
  }

  private void normalizeStatement(ObjectNode statement) {
    statement.remove("attachments");
    normalizeActor(statement.path("actor"));
    if (statement.get("verb") instanceof ObjectNode verb) {
      verb.remove("display");
    }
    if (statement.get("object") instanceof ObjectNode object) {
      switch (object.path("objectType").asText()) {
        case "SubStatement" -> normalizeStatement(object);
        case "Agent", "Group" -> normalizeActor(object);
        case "Activity", "" -> object.remove("definition");
        default -> {
          /* StatementRef has no mutable fields. */
        }
      }
    }
    final var context = statement.path("context");
    normalizeActor(context.path("instructor"));
    normalizeActor(context.path("team"));
    final var activities = context.path("contextActivities");
    for (final var group : activities) {
      for (final var activity : group) {
        if (activity instanceof ObjectNode object) {
          object.remove("definition");
        }
      }
    }
  }

  private void normalizeActor(JsonNode value) {
    if (!(value instanceof ObjectNode actor)) {
      return;
    }
    final var mbox = actor.path("mbox");
    if (mbox.isTextual()) {
      final var address = mbox.asText();
      final int domain = address.lastIndexOf('@');
      if (domain >= 0) {
        actor.put(
            "mbox",
            "mailto:"
                + address.substring(7, domain + 1)
                + address.substring(domain + 1).toLowerCase(Locale.ROOT));
      }
    }
    if (actor.has("mbox_sha1sum")) {
      actor.put("mbox_sha1sum", actor.get("mbox_sha1sum").asText().toLowerCase(Locale.ROOT));
    }
    if (actor.get("member") instanceof ArrayNode members) {
      final List<JsonNode> ordered = new ArrayList<>();
      members.forEach(
          member -> {
            normalizeActor(member);
            ordered.add(member);
          });
      // Model serialization fixes property order for Agents and Accounts before sorting.
      ordered.sort(Comparator.comparing(JsonNode::toString));
      members.removeAll().addAll(ordered);
    }
  }

  private static boolean equivalent(JsonNode first, JsonNode second) {
    if (first.isNumber() && second.isNumber()) {
      return first.decimalValue().compareTo(second.decimalValue()) == 0;
    }
    if (first.isObject() && second.isObject() && first.size() == second.size()) {
      for (final var property : first.properties()) {
        final var other = second.get(property.getKey());
        if (other == null) {
          return false;
        }
        if (!equivalent(property.getValue(), other)) {
          return false;
        }
      }
      return true;
    }
    if (first.isArray() && second.isArray() && first.size() == second.size()) {
      for (int i = 0; i < first.size(); i++) {
        if (!equivalent(first.get(i), second.get(i))) {
          return false;
        }
      }
      return true;
    }
    return first.equals(second);
  }
}
