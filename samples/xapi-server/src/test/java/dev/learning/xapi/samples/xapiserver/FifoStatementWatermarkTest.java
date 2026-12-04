/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class FifoStatementWatermarkTest {

  @Test
  void givenLoadedWatermarkWhenBackgroundRefreshFailsThenReadsKeepTheCachedValue() {
    final var initial = Instant.parse("2026-01-01T00:00:00Z");
    final var later = initial.plusSeconds(1);
    final var inbox = mock(StatementInbox.class);
    when(inbox.watermark())
        .thenReturn(initial)
        .thenThrow(new DataAccessResourceFailureException("database unavailable"))
        .thenReturn(later);
    final var cache = new FifoStatementWatermark(inbox);
    cache.load();

    assertThat(cache.consistentThrough(), is(initial));
    verify(inbox).watermark();
    verifyNoMoreInteractions(inbox);

    cache.refresh();
    assertThat(cache.consistentThrough(), is(initial));
    cache.refresh();
    assertThat(cache.consistentThrough(), is(later));
  }
}
