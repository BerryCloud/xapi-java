/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */
package dev.learning.xapi.client.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.reactive.function.client.WebClient;

class XapiClientAutoConfigurationAttachmentSizeTest {

  @ParameterizedTest
  @CsvSource({
    "max-attachment-size, -1B, must be between 0 and 2147483647 bytes",
    "max-attachment-size, 2GB, must be between 0 and 2147483647 bytes",
    "max-total-attachment-size, -1B, must be non-negative"
  })
  void invalidAttachmentSizeReportsThePropertyAndRange(
      String property, String size, String expectedDetail) {
    final var propertyName = "xapi.client." + property;
    new ApplicationContextRunner()
        .withUserConfiguration(XapiClientAutoConfiguration.class)
        .withBean(WebClient.Builder.class, WebClient::builder)
        .withPropertyValues(propertyName + "=" + size)
        .run(
            context ->
                assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasRootCauseMessage(propertyName + " " + expectedDetail));
  }
}
