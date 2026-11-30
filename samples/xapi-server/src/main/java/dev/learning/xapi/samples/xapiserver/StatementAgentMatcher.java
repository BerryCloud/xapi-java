/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Provides the H2 function for matching Actor and Object identities, including Group members. */
public final class StatementAgentMatcher {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final List<String> IDENTIFIERS =
      List.of("mbox", "mbox_sha1sum", "openid", "account");

  private StatementAgentMatcher() {}

  /**
   * Matches the filter's inverse functional identifier against the statement's actor or object.
   *
   * @param document the stored statement JSON
   * @param agent the JSON Agent or Identified Group query parameter
   * @return whether the statement matches the filter
   */
  public static boolean matches(String document, String agent) {
    if (agent == null) {
      return true;
    }
    final var filter = MAPPER.readTree(agent);
    final var statement = MAPPER.readTree(document);
    final var object = statement.path("object");
    final var objectType = object.path("objectType").asText("Activity");
    return matchesActor(statement.path("actor"), filter)
        || (objectType.equals("Agent") || objectType.equals("Group"))
            && matchesActor(object, filter);
  }

  private static boolean matchesActor(JsonNode actor, JsonNode filter) {
    final boolean filterIsGroup = "Group".equals(filter.path("objectType").asText());
    final boolean actorIsGroup = "Group".equals(actor.path("objectType").asText());
    if (actorIsGroup == filterIsGroup && sameIdentifier(actor, filter)) {
      return true;
    }
    if (actorIsGroup && !filterIsGroup) {
      for (var member : actor.path("member")) {
        if (sameIdentifier(member, filter)) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean sameIdentifier(JsonNode actor, JsonNode filter) {
    return IDENTIFIERS.stream()
        .anyMatch(key -> filter.hasNonNull(key) && filter.path(key).equals(actor.path(key)));
  }
}
