/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.springframework.integration.test.matcher.MapContentMatchers.hasAllEntries;

import dev.learning.xapi.jackson.XapiStrictLocaleModule;
import dev.learning.xapi.model.validation.constraints.HasScheme;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.util.ResourceUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Activity Tests.
 *
 * @author Lukáš Sahula
 * @author Martin Myslik
 */
@DisplayName("Activity tests")
class ActivityTests {

  private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  @Test
  void whenDeserializingActivityThenResultIsInstanceOfActivity() throws Exception {

    final var file = ResourceUtils.getFile("classpath:activity/activity.json");

    // When Deserializing Activity
    final var result = objectMapper.readValue(file, Activity.class);

    // Then Result Is Instance Of Activity
    assertThat(result, instanceOf(Activity.class));
  }

  @Test
  void whenDeserializingActivityThenIdIsExpected() throws Exception {

    final var file = ResourceUtils.getFile("classpath:activity/activity.json");

    // When Deserializing Activity
    final var result = objectMapper.readValue(file, Activity.class);

    // Then Id Is Expected
    assertThat(result.getId(), is(URI.create("http://example.com/xapi/activity/simplestatement")));
  }

  @Test
  void whenDeserializingActivityThenDefinitionIsInstanceOfActivityDefinition() throws Exception {

    final var file = ResourceUtils.getFile("classpath:activity/activity.json");

    // When Deserializing Activity
    final var result = objectMapper.readValue(file, Activity.class);

    // Then Definition Is Instance Of Activity Definition
    assertThat(result.getDefinition(), instanceOf(ActivityDefinition.class));
  }

  @Test
  void whenSerializingActivityThenResultIsEqualToExpectedJson() throws IOException {

    // This test uses the English locale because Jackson uses underscores instead of hyphens to
    // separate variants

    final var activity =
        Activity.builder()
            .id(URI.create("http://example.com/xapi/activity/simplestatement"))
            .definition(
                d ->
                    d.addName(Locale.US, "simple statement")
                        .addDescription(
                            Locale.US,
                            "A simple Experience API statement. Note that the LRS does not need to have any prior information about the Actor (learner), the verb, or the Activity/object."))
            .build();

    // When Serializing Activity
    final var result = objectMapper.readTree(objectMapper.writeValueAsString(activity));

    // Then Result Is Equal To Expected Json
    assertThat(
        result,
        is((objectMapper.readTree(ResourceUtils.getFile("classpath:activity/activity.json")))));
  }

  @Test
  void whenCallingToStringThenResultIsExpected() {

    final var activity =
        Activity.builder()
            .id(URI.create("http://www.example.co.uk/exampleactivity"))
            .definition(
                d ->
                    d.addDescription(
                        Locale.US,
                        "A simple Experience API statement. Note that the LRS does not need to have any prior information about the Actor (learner), the verb, or the Activity/object."))
            .build();

    // When Calling ToString
    final var result = activity.toString();

    // Then Result Is Expected
    assertThat(
        result,
        is(
            "Activity(objectType=null, id=http://www.example.co.uk/exampleactivity, definition=ActivityDefinition(name=null, description={en_US=A simple Experience API statement. Note that the LRS does not need to have any prior information about the Actor (learner), the verb, or the Activity/object.}, type=null, moreInfo=null, interactionType=null, correctResponsesPattern=null, choices=null, scale=null, source=null, target=null, steps=null, extensions=null))"));
  }

  /*
   * Constructor tests.
   */

  @Test
  void whenActivityIsConstructedWithIdThenIdIsExpected() {

    // When Activity Is Constructed With Id
    final var activity = new Activity("http://www.example.co.uk/exampleactivity");

    // Then Id Is Expected
    assertThat(activity.getId(), is(URI.create("http://www.example.co.uk/exampleactivity")));
  }

  /*
   * Builder tests.
   */

  @Test
  void whenActivityIsBuiltWithStringIdThenIdIsExpected() {

    // When Activity Is Built With String Id
    final var activity = Activity.builder().id("http://www.example.co.uk/exampleactivity").build();

    // Then Id Is Expected
    assertThat(activity.getId(), is(URI.create("http://www.example.co.uk/exampleactivity")));
  }

  @Test
  void whenDeserializingActivityWithInvalidDisplayThenResultIsExpected() {

    final var json =
        "{\"objectType\":\"Activity\",\"id\":\"https://example.com/activity/simplestatement\",\"definition\":{\"name\":{\"a12345678\":\"Simple Statement\"}}}";

    final var mapper = objectMapper.rebuild().addModule(new XapiStrictLocaleModule()).build();

    Assertions.assertThrows(
        InvalidFormatException.class, () -> mapper.readValue(json, Activity.class));
  }

