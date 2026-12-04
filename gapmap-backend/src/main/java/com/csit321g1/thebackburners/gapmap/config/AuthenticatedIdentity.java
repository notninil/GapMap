package com.csit321g1.thebackburners.gapmap.config;

import com.csit321g1.thebackburners.gapmap.entity.Role;

/** Current account data for one authenticated request. Never holds a managed entity. */
public record AuthenticatedIdentity(Long id, String name, String email, Role role, Integer tokenVersion) {
  int version() {
    return tokenVersion == null ? 0 : tokenVersion;
  }
}
