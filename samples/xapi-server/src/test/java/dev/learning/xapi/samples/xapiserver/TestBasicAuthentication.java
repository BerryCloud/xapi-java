/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import dev.learning.xapi.model.Account;
import dev.learning.xapi.model.Agent;
import java.net.URI;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** Supplies an authenticated test account for the sample LRS. */
@TestConfiguration(proxyBeanMethods = false)
public class TestBasicAuthentication {

  static final String USERNAME = "test-lrs-client";
  static final String PASSWORD = UUID.randomUUID().toString();
  static final URI ACCOUNT_HOME_PAGE = URI.create("https://example.com/test-basic-accounts");
  static final Agent AUTHORITY =
      Agent.builder()
          .account(Account.builder().homePage(ACCOUNT_HOME_PAGE).name(USERNAME).build())
          .build();

  /** The test account's HTTP Basic Authorization header value. */
  public static final String AUTHORIZATION = authorization(PASSWORD);

  static String authorization(String password) {
    return "Basic " + HttpHeaders.encodeBasicAuth(USERNAME, password, null);
  }

  @Bean
  DynamicPropertyRegistrar basicAccount() {
    var hash = new BCryptPasswordEncoder(4).encode(PASSWORD);
    return registry -> {
      registry.add("xapi.security.basic.account-home-page", ACCOUNT_HOME_PAGE::toString);
      registry.add("xapi.security.basic.users[0].username", () -> USERNAME);
      registry.add("xapi.security.basic.users[0].password-hash", () -> hash);
    };
  }

  @Bean
  MockMvcBuilderCustomizer authenticateMockMvcRequests() {
    return builder ->
        builder.defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, AUTHORIZATION));
  }
}
