/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UrlPathHelper;

/** Shared HTTP protocol details for the sample LRS. */
final class XapiProtocol {

  static final String VERSION_HEADER = "X-Experience-API-Version";
  static final String VERSION = "1.0.3";
  static final String ABOUT_PATH = "/xapi/about";

  private XapiProtocol() {}

  static String requestPath(HttpServletRequest request) {
    return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
  }

  static boolean isXapiPath(String path) {
    return path.equals("/xapi") || path.startsWith("/xapi/");
  }
}
