/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;

/** Builds JSON GET and HEAD responses for the Agents and Activities Resources. */
final class ResourceResponses {

  private ResourceResponses() {}

  static ResponseEntity<byte[]> get(ObjectMapper mapper, Object value, boolean head) {
    byte[] body = mapper.writeValueAsBytes(value);
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_JSON)
        .contentLength(body.length)
        .body(head ? null : body);
  }
}
