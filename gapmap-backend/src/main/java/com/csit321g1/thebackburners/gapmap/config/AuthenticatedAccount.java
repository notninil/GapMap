package com.csit321g1.thebackburners.gapmap.config;

import com.csit321g1.thebackburners.gapmap.entity.Role;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;

public record AuthenticatedAccount(Long id, String name, String email, Role role, int tokenVersion)
    implements OAuth2AuthenticatedPrincipal {
  @Override
  public String getName() {
    return id.toString();
  }

  @Override
  public Map<String, Object> getAttributes() {
    return Map.of();
  }

  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
  }
}
