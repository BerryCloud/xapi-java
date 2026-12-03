/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.security;

import dev.learning.xapi.samples.xapiserver.AlternateRequestSyntaxFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.password.CompromisedPasswordChecker;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsPasswordService;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtTypeValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.util.StringUtils;

/** Configures a stateless authentication chain for protected xAPI routes. */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(LrsSecurityProperties.class)
public class LrsSecurityConfiguration {

  private static final Pattern BCRYPT =
      Pattern.compile("\\$2[aby]\\$(?:0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}");

  @Bean
  @ConditionalOnWebApplication
  SecurityFilterChain xapiSecurity(HttpSecurity http, LrsSecurityProperties properties)
      throws Exception {
    var paths = PathPatternRequestMatcher.withDefaults();
    var about =
        new OrRequestMatcher(
            paths.matcher(HttpMethod.GET, "/xapi/about"),
            paths.matcher(HttpMethod.HEAD, "/xapi/about"));
    var xapi = paths.matcher("/xapi/**");
    var basic = new BasicAuthenticationEntryPoint();
    basic.setRealmName("xAPI");
    basic.afterPropertiesSet();

    http.securityMatcher(new AndRequestMatcher(xapi, new NegatedRequestMatcher(about)))
        .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(AbstractHttpConfigurer::disable)
        .csrf(
            csrf ->
                csrf.csrfTokenRepository(new CookieCsrfTokenRepository())
                    .requireCsrfProtectionMatcher(
                        new AndRequestMatcher(
                            CsrfFilter.DEFAULT_CSRF_MATCHER,
                            LrsSecurityConfiguration::usesAmbientBasic)))
        .logout(AbstractHttpConfigurer::disable)
        .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(basic))
        .httpBasic(configurer -> configurer.authenticationEntryPoint(basic));

    var jwt = properties.jwt();
    boolean issuerConfigured = StringUtils.hasText(jwt.issuerUri());
    boolean audienceConfigured = StringUtils.hasText(jwt.audience());
    if (issuerConfigured != audienceConfigured) {
      throw new IllegalArgumentException("Configure both the JWT issuer URI and audience");
    }
    if (issuerConfigured) {
      http.oauth2ResourceServer(
          server ->
              server.jwt(
                  configurer ->
                      configurer.decoder(
                          new SupplierJwtDecoder(
                              () -> jwtDecoder(jwt.issuerUri(), jwt.audience())))));
    }
    return http.build();
  }

  private static boolean usesAmbientBasic(HttpServletRequest request) {
    // A browser form can carry a version field and cached Basic credentials. A version header
    // on the wire requires CORS preflight, and form credentials must be supplied by the sender.
    return AlternateRequestSyntaxFilter.usesOnlyFormVersion(request)
        && StringUtils.startsWithIgnoreCase(request.getHeader(HttpHeaders.AUTHORIZATION), "Basic ");
  }

  @Bean
  UserDetailsService basicUsers(LrsSecurityProperties properties) {
    var users = new InMemoryUserDetailsManager();
    for (var user : properties.basic().users()) {
      if (!StringUtils.hasText(user.username())
          || user.username().indexOf(':') >= 0
          || users.userExists(user.username())) {
        throw new IllegalArgumentException(
            "Configure distinct, nonblank Basic usernames without colons");
      }
      if (user.passwordHash() == null || !BCRYPT.matcher(user.passwordHash()).matches()) {
        throw new IllegalArgumentException("Configure a BCrypt password hash for each Basic user");
      }
      users.createUser(
          User.withUsername(user.username()).password(user.passwordHash()).roles("XAPI").build());
    }
    return users;
  }

  @Bean
  PasswordEncoder basicPasswordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  DaoAuthenticationProvider basicAuthenticationProvider(
      LrsSecurityProperties properties,
      UserDetailsService basicUsers,
      PasswordEncoder basicPasswordEncoder,
      ObjectProvider<UserDetailsPasswordService> passwordServices,
      ObjectProvider<CompromisedPasswordChecker> passwordCheckers) {
    DaoAuthenticationProvider provider;
    if (properties.basic().matchesCacheEnabled()) {
      provider = new CachingDaoAuthenticationProvider(basicUsers, basicPasswordEncoder);
    } else {
      provider = new DaoAuthenticationProvider(basicUsers);
      provider.setPasswordEncoder(basicPasswordEncoder);
    }
    passwordServices.ifUnique(provider::setUserDetailsPasswordService);
    passwordCheckers.ifUnique(provider::setCompromisedPasswordChecker);
    return provider;
  }

  private static NimbusJwtDecoder jwtDecoder(String issuer, String audience) {
    var decoder = NimbusJwtDecoder.withIssuerLocation(issuer).validateType(false).build();
    var type = new JwtTypeValidator("JWT", "at+jwt", "application/at+jwt");
    type.setAllowEmpty(true);
    var lifetime = new JwtTimestampValidator(Duration.ZERO);
    lifetime.setAllowEmptyExpiryClaim(false);
    decoder.setJwtValidator(
        JwtValidators.createDefaultWithValidators(
            List.of(
                type,
                lifetime,
                new JwtIssuerValidator(issuer),
                new JwtAudienceValidator(audience),
                new JwtClaimValidator<Object>(
                    JwtClaimNames.SUB,
                    subject -> subject instanceof String name && StringUtils.hasText(name)))));
    return decoder;
  }
}
