/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Activity.ActivityObjectType;
import dev.learning.xapi.model.ActivityDefinition;
import java.net.URI;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Resolves Activities and reusable canonical definitions from committed statements. */
@Service
@Transactional(readOnly = true)
class ActivityService {

  private final StatementRepository repository;
  private final ObjectMapper mapper;

  ActivityService(
      StatementRepository repository, @Qualifier("xapiJsonMapper") ObjectMapper mapper) {
    this.repository = repository;
    this.mapper = mapper;
  }

  Activity getActivity(URI id) {
    return Activity.builder()
        .objectType(ActivityObjectType.ACTIVITY)
        .id(id)
        .definition(getActivityDefinition(id))
        .build();
  }

  // Kept separate from the HTTP representation for future format=canonical statement retrieval.
  ActivityDefinition getActivityDefinition(URI id) {
    ObjectNode definition = mapper.createObjectNode();
    for (var observation : repository.findResourceMetadata("activity:" + id)) {
      for (var property : observation.getMetadata().properties()) {
        String name = property.getKey();
        var value = property.getValue();
        if ((name.equals("name") || name.equals("description") || name.equals("extensions"))
            && definition.get(name) instanceof ObjectNode existing) {
          value
              .properties()
              .forEach(entry -> existing.set(entry.getKey(), entry.getValue().deepCopy()));
        } else {
          definition.set(name, value.deepCopy());
        }
      }
    }
    return definition.isEmpty() ? null : mapper.treeToValue(definition, ActivityDefinition.class);
  }
}
