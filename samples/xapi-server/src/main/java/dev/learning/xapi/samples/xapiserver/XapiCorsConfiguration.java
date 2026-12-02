/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/** Enables browser access to xAPI from explicitly configured course origins. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(XapiCorsConfiguration.Properties.class)
class XapiCorsConfiguration {

  @Bean
  FilterRegistrationBean<CorsFilter> xapiCorsFilter(Properties properties) {
    var config = new CorsConfiguration();
    config.setAllowedOrigins(properties.allowedOrigins());
    config.setAllowedMethods(List.of("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS"));
    config.setAllowedHeaders(
        List.of(
            HttpHeaders.ACCEPT,
            HttpHeaders.AUTHORIZATION,
            HttpHeaders.CONTENT_TYPE,
            XapiProtocol.VERSION_HEADER,
            HttpHeaders.IF_MATCH,
            HttpHeaders.IF_NONE_MATCH));
    config.setExposedHeaders(
        List.of(
            HttpHeaders.ETAG,
            HttpHeaders.LOCATION,
            XapiProtocol.VERSION_HEADER,
            "X-Experience-API-Consistent-Through"));
    config.setAllowCredentials(false);

    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/xapi/**", config);
    var registration = new FilterRegistrationBean<>(new CorsFilter(source));
    registration.addUrlPatterns("/xapi/*");
    // Answer preflights after xAPI response headers and before request translation and validation.
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
    return registration;
  }

  @ConfigurationProperties("xapi.security.cors")
  record Properties(@DefaultValue List<String> allowedOrigins) {

    Properties {
      for (var origin : allowedOrigins) {
        var uri = URI.create(origin);
        if (origin.contains("*")
            || !("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme()))
            || uri.getHost() == null
            || uri.getRawUserInfo() != null
            || !uri.getRawPath().isEmpty()
            || uri.getRawQuery() != null
            || uri.getRawFragment() != null) {
          throw new IllegalArgumentException(
              "Configure xapi.security.cors.allowed-origins with exact HTTP(S) origins");
        }
      }
    }
  }
}
