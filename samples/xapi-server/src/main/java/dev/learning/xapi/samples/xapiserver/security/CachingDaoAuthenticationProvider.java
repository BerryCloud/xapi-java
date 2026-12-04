/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Scheduler;
import com.github.benmanes.caffeine.cache.Ticker;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Reuses a successful BCrypt check for the same password and stored hash of a loaded account. */
final class CachingDaoAuthenticationProvider extends DaoAuthenticationProvider {

  private static final String HMAC_ALGORITHM = "HmacSHA256";
  private static final SecretKey JVM_KEY = generateKey();

  private final Cache<String, Boolean> successfulMatches;

  CachingDaoAuthenticationProvider(UserDetailsService users, PasswordEncoder encoder) {
    this(users, encoder, Ticker.systemTicker(), Scheduler.systemScheduler());
  }

  CachingDaoAuthenticationProvider(
      UserDetailsService users, PasswordEncoder encoder, Ticker ticker, Scheduler scheduler) {
    super(users);
    setPasswordEncoder(encoder);
    successfulMatches =
        Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30))
            .maximumSize(1_000)
            .ticker(ticker)
            .scheduler(scheduler)
            .build();
  }

  @Override
  protected void additionalAuthenticationChecks(
      UserDetails user, UsernamePasswordAuthenticationToken authentication) {
    String storedHash = user.getPassword();
    if (!(authentication.getCredentials() instanceof String password) || storedHash == null) {
      super.additionalAuthenticationChecks(user, authentication);
      return;
    }

    // Spring's dummy check runs during lookup and uses the uncached encoder directly.
    successfulMatches.get(
        cacheKey(password, storedHash),
        unused -> {
          super.additionalAuthenticationChecks(user, authentication);
          return Boolean.TRUE;
        });
  }

  private static String cacheKey(String password, String encodedPassword) {
    try {
      var mac = Mac.getInstance(HMAC_ALGORITHM);
      mac.init(JVM_KEY);
      byte[] storedHash = encodedPassword.getBytes(StandardCharsets.UTF_8);
      mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(storedHash.length).array());
      mac.update(storedHash);
      // Feed the exact Java code units without allocating a plaintext byte array.
      for (int i = 0; i < password.length(); i++) {
        char codeUnit = password.charAt(i);
        mac.update((byte) (codeUnit >>> Byte.SIZE));
        mac.update((byte) codeUnit);
      }
      return HexFormat.of().formatHex(mac.doFinal());
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("Could not compute the BCrypt cache key", exception);
    }
  }

  private static SecretKey generateKey() {
    try {
      var generator = KeyGenerator.getInstance(HMAC_ALGORITHM);
      generator.init(256);
      return generator.generateKey();
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("Could not generate the BCrypt cache secret", exception);
    }
  }
}
