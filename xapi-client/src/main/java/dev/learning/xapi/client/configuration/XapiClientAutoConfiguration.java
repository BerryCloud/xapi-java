/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client.configuration;

import dev.learning.xapi.client.XapiClient;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.MapperFeature;

/**
 * Auto-configure {@link XapiClient}.
 *
 * @author István Rátkai (Selindek)
 */
@Configuration
@EnableConfigurationProperties(XapiClientProperties.class)
public class XapiClientAutoConfiguration {

  /**
   * Preserve the property order used by existing xAPI client JSON requests.
   *
   * @return the JSON mapper customiser
   */
  @Bean
  public JsonMapperBuilderCustomizer xapiPropertyOrderCustomizer() {
    return builder -> builder.disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY);
  }

  /** Creates a default xAPI client bean. */
  @Bean
  @ConditionalOnMissingBean
  public XapiClient xapiClient(
      XapiClientProperties properties,
      WebClient.Builder builder,
      List<XapiClientConfigurer> configurers) {

    final var maxAttachmentBytes = properties.getMaxAttachmentSize().toBytes();
    Assert.isTrue(
        maxAttachmentBytes >= 0 && maxAttachmentBytes <= Integer.MAX_VALUE,
        "xapi.client.max-attachment-size must be between 0 and " + Integer.MAX_VALUE + " bytes");
    final var maxTotalAttachmentBytes = properties.getMaxTotalAttachmentSize().toBytes();
    Assert.isTrue(
        maxTotalAttachmentBytes >= 0, "xapi.client.max-total-attachment-size must be non-negative");

    if (properties.getAuthorization() != null) {
      builder.defaultHeader(HttpHeaders.AUTHORIZATION, properties.getAuthorization());

    } else if (properties.getUsername() != null && properties.getPassword() != null) {
      builder.defaultHeaders(
          h -> h.setBasicAuth(properties.getUsername(), properties.getPassword()));
    }

    if (properties.getBaseUrl() != null) {
      builder.baseUrl(properties.getBaseUrl().toString());
    }

    configurers.forEach(c -> c.accept(builder));

    return new XapiClient(builder, (int) maxAttachmentBytes, maxTotalAttachmentBytes);
  }
}
