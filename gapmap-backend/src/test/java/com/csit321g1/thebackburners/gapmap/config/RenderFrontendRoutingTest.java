package com.csit321g1.thebackburners.gapmap.config;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.csit321g1.thebackburners.gapmap.controller.AuthController;
import com.csit321g1.thebackburners.gapmap.repository.UserRepository;
import com.csit321g1.thebackburners.gapmap.service.AccessService;
import com.csit321g1.thebackburners.gapmap.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class, properties = {
  "app.jwt-secret=render-routing-test-key-at-least-32-characters",
  "app.cookie-secure=true",
  "app.frontend-origin=https://gapmap-test.onrender.com"
})
@ActiveProfiles("render")
@Import({RenderFrontendConfiguration.class, SecurityConfig.class})
class RenderFrontendRoutingTest {
  @Autowired MockMvc mvc;
  @MockitoBean UserRepository users;
  @MockitoBean AccessService access;
  @MockitoBean AuthService auth;

  @Test
  void servesClientRoutesOnDirectNavigationAndHeadRequests() throws Exception {
    for (String route : new String[] {"/", "/login", "/assessments/42/edit", "/reset-password"}) {
      mvc.perform(get(route)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }
    mvc.perform(head("/classes")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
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
}
