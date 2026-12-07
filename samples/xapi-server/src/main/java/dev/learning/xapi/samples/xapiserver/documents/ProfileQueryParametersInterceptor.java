/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;

/** Validates query parameters in the context of a profile resource. */
final class ProfileQueryParametersInterceptor implements HandlerInterceptor {

  private final String scopeParameter;

  ProfileQueryParametersInterceptor(String scopeParameter) {
    this.scopeParameter = scopeParameter;
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    var parameters = request.getParameterMap();
    Set<String> allowed =
        switch (request.getMethod()) {
          case "GET", "HEAD" -> Set.of(scopeParameter, "profileId", "since");
          default -> Set.of(scopeParameter, "profileId");
        };
    if (!allowed.containsAll(parameters.keySet())
        || parameters.values().stream().anyMatch(values -> values.length != 1)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid profile parameter");
    }
    return true;
  }
}
