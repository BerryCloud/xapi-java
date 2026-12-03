/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.ContextActivities;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementReference;
import dev.learning.xapi.model.SubStatement;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;

class StatementRelatedFiltersIntegrationTest extends StatementHttpTestSupport {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private StatementIndexUpgrade indexUpgrade;

  @Test
  void givenRelatedMatchesAndVoidedTargetsWhenPagingThenKeepsMatchingReferencesAndCursor()
      throws Exception {
    final var suffix = UUID.randomUUID();
    final var learner = Agent.builder().mbox("mailto:related+" + suffix + "@example.com").build();
    final var course = Activity.builder().id("https://example.com/course/" + suffix).build();
    final var nested =
        statement()
            .withObject(
                SubStatement.builder().actor(learner).verb(Verb.ATTEMPTED).object(course).build());
    final var contextual =
        statement()
            .withContext(
                Context.builder()
                    .team(Group.builder().member(List.of(learner)).build())
                    .contextActivities(
                        ContextActivities.builder().category(List.of(course)).build())
                    .build());
    final var unrelated =
        statement().withContext(Context.builder().statement(referenceTo(contextual)).build());
    final var ref = statement().withObject(referenceTo(contextual));
    final var chain = statement().withObject(referenceTo(ref));
    final var query =
        "?agent="
            + encoded(mapper.writeValueAsString(learner))
            + "&activity="
            + encoded(course.getId().toString());

    // Given Related Matches, an Unrelated Context Reference and a Voided Reference Target
    for (final var value : List.of(nested, contextual, unrelated, ref, chain)) {
      assertEquals(200, postJson(value).statusCode());
    }
    final var voiding = statement().withVerb(Verb.VOIDED).withObject(referenceTo(contextual));
    assertEquals(200, postJson(voiding).statusCode());

    // When Paging Through Both Related Filters
    final var first =
        getJson(
            query
                + "&related_agents=true&related_activities=true&ascending=true&limit=2&format=ids");
    final var more = first.path("more").asText();
    final var second = getJson(more);

    // Then Related Matches Are Selected Before Paging and Voided Targets Stay Hidden
    assertEquals(List.of(nested.getId().toString(), ref.getId().toString()), ids(first));
    assertEquals(List.of(chain.getId().toString(), voiding.getId().toString()), ids(second));
    assertTrue(more.contains("related_agents=true"));
    assertTrue(more.contains("related_activities=true"));
    assertTrue(more.contains("format=ids"));
    assertEquals("", second.path("more").asText());
    assertEquals(1, second.at("/statements/0/verb").size());
    assertTrue(getJson(query).path("statements").isEmpty());
  }

  @Test
  void givenLegacyStatementWhenRebuildingRelatedAndVerbIndexesThenFindsItOverHttp()
      throws Exception {
    final var suffix = UUID.randomUUID();
    final var team = Group.builder().mbox("mailto:team+" + suffix + "@example.com").build();
    final var course = Activity.builder().id("https://example.com/legacy/" + suffix).build();
    final var verb =
        Verb.builder()
            .id(URI.create(course.getId() + "/verb"))
            .addDisplay(Locale.ENGLISH, "Legacy display")
            .build();
    final var legacy =
        statement()
            .withVerb(verb)
            .withObject(
                SubStatement.builder()
                    .actor(statement().getActor())
                    .verb(verb)
                    .object(Activity.builder().id("https://example.com/nested-object").build())
                    .context(
                        Context.builder()
                            .team(team)
                            .contextActivities(
                                ContextActivities.builder().other(List.of(course)).build())
                            .build())
                    .build());

    // Given a Legacy Document With Neither Related Keys Nor Verb Observations
    assertEquals(200, postJson(legacy).statusCode());
    final var before = getJson("?statementId=" + legacy.getId());
    jdbc.update("DELETE FROM statement_related_identity WHERE statement_id = ?", legacy.getId());
    jdbc.update(
        "DELETE FROM statement_resource_metadata WHERE statement_id = ? AND identity = ?",
        legacy.getId(),
        "verb:" + verb.getId());
    final var query =
        "?agent="
            + encoded(mapper.writeValueAsString(team))
            + "&activity="
            + encoded(course.getId().toString())
            + "&related_agents=true&related_activities=true";

    // When Running the Startup Upgrade and Querying the Statement
    indexUpgrade.afterSingletonsInstantiated();
    final var result = getJson(query);

    // Then Definition-Free Activities and Identified Groups Match and Exact Data Is Preserved
    assertEquals(List.of(legacy.getId().toString()), ids(result));
    assertEquals(before, result.at("/statements/0"));
    final var withoutDisplay = statement().withVerb(Verb.builder().id(verb.getId()).build());
    assertEquals(200, postJson(withoutDisplay).statusCode());
    final var canonical = getJson("?statementId=" + withoutDisplay.getId() + "&format=canonical");
    assertEquals("Legacy display", canonical.at("/verb/display/en").asText());
  }

  @Test
  void givenAuthenticatedAuthorityWhenFilteringRelatedAgentsThenMatchesAssignedAuthority()
      throws Exception {
    final var value =
        statement()
            .withVerb(
                Verb.builder()
                    .id(URI.create("https://example.com/verbs/" + UUID.randomUUID()))
                    .build());

    // Given a Statement With LRS-Assigned Authority
    assertEquals(200, postJson(value).statusCode());
    final var query =
        "?verb="
            + encoded(value.getVerb().getId().toString())
            + "&agent="
            + encoded(mapper.writeValueAsString(TestBasicAuthentication.AUTHORITY));

    // When Filtering With and Without Related Agents
    final var related = getJson(query + "&related_agents=true");
    final var direct = getJson(query);

    // Then Only the Related Filter Matches Authority
    assertEquals(List.of(value.getId().toString()), ids(related));
    assertTrue(direct.path("statements").isEmpty());
  }

  private static StatementReference referenceTo(Statement statement) {
    return StatementReference.builder().id(statement.getId()).build();
  }

  private static String encoded(String value) {
    return UriUtils.encode(value, StandardCharsets.UTF_8);
  }

  private static List<String> ids(JsonNode page) {
    return page.path("statements").valueStream().map(value -> value.path("id").asText()).toList();
  }
}
