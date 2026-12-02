/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.security;

import dev.learning.xapi.model.Account;
import dev.learning.xapi.model.Agent;
import java.net.URI;
import java.security.Principal;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** Maps authenticated xAPI clients to the Agent recorded as statement authority. */
@Component
public class StatementAuthority {

  private final URI basicAccountHomePage;

  StatementAuthority(LrsSecurityProperties properties) {
    basicAccountHomePage = properties.basic().accountHomePage();
    if (!basicAccountHomePage.isAbsolute()) {
      throw new IllegalArgumentException("The Basic account home page must be an absolute URI");
    }
  }

  /**
   * Returns an Agent identified by the authenticated client's account.
   *
   * @param principal the authenticated request principal
   * @return an Agent with one account identifier
   */
  public Agent from(Principal principal) {
    if (principal instanceof JwtAuthenticationToken authentication) {
      var jwt = authentication.getToken();
      return agent(URI.create(jwt.getClaimAsString(JwtClaimNames.ISS)), jwt.getSubject());
    }
    return agent(basicAccountHomePage, principal.getName());
  }

  private static Agent agent(URI homePage, String name) {
    return Agent.builder().account(Account.builder().homePage(homePage).name(name).build()).build();
  }
}
