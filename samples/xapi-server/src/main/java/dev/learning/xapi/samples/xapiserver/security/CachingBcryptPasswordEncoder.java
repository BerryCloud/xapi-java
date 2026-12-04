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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Reuses a successful BCrypt check for the same password and stored hash. */
final class CachingBcryptPasswordEncoder implements PasswordEncoder {

  private static final String HMAC_ALGORITHM = "HmacSHA256";
  private static final SecretKey JVM_KEY = generateKey();

  private final BCryptPasswordEncoder delegate;
  private final Cache<String, Boolean> successfulMatches;

  CachingBcryptPasswordEncoder(BCryptPasswordEncoder delegate) {
    this(delegate, Ticker.systemTicker(), Scheduler.systemScheduler());
  }

  CachingBcryptPasswordEncoder(BCryptPasswordEncoder delegate, Ticker ticker, Scheduler scheduler) {
    this.delegate = delegate;
    successfulMatches =
        Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30))
            .maximumSize(1_000)
            .ticker(ticker)
            .scheduler(scheduler)
            .build();
  }

  @Override
  public String encode(CharSequence rawPassword) {
    return delegate.encode(rawPassword);
  }

  @Override
  public boolean matches(CharSequence rawPassword, String encodedPassword) {
    if (rawPassword == null || encodedPassword == null) {
      return delegate.matches(rawPassword, encodedPassword);
    }
    String password = rawPassword.toString();
    String key = cacheKey(password, encodedPassword);
    return successfulMatches.get(
            key, unused -> delegate.matches(password, encodedPassword) ? Boolean.TRUE : null)
        != null;
  }

  @Override
  public boolean upgradeEncoding(String encodedPassword) {
    return delegate.upgradeEncoding(encodedPassword);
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
