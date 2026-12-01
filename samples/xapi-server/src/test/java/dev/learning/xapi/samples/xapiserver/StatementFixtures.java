/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.SubStatement;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Small model fixtures shared by statement tests. */
final class StatementFixtures {

  static final byte[] BINARY = {0, 1, 13, 10, (byte) 0xff, (byte) 0x80, 42, 0, 13, 10};

  private StatementFixtures() {}

  static Statement statement() {
    return Statement.builder()
        .id(UUID.randomUUID())
        .agentActor(actor -> actor.name("Learner").mbox("mailto:learner@example.com"))
        .verb(Verb.ATTEMPTED)
        .activityObject(activity -> activity.id("https://example.com/activity"))
        .build();
  }

  static Attachment attachment(byte[] bytes) {
    return Attachment.builder()
        .usageType(URI.create("https://example.com/attachment"))
        .addDisplay(Locale.ENGLISH, "Binary content")
        .contentType("application/octet-stream")
        .length(bytes.length)
        .content(bytes)
        .build();
  }

  static Attachment uniqueAttachment() {
    return attachment(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
  }

  static Statement withAttachments(Attachment... values) {
    return statement().withAttachments(List.of(values));
  }

  static Statement withNestedAttachment(Attachment value) {
    final var outer = statement();
    return outer.withObject(
        SubStatement.builder()
            .actor(outer.getActor())
            .verb(outer.getVerb())
            .object((Activity) outer.getObject())
            .attachments(List.of(value))
            .build());
  }
}
