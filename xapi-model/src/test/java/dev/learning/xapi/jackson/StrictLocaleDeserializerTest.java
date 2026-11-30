/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.jackson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.learning.xapi.model.Context;
import dev.learning.xapi.model.LanguageMap;
import java.util.Locale;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;

class StrictLocaleDeserializerTest {

  private final JsonMapper mapper =
      JsonMapper.builder().addModule(new XapiStrictLocaleModule()).build();

  @ParameterizedTest
  @ValueSource(strings = {"en-001", "es-419", "en-GB"})
  void roundTripsContextLanguage(String tag) {
    var json = "{\"language\":\"%s\"}".formatted(tag);

    var context = mapper.readValue(json, Context.class);

    assertThat(context.getLanguage(), is(Locale.forLanguageTag(tag)));
    assertThat(mapper.readTree(mapper.writeValueAsString(context)), is(mapper.readTree(json)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"en-001", "es-419", "en-GB"})
  void roundTripsLanguageMapKey(String tag) {
    var json = "{\"%s\":\"Example\"}".formatted(tag);

    var languageMap = mapper.readValue(json, LanguageMap.class);

    assertThat(languageMap.get(Locale.forLanguageTag(tag)), is("Example"));
    assertThat(mapper.readTree(mapper.writeValueAsString(languageMap)), is(mapper.readTree(json)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"en-01", "en-419-", "en-840", "en-ZZ", "zz-419"})
  void rejectsInvalidLocaleValuesAndKeys(String tag) {
    var contextJson = "{\"language\":\"%s\"}".formatted(tag);
    var languageMapJson = "{\"%s\":\"Example\"}".formatted(tag);

    assertThrows(InvalidFormatException.class, () -> mapper.readValue(contextJson, Context.class));
    assertThrows(
        InvalidFormatException.class, () -> mapper.readValue(languageMapJson, LanguageMap.class));
  }
}
