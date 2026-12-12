/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

import static dev.learning.xapi.samples.xapiserver.documents.ProfileRoutes.ACTIVITY_PROFILE;
import static dev.learning.xapi.samples.xapiserver.documents.ProfileRoutes.AGENT_PROFILE;

import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.validation.constraints.HasScheme;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/** Implements the xAPI Activity Profile and Agent Profile Resources. */
@RestController
class ProfileController {

  private final StateService documents;
  private final ProfileService profiles;
  private final ObjectMapper mapper;

  ProfileController(StateService documents, ProfileService profiles, ObjectMapper mapper) {
    this.documents = documents;
    this.profiles = profiles;
    this.mapper = mapper;
  }

  @GetMapping(ACTIVITY_PROFILE)
  ResponseEntity<byte[]> getActivityProfile(
      @HasScheme @RequestParam URI activityId,
      @RequestParam(required = false) String profileId,
      @RequestParam(required = false) Instant since,
      HttpServletRequest request) {
    return get(documents.activityProfileScope(activityId.toString()), profileId, since, request);
  }

  @GetMapping(AGENT_PROFILE)
  ResponseEntity<byte[]> getAgentProfile(
      @Valid @ValidActor @RequestParam Agent agent,
      @RequestParam(required = false) String profileId,
      @RequestParam(required = false) Instant since,
      HttpServletRequest request) {
    return get(documents.agentProfileScope(agent), profileId, since, request);
  }

  @RequestMapping(
      path = ACTIVITY_PROFILE,
      method = {RequestMethod.PUT, RequestMethod.POST})
  ResponseEntity<Void> storeActivityProfile(
      @HasScheme @RequestParam URI activityId,
      @RequestParam String profileId,
      @RequestBody(required = false) byte[] contents,
      @RequestHeader HttpHeaders headers,
      HttpServletRequest request) {
    return store(
        documents.activityProfileScope(activityId.toString()),
        profileId,
        contents,
        headers,
        request);
  }

  @RequestMapping(
      path = AGENT_PROFILE,
      method = {RequestMethod.PUT, RequestMethod.POST})
  ResponseEntity<Void> storeAgentProfile(
      @Valid @ValidActor @RequestParam Agent agent,
      @RequestParam String profileId,
      @RequestBody(required = false) byte[] contents,
      @RequestHeader HttpHeaders headers,
      HttpServletRequest request) {
    return store(documents.agentProfileScope(agent), profileId, contents, headers, request);
  }

  @DeleteMapping(ACTIVITY_PROFILE)
  ResponseEntity<Void> deleteActivityProfile(
      @HasScheme @RequestParam URI activityId,
      @RequestParam String profileId,
      @RequestHeader HttpHeaders headers) {
    return delete(documents.activityProfileScope(activityId.toString()), profileId, headers);
  }

  @DeleteMapping(AGENT_PROFILE)
  ResponseEntity<Void> deleteAgentProfile(
      @Valid @ValidActor @RequestParam Agent agent,
      @RequestParam String profileId,
      @RequestHeader HttpHeaders headers) {
    return delete(documents.agentProfileScope(agent), profileId, headers);
  }

  private ResponseEntity<byte[]> get(
      String scope, String profileId, Instant since, HttpServletRequest request) {
    return DocumentResponses.get(
        documents,
        mapper,
        scope,
        StateKey.NIL_REGISTRATION,
        profileId,
        since,
        request.getMethod().equals("HEAD"));
  }

  private ResponseEntity<Void> store(
      String scope,
      String profileId,
      byte[] contents,
      HttpHeaders headers,
      HttpServletRequest request) {
    MediaType type = headers.getContentType();
    profiles.store(
        scope,
        profileId,
        contents == null ? new byte[0] : contents,
        type == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : type.toString(),
        request.getMethod().equals("POST"),
        precondition(headers, HttpHeaders.IF_MATCH),
        precondition(headers, HttpHeaders.IF_NONE_MATCH));
    return ResponseEntity.noContent().build();
  }

  private ResponseEntity<Void> delete(String scope, String profileId, HttpHeaders headers) {
    profiles.delete(
        scope,
        profileId,
        precondition(headers, HttpHeaders.IF_MATCH),
        precondition(headers, HttpHeaders.IF_NONE_MATCH));
    return ResponseEntity.noContent().build();
  }

  private static String precondition(HttpHeaders headers, String name) {
    var values = headers.get(name);
    return values == null ? null : String.join(",", values);
  }
}
