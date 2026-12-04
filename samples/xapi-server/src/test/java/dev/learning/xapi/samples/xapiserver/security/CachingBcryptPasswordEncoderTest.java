/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.security;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.github.benmanes.caffeine.cache.Scheduler;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

class CachingBcryptPasswordEncoderTest {

  private static final String USERNAME = "test-client";
  private static final String PASSWORD = "example password";
  private static final String WRONG_PASSWORD = "wrong password";

  private final AtomicLong nanos = new AtomicLong();
  private final BCryptPasswordEncoder bcrypt = spy(new BCryptPasswordEncoder(4));
  private final CachingBcryptPasswordEncoder encoder =
      new CachingBcryptPasswordEncoder(bcrypt, nanos::get, Scheduler.disabledScheduler());

  @Test
  void givenAuthenticatedBasicRequestWhenCredentialsRepeatThenSkipsBcrypt()
      throws ServletException, IOException {
    String hash = bcrypt.encode(PASSWORD);
    var filter = authenticationFilter(hash);
    assertThat(authenticate(filter, PASSWORD), is(200));

    assertThat(authenticate(filter, PASSWORD), is(200));

    verify(bcrypt).matches(PASSWORD, hash);
  }

  @Test
  void givenCachedSuccessWhenHitBeforeExpiryThenRechecksAtTheOriginalExpiry() {
    String hash = bcrypt.encode(PASSWORD);
    assertThat(encoder.matches(PASSWORD, hash), is(true));

    nanos.set(Duration.ofSeconds(29).toNanos());
    assertThat(encoder.matches(PASSWORD, hash), is(true));
    verify(bcrypt).matches(PASSWORD, hash);

    nanos.set(Duration.ofSeconds(30).toNanos());
    assertThat(encoder.matches(PASSWORD, hash), is(true));
    verify(bcrypt, times(2)).matches(PASSWORD, hash);
  }

  @Test
  void givenCachedSuccessWhenStoredHashChangesThenChecksTheNewHash() {
    String originalHash = bcrypt.encode(PASSWORD);
    String changedHash = bcrypt.encode(WRONG_PASSWORD);
    assertThat(encoder.matches(PASSWORD, originalHash), is(true));

    assertThat(encoder.matches(PASSWORD, changedHash), is(false));
    assertThat(encoder.matches(WRONG_PASSWORD, changedHash), is(true));

    verify(bcrypt).matches(PASSWORD, changedHash);
    verify(bcrypt).matches(WRONG_PASSWORD, changedHash);
  }

  @Test
  void givenCachedSuccessWhenWrongPasswordIsRepeatedThenRejectsEveryRequest()
      throws ServletException, IOException {
    String hash = bcrypt.encode(PASSWORD);
    var filter = authenticationFilter(hash);
    assertThat(authenticate(filter, PASSWORD), is(200));

    assertThat(authenticate(filter, WRONG_PASSWORD), is(401));
    assertThat(authenticate(filter, WRONG_PASSWORD), is(401));

    verify(bcrypt, times(2)).matches(WRONG_PASSWORD, hash);
  }

  @Test
  void whenEncodingOrCheckingForAnUpgradeThenDelegatesToBcrypt() {
    String hash = encoder.encode(PASSWORD);
    assertThat(bcrypt.matches(PASSWORD, hash), is(true));
    assertThat(encoder.upgradeEncoding(hash), is(false));

    verify(bcrypt).encode(PASSWORD);
    verify(bcrypt).upgradeEncoding(hash);
  }

  private BasicAuthenticationFilter authenticationFilter(String hash) {
    var user = User.withUsername(USERNAME).password(hash).roles("XAPI").build();
    var provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(user));
    provider.setPasswordEncoder(encoder);
    return new BasicAuthenticationFilter(
        new ProviderManager(provider), (request, response, exception) -> response.sendError(401));
  }

  private static int authenticate(BasicAuthenticationFilter filter, String password)
      throws ServletException, IOException {
    var request = new MockHttpServletRequest("GET", "/xapi/statements");
    request.addHeader(
        HttpHeaders.AUTHORIZATION,
        "Basic " + HttpHeaders.encodeBasicAuth(USERNAME, password, null));
    var response = new MockHttpServletResponse();
    try {
      filter.doFilter(
          request,
          response,
          (incoming, outgoing) -> {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            assertThat(authentication.getName(), is(USERNAME));
            assertThat(authentication.isAuthenticated(), is(true));
          });
      return response.getStatus();
    } finally {
      SecurityContextHolder.clearContext();
    }
  }
}
