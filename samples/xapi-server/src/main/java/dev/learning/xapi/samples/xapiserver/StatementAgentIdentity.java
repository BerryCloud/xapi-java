/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Actor;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Statement;
import java.util.HashSet;
import java.util.Set;
import tools.jackson.databind.node.JsonNodeFactory;

/** Builds keys for the identities matched by the basic agent filter. */
final class StatementAgentIdentity {

  private StatementAgentIdentity() {}

  static Set<String> forStatement(Statement statement) {
    final Set<String> identities = new HashSet<>();
    addIdentities(identities, statement.getActor());
    if (statement.getObject() instanceof Actor actor) {
      addIdentities(identities, actor);
    }
    return identities;
  }

  static void addIdentities(Set<String> identities, Actor actor) {
    if (actor == null) {
      return;
    }
    final var identity = key(actor);
    if (identity != null) {
      identities.add(identity);
    }
    if (actor instanceof Group group && group.getMember() != null) {
      group.getMember().forEach(member -> addIdentities(identities, member));
    }
  }

  static String key(Actor actor) {
    // An array preserves the boundaries between identifier values, including both Account fields.
    final var key =
        JsonNodeFactory.instance.arrayNode().add(actor instanceof Group ? "Group" : "Agent");
    if (actor.getMbox() != null) {
      key.add("mbox").add(actor.getMbox());
    } else if (actor.getMboxSha1sum() != null) {
      key.add("mbox_sha1sum").add(actor.getMboxSha1sum());
    } else if (actor.getOpenid() != null) {
      key.add("openid").add(actor.getOpenid().toString());
    } else if (actor.getAccount() != null) {
      final var account = actor.getAccount();
      key.add("account").add(account.getHomePage().toString()).add(account.getName());
    } else {
      return null;
    }
    return key.toString();
  }
}
