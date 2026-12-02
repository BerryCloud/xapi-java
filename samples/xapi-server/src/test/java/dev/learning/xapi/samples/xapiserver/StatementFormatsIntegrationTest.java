/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.StatementFixtures.BINARY;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.attachment;
import static dev.learning.xapi.samples.xapiserver.StatementFixtures.statement;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Agent.AgentObjectType;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.Verb;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StatementFormatsIntegrationTest extends StatementHttpTestSupport {

  @Test
  void givenNestedGroupsAndActivitiesWhenGettingIdsThenProjectsOnlyTheirIdentifiers()
      throws Exception {
    final var value =
        mapper.readValue(
            """
            {
              "actor": {
                "objectType": "Group",
                "name": "Anonymous team",
                "member": [{"objectType":"Agent","name":"Learner","mbox":"mailto:learner@example.com"}]
              },
              "verb": {"id":"https://example.com/verbs/observed","display":{"en":"observed"}},
              "object": {
                "objectType": "SubStatement",
                "actor": {
                  "objectType":"Group", "name":"Known team", "mbox":"mailto:team@example.com",
                  "member":[{"mbox":"mailto:member@example.com"}]
                },
                "verb": {"id":"https://example.com/verbs/attempted","display":{"en":"attempted"}},
                "object": {
                  "objectType":"Activity", "id":"https://example.com/lesson",
                  "definition":{"name":{"en":"Lesson"}}
                },
                "result": {"completion":true},
                "context": {
                  "instructor":{"name":"Instructor","openid":"https://example.com/instructor"},
                  "contextActivities":{
                    "parent":[{"id":"https://example.com/course","definition":{"name":{"en":"Course"}}}]
                  }
                }
              }
            }
            """,
            Statement.class);
    final var binary = attachment(BINARY);
    final var stored = value.withId(UUID.randomUUID()).withAttachments(List.of(binary));

    // Given Nested Groups and Activities
    store(stored);

    // When Getting the Statement in IDs Format with Attachments
    final var query = "?statementId=" + stored.getId();
    final var result = getMultipart(query + "&format=ids&attachments=true");

    // Then Only Identifying Fields Are Included and Other Statement Data Is Preserved
    final var json = result.json();
    assertEquals(
        mapper.readTree(
            """
            {"objectType":"Group","member":[{"mbox":"mailto:learner@example.com"}]}
            """),
        json.path("actor"));
    assertEquals(
        mapper.readTree(
            """
            {"objectType":"Group","mbox":"mailto:team@example.com"}
            """),
        json.at("/object/actor"));
    assertEquals("SubStatement", json.at("/object/objectType").asText());
    assertEquals(1, json.path("verb").size());
    assertEquals(1, json.at("/object/verb").size());
    assertEquals(1, json.at("/object/object").size());
    assertEquals("https://example.com/lesson", json.at("/object/object/id").asText());
    assertEquals(1, json.at("/object/context/instructor").size());
    assertEquals(1, json.at("/object/context/contextActivities/parent/0").size());
    assertTrue(json.at("/object/result/completion").asBoolean());
    assertEquals(binary.getSha2(), json.at("/attachments/0/sha2").asText());
    assertEquals(1, result.parts().size());
    assertArrayEquals(BINARY, result.parts().getFirst().bytes());

    final var exact = getJson(query);
    assertEquals("Anonymous team", exact.at("/actor/name").asText());
    assertEquals("Lesson", exact.at("/object/object/definition/name/en").asText());
    voidStatement(stored);
    assertEquals(json, getJson("?voidedStatementId=" + stored.getId() + "&format=ids"));
  }

  @Test
  void givenAgentObjectWhenGettingIdsThenKeepsItsRequiredObjectType() throws Exception {
    final var value =
        statement()
            .withObject(
                Agent.builder()
                    .objectType(AgentObjectType.AGENT)
                    .mbox("mailto:agent-object@example.com")
                    .name("Agent object")
                    .build());

    // Given a Statement With an Agent Object
    assertEquals(200, postJson(value).statusCode());

    // When Getting the Statement in IDs Format
    final var ids = getJson("?statementId=" + value.getId() + "&format=ids");

    // Then the Object Keeps Its Type and Identifier
    assertEquals("Agent", ids.at("/object/objectType").asText());
    assertEquals(2, ids.path("object").size());
  }

  @Test
  void givenLaterMetadataWhenGettingCanonicalThenNegotiatesEachMapOnEachPageAndVoidedLookup()
      throws Exception {
    final var activityId = "https://example.com/canonical/" + UUID.randomUUID();
    final var verbId = URI.create(activityId + "/verb");
    final var original =
        statement()
            .withVerb(Verb.builder().id(verbId).addDisplay(Locale.ENGLISH, "Old display").build())
            .withObject(
                Activity.builder()
                    .id(activityId)
                    .definition(definition -> definition.addName(Locale.ENGLISH, "Old title"))
                    .build());
    final var latest =
        mapper.readValue(
            """
            {
              "actor":{"mbox":"mailto:other@example.com"},
              "verb":{"id":"%s","display":{"en":"New display","fr":"Verbe"}},
              "object":{"id":"%s","definition":{
                "name":{"en":"New title","fr":"Titre"},
                "description":{"en-US":"Description","de":"Beschreibung"},
                "interactionType":"choice",
                "choices":[
                  {"id":"a","description":{"de":"Eins","it":"Uno"}},
                  {"id":"b","description":{"en":"Two","fr":"Deux"}}
                ],
                "extensions":{"https://example.com/map":{"en":"Keep","fr":"Garder"}}
              }}
            }
            """
                .formatted(verbId, activityId),
            Statement.class);
    // Given Two Statements Sharing an Activity and Verb With Updated Metadata
    assertEquals(200, postJson(original).statusCode());
    assertEquals(200, postJson(latest).statusCode());

    // When Getting Canonical Statements in One-Statement Pages and by ID
    final var language = "fr-CA, en;q=0.8, it;q=0.6";
    final var query = "?statementId=" + original.getId();
    final var canonical = getJson(query + "&format=canonical", language);
    final var first = getJson("?verb=" + verbId + "&format=canonical&limit=1", language);
    final var more = first.path("more").asText();
    final var next = getJson(more, language);

    // Then Each Map Uses Its Own Best Language and Exact Retains the Submitted Values
    assertTrue(more.contains("format=canonical"));
    assertEquals("", next.path("more").asText());
    assertEquals(canonical, next.at("/statements/0"));
    assertEquals(canonical.path("object"), first.at("/statements/0/object"));
    assertEquals(mapper.readTree("{\"fr\":\"Verbe\"}"), canonical.at("/verb/display"));
    assertEquals(mapper.readTree("{\"fr\":\"Titre\"}"), canonical.at("/object/definition/name"));
    assertEquals(
        mapper.readTree("{\"en-US\":\"Description\"}"),
        canonical.at("/object/definition/description"));
    assertEquals(
        mapper.readTree("{\"it\":\"Uno\"}"),
        canonical.at("/object/definition/choices/0/description"));
    assertEquals(
        mapper.readTree("{\"fr\":\"Deux\"}"),
        canonical.at("/object/definition/choices/1/description"));
    assertEquals(
        2, canonical.at("/object/definition/extensions/https:~1~1example.com~1map").size());
    assertEquals("Learner", canonical.at("/actor/name").asText());
    assertEquals(
        "Old title", getJson(query + "&format=exact").at("/object/definition/name/en").asText());
    assertEquals("Old display", getJson(query).at("/verb/display/en").asText());

    final var wildcard = getJson(query + "&format=canonical", "en;q=0.1, *;q=0.8");
    assertEquals("Titre", wildcard.at("/object/definition/name/fr").asText());
    voidStatement(original);
    assertEquals(
        canonical,
        getJson("?voidedStatementId=" + original.getId() + "&format=canonical", language));

    final var fallback =
        getJson("?voidedStatementId=" + original.getId() + "&format=canonical", "ja");
    assertEquals(1, fallback.at("/object/definition/name").size());
    assertFalse(fallback.at("/object/definition/name").has("ja"));
  }
}
