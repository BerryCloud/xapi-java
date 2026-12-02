/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import java.net.URI;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Locale.LanguageRange;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Projects response copies of Statements while retaining their attachment references. */
@Component
class StatementFormats {

  private final ObjectMapper mapper;
  private final ActivityService activities;
  private final StatementRepository repository;

  StatementFormats(
      @Qualifier("xapiJsonMapper") ObjectMapper mapper,
      ActivityService activities,
      StatementRepository repository) {
    this.mapper = mapper;
    this.activities = activities;
    this.repository = repository;
  }

  Object format(Object value, String format, String acceptLanguage) {
    if ("exact".equals(format)) {
      return value;
    }
    final var projection = new Projection("ids".equals(format), languageRanges(acceptLanguage));
    if (value instanceof Statement statement) {
      return projection.apply(statement);
    }
    final var page = (StatementResult) value;
    return StatementResult.builder()
        .statements(page.getStatements().stream().map(projection::apply).toList())
        .more(page.getMore())
        .build();
  }

  private static List<LanguageRange> languageRanges(String header) {
    if (header == null || header.isBlank()) {
      return List.of();
    }
    try {
      return LanguageRange.parse(header);
    } catch (IllegalArgumentException e) {
      return List.of();
    }
  }

  private final class Projection {

    private final boolean ids;
    private final List<LanguageRange> languages;
    private final Map<String, JsonNode> definitions = new HashMap<>();
    private final Map<String, ObjectNode> displays = new HashMap<>();

    private Projection(boolean ids, List<LanguageRange> languages) {
      this.ids = ids;
      this.languages = languages;
    }

    private Statement apply(Statement statement) {
      final ObjectNode json = mapper.valueToTree(statement);
      projectStatement(json);
      return mapper.treeToValue(json, Statement.class);
    }

    private void projectStatement(ObjectNode statement) {
      if (ids) {
        projectActor(statement.path("actor"), false);
        projectActor(statement.path("authority"), false);
      }
      final var verb = (ObjectNode) statement.get("verb");
      if (ids) {
        verb.remove("display");
      } else {
        final var display = displays.computeIfAbsent(verb.get("id").asText(), this::verbDisplay);
        if (display.isEmpty()) {
          selectLanguage(verb, "display");
        } else {
          verb.set("display", display);
        }
      }
      final var object = (ObjectNode) statement.get("object");
      switch (object.path("objectType").asText()) {
        case "SubStatement" -> projectStatement(object);
        case "Agent", "Group" -> {
          if (ids) {
            projectActor(object, true);
          }
        }
        case "Activity", "" -> projectActivity(object);
        default -> {
          // StatementRef carries only its type and identifier.
        }
      }
      final var context = statement.path("context");
      if (ids) {
        projectActor(context.path("instructor"), false);
        projectActor(context.path("team"), false);
      }
      for (final var group : context.path("contextActivities")) {
        group.forEach(activity -> projectActivity((ObjectNode) activity));
      }
    }

    private void projectActivity(ObjectNode activity) {
      if (ids) {
        activity.remove(List.of("definition", "objectType"));
        return;
      }
      final var definition =
          definitions.computeIfAbsent(
              activity.get("id").asText(),
              id -> mapper.valueToTree(activities.getActivityDefinition(URI.create(id))));
      if (definition instanceof ObjectNode canonical) {
        activity.set("definition", canonical.deepCopy());
      }
      if (activity.get("definition") instanceof ObjectNode value) {
        selectLanguage(value, "name");
        selectLanguage(value, "description");
        for (final var property : List.of("choices", "scale", "source", "target", "steps")) {
          value
              .path(property)
              .forEach(component -> selectLanguage((ObjectNode) component, "description"));
        }
      }
    }

    private ObjectNode verbDisplay(String id) {
      final var display = mapper.createObjectNode();
      for (final var observation : repository.findResourceMetadata("verb:" + id)) {
        display.setAll((ObjectNode) observation.getMetadata());
      }
      selectLanguage(display);
      return display;
    }

    private void selectLanguage(ObjectNode object, String field) {
      if (object.get(field) instanceof ObjectNode languageMap) {
        selectLanguage(languageMap);
      }
    }

    private void selectLanguage(ObjectNode languageMap) {
      if (languageMap.size() <= 1) {
        return;
      }
      final var selected = preferredTag(List.copyOf(languageMap.propertyNames()));
      final var text = languageMap.get(selected);
      languageMap.removeAll().set(selected, text);
    }

    private double weight(String tag) {
      final var normalized = tag.toLowerCase(Locale.ROOT);
      return languages.stream()
          .filter(
              language ->
                  language.getRange().equals("*")
                      || normalized.equals(language.getRange())
                      || normalized.startsWith(language.getRange() + "-"))
          .max(Comparator.comparingInt(language -> language.getRange().length()))
          .map(LanguageRange::getWeight)
          .orElse(1.0);
    }

    private String preferredTag(List<String> tags) {
      for (final var language : languages) {
        if (language.getWeight() == 0) {
          continue;
        }
        final var candidates =
            tags.stream().filter(tag -> weight(tag) >= language.getWeight()).toList();
        if (candidates.isEmpty()) {
          continue;
        }
        if (language.getRange().equals("*")) {
          return candidates.getFirst();
        }
        final var range = List.of(language);
        final var exactOrParent = Locale.lookupTag(range, candidates);
        if (exactOrParent != null) {
          return exactOrParent;
        }
        final var variants = Locale.filterTags(range, candidates);
        if (!variants.isEmpty()) {
          return variants.getFirst();
        }
      }
      return tags.stream().filter(tag -> weight(tag) > 0).findFirst().orElse(tags.getFirst());
    }
  }

  private static void projectActor(JsonNode value, boolean statementObject) {
    if (value instanceof ObjectNode actor) {
      actor.remove("name");
      if (!statementObject && "Agent".equals(actor.path("objectType").asText())) {
        actor.remove("objectType");
      }
      if (actor.has("mbox")
          || actor.has("mbox_sha1sum")
          || actor.has("openid")
          || actor.has("account")) {
        actor.remove("member");
      } else {
        actor.path("member").forEach(member -> projectActor(member, false));
      }
    }
  }
}
