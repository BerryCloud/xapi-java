/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Person;
import dev.learning.xapi.samples.xapiserver.identity.AgentIdentity;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves Person information from the requested Agent and committed statements. */
@Service
@Transactional(readOnly = true)
class AgentService {

  private final StatementRepository repository;

  AgentService(StatementRepository repository) {
    this.repository = repository;
  }

  Person getPerson(Agent agent) {
    var names = new LinkedHashSet<String>();
    if (agent.getName() != null) {
      names.add(agent.getName());
    }
    for (var observation : repository.findResourceMetadata(AgentIdentity.key(agent))) {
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
}
