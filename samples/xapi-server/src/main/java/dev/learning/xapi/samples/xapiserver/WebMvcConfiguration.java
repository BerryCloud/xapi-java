/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers request validation for the sample LRS. */
@Configuration(proxyBeanMethods = false)
public class WebMvcConfiguration implements WebMvcConfigurer {

  @Bean
  ServerHttpMessageConvertersCustomizer statementMultipartConverter(StatementMultipart multipart) {
    return builder -> builder.addCustomConverter(multipart);
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(new ResourceQueryParametersInterceptor("agent"))
        .addPathPatterns(AgentController.AGENTS);
    registry
        .addInterceptor(new ResourceQueryParametersInterceptor("activityId"))
        .addPathPatterns(ActivityController.ACTIVITIES);
    registry
        .addInterceptor(new StatementQueryParametersInterceptor())
        .addPathPatterns("/xapi/statements");
    registry
        .addInterceptor(new ProfileQueryParametersInterceptor("activityId"))
        .addPathPatterns(ProfileController.ACTIVITY_PROFILE);
    registry
        .addInterceptor(new ProfileQueryParametersInterceptor("agent"))
        .addPathPatterns(ProfileController.AGENT_PROFILE);
  }
}
