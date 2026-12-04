package com.csit321g1.thebackburners.gapmap.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class PasswordResetMail {
  private static final Logger log = LoggerFactory.getLogger(PasswordResetMail.class);
  private static final URI SEND_EMAIL = URI.create("https://api.resend.com/emails");
  private final ObjectMapper json;
  private final String apiKey;
  private final String from;
  private final boolean available;
  private final HttpClient client = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(3)).build();
  private final ThreadPoolExecutor delivery = new ThreadPoolExecutor(
      1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));

  public PasswordResetMail(
      ObjectMapper json,
      @Value("${app.reset-email.api-key:}") String apiKey,
      @Value("${app.reset-email.from:}") String from,
      @Value("${app.frontend-origin}") String frontendOrigin) {
    this.json = json;
    this.apiKey = apiKey;
    this.from = from;
    available = !apiKey.isBlank() && !from.isBlank() && isHttpsOrigin(frontendOrigin);
  }

  private static boolean isHttpsOrigin(String origin) {
    try {
      URI uri = URI.create(origin);
      return "https".equals(uri.getScheme()) && uri.getHost() != null
          && origin.equals("https://" + uri.getRawAuthority()) && uri.getUserInfo() == null;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  public boolean available() {
    return available;
  }

  public void enqueue(String email, String link, Instant expiresAt) {
    try {
      delivery.execute(() -> {
        if (expiresAt.isAfter(Instant.now())) send(email, link);
      });
    } catch (RejectedExecutionException e) {
      log.warn("Password reset email queue is unavailable");
    }
  }

  private void send(String email, String link) {
    try {
      String body = json.writeValueAsString(Map.of(
          "from", from,
          "to", List.of(email),
          "subject", "Reset your GapMap password",
          "text", "To reset your GapMap password, open this link:\n" + link
              + "\n\nIf you did not request a password reset, ignore this email."));
      var request = HttpRequest.newBuilder(SEND_EMAIL)
          .timeout(Duration.ofSeconds(5))
          .header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body))
          .build();
      int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
      if (status < 200 || status >= 300)
        log.warn("Password reset email provider returned status {}", status);
    } catch (IOException | IllegalArgumentException e) {
      log.warn("Password reset email delivery failed");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @PreDestroy
  void stop() {
    delivery.shutdownNow();
  }
}
