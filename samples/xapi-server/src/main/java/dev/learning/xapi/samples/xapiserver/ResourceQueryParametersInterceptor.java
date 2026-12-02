/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;

/** Requires one correctly named resource parameter without duplicate values. */
final class ResourceQueryParametersInterceptor implements HandlerInterceptor {

  private final String parameter;

  ResourceQueryParametersInterceptor(String parameter) {
    this.parameter = parameter;
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    var parameters = request.getParameterMap();
    if (!parameters.keySet().equals(Set.of(parameter)) || parameters.get(parameter).length != 1) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid resource parameter");
    }
    return true;
  }
}
