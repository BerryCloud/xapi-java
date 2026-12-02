/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Validates the version header after alternate request syntax translation. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
class XapiRequestVersionFilter extends OncePerRequestFilter {

  private static final String VERSION_NUMBER = "(?:0|[1-9][0-9]*)";
  private static final Pattern VERSION_FORMAT =
      Pattern.compile(VERSION_NUMBER + "\\." + VERSION_NUMBER + "(?:\\." + VERSION_NUMBER + ")?");

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    var path = XapiProtocol.requestPath(request);
    return !XapiProtocol.isXapiPath(path) || path.equals(XapiProtocol.ABOUT_PATH);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String error = versionError(request);
    if (error == null) {
      chain.doFilter(request, response);
      return;
    }

    response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
    response.setContentType(MediaType.TEXT_PLAIN_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    if (!HttpMethod.HEAD.matches(request.getMethod())) {
      response.getWriter().write(error);
    }
  }

  private static String versionError(HttpServletRequest request) {
    var values = request.getHeaders(XapiProtocol.VERSION_HEADER);
    if (!values.hasMoreElements()) {
      return "Missing " + XapiProtocol.VERSION_HEADER + " header";
    }
    String version = values.nextElement();
    if (values.hasMoreElements() || !VERSION_FORMAT.matcher(version).matches()) {
      return "Malformed " + XapiProtocol.VERSION_HEADER + " header";
    }
    if (!version.equals("1.0") && !version.startsWith("1.0.")) {
      return "Unsupported " + XapiProtocol.VERSION_HEADER + ". Expected 1.0 or 1.0.x";
    }
    return null;
  }
}
