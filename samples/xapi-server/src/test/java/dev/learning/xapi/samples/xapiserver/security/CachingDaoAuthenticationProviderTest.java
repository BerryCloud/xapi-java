/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.security;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

class CachingDaoAuthenticationProviderTest {

  private static final String USERNAME = "test-client";
  private static final String PASSWORD = "example password";
  private static final String WRONG_PASSWORD = "wrong password";

  private final AtomicLong nanos = new AtomicLong();
  private final BCryptPasswordEncoder bcrypt = spy(new BCryptPasswordEncoder(4));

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
  void givenCachedSuccessWhenHitBeforeExpiryThenRechecksAtTheOriginalExpiry()
      throws ServletException, IOException {
    String hash = bcrypt.encode(PASSWORD);
    var filter = authenticationFilter(hash);
    assertThat(authenticate(filter, PASSWORD), is(200));

    nanos.set(Duration.ofSeconds(29).toNanos());
    assertThat(authenticate(filter, PASSWORD), is(200));
    verify(bcrypt).matches(PASSWORD, hash);

    nanos.set(Duration.ofSeconds(30).toNanos());
    assertThat(authenticate(filter, PASSWORD), is(200));
    verify(bcrypt, times(2)).matches(PASSWORD, hash);
  }

  @Test
  void givenCachedSuccessWhenStoredHashChangesThenChecksTheNewHash()
      throws ServletException, IOException {
    String originalHash = bcrypt.encode(PASSWORD);
    String changedHash = bcrypt.encode(WRONG_PASSWORD);
    var users = new InMemoryUserDetailsManager(userWithHash(originalHash));
    var filter = authenticationFilter(cachingProvider(users));
    assertThat(authenticate(filter, PASSWORD), is(200));

    users.updateUser(userWithHash(changedHash));
    assertThat(authenticate(filter, PASSWORD), is(401));
    assertThat(authenticate(filter, WRONG_PASSWORD), is(200));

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
  void whenUnknownUsernameIsRepeatedThenRejectsAndChecksTheDummyHashEveryTime()
      throws ServletException, IOException {
    var delegate = mock(BCryptPasswordEncoder.class);
    String dummyHash = "dummy hash";
    when(delegate.encode(any())).thenReturn(dummyHash);
    when(delegate.matches(PASSWORD, dummyHash)).thenReturn(true);
    var provider = new CachingDaoAuthenticationProvider(new InMemoryUserDetailsManager(), delegate);
    var filter = authenticationFilter(provider);

    assertThat(authenticate(filter, PASSWORD), is(401));
    assertThat(authenticate(filter, PASSWORD), is(401));

    verify(delegate, times(2)).matches(PASSWORD, dummyHash);
  }

  @Test
  void givenAnOlderPasswordHashWhenAuthenticatingThenUpgradesTheHash()
      throws ServletException, IOException {
    String oldHash = new BCryptPasswordEncoder(4).encode(PASSWORD);
    var users = new InMemoryUserDetailsManager(userWithHash(oldHash));
    var strongerBcrypt = spy(new BCryptPasswordEncoder(5));
    var provider = new CachingDaoAuthenticationProvider(users, strongerBcrypt);
    provider.setUserDetailsPasswordService(users);

    assertThat(authenticate(authenticationFilter(provider), PASSWORD), is(200));

    String upgraded = users.loadUserByUsername(USERNAME).getPassword();
    assertThat(strongerBcrypt.matches(PASSWORD, upgraded), is(true));
    assertThat(strongerBcrypt.upgradeEncoding(upgraded), is(false));
    verify(strongerBcrypt).upgradeEncoding(oldHash);
    verify(strongerBcrypt).encode(PASSWORD);
  }

  private BasicAuthenticationFilter authenticationFilter(String hash) {
    return authenticationFilter(
        cachingProvider(new InMemoryUserDetailsManager(userWithHash(hash))));
  }

  private CachingDaoAuthenticationProvider cachingProvider(InMemoryUserDetailsManager users) {
    return new CachingDaoAuthenticationProvider(
        users, bcrypt, nanos::get, Scheduler.disabledScheduler());
  }

  private static UserDetails userWithHash(String hash) {
    return User.withUsername(USERNAME).password(hash).roles("XAPI").build();
  }

  private static BasicAuthenticationFilter authenticationFilter(
      DaoAuthenticationProvider provider) {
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
