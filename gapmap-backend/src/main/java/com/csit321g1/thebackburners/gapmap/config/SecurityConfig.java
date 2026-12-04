package com.csit321g1.thebackburners.gapmap.config;

import com.csit321g1.thebackburners.gapmap.repository.UserRepository;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  @Value("${app.jwt-secret}")
  String secret;

  @Value("${app.frontend-origin}")
  String origin;

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  JwtDecoder decoder() {
    if (secret.length() < 32)
      throw new IllegalStateException("Set JWT_SECRET to at least 32 characters.");
    var d =
        NimbusJwtDecoder.withSecretKey(
                new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
            .macAlgorithm(MacAlgorithm.HS256)
            .build();
    d.setJwtValidator(JwtValidators.createDefault());
    return d;
  }

  private static AuthenticatedAccount accountPrincipal(Jwt jwt, UserRepository users) {
    // Spring Security invokes this after JWT verification and before authenticating the request.
    // A password reset increments the account version and a role change invalidates older role claims.
    Object version = jwt.getClaims().get("tv");
    Object role = jwt.getClaims().get("role");
    if (jwt.getExpiresAt() == null || !(version instanceof Integer || version instanceof Long)
        || !(role instanceof String claimedRole)) {
      throw invalidSession();
    }
    try {
      var account = users.findById(Long.valueOf(jwt.getSubject()));
      if (account.isPresent()
          && account.get().version() == ((Number) version).longValue()
          && account.get().role.name().equals(claimedRole)) {
        var user = account.get();
        return new AuthenticatedAccount(user.id, user.name, user.email, user.role, user.version());
      }
    } catch (RuntimeException ignored) {
      // Preserve the existing authentication failure for malformed IDs and failed account reads.
    }
    throw invalidSession();
  }

  private static InvalidBearerTokenException invalidSession() {
    return new InvalidBearerTokenException("Session is no longer valid");
  }

  @Bean
  JwtEncoder encoder() {
    return new NimbusJwtEncoder(
        new com.nimbusds.jose.jwk.source.ImmutableSecret<>(
            secret.getBytes(StandardCharsets.UTF_8)));
  }

  @Bean
  SecurityFilterChain security(HttpSecurity h, Environment environment, UserRepository users)
      throws Exception {
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(jwt -> List.of());
    converter.setJwtPrincipalConverter(jwt -> accountPrincipal(jwt, users));
    h.cors(c -> c.configurationSource(cors()))
        .csrf(c -> c.disable())
        .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    // Cookie authentication is protected by an exact Origin check on every mutation, including
    // login.
    h.addFilterBefore(
        new OncePerRequestFilter() {
          protected void doFilterInternal(
              HttpServletRequest q, HttpServletResponse s, FilterChain c)
              throws ServletException, IOException {
            if (!Set.of("GET", "HEAD", "OPTIONS").contains(q.getMethod())
                && !origin.equals(q.getHeader("Origin"))) {
              s.setStatus(403);
              s.setContentType("application/json");
              s.getWriter().write("{\"message\":\"Request origin is not allowed\"}");
              return;
            }
            c.doFilter(q, s);
          }
        },
        UsernamePasswordAuthenticationFilter.class);
    h.authorizeHttpRequests(
        a -> {
          if (environment.matchesProfiles("render")) {
            a.requestMatchers(HttpMethod.GET, RenderFrontendConfiguration.PAGES).permitAll()
                .requestMatchers(HttpMethod.HEAD, RenderFrontendConfiguration.PAGES).permitAll()
                .requestMatchers(HttpMethod.GET, RenderFrontendConfiguration.ASSETS).permitAll()
                .requestMatchers(HttpMethod.HEAD, RenderFrontendConfiguration.ASSETS).permitAll();
          }
          a.requestMatchers(
                    "/api/auth/login",
                    "/api/auth/register",
                    "/api/auth/demo",
                    "/api/auth/forgot-password",
                    "/api/auth/reset-password",
                    "/api/auth/logout",
                    "/api/health")
                .permitAll()
                .anyRequest()
                .authenticated();
        });
    h.oauth2ResourceServer(
        o ->
            o.bearerTokenResolver(
                    q -> {
                  if (isPublicAuthenticationRequest(q)) return null;
                      if (q.getCookies() != null)
                        for (var c : q.getCookies())
                          if (c.getName().equals("gapmap_session")) return c.getValue();
                      return null;
                    })
                .jwt(t -> t.jwtAuthenticationConverter(converter))
                .authenticationEntryPoint(
                    (q, s, e) -> {
                      s.setStatus(401);
                      s.setContentType("application/json");
                      s.getWriter().write("{\"message\":\"Please sign in to continue\"}");
                    }));
    h.exceptionHandling(
        e ->
            e.accessDeniedHandler(
                (q, s, x) -> {
                  s.setStatus(403);
                  s.setContentType("application/json");
                  s.getWriter().write("{\"message\":\"Access denied\"}");
                }));
    return h.build();
  }

  private static boolean isPublicAuthenticationRequest(HttpServletRequest request) {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    return ("POST".equals(request.getMethod())
            && Set.of(
                    "/api/auth/login",
                    "/api/auth/register",
                    "/api/auth/demo",
                    "/api/auth/forgot-password",
                    "/api/auth/reset-password",
                    "/api/auth/logout")
                .contains(path))
        || ("GET".equals(request.getMethod()) && "/api/health".equals(path));
  }

  @Bean
  CorsConfigurationSource cors() {
    var c = new CorsConfiguration();
    c.setAllowedOrigins(List.of(origin));
    c.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    c.setAllowedHeaders(List.of("Content-Type"));
    c.setAllowCredentials(true);
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", c);
    return source;
  }
}
