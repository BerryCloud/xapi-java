/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

import java.time.Instant;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;

/** Builds document and ID listing responses for the sample's document resources. */
final class DocumentResponses {

  private DocumentResponses() {}

  static ResponseEntity<byte[]> get(
      StateService service,
      ObjectMapper mapper,
      String scope,
      UUID registration,
      String documentId,
      Instant since,
      boolean head) {
    if (documentId != null) {
      if (since != null) {
        return ResponseEntity.badRequest().build();
      }
      return service
          .get(scope, registration, documentId)
          .map(
              document -> {
                byte[] contents = document.getContents();
                return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(document.getContentType()))
                    .eTag(StateService.etag(contents))
                    .lastModified(document.getUpdated())
                    .body(head ? null : contents);
              })
          .orElseGet(() -> ResponseEntity.notFound().build());
    }
    var documents = service.list(scope, registration, since);
    byte[] ids =
        mapper.writeValueAsBytes(
            documents.stream()
                .map(StateRepository.StateMetadata::getStateId)
                .distinct()
                .sorted()
                .toList());
    var response =
        ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).eTag(StateService.etag(ids));
    documents.stream()
        .map(StateRepository.StateMetadata::getUpdated)
        .max(Instant::compareTo)
        .ifPresent(response::lastModified);
    return response.body(head ? null : ids);
  }
}
