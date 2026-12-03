/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Logical comparison shared by duplicate writes and xAPI signature validation. */
@Component
class StatementComparison {

  private final ObjectMapper mapper;

  StatementComparison(@Qualifier("xapiJsonMapper") ObjectMapper mapper) {
    this.mapper = mapper;
  }

  boolean equivalent(Statement first, Statement second) {
    return equivalentJson(normalize(first), normalize(second));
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
        case "Activity", "" -> normalizeActivity(object);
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
          normalizeActivity(object);
        }
      }
    }
  }

  private static void normalizeActivity(ObjectNode activity) {
    activity.remove(List.of("definition", "objectType"));
  }

  private void normalizeActor(JsonNode value) {
    if (!(value instanceof ObjectNode actor)) {
      return;
    }
    if ("Agent".equals(actor.path("objectType").asText())) {
      actor.remove("objectType");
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

  private static boolean equivalentJson(JsonNode first, JsonNode second) {
    if (first.isNumber() && second.isNumber()) {
      return first.decimalValue().compareTo(second.decimalValue()) == 0;
    }
    if (first.isObject() && second.isObject() && first.size() == second.size()) {
      for (final var property : first.properties()) {
        final var other = second.get(property.getKey());
        if (other == null) {
          return false;
        }
        if (!equivalentJson(property.getValue(), other)) {
          return false;
        }
      }
      return true;
    }
    if (first.isArray() && second.isArray() && first.size() == second.size()) {
      for (int i = 0; i < first.size(); i++) {
        if (!equivalentJson(first.get(i), second.get(i))) {
          return false;
        }
      }
      return true;
    }
    return first.equals(second);
  }
}
