/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client.configuration;

import dev.learning.xapi.client.XapiClient;
import java.net.URI;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * XapiClient properties.
 *
 * @author István Rátkai (Selindek)
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "xapi.client")
public class XapiClientProperties {

  /** The base URL for the xAPI client requests. */
  private URI baseUrl;

  /**
   * Username for basic authorization header.
   *
   * <p>Used only if {@link XapiClientProperties#password} is also set, AND {@link
   * XapiClientProperties#authorization} is NOT set.
   */
  private String username;

  /**
   * Password for basic authorization header.
   *
   * <p>Used only if {@link XapiClientProperties#username} is also set, AND {@link
   * XapiClientProperties#authorization} is NOT set.
   */
  private String password;

  /**
   * Authorization header.
   *
   * <p>This property has precedence over the {@link XapiClientProperties#username} and {@link
   * XapiClientProperties#password} properties.
   */
  private String authorization;

  /** Maximum size of one attachment part in a multipart statement response. */
  private DataSize maxAttachmentSize = DataSize.ofBytes(XapiClient.DEFAULT_MAX_ATTACHMENT_BYTES);

  /** Maximum total size of attachment parts in a multipart statement response. */
  private DataSize maxTotalAttachmentSize =
      DataSize.ofBytes(XapiClient.DEFAULT_MAX_TOTAL_ATTACHMENT_BYTES);
}
