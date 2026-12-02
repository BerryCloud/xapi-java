/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class XapiResponseHeadersFilterTest {

  private static final String VERSION = "X-Experience-API-Version";
  private static final String CONSISTENCY = "X-Experience-API-Consistent-Through";
  private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");
  private final XapiResponseHeadersFilter filter =
      new XapiResponseHeadersFilter(new StatementConsistency(Clock.fixed(NOW, ZoneOffset.UTC)));

  @ParameterizedTest
  @ValueSource(strings = {"GET", "HEAD", "PUT", "POST", "DELETE", "OPTIONS"})
  void whenFilteringStatementRequestThenHeadersArePresentBeforeAndAfterCommit(String method)
      throws Exception {
    final var request = new MockHttpServletRequest(method, "/xapi/statements");
    final var response = new MockHttpServletResponse();

    // When Filtering Statement Request
    filter.doFilter(
        request,
        response,
        (req, res) -> {

          // Then Headers Are Present Before And After Commit
          assertEquals("1.0.3", response.getHeader(VERSION));
          assertEquals(NOW, Instant.parse(response.getHeader(CONSISTENCY)));
          response.flushBuffer();
        });
    assertEquals("1.0.3", response.getHeader(VERSION));
    assertEquals(NOW.toString(), response.getHeader(CONSISTENCY));
  }

  @Test
  void whenSendingErrorWithoutBodyThenXapiHeadersArePreserved() throws Exception {
    final var request = new MockHttpServletRequest("GET", "/xapi/statements");
    final var response = new MockHttpServletResponse();

    // When Sending Error Without Body
    filter.doFilter(request, response, (req, res) -> response.sendError(400));

    // Then Xapi Headers Are Preserved
    assertEquals(400, response.getStatus());
    assertEquals("1.0.3", response.getHeader(VERSION));
    assertEquals(NOW.toString(), response.getHeader(CONSISTENCY));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/xapi/about", "/xapi/activities/state", "/xapi/missing"})
  void whenFilteringOtherXapiResourceThenOnlyVersionHeaderIsPresent(String path) throws Exception {
    final var request = new MockHttpServletRequest("GET", path);
    final var response = new MockHttpServletResponse();

    // When Filtering Other Xapi Resource
    filter.doFilter(request, response, (req, res) -> {});

    // Then Only Version Header Is Present
    assertEquals("1.0.3", response.getHeader(VERSION));
    assertNull(response.getHeader(CONSISTENCY));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/xapi-other", "/error"})
  void whenFilteringUnrelatedPathThenXapiHeadersAreAbsent(String path) throws Exception {
    final var request = new MockHttpServletRequest("GET", path);
    final var response = new MockHttpServletResponse();

    // When Filtering Unrelated Path
    filter.doFilter(request, response, (req, res) -> {});

    // Then Xapi Headers Are Absent
    assertNull(response.getHeader(VERSION));
    assertNull(response.getHeader(CONSISTENCY));
  }

  @Test
  void whenFilteringStatementPathWithContextAndTrailingSlashThenBothHeadersArePresent()
      throws Exception {
    final var request = new MockHttpServletRequest("GET", "/lrs/xapi/statements/");
    request.setContextPath("/lrs");
    final var response = new MockHttpServletResponse();

    // When Filtering Statement Path With Context And Trailing Slash
    filter.doFilter(request, response, (req, res) -> {});

    // Then Both Headers Are Present
    assertEquals("1.0.3", response.getHeader(VERSION));
    assertEquals(NOW.toString(), response.getHeader(CONSISTENCY));
  }
}
