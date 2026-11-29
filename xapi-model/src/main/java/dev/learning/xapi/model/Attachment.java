/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import dev.learning.xapi.model.validation.constraints.HasScheme;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.valueextraction.Unwrapping;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.SneakyThrows;
import lombok.Value;

/**
 * This class represents the xAPI Attachment object.
 *
 * @author Thomas Turrell-Croft
 * @see <a href="https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#attachments">xAPI
 *     Attachment</a>
 */
@Value
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@lombok.Builder
@JsonInclude(Include.NON_EMPTY)
@EqualsAndHashCode(of = "sha2")
public class Attachment {

  /** Identifies the usage of this Attachment. */
  @NotNull @HasScheme private URI usageType;

  /** Display name of this Attachment. */
  @NotNull(payload = Unwrapping.Skip.class)
  private LanguageMap display;

  /** A description of the Attachment. */
  private LanguageMap description;

  /** The content type of the Attachment. */
  @NotNull private String contentType;

  /** The length of the Attachment data in octets. */
  @NotNull private Integer length;

  /** The SHA-2 hash of the Attachment data. */
  @NotNull private String sha2;

  /**
   * An IRL at which the Attachment data can be retrieved, or from which it used to be retrievable.
   *
   * <p><strong>Note:</strong> The required type in the specification is URL however, the Java URL
   * type performs DNS lookups when calling equals and hashcode.
   */
  @HasScheme private URI fileUrl;

  /** The data of the attachment as byte array. */
  @JsonIgnore private byte[] content;

  // **Warning** do not add fields that are not required by the xAPI specification.

  /**
   * Returns whether this attachment has content bytes.
   *
   * @return true if the content is present
   */
  public boolean hasContent() {
    return content != null;
  }

  /**
   * Returns a copy of the attachment content.
   *
   * @return the content bytes, or null if there is no content
   */
  public byte[] getContent() {
    return copyContent(content);
  }

  /**
   * Returns an attachment with the given content and the same metadata.
   *
   * @param content The content bytes to copy, or null to omit the content.
   * @return the attachment with the supplied content
   */
  public Attachment withContent(byte[] content) {
    if (this.content == content) {
      return this;
    }
    return new Attachment(
        usageType, display, description, contentType, length, sha2, fileUrl, copyContent(content));
  }

  private static byte[] copyContent(byte[] content) {
    return content == null ? null : content.clone();
  }

  /** Builder for Attachment. */
  public static class Builder {

    // This static class extends the lombok builder.

    /**
     * Adds a display value.
     *
     * @param key The key of the entry.
     * @param value The value of the entry.
     * @return This builder
     * @see Attachment#description
     */
    public Builder addDisplay(Locale key, String value) {

      if (this.display == null) {
        this.display = new LanguageMap();
      }

      this.display.put(key, value);
      return this;
    }

    /**
     * Adds a description of the Attachment.
     *
     * @param key The key of the entry.
     * @param value The value of the entry.
     * @return This builder
     * @see Attachment#description
     */
    public Builder addDescription(Locale key, String value) {
      if (this.description == null) {
        this.description = new LanguageMap();
      }

      this.description.put(key, value);
      return this;
    }

    /**
     * Sets SHA-2 hash of the Attachment.
     *
     * <p>The sha2 is set ONLY if the content property was not set yet. (otherwise the sha2 is
     * calculated automatically)
     *
     * @param sha2 The SHA-2 hash of the Attachment data.
     * @return This builder
     */
    public Builder sha2(String sha2) {
      if (this.content == null) {
        this.sha2 = sha2;
      }

      return this;
    }

    /**
     * Sets data of the Attachment.
     *
     * <p>This method also automatically calculates the SHA-2 hash for the data.
     *
     * @param content The data of the Attachment as a byte array.
     * @return This builder
     */
    public Builder content(byte[] content) {
      this.content = copyContent(content);
      if (this.content != null) {
        this.sha2 = sha256Hex(this.content);
      }

      return this;
    }

    /**
     * Sets data of the Attachment as a String.
     *
     * <p>This is a convenient method for creating text attachments.
     *
     * @param content The data of the Attachment as a String.
     * @return This builder
     * @see Builder#content(byte[])
     */
    public Builder content(String content) {

      if (content != null) {
        return content(content.getBytes(StandardCharsets.UTF_8));
      }

      return content((byte[]) null);
    }

    @SneakyThrows
    private static String sha256Hex(byte[] data) {
      final var digest = MessageDigest.getInstance("SHA-256");
      final var hash = digest.digest(data);
      final var hexString = new StringBuilder(2 * hash.length);
      for (final byte element : hash) {
        // Use bitwise operations to avoid string allocation per byte
        final int value = 0xff & element;
        hexString.append(Character.forDigit(value >>> 4, 16));
        hexString.append(Character.forDigit(value & 0x0f, 16));
      }
      return hexString.toString();
    }
  }
}
