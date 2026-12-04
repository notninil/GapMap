package com.csit321g1.thebackburners.gapmap.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@Profile("render")
class RenderFrontendConfiguration implements WebMvcConfigurer {
  static final String[] ASSETS = {"/index.html", "/assets/**"};

  // Keep this list aligned with the client routes in App.jsx. API paths never forward here.
  static final String[] PAGES = {
    "/", "/login", "/register", "/forgot-password", "/reset-password", "/assessments",
    "/classes", "/results/{id}", "/quiz/{id}", "/study-path", "/progress", "/topics",
    "/materials", "/assessments/new", "/assessments/{id}/edit", "/students/{id}", "/settings"
  };

  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    for (String path : PAGES) {
      registry.addViewController(path).setViewName("forward:/index.html");
    }
  }
}
