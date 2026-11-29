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
 * Request for putting a single ActivityProfile.
 *
 * <p>xAPI 1.0.3 requires an {@code If-Match} or {@code If-None-Match} header for profile PUTs. Set
 * at most one condition in the builder. Both conditions are optional for backward compatibility. If
 * the profile already exists and the request omits both headers, the LRS must return {@code 409
 * Conflict}.
 *
 * @see <a href=
 *     "https://github.com/adlnet/xAPI-Spec/blob/1.0.3/xAPI-Communication.md#single-document-put--post--get--delete-1">Activity
 *     Profile PUT</a>
 * @author Thomas Turrell-Croft
 */
@SuperBuilder
@Getter
public class PutActivityProfileRequest extends ActivityProfileRequest {

  @Default private MediaType contentType = MediaType.APPLICATION_JSON;

  /** The Activity Profile object to store. */
  @NonNull private final Object activityProfile;

  /** Use {@code ifMatch(etag)} to replace the version you fetched. Include the ETag's quotes. */
  private final String ifMatch;

  /** Use {@code ifNoneMatch("*")} for a create-only write. */
  private final String ifNoneMatch;

  @Override
  public HttpMethod getMethod() {
    return HttpMethod.PUT;
  }

  /** Builder for PutActivityProfileRequest. */
  public abstract static class Builder<C extends PutActivityProfileRequest, B extends Builder<C, B>>
      extends ActivityProfileRequest.Builder<C, B> {

    // This static class extends the lombok builder.

  }
}
