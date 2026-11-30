/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Document storage for the sample LRS's State and Profile Resources. */
@Service
@Transactional
public class StateService {

  private final StateRepository repository;
  private final ObjectMapper mapper;

  /**
   * Create the state service.
   *
   * @param repository state persistence
   * @param mapper the JSON mapper for state documents
   */
  public StateService(StateRepository repository, ObjectMapper mapper) {
    this.repository = repository;
    this.mapper = mapper;
  }

  /**
   * Resolve the activity and agent identity from a validated request.
   *
   * @param activityId the validated activity IRI
   * @param agent the validated agent identifying the learner
   * @return the context identity digest
   */
  public String scope(String activityId, Agent agent) {
    // Names and optional objectType do not form part of an agent's identity.
    if (agent.getMbox() != null) {
      return digest(activityId, "mbox", agent.getMbox());
    }
    if (agent.getMboxSha1sum() != null) {
      return digest(activityId, "mbox_sha1sum", agent.getMboxSha1sum());
    }
    if (agent.getOpenid() != null) {
      return digest(activityId, "openid", agent.getOpenid().toString());
    }
    return digest(
        activityId,
        "account",
        agent.getAccount().getHomePage().toString(),
        agent.getAccount().getName());
  }

  String activityProfileScope(String activityId) {
    return digest("activity-profile", activityId);
  }

  String agentProfileScope(Agent agent) {
    // This namespace cannot be a State scope's absolute activity IRI.
    return scope("agent-profile", agent);
  }

  /**
   * Retrieve a single state document.
   *
   * @param scope the context digest
   * @param registration the validated registration context
   * @param stateId the document id
   * @return the document if present
   */
  @Transactional(readOnly = true)
  public Optional<StateEntity> get(String scope, UUID registration, String stateId) {
    return repository.findById(new StateKey(scope, registration, stateId));
  }

  /**
   * List documents in one registration context, optionally limited by modification time.
   *
   * @param scope the context digest
   * @param registration the validated registration context
   * @param since the exclusive modification time filter
   * @return the matching document metadata
   */
  @Transactional(readOnly = true)
  public List<StateRepository.StateMetadata> list(String scope, UUID registration, Instant since) {
    return repository.findMetadata(scope, registration, since);
  }

  /**
   * Store or merge a document, checking optional HTTP preconditions.
   *
   * @param scope the context digest
   * @param registration the validated registration context
   * @param stateId the document id
   * @param contents document bytes
   * @param contentType document media type
   * @param merge whether this is a POST merge
   * @param ifMatch the optional If-Match header
   * @param ifNoneMatch the optional If-None-Match header
   */
  public void store(
      String scope,
      UUID registration,
      String stateId,
      byte[] contents,
      String contentType,
      boolean merge,
      String ifMatch,
      String ifNoneMatch) {
    writeDocument(
        new StateKey(scope, registration, stateId),
        contents,
        contentType,
        merge,
        ifMatch,
        ifNoneMatch,
        false);
  }

  void storeProfile(
      String scope,
      String profileId,
      byte[] contents,
      String contentType,
      boolean merge,
      String ifMatch,
      String ifNoneMatch) {
    writeDocument(
        new StateKey(scope, StateKey.NIL_REGISTRATION, profileId),
        contents,
        contentType,
        merge,
        ifMatch,
        ifNoneMatch,
        true);
  }

  private void writeDocument(
      StateKey key,
      byte[] contents,
      String contentType,
      boolean merge,
      String ifMatch,
      String ifNoneMatch,
      boolean profile) {
    StateEntity existing = repository.findById(key).orElse(null);
    if (profile && !merge && ifMatch == null && ifNoneMatch == null) {
      if (existing == null) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Profile PUT requires If-Match or If-None-Match");
      }
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "GET the current profile and retry with its ETag in If-Match");
    }
    checkPreconditions(existing, ifMatch, ifNoneMatch);
    if (merge && (!profile || existing != null || isJson(contentType))) {
      contents = merge(existing, contents, contentType, profile ? "profile" : "state");
    }
    StateEntity state = existing == null ? new StateEntity() : existing;
    state.setId(key);
    state.setContents(contents);
    state.setContentType(contentType);
    state.setUpdated(Instant.now());
    repository.saveAndFlush(state);
  }

  /**
   * Delete a single document or all documents in the supplied context.
   *
   * @param scope the context digest
   * @param registration the validated registration context
   * @param stateId the optional document id
   * @param ifMatch the optional If-Match header for a single document
   * @param ifNoneMatch the optional If-None-Match header for a single document
   */
  public void delete(
      String scope, UUID registration, String stateId, String ifMatch, String ifNoneMatch) {
    if (stateId == null) {
      if (ifMatch != null || ifNoneMatch != null) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Conditional deletion requires stateId");
      }
      repository.deleteInScope(scope, registration);
    } else {
      StateEntity state = get(scope, registration, stateId).orElse(null);
      checkPreconditions(state, ifMatch, ifNoneMatch);
      if (state != null) {
        repository.delete(state);
      }
    }
  }

  /**
   * Calculate the xAPI entity tag for document bytes.
   *
   * @param contents the response bytes
   * @return the quoted SHA-1 digest
   */
  public static String etag(byte[] contents) {
    return "\"" + hash("SHA-1", contents) + "\"";
  }

  private byte[] merge(StateEntity existing, byte[] contents, String contentType, String resource) {
    ObjectNode stored;
    try {
      ObjectNode posted = jsonObject(contents, contentType);
      if (existing == null) {
        return contents;
      }
      stored = jsonObject(existing.getContents(), existing.getContentType());
      stored.setAll(posted);
    } catch (JacksonException | IllegalArgumentException e) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Cannot merge " + resource + " document", e);
    }
    try {
      return mapper.writeValueAsBytes(stored);
    } catch (JacksonException e) {
      throw new IllegalStateException("Cannot serialize merged " + resource, e);
    }
  }

  private ObjectNode jsonObject(byte[] contents, String contentType) {
    if (!isJson(contentType)) {
      throw new IllegalArgumentException("POST requires application/json documents");
    }
    var node =
        mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(contents);
    if (node instanceof ObjectNode object) {
      return object;
    }
    throw new IllegalArgumentException("POST requires JSON objects");
  }

  private static boolean isJson(String contentType) {
    return MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(contentType));
  }

  private void checkPreconditions(StateEntity state, String ifMatch, String ifNoneMatch) {
    if (ifMatch == null && ifNoneMatch == null) {
      return;
    }
    String tag = state == null ? null : etag(state.getContents());
    if (ifMatch != null && (tag == null || !matches(ifMatch, tag, false))
        || ifNoneMatch != null && tag != null && matches(ifNoneMatch, tag, true)) {
      throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED);
    }
  }

  private boolean matches(String header, String tag, boolean weak) {
    return Arrays.stream(header.split(","))
        .map(String::trim)
        .anyMatch(
            value -> value.equals("*") || value.equals(tag) || weak && value.equals("W/" + tag));
  }

  private String digest(String... parts) {
    try {
      return hash("SHA-256", mapper.writeValueAsString(parts).getBytes(StandardCharsets.UTF_8));
    } catch (JacksonException e) {
      throw new IllegalStateException("Cannot serialize state identity", e);
    }
  }

  private static String hash(String algorithm, byte[] contents) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(contents));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Missing digest algorithm", e);
    }
  }
}
