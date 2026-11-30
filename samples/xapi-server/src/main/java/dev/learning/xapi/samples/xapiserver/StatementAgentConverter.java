/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Actor;
import dev.learning.xapi.model.Group;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Binds the Statement Resource's Agent or Identified Group filter. */
@Component
class StatementAgentConverter implements Converter<String, Actor> {

  private final ObjectMapper mapper;

  StatementAgentConverter(@Qualifier("xapiJsonMapper") ObjectMapper mapper) {
    this.mapper = mapper;
  }

  @Override
  public Actor convert(String source) {
    final var actor = mapper.readValue(source, Actor.class);
    if (actor == null || actor instanceof Group group && group.isAnonymous()) {
      throw new IllegalArgumentException("agent must be an Agent or Identified Group");
    }
    return actor;
  }
}
