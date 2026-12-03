/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Encodes validated statements with one copy of each supplied attachment. */
@Component
@ConditionalOnProperty(name = "xapi.ingestion.mode", havingValue = "fifo")
class StatementBatchCodec {

  private final ObjectMapper mapper;

  StatementBatchCodec(@Qualifier("xapiJsonMapper") ObjectMapper mapper) {
    this.mapper = mapper;
  }

  Payload encode(List<Statement> batch) {
    final Map<String, byte[]> contents = new HashMap<>();
    final var entries =
        batch.stream()
            .map(
                statement -> {
                  final var digests =
                      StatementAttachments.references(statement)
                          .filter(Attachment::hasContent)
                          .map(
                              attachment -> {
                                final var digest = StatementAttachments.key(attachment);
                                contents.computeIfAbsent(digest, key -> attachment.getContent());
                                return digest;
                              })
                          .distinct()
                          .toList();
                  return new Entry(mapper.valueToTree(statement), digests);
                })
            .toList();
    return new Payload(mapper.writeValueAsBytes(entries), contents);
  }

  List<Statement> decode(Payload payload) {
    final var entries = mapper.readValue(payload.documents(), new TypeReference<List<Entry>>() {});
    return entries.stream()
        .map(
            entry -> {
              final var digests = Set.copyOf(entry.digests());
              final var statement = mapper.treeToValue(entry.statement(), Statement.class);
              return StatementAttachments.hydrate(
                  statement,
                  digest -> digests.contains(digest) ? payload.contents().get(digest) : null);
            })
        .toList();
  }

  private record Entry(JsonNode statement, List<String> digests) {}

  record Payload(byte[] documents, Map<String, byte[]> contents) {}
}
