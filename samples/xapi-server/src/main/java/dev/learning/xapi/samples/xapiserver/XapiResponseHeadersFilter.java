/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Adds xAPI response headers before controllers can commit a response, including errors. */
@Component
@ConditionalOnWebApplication
@Order(Ordered.HIGHEST_PRECEDENCE)
public class XapiResponseHeadersFilter extends OncePerRequestFilter {

  private final StatementWatermark consistency;

  /**
   * Creates the response header filter.
   *
   * @param consistency the statement retrieval boundary tracker
   */
  public XapiResponseHeadersFilter(StatementWatermark consistency) {
    this.consistency = consistency;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    final var path = XapiProtocol.requestPath(request);
    if (XapiProtocol.isXapiPath(path)) {
      response.setHeader(XapiProtocol.VERSION_HEADER, XapiProtocol.VERSION);
      if (path.equals("/xapi/statements") || path.equals("/xapi/statements/")) {
        response.setHeader(
            "X-Experience-API-Consistent-Through", consistency.consistentThrough().toString());
      }
    }
    chain.doFilter(request, response);
  }
}
