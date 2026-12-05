/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.SubStatement;
import dev.learning.xapi.model.Verb;
import dev.learning.xapi.samples.xapiserver.identity.AgentIdentity;
import io.hypersistence.utils.hibernate.type.json.JsonType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Type;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Observations persisted atomically with a statement, independently of its original document. */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class StatementResourceMetadata {

  @Column(name = "identity", nullable = false, columnDefinition = "VARCHAR")
  private String identity;

  @Type(JsonType.class)
  @Column(name = "metadata", nullable = false, columnDefinition = "BLOB")
  private JsonNode metadata;

  private StatementResourceMetadata(String identity, JsonNode metadata) {
    this.identity = identity;
    this.metadata = metadata;
  }

  static List<StatementResourceMetadata> from(Statement statement, ObjectMapper mapper) {
    List<StatementResourceMetadata> result = new ArrayList<>();
    collect(statement.getActor(), result, mapper);
    collect(statement.getObject(), result, mapper);
    collect(statement.getAuthority(), result, mapper);
    collect(statement.getContext(), result, mapper);
    return result;
  }

  static List<StatementResourceMetadata> verbs(Statement statement, ObjectMapper mapper) {
    List<StatementResourceMetadata> result = new ArrayList<>();
    collectVerb(statement.getVerb(), result, mapper);
    if (statement.getObject() instanceof SubStatement sub) {
      collectVerb(sub.getVerb(), result, mapper);
    }
    return result;
  }

  private static void collectVerb(
      Verb verb, List<StatementResourceMetadata> result, ObjectMapper mapper) {
    if (verb.getDisplay() != null && !verb.getDisplay().isEmpty()) {
      result.add(
          new StatementResourceMetadata(
              "verb:" + verb.getId(), mapper.valueToTree(verb.getDisplay())));
    }
  }

  private static void collect(
      Object value, List<StatementResourceMetadata> result, ObjectMapper mapper) {
    switch (value) {
      case Agent agent ->
          result.add(
              new StatementResourceMetadata(AgentIdentity.key(agent), mapper.valueToTree(agent)));
      case Group group -> collect(group.getMember(), result, mapper);
      case Activity activity -> {
        if (activity.getDefinition() != null) {
          result.add(
              new StatementResourceMetadata(
                  "activity:" + activity.getId(), mapper.valueToTree(activity.getDefinition())));
        }
      }
      case SubStatement sub -> {
        collect(sub.getActor(), result, mapper);
        collect(sub.getObject(), result, mapper);
        collect(sub.getContext(), result, mapper);
      }
      case Context context -> {
        collect(context.getInstructor(), result, mapper);
        collect(context.getTeam(), result, mapper);
        var activities = context.getContextActivities();
        if (activities != null) {
          Stream.of(
                  activities.getParent(),
                  activities.getGrouping(),
                  activities.getCategory(),
                  activities.getOther())
              .forEach(list -> collect(list, result, mapper));
        }
      }
      case List<?> list -> list.forEach(item -> collect(item, result, mapper));
      case null, default -> {}
    }
  }
}