  @Test
  void whenMergingActivitiesWithActivityDefinitionsWithNamesThenMergedNameIsExpected() {

    final var activity1 = Activity.builder().definition(d -> d.addName(Locale.US, "Color")).build();

    final var x =
        objectMapper.valueToTree(
            Activity.builder().definition(d -> d.addName(Locale.UK, "Colour")).build());

    final var expected = new LanguageMap();
    expected.put(Locale.UK, "Colour");
    expected.put(Locale.US, "Color");

    // When Merging Activities With ActivityDefinitions With Names
    final var merged = (Activity) objectMapper.readerForUpdating(activity1).readValue(x);

    // Then Merged Name Is Expected
    assertThat(merged.getDefinition().getName(), hasAllEntries(expected));
  }

  @Test
  void
      whenMergingActivitiesWithActivityDefinitionsWithDescriptionsThenMergedDefinitionIsExpected() {

    final var activity1 =
        Activity.builder().definition(d -> d.addDescription(Locale.US, "flavor")).build();

    final var x =
        objectMapper.valueToTree(
            Activity.builder().definition(d -> d.addDescription(Locale.UK, "flavour")).build());

    final var expected = new LanguageMap();
    expected.put(Locale.UK, "flavour");
    expected.put(Locale.US, "flavor");

    // When Merging Activities With ActivityDefinitions With Descriptions
    final var merged = (Activity) objectMapper.readerForUpdating(activity1).readValue(x);

    // Then Merged Definition Is Expected
    assertThat(merged.getDefinition().getDescription(), hasAllEntries(expected));
  }

  @Test
  void whenMergingActivitiesWithActivityDefinitionsWithExtensionsThenMergedExtensionsAreExpected() {

    final var activity1 =
        Activity.builder()
            .definition(
                d ->
                    d.extensions(
                        new HashMap<>(
                            Collections.singletonMap(
                                URI.create("https://example.com/extensions/a"), "a"))))
            .build();

    final var x =
        objectMapper.valueToTree(
            Activity.builder()
                .definition(
                    d ->
                        d.extensions(
                            new HashMap<>(
                                Collections.singletonMap(
                                    URI.create("https://example.com/extensions/b"), "b"))))
                .build());

    final Map<@HasScheme URI, Object> expected = new HashMap<>();
    expected.put(URI.create("https://example.com/extensions/a"), "a");
    expected.put(URI.create("https://example.com/extensions/b"), "b");

    // When Merging Activities With ActivityDefinitions With Extensions
    final var merged = (Activity) objectMapper.readerForUpdating(activity1).readValue(x);

    // Then Merged Extensions Are Expected
    assertThat(merged.getDefinition().getExtensions(), hasAllEntries(expected));
  }

  @Test
  void whenValidatingActivityWithIdWithNoSchemeThenConstraintViolationsSizeIsOne() {

    final var activity = Activity.builder().id(URI.create("www.example.com")).build();

    // When Validating Activity With Id With No Scheme
    final Set<ConstraintViolation<Activity>> constraintViolations = validator.validate(activity);

    // Then Constraint Violations Size Is One
    assertThat(constraintViolations.size(), is(1));
  }

  @ParameterizedTest
  @MethodSource("definitionsWithMissingComponentId")
  void whenValidatingActivityWithMissingComponentIdThenViolationIdentifiesComponent(
      ActivityDefinition definition, String listName) {
    final var activity =
        Activity.builder().id("https://example.com/activity").definition(definition).build();

    final var violations = validator.validate(activity);

    assertThat(violations, hasSize(1));
    assertThat(
        violations.iterator().next().getPropertyPath().toString(),
        is("definition." + listName + "[0].id"));
  }

  private static Stream<Arguments> definitionsWithMissingComponentId() {
    final var missingId = List.of(InteractionComponent.builder().build());

    return Stream.of(
        Arguments.of(
            ActivityDefinition.builder()
                .interactionType(InteractionType.CHOICE)
                .choices(missingId)
                .build(),
            "choices"),
        Arguments.of(
            ActivityDefinition.builder()
                .interactionType(InteractionType.LIKERT)
                .scale(missingId)
                .build(),
            "scale"),
        Arguments.of(
            ActivityDefinition.builder()
                .interactionType(InteractionType.MATCHING)
                .source(missingId)
                .build(),
            "source"),
        Arguments.of(
            ActivityDefinition.builder()
                .interactionType(InteractionType.MATCHING)
                .target(missingId)
                .build(),
            "target"),
        Arguments.of(
            ActivityDefinition.builder()
                .interactionType(InteractionType.PERFORMANCE)
                .steps(missingId)
                .build(),
            "steps"));
  }
}
