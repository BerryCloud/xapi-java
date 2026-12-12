/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.identity;

import dev.learning.xapi.model.Agent;
import tools.jackson.databind.node.JsonNodeFactory;

/** Identifier components shared by document scopes and the Agent Resource. */
public final class AgentIdentity {

  private AgentIdentity() {}

  /**
   * Get the identifier type and value components used to construct document scopes.
   *
   * @param agent the agent with a validated identifier
   * @return the identifier type followed by its value components
   */
  public static String[] parts(Agent agent) {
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

  /**
   * Encode the identifier as a key for Agent Resource metadata.
   *
   * @param agent the agent with a validated identifier
   * @return the encoded agent key
   */
  public static String key(Agent agent) {
    var key = JsonNodeFactory.instance.arrayNode();
    for (var part : parts(agent)) {
      key.add(part);
    }
    return "agent:" + key;
  }
}
