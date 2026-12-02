/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.ObjectMapper;

/** Advertises the supported xAPI version. */
@RestController
class AboutController {

  private final byte[] about;

  AboutController(ObjectMapper mapper) {
    about = mapper.writeValueAsBytes(Map.of("version", List.of(XapiProtocol.VERSION)));
  }

  @GetMapping(path = XapiProtocol.ABOUT_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<byte[]> getAbout(HttpServletRequest request) {
    boolean head = HttpMethod.HEAD.matches(request.getMethod());
    var response = ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON);
    if (head && WebUtils.getNativeRequest(request, AlternateRequestWrapper.class) != null) {
      // The outer HTTP POST must describe the actual size of its response body.
      return response.contentLength(0).build();
    }
    return response.contentLength(about.length).body(head ? null : about);
  }
}
