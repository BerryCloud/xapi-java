/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client;

import lombok.Builder.Default;
import lombok.Getter;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

/**
 * Request for putting a single agent profile.
 *
 * <p>xAPI 1.0.3 requires an {@code If-Match} or {@code If-None-Match} header for profile PUTs. Both
 * conditions are optional in the builder for backward compatibility.
 *
 * @see <a href=
 *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#single-agent-or-profile-document-put--post--get--delete">PUT
 *     Single Agent Profile Document</a>
 * @author Thomas Turrell-Croft
 */
@Getter
@SuperBuilder
public class PutAgentProfileRequest extends AgentProfileRequest {

  @Default private MediaType contentType = MediaType.APPLICATION_JSON;

  /** The agent profile object to store. */
  @NonNull private final Object profile;

  /** Use {@code ifMatch(etag)} to replace the version you fetched. Include the ETag's quotes. */
  private final String ifMatch;

  /** Use {@code ifNoneMatch("*")} for a create-only write. */
  private final String ifNoneMatch;

  @Override
  public HttpMethod getMethod() {
    return HttpMethod.PUT;
  }

  /** Builder for PutAgentProfileRequest. */
  public abstract static class Builder<C extends PutAgentProfileRequest, B extends Builder<C, B>>
      extends AgentProfileRequest.Builder<C, B> {

    // This static class extends the lombok builder.

  }
}
