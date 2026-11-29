/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */
package dev.learning.xapi.client.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.reactive.function.client.WebClient;

class XapiClientAutoConfigurationAttachmentSizeTest {

  @ParameterizedTest
  @ValueSource(strings = {"-1B", "2GB"})
  void invalidAttachmentSizeReportsThePropertyAndRange(String size) {
    new ApplicationContextRunner()
        .withUserConfiguration(XapiClientAutoConfiguration.class)
        .withBean(WebClient.Builder.class, WebClient::builder)
        .withPropertyValues("xapi.client.max-attachment-size=" + size)
        .run(
            context ->
                assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasRootCauseMessage(
                        "xapi.client.max-attachment-size must be between 0 and 2147483647 bytes"));
  }
}
