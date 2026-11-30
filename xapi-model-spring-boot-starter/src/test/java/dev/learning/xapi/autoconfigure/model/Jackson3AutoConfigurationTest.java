/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.autoconfigure.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.learning.xapi.jackson.XapiStrictObjectTypeModule;
import dev.learning.xapi.model.Activity;
import dev.learning.xapi.model.Agent;
import dev.learning.xapi.model.Group;
import dev.learning.xapi.model.LanguageMap;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementObject;
import dev.learning.xapi.model.StatementReference;
import dev.learning.xapi.model.SubStatement;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;

class Jackson3AutoConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  XapiModelAutoConfiguration.class, JacksonAutoConfiguration.class));

  @Test
  void strictDefaultsRejectInvalidInput() {
    runner.run(
        context -> {
          JsonMapper sharedMapper = context.getBean(JsonMapper.class);
          assertSame(context.getBean("jacksonJsonMapper"), sharedMapper);
          assertNull(
              sharedMapper
                  .readValue("{\"nullableValue\":null}", PlainRecord.class)
                  .nullableValue());

          JsonMapper mapper = context.getBean("xapiJsonMapper", JsonMapper.class);
          var nullActorError =
              assertThrows(
                  JacksonException.class,
                  () -> mapper.readValue("{\"actor\":null}", Statement.class));
          assertTrue(nullActorError.getMessage().contains("null literal is not allowed"));

          for (String json :
              new String[] {
                "{\"unknown\":1}",
                "{} {}",
                "{\"timestamp\":\"2015-11-18T12:17:00-00:00\"}",
                "{\"verb\":{\"display\":{\"invalid_locale\":\"name\"}}}",
                "{\"object\":{\"objectType\":\"Invalid\"}}",
                "{\"result\":{\"success\":\"true\"}}"
              }) {
            assertThrows(
                JacksonException.class, () -> mapper.readValue(json, Statement.class), json);
          }
          assertNotNull(mapper.readValue("{}", Statement.class));
        });
  }

  @Test
  void nullOptOutAllowsExplicitNullAndExtensionNullsRemainLegal() {
    runner
        .withPropertyValues("xapi.model.validateNullValues=false")
        .run(
            context -> {
              assertNull(
                  context
                      .getBean(JsonMapper.class)
                      .readValue("{\"nullableValue\":null}", PlainRecord.class)
                      .nullableValue());
              assertNull(
                  context
                      .getBean("xapiJsonMapper", JsonMapper.class)
                      .readValue("{\"actor\":null}", Statement.class)
                      .getActor());
            });
    runner.run(
        context -> {
          var statement =
              context
                  .getBean("xapiJsonMapper", JsonMapper.class)
                  .readValue(
                      """
                      {"context":{"extensions":{
                        "https://example.com/key":null,
                        "https://example.com/nested":{"items":[null,{"value":null}]}
                      }}}
                      """,
                      Statement.class);
          var extensions = statement.getContext().getExtensions();
          assertEquals(2, extensions.size());
          var key = URI.create("https://example.com/key");
          assertTrue(extensions.containsKey(key));
          assertNull(extensions.get(key));
          var nested =
              assertInstanceOf(Map.class, extensions.get(URI.create("https://example.com/nested")));
          var items = assertInstanceOf(List.class, nested.get("items"));
          assertNull(items.get(0));
          var object = assertInstanceOf(Map.class, items.get(1));
          assertTrue(object.containsKey("value"));
          assertNull(object.get("value"));
        });
  }

  @Test
  void sharedMapperKeepsApplicationSettingsAndStandardDecoding() {
    runner
        .withPropertyValues(
            "spring.jackson.property-naming-strategy=SNAKE_CASE",
            "spring.jackson.deserialization.fail-on-trailing-tokens=false",
            "spring.jackson.deserialization.fail-on-unknown-properties=false",
            "spring.jackson.mapper.sort-properties-alphabetically=true",
            "spring.jackson.mapper.allow-final-fields-as-mutators=false")
        .run(
            context -> {
              JsonMapper mapper = context.getBean(JsonMapper.class);
              var payload =
                  mapper.readValue(
                      """
                      {"display_name":7,"active":"true","locale":"en_US",
                       "timestamp":"2015-11-18T12:17:00-00:00","tags":["a"],"unknown":1} {}
                      """,
                      PlainPayload.class);
              assertEquals(
                  new PlainPayload(
                      "7", true, Locale.US, Instant.parse("2015-11-18T12:17:00Z"), List.of("a")),
                  payload);
              assertThrows(
                  JacksonException.class,
                  () -> mapper.readValue("{\"tags\":\"a\"}", PlainPayload.class));
              assertTrue(mapper.isEnabled(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY));
              assertFalse(mapper.isEnabled(MapperFeature.ALLOW_FINAL_FIELDS_AS_MUTATORS));
            });
  }

  @Test
  void applicationProvidedMapperRemainsTheDefault() {
    JsonMapper applicationMapper =
        JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
    runner
        .withBean("applicationJsonMapper", JsonMapper.class, () -> applicationMapper)
        .run(
            context -> {
              JsonMapper sharedMapper = context.getBean(JsonMapper.class);
              assertSame(applicationMapper, sharedMapper);
              assertEquals(
                  new PlainRecord("test"),
                  sharedMapper.readValue("{\"nullable_value\":\"test\"}", PlainRecord.class));
              JsonMapper xapiMapper = context.getBean("xapiJsonMapper", JsonMapper.class);
              assertThrows(
                  JacksonException.class,
                  () -> xapiMapper.readValue("{\"actor\":null}", Statement.class));
            });
  }

  @Test
  void propertiesAndJsonOptOutsOverrideJacksonDefaults() {
    runner
        .withPropertyValues("xapi.model.validateProperties=false", "xapi.model.validateJson=false")
        .run(
            context ->
                assertNotNull(
                    context
                        .getBean("xapiJsonMapper", JsonMapper.class)
                        .readValue("{\"unknown\":1} {}", Statement.class)));
  }

  @Test
  void timestampLocaleObjectTypeAndLiteralOptOutsStillWork() {
    runner
        .withPropertyValues(
            "xapi.model.validateTimestamp=false",
            "xapi.model.validateLocale=false",
            "xapi.model.validateObjectType=false",
            "xapi.model.validateLiterals=false")
        .run(
            context -> {
              JsonMapper mapper = context.getBean("xapiJsonMapper", JsonMapper.class);
              assertNotNull(
                  mapper.readValue(
                      "{\"timestamp\":\"2015-11-18T12:17:00-00:00\"}", Statement.class));
              assertNotNull(mapper.readValue("{\"zz\":\"name\"}", LanguageMap.class));
              assertEquals(
                  Locale.forLanguageTag("zz"),
                  mapper
                      .readValue("{\"context\":{\"language\":\"zz\"}}", Statement.class)
                      .getContext()
                      .getLanguage());
              assertFalse(
                  mapper.registeredModules().stream()
                      .anyMatch(XapiStrictObjectTypeModule.class::isInstance));
              // Opting out of the strict resolver retains the model's enum validation.
              assertThrows(
                  InvalidFormatException.class,
                  () ->
                      mapper.readValue(
                          "{\"objectType\":\"Invalid\",\"id\":\"https://example.com\"}",
                          StatementObject.class));
              assertEquals(
                  Boolean.TRUE,
                  mapper
                      .readValue("{\"result\":{\"success\":\"true\"}}", Statement.class)
                      .getResult()
                      .getSuccess());
            });
  }

  @Test
  void timestampsAndLanguageMapsRetainTheirWireRepresentations() {
    runner.run(
        context -> {
          JsonMapper mapper = context.getBean("xapiJsonMapper", JsonMapper.class);
          String json =
              "{\"timestamp\":\"2026-01-02T03:04:05.123456789Z\",\"verb\":{\"display\":{\"en-GB\":\"Learnt\",\"fr\":\"Appris\"}}}";
          Statement statement = mapper.readValue(json, Statement.class);
          assertEquals(Instant.parse("2026-01-02T03:04:05.123456789Z"), statement.getTimestamp());
          assertEquals("Learnt", statement.getVerb().getDisplay().get(Locale.UK));
          assertEquals(
              mapper.readTree(json), mapper.readTree(mapper.writeValueAsString(statement)));
        });
  }

  @Test
  void scalarContextActivitiesAndArrayOnlyAttachmentsRetainTheirRules() {
    runner.run(
        context -> {
          JsonMapper mapper = context.getBean("xapiJsonMapper", JsonMapper.class);
          Statement statement =
              mapper.readValue(
                  "{\"context\":{\"contextActivities\":{\"parent\":{\"id\":\"https://example.com\"}}}}",
                  Statement.class);
          assertEquals(1, statement.getContext().getContextActivities().getParent().size());
          assertThrows(
              JacksonException.class,
              () -> mapper.readValue("{\"attachments\":{}}", Statement.class));
          assertThrows(
              JacksonException.class,
              () ->
                  mapper.readValue(
                      "{\"objectType\":\"Group\",\"member\":{}}", StatementObject.class));
        });
  }

  @Test
  void invalidDiscriminatorTokensStillFailWithStrictValidation() {
    runner.run(
        context -> {
          JsonMapper mapper = context.getBean("xapiJsonMapper", JsonMapper.class);
          for (String token : new String[] {"42", "true", "{}", "[]", "\"group\"", "\"\""}) {
            assertThrows(
                JacksonException.class,
                () -> mapper.readValue("{\"objectType\":" + token + "}", StatementObject.class));
          }
        });
  }

  @Test
  void polymorphicObjectsAndNestedSubStatementsRoundTrip() {
    runner.run(
        context -> {
          JsonMapper mapper = context.getBean("xapiJsonMapper", JsonMapper.class);
          String[] json = {
            "{\"id\":\"https://example.com\"}",
            "{\"objectType\":\"Agent\",\"mbox\":\"mailto:a@example.com\"}",
            "{\"objectType\":\"Group\",\"member\":[{\"mbox\":\"mailto:a@example.com\"}]}",
            "{\"objectType\":\"StatementRef\",\"id\":\"8c902759-7f8d-4b24-8649-318ea3ecf139\"}",
            "{\"objectType\":\"SubStatement\",\"object\":{\"id\":\"https://example.com\"}}"
          };
          Class<?>[] types = {
            Activity.class, Agent.class, Group.class, StatementReference.class, SubStatement.class
          };
          for (int i = 0; i < json.length; i++) {
            var value = mapper.readValue(json[i], StatementObject.class);
            assertInstanceOf(types[i], value);
            assertEquals(
                value, mapper.readValue(mapper.writeValueAsString(value), StatementObject.class));
          }
        });
  }

  record PlainRecord(String nullableValue) {}

  record PlainPayload(
      String displayName, boolean active, Locale locale, Instant timestamp, List<String> tags) {}
}
