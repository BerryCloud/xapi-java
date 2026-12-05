/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver.documents;

import org.springframework.stereotype.Service;

/** Serializes profile mutations in the sample LRS. */
@Service
final class ProfileService {

  private final StateService documents;

  ProfileService(StateService documents) {
    this.documents = documents;
  }

  // Hold the lock until the delegated transaction commits, including when no row exists to lock.
  synchronized void store(
      String scope,
      String profileId,
      byte[] contents,
      String contentType,
      boolean merge,
      String ifMatch,
      String ifNoneMatch) {
    documents.storeProfile(scope, profileId, contents, contentType, merge, ifMatch, ifNoneMatch);
  }

  synchronized void delete(String scope, String profileId, String ifMatch, String ifNoneMatch) {
    documents.delete(scope, StateKey.NIL_REGISTRATION, profileId, ifMatch, ifNoneMatch);
  }
}
