/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.jackson.JjwtSerializer;
import dev.learning.xapi.model.Attachment;
import dev.learning.xapi.model.Statement;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SecureDigestAlgorithm;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** In-memory signing material and JWS fixtures, independent of the server's signature validator. */
record StatementSigningFixtures(KeyPair keys, X509Certificate certificate) {

  static StatementSigningFixtures create() throws Exception {
    final var keys = newKeyPair();
    final var subject = new X500Name("CN=xAPI integration test");
    final var now = Instant.now();
    final var certificate =
        new JcaX509v3CertificateBuilder(
            subject,
            BigInteger.ONE,
            Date.from(now.minus(Duration.ofMinutes(1))),
            Date.from(now.plus(Duration.ofDays(1))),
            subject,
            keys.getPublic());
    final var signer = new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate());
    return new StatementSigningFixtures(
        keys, new JcaX509CertificateConverter().getCertificate(certificate.build(signer)));
  }

  Statement sign(Statement value) {
    return sign(value, "RS256", false);
  }

  Statement sign(Statement value, String algorithm, boolean includeCertificate) {
    return withToken(value, token(value, algorithm, includeCertificate, keys.getPrivate()));
  }

  Statement signPayload(Statement submitted, Object payload) {
    return withToken(submitted, token(payload, "RS256", false, keys.getPrivate()));
  }

  Statement signWithDifferentKey(Statement value, String algorithm) throws Exception {
    return withToken(value, token(value, algorithm, true, newKeyPair().getPrivate()));
  }

  Statement signWithClientBuilder(Statement value) {
    return value.toBuilder().signAndBuild(keys.getPrivate());
  }

  Statement withToken(Statement value, String token) {
    return value.withAttachments(List.of(signature(token, "application/octet-stream")));
  }

  Statement withWrongContentType(Statement value) {
    return value.withAttachments(
        List.of(signature(token(value, "RS256", false, keys.getPrivate()), "text/plain")));
  }

  Statement withHmacSignature(Statement value) {
    final var token =
        Jwts.builder()
            .json(new JjwtSerializer<>())
            .content(new JjwtSerializer<Statement>().serialize(value))
            .signWith(Jwts.SIG.HS256.key().build(), Jwts.SIG.HS256)
            .compact();
    return withToken(value, token);
  }

  Statement withUnsecuredSignature(Statement value) {
    return withToken(
        value,
        Jwts.builder()
            .json(new JjwtSerializer<>())
            .content(new JjwtSerializer<Statement>().serialize(value))
            .compact());
  }

  Statement withInvalidCertificate(Statement value) {
    final var segments = token(value, "RS256", false, keys.getPrivate()).split("\\.");
    final ObjectNode header =
        (ObjectNode)
            JsonMapper.builder().build().readTree(Base64.getUrlDecoder().decode(segments[0]));
    header.putArray("x5c").add("invalid");
    return withToken(
        value,
        Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(new JjwtSerializer<ObjectNode>().serialize(header))
            + "."
            + segments[1]
            + "."
            + segments[2]);
  }

  static Attachment remoteSignature() {
    return Attachment.builder()
        .usageType(StatementAttachments.SIGNATURE)
        .addDisplay(Locale.ENGLISH, "Remote signature")
        .contentType("application/octet-stream")
        .length(1)
        .sha2("f".repeat(64))
        .fileUrl(URI.create("https://example.invalid/signature"))
        .build();
  }

  private String token(
      Object payload, String algorithm, boolean includeCertificate, PrivateKey key) {
    final var builder =
        Jwts.builder()
            .json(new JjwtSerializer<>())
            .content(
                payload instanceof String text
                    ? text.getBytes(StandardCharsets.UTF_8)
                    : new JjwtSerializer<Object>().serialize(payload));
    if (includeCertificate) {
      builder.header().x509Chain(List.of(certificate)).add("cty", "application/json").and();
    }
    final SecureDigestAlgorithm<PrivateKey, ?> signingAlgorithm =
        switch (algorithm) {
          case "RS256" -> Jwts.SIG.RS256;
          case "RS384" -> Jwts.SIG.RS384;
          case "RS512" -> Jwts.SIG.RS512;
          default ->
              throw new IllegalArgumentException("Unsupported fixture algorithm: " + algorithm);
        };
    return builder.signWith(key, signingAlgorithm).compact();
  }

  private static Attachment signature(String token, String contentType) {
    final var bytes = token.getBytes(StandardCharsets.UTF_8);
    return Attachment.builder()
        .usageType(StatementAttachments.SIGNATURE)
        .addDisplay(Locale.ENGLISH, "Signature")
        .contentType(contentType)
        .length(bytes.length)
        .content(bytes)
        .build();
  }

  private static KeyPair newKeyPair() throws Exception {
    final var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    return generator.generateKeyPair();
  }
}
