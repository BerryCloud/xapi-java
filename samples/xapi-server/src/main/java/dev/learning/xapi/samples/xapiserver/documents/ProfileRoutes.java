/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

/** Profile resource paths shared by MVC and request body handling. */
public final class ProfileRoutes {

  /** Path of the Activity Profile resource. */
  public static final String ACTIVITY_PROFILE = "/xapi/activities/profile";

  /** Path of the Agent Profile resource. */
  public static final String AGENT_PROFILE = "/xapi/agents/profile";

  private ProfileRoutes() {}
}
