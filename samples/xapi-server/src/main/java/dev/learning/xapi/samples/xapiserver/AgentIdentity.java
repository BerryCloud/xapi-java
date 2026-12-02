/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Agent;
import tools.jackson.databind.node.JsonNodeFactory;

/** Identifier components shared by document scopes and the Agent Resource. */
final class AgentIdentity {

  private AgentIdentity() {}

  static String[] parts(Agent agent) {
    if (agent.getMbox() != null) {
      return new String[] {"mbox", agent.getMbox()};
    }
    if (agent.getMboxSha1sum() != null) {
      return new String[] {"mbox_sha1sum", agent.getMboxSha1sum()};
    }
    if (agent.getOpenid() != null) {
      return new String[] {"openid", agent.getOpenid().toString()};
    }
    return new String[] {
      "account", agent.getAccount().getHomePage().toString(), agent.getAccount().getName()
    };
  }

  static String key(Agent agent) {
    var key = JsonNodeFactory.instance.arrayNode();
    for (var part : parts(agent)) {
      key.add(part);
    }
    return "agent:" + key;
  }
}
