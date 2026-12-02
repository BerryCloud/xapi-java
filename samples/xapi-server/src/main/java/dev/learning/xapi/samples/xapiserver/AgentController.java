/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/** Implements the xAPI Agents Resource, including implicit HEAD support. */
@RestController
class AgentController {

  static final String AGENTS = "/xapi/agents";

  private final AgentService service;
  private final ObjectMapper mapper;

  AgentController(AgentService service, ObjectMapper mapper) {
    this.service = service;
    this.mapper = mapper;
  }

  @GetMapping(AGENTS)
  ResponseEntity<byte[]> get(
      @Valid @ValidActor @RequestParam Agent agent, HttpServletRequest request) {
    return ResourceResponses.get(
        mapper, service.getPerson(agent), request.getMethod().equals("HEAD"));
  }
}
