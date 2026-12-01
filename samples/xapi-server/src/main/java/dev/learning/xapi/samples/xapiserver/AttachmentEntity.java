/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Binary attachment data, shared by statements referring to the same digest. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class AttachmentEntity {

  @Id
  @Column(length = 128)
  private String sha2;

  @Lob
  @Column(nullable = false)
  private byte[] content;

  AttachmentEntity(String sha2, byte[] content) {
    this.sha2 = sha2;
    this.content = content.clone();
  }
}
