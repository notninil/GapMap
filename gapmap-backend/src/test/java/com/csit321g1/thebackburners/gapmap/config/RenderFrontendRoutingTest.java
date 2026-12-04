package com.csit321g1.thebackburners.gapmap.config;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.csit321g1.thebackburners.gapmap.controller.AuthController;
import com.csit321g1.thebackburners.gapmap.repository.UserRepository;
import com.csit321g1.thebackburners.gapmap.service.AccessService;
import com.csit321g1.thebackburners.gapmap.service.AuthService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(controllers = AuthController.class, properties = {
  "app.jwt-secret=render-routing-test-key-at-least-32-characters",
  "app.cookie-secure=true",
  "app.frontend-origin=https://gapmap-test.onrender.com"
})
@ActiveProfiles("render")
@Import({RenderFrontendConfiguration.class, SecurityConfig.class})
class RenderFrontendRoutingTest {
  private static final String ORIGIN = "https://gapmap-test.onrender.com";

  @Autowired MockMvc mvc;
  @MockitoBean UserRepository users;
  @MockitoBean AccessService access;
  @MockitoBean AuthService auth;

  @Test
  void servesClientRoutesOnDirectNavigationAndHeadRequests() throws Exception {
    for (String route : new String[] {"/", "/login", "/assessments/42/edit", "/reset-password", "/settings"}) {
      mvc.perform(get(route)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }
    for (String route : new String[] {"/classes", "/settings"}) {
      mvc.perform(head(route)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }
  }

  @Test
  void keepsApiResponsesAndAuthorizationOutOfTheSpaFallback() throws Exception {
    mvc.perform(get("/api/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ok"))
        .andExpect(header().string("Cache-Control", containsString("no-store")));
    mvc.perform(get("/api/auth/me").accept("text/html"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentType("application/json"))
        .andExpect(header().string("Cache-Control", containsString("no-store")));
    mvc.perform(post("/api/auth/logout").header("Origin", "https://untrusted.example"))
        .andExpect(status().isForbidden())
        .andExpect(header().doesNotExist("Set-Cookie"));
    mvc.perform(post("/api/auth/logout"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.message").value("Request origin is not allowed"));
    mvc.perform(post("/api/auth/logout").header("Origin", "https://gapmap-test.onrender.com"))
        .andExpect(status().isNoContent())
        .andExpect(cookie().maxAge("gapmap_session", 0))
        .andExpect(cookie().secure("gapmap_session", true))
        .andExpect(cookie().httpOnly("gapmap_session", true))
        .andExpect(cookie().path("gapmap_session", "/api"))
        .andExpect(header().string("Set-Cookie", containsString("SameSite=Strict")));
  }

  @Test
  void writesSecurityHeadersOnSuccessfulAndRejectedApiResponses() throws Exception {
    withSecurityHeaders(mvc.perform(get("/api/health").secure(true)))
        .andExpect(status().isOk());
    withSecurityHeaders(mvc.perform(get("/api/auth/me").secure(true)))
        .andExpect(status().isUnauthorized());
    withSecurityHeaders(mvc.perform(post("/api/auth/logout").secure(true)))
        .andExpect(status().isForbidden());
    withSecurityHeaders(mvc.perform(post("/api/auth/login").secure(true)
        .header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON).content("{}")))
        .andExpect(status().isBadRequest());

    when(auth.login(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    withSecurityHeaders(mvc.perform(post("/api/auth/login").secure(true)
        .header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON)
        .cookie(new Cookie("gapmap_session", "invalid-test-cookie"))
        .content("""
            {"email":"student@gapmap.test","password":"incorrect-test-password"}
            """)))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Request failed"));
    withSecurityHeaders(mvc.perform(post("/api/auth/logout").secure(true).header("Origin", ORIGIN)))
        .andExpect(status().isNoContent());
  }

  @Test
  void keepsSecurityHeadersOnMissingApiRoutesAndSpaForwards() throws Exception {
    withSecurityHeaders(mvc.perform(get("/api/missing-test-route").with(jwt()).secure(true)
        .accept(MediaType.TEXT_HTML)))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(forwardedUrl(null));
    withSecurityHeaders(mvc.perform(get("/assessments/42/edit").secure(true)))
        .andExpect(status().isOk())
        .andExpect(forwardedUrl("/index.html"));
  }

  private ResultActions withSecurityHeaders(ResultActions response) throws Exception {
    return response.andExpect(header().string("Cache-Control", containsString("no-store")))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("X-Frame-Options", "DENY"))
        .andExpect(header().string("Strict-Transport-Security", containsString("max-age=")));
  }
}
