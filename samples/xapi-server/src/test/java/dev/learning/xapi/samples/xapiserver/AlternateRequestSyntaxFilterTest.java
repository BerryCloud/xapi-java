/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AlternateRequestSyntaxFilterTest {

  private final AlternateRequestSyntaxFilter filter = new AlternateRequestSyntaxFilter();

  @Test
  void whenFilteringAlternatePutThenChainReceivesTranslatedRequest() throws Exception {
    String content = "{\"text\":\"café + 日本語 & = %\"}";
    var request =
        request(
            "POST",
            "method=PUT",
            "content="
                + encode(content)
                + "&statementId=123&tag=one&tag=two&Authorization=Basic+abc"
                + "&x-experience-api-version=1.0.3&Content-Type=application%2Fjson"
                + "&If-Match=%22etag%22&If-None-Match=*&Content-Length="
                + content.getBytes(StandardCharsets.UTF_8).length);
    request.addHeader("Authorization", "old");
    request.addHeader("Accept-Language", "en-GB");

    // When Filtering Alternate Put
    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        (req, res) -> {
          var translated = (HttpServletRequest) req;

          // Then Chain Receives Translated Request
          assertEquals("PUT", translated.getMethod());
          assertEquals("Basic abc", translated.getHeader("authorization"));
          assertEquals("1.0.3", translated.getHeader("X-Experience-API-Version"));
          assertEquals("\"etag\"", translated.getHeader("if-match"));
          assertEquals("*", translated.getHeader("If-None-Match"));
          assertEquals("en-GB", translated.getHeader("Accept-Language"));
          assertEquals("application/json", translated.getContentType());
          assertEquals("UTF-8", translated.getCharacterEncoding());
          assertEquals(
              content.getBytes(StandardCharsets.UTF_8).length, translated.getContentLength());
          assertEquals(translated.getContentLength(), translated.getContentLengthLong());
          assertEquals(translated.getContentLength(), translated.getIntHeader("Content-Length"));
          assertEquals("123", translated.getParameter("statementId"));
          assertArrayEquals(new String[] {"one", "two"}, translated.getParameterValues("tag"));
          assertEquals(2, translated.getParameterMap().size());
          assertEquals(2, Collections.list(translated.getParameterNames()).size());
          assertNull(translated.getParameter("content"));
          assertNull(translated.getParameter("Authorization"));
          assertNull(translated.getParameter("method"));
          assertEquals(
              Collections.singletonList("Basic abc"),
              Collections.list(translated.getHeaders("AUTHORIZATION")));
          assertTrue(Collections.list(translated.getHeaderNames()).contains("If-Match"));
          assertEquals(content, translated.getReader().readLine());
          assertTrue(translated.getInputStream().isFinished());
        });
  }

  @Test
  void whenFilteringAlternateGetWithoutContentThenChainReceivesEmptyBody() throws Exception {

    // When Filtering Alternate Get Without Content
    filter.doFilter(
        request("POST", "method=GET", "limit=1"),
        new MockHttpServletResponse(),
        (req, res) -> {
          var translated = (HttpServletRequest) req;

          // Then Chain Receives Empty Body
          assertEquals("GET", translated.getMethod());
          assertEquals("1", translated.getParameter("limit"));
          assertEquals(0, translated.getContentLength());
          assertEquals("0", translated.getHeader("Content-Length"));
          assertEquals(-1, translated.getInputStream().read());
        });
  }

  @ParameterizedTest
  @MethodSource("invalidEnvelopes")
  void whenFilteringInvalidEnvelopeThenReturnsBadRequestWithoutCallingChain(
      String method, String query, String body) throws Exception {
    var request = request(method, query, body);
    var response = new MockHttpServletResponse();

    // When Filtering Invalid Envelope
    filter.doFilter(request, response, (req, res) -> fail("Rejected request reached the chain"));

    // Then Returns Bad Request Without Calling Chain
    assertEquals(400, response.getStatus());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void whenFilteringOrdinaryRequestOrUnrelatedPathThenChainReceivesOriginalRequest(
      boolean unrelatedPath) throws Exception {
    var request =
        request("POST", unrelatedPath ? "method=GET" : "statementId=123", "unmodified body");
    if (unrelatedPath) {
      request.setRequestURI("/xapi-other");
    }
    var called = new AtomicBoolean();

    // When Filtering Ordinary Request Or Unrelated Path
    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        (req, res) -> {
          called.set(true);

          // Then Chain Receives Original Request
          assertSame(request, req);
          assertEquals(
              "unmodified body",
              new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        });
    assertTrue(called.get());
  }

  @Test
  void whenFilteringAlternateDeleteWithContextPathThenChainReceivesTranslatedRequest()
      throws Exception {
    var request = request("POST", "method=DELETE", "stateId=progress");
    request.setContextPath("/lrs");
    request.setRequestURI("/lrs/xapi/activities/state");

    // When Filtering Alternate Delete With Context Path
    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        (req, res) -> {

          // Then Chain Receives Translated Request
          assertEquals("DELETE", ((HttpServletRequest) req).getMethod());
          assertEquals("progress", req.getParameter("stateId"));
        });
  }

  // Fixtures and requests

  private static Stream<Arguments> invalidEnvelopes() {
    return Stream.of(
        Arguments.of("POST", "method=PUT&statementId=123", ""),
        Arguments.of("POST", "method=GET&method=PUT", ""),
        Arguments.of("POST", "method=", ""),
        Arguments.of("POST", "method=PATCH", ""),
        Arguments.of("POST", "method=get", ""),
        Arguments.of("POST", "method=%ZZ", ""),
        Arguments.of("PUT", "method=POST", "content=%7B%7D"),
        Arguments.of("GET", "method=GET", ""),
        Arguments.of("POST", "method=PUT", "content=%ZZ"),
        Arguments.of("POST", "method=PUT", "statementId=123"),
        Arguments.of("POST", "method=POST", ""),
        Arguments.of("POST", "method=PUT", "content=abc&Content-Length=1"),
        Arguments.of("POST", "method=PUT", "content=abc&Content-Length=bad"),
        Arguments.of("POST", "method=PUT", "content=a&content=b"),
        Arguments.of("POST", "method=GET", "Authorization=a&Authorization=b"),
        Arguments.of("POST", "method=GET", "authorization=Basic+abc%0D"),
        Arguments.of("POST", "method=GET", "If-Match=%22etag%22%0A"),
        Arguments.of("POST", "method=GET", "Content-Type=application%2Fjson%00"));
  }

  private static MockHttpServletRequest request(String method, String query, String body) {
    var request = new MockHttpServletRequest(method, "/xapi/statements");
    request.setQueryString(query);
    request.setContentType("application/x-www-form-urlencoded");
    request.setContent(body.getBytes(StandardCharsets.UTF_8));
    return request;
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
