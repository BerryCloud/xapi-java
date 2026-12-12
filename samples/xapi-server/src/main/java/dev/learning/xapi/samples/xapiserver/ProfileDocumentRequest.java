/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static dev.learning.xapi.samples.xapiserver.documents.ProfileRoutes.ACTIVITY_PROFILE;
import static dev.learning.xapi.samples.xapiserver.documents.ProfileRoutes.AGENT_PROFILE;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;

/** Keeps form and multipart profile documents opaque to servlet parameter and body parsers. */
final class ProfileDocumentRequest extends HttpServletRequestWrapper {

  private final Map<String, String[]> parameters;

  private ProfileDocumentRequest(HttpServletRequest request, Map<String, String[]> parameters) {
    super(request);
    this.parameters = Map.copyOf(parameters);
  }

  static HttpServletRequest preserveBody(
      HttpServletRequest request, MultiValueMap<String, String> query) {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    if ((!path.equals(ACTIVITY_PROFILE) && !path.equals(AGENT_PROFILE))
        || (!request.getMethod().equals("PUT") && !request.getMethod().equals("POST"))) {
      return request;
    }
    String type = request.getContentType();
    if (!StringUtils.startsWithIgnoreCase(type, "multipart/")
        && !StringUtils.startsWithIgnoreCase(type, MediaType.APPLICATION_FORM_URLENCODED_VALUE)) {
      return request;
    }
    if (query == null) {
      // The alternate request wrapper has already separated parameters from the document body.
      return new ProfileDocumentRequest(request, request.getParameterMap());
    }
    Map<String, String[]> parameters = new LinkedHashMap<>();
    query.forEach((name, values) -> parameters.put(name, values.toArray(String[]::new)));
    return new ProfileDocumentRequest(request, parameters);
  }

  @Override
  public String getContentType() {
    // Skip framework form parsing while exposing the actual Content-Type through getHeader.
    return MediaType.APPLICATION_OCTET_STREAM_VALUE;
  }

  @Override
  public String getParameter(String name) {
    var values = parameters.get(name);
    return values == null ? null : values[0];
  }

  @Override
  public Map<String, String[]> getParameterMap() {
    return parameters;
  }

  @Override
  public Enumeration<String> getParameterNames() {
    return Collections.enumeration(parameters.keySet());
  }

  @Override
  public String[] getParameterValues(String name) {
    return parameters.get(name);
  }
}
