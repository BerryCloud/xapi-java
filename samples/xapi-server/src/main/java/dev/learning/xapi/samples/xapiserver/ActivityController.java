/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Implements the xAPI Activities Resource, including implicit HEAD support. */
@RestController
class ActivityController {

  static final String ACTIVITIES = "/xapi/activities";

  private final ActivityService service;
  private final ObjectMapper mapper;

  ActivityController(ActivityService service, ObjectMapper mapper) {
    this.service = service;
    this.mapper = mapper;
  }

  @GetMapping(ACTIVITIES)
  ResponseEntity<byte[]> get(@RequestParam String activityId, HttpServletRequest request) {
    URI id;
    try {
      id = URI.create(activityId);
      if (!id.isAbsolute()) {
        throw new IllegalArgumentException("activityId must be absolute");
      }
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid activityId IRI", e);
    }
    return ResourceResponses.get(
        mapper, service.getActivity(id), request.getMethod().equals("HEAD"));
  }
}
