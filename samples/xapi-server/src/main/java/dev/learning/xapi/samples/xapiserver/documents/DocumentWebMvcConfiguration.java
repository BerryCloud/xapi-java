/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

import static dev.learning.xapi.samples.xapiserver.documents.ProfileRoutes.ACTIVITY_PROFILE;
import static dev.learning.xapi.samples.xapiserver.documents.ProfileRoutes.AGENT_PROFILE;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers query validation for the profile resources. */
@Configuration(proxyBeanMethods = false)
class DocumentWebMvcConfiguration implements WebMvcConfigurer {

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(new ProfileQueryParametersInterceptor("activityId"))
        .addPathPatterns(ACTIVITY_PROFILE);
    registry
        .addInterceptor(new ProfileQueryParametersInterceptor("agent"))
        .addPathPatterns(AGENT_PROFILE);
  }
}
