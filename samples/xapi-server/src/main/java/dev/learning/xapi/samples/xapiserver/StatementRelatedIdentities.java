/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Actor;
import dev.learning.xapi.model.CoreStatement;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.SubStatement;
import java.net.URI;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

/** Indexes related query fields independently of the canonical lookup metadata. */
final class StatementRelatedIdentities {

  private StatementRelatedIdentities() {}

  static Set<String> from(Statement statement) {
    final Set<String> identities = new HashSet<>();
    collect(statement, identities);
    StatementAgentIdentity.addIdentities(identities, statement.getAuthority());
    return identities;
  }

  private static void collect(CoreStatement statement, Set<String> identities) {
    StatementAgentIdentity.addIdentities(identities, statement.getActor());
    switch (statement.getObject()) {
      case Actor actor -> StatementAgentIdentity.addIdentities(identities, actor);
      case Activity activity -> identities.add(activityKey(activity.getId()));
      case SubStatement sub -> collect(sub, identities);
      default -> {}
    }
    final var context = statement.getContext();
    if (context != null) {
      StatementAgentIdentity.addIdentities(identities, context.getInstructor());
      StatementAgentIdentity.addIdentities(identities, context.getTeam());
      final var activities = context.getContextActivities();
      if (activities != null) {
        Stream.of(
                activities.getParent(),
                activities.getGrouping(),
                activities.getCategory(),
                activities.getOther())
            .flatMap(StatementAttachments::stream)
            .forEach(activity -> identities.add(activityKey(activity.getId())));
      }
    }
  }

  static String activityKey(URI id) {
    return "activity:" + id;
  }
}
