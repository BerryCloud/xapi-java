/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.security;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** External configuration for the sample LRS authentication providers. */
@ConfigurationProperties("xapi.security")
record LrsSecurityProperties(@DefaultValue Basic basic, @DefaultValue Jwt jwt) {

  record Basic(
      @DefaultValue("urn:xapi:sample-lrs:basic") URI accountHomePage,
      @DefaultValue List<User> users,
      boolean matchesCacheEnabled) {}

  record User(String username, String passwordHash) {}

  record Jwt(String issuerUri, String audience) {}
}
