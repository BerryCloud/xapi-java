/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Activity.ActivityObjectType;
import dev.learning.xapi.model.ActivityDefinition;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Person;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Resolves Agent information and reusable canonical Activity definitions from committed writes. */
@Service
@Transactional(readOnly = true)
class LookupService {

  private final StatementRepository repository;
  private final ObjectMapper mapper;

  LookupService(StatementRepository repository, @Qualifier("xapiJsonMapper") ObjectMapper mapper) {
    this.repository = repository;
    this.mapper = mapper;
  }

  Person person(Agent agent) {
    var names = new LinkedHashSet<String>();
    if (agent.getName() != null) {
      names.add(agent.getName());
    }
    for (var observation : repository.findLookupMetadata(AgentIdentity.key(agent))) {
      var name = observation.getMetadata().get("name");
      if (name != null && name.isString()) {
        names.add(name.asText());
      }
    }
    return Person.builder()
        .name(List.copyOf(names))
        .mbox(agent.getMbox() == null ? null : List.of(agent.getMbox()))
        .mboxSha1sum(agent.getMboxSha1sum() == null ? null : List.of(agent.getMboxSha1sum()))
        .openid(agent.getOpenid() == null ? null : List.of(agent.getOpenid()))
        .account(agent.getAccount() == null ? null : List.of(agent.getAccount()))
        .build();
  }

  Activity activity(URI id) {
    return Activity.builder()
        .objectType(ActivityObjectType.ACTIVITY)
        .id(id)
        .definition(activityDefinition(id))
        .build();
  }

  // Kept separate from the HTTP representation for future format=canonical statement retrieval.
  ActivityDefinition activityDefinition(URI id) {
    ObjectNode definition = mapper.createObjectNode();
    for (var observation : repository.findLookupMetadata("activity:" + id)) {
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
