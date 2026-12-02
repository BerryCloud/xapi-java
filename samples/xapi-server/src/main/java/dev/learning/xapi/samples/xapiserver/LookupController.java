/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Implements the xAPI Agents and Activities lookup Resources, including implicit HEAD support. */
@RestController
class LookupController {

  private final LookupService lookups;
  private final ObjectMapper mapper;

  LookupController(LookupService lookups, ObjectMapper mapper) {
    this.lookups = lookups;
    this.mapper = mapper;
  }

  @GetMapping("/xapi/agents")
  ResponseEntity<byte[]> getAgent(
      @Valid @ValidActor @RequestParam Agent agent, HttpServletRequest request) {
    return response(lookups.person(agent), request);
  }

  @GetMapping("/xapi/activities")
  ResponseEntity<byte[]> getActivity(@RequestParam String activityId, HttpServletRequest request) {
    URI id;
    try {
      id = URI.create(activityId);
      if (!id.isAbsolute()) {
        throw new IllegalArgumentException("activityId must be absolute");
      }
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid activityId IRI", e);
    }
    return response(lookups.activity(id), request);
  }

  private ResponseEntity<byte[]> response(Object value, HttpServletRequest request) {
    byte[] body = mapper.writeValueAsBytes(value);
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_JSON)
        .contentLength(body.length)
        .body(request.getMethod().equals("HEAD") ? null : body);
  }
}
