/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class XapiCorsPropertiesTest {

  @ParameterizedTest
  @ValueSource(strings = {"*", "https://*.example.com", "null", "https://example.com/course"})
  void whenConfiguringAnOriginThatIsNotExactThenRejectsTheConfiguration(String origin) {
    var origins = List.of(origin);

    assertThrows(
        IllegalArgumentException.class, () -> new XapiCorsConfiguration.Properties(origins));
  }
}
