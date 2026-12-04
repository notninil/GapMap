package com.csit321g1.thebackburners.gapmap.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.*;
import com.csit321g1.thebackburners.gapmap.entity.*;
import com.csit321g1.thebackburners.gapmap.repository.*;

@Service
public class AuthService {
  private final UserRepository users;
  private final PasswordEncoder passwords;
  private final JwtEncoder encoder;
  private final PasswordResetTokenRepository resets;
  private final PasswordResetMail resetMail;
  private final AccessService access;
  private static final SecureRandom RANDOM = new SecureRandom();

  @Value("${app.teacher-code}")
  String teacherCode;

  @Value("${app.frontend-origin:http://localhost:5173}")
  String frontendOrigin;

  @Value("${app.reset-token-minutes:30}")
  long resetMinutes;

  public AuthService(
      UserRepository u, PasswordEncoder p, JwtEncoder e, PasswordResetTokenRepository r,
      PasswordResetMail resetMail, AccessService access) {
    users = u;
    passwords = p;
    encoder = e;
    resets = r;
    this.resetMail = resetMail;
    this.access = access;
  }

  @Transactional
  public User register(Register d) {
    AccessService.require(
        d.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72,
        "Password must be at most 72 UTF-8 bytes");
    AccessService.require(
        d.role() != Role.TEACHER || (!teacherCode.isBlank()
                && d.teacherCode() != null
                && MessageDigest.isEqual(
                    teacherCode.getBytes(StandardCharsets.UTF_8),
                    d.teacherCode().getBytes(StandardCharsets.UTF_8))),
        "A valid teacher invitation code is required");
    String email = d.email().trim().toLowerCase(Locale.ROOT);
    AccessService.require(users.findByEmail(email).isEmpty(), "Email already registered");
    User u = new User();
    u.name = d.name().trim();
    u.email = email;
    u.role = d.role();
    u.passwordHash = passwords.encode(d.password());
    return users.save(u);
  }

  public User login(Login d) {
    var u = users.findByEmail(d.email().trim().toLowerCase(Locale.ROOT));
    if (u.isEmpty() || !passwords.matches(d.password(), u.get().passwordHash))
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.UNAUTHORIZED, "Invalid email or password");
    return u.get();
  }

  @Transactional
  public User changePassword(ChangePassword d) {
    AccessService.require(d.currentPassword() != null && !d.currentPassword().isBlank(),
        "Enter your current password");
    AccessService.require(
        d.newPassword() != null && !d.newPassword().isBlank() && d.newPassword().length() >= 8,
        "New password must contain at least 8 characters");
    AccessService.require(d.newPassword().getBytes(StandardCharsets.UTF_8).length <= 72,
        "New password must be at most 72 UTF-8 bytes");

    User account = access.lockCurrent();
    AccessService.require(
        d.currentPassword().getBytes(StandardCharsets.UTF_8).length <= 72
            && passwords.matches(d.currentPassword(), account.passwordHash),
        "Current password is incorrect");
    AccessService.require(!d.currentPassword().equals(d.newPassword()),
        "Choose a password different from your current password");
    updatePassword(account, d.newPassword());
    return account;
  }

  public String token(User u) {
    return encoder
        .encode(
            JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder()
                    .subject(u.id.toString())
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(28800))
                    .claim("role", u.role.name())
                    .claim("tv", u.version())
                    .build()))
        .getTokenValue();
  }

  public static UserView view(User u) {
    return new UserView(u.id, u.name, u.email, u.role);
  }

  static String hash(String token) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  @Transactional
  public void requestReset(ForgotPassword d) {
    if (!resetMail.available())
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
          "Password reset is currently unavailable.");
    var found = users.lockByEmail(d.email().trim().toLowerCase(Locale.ROOT));
    if (found.isEmpty()) return;
    User u = found.get();
    Instant now = Instant.now();
    if (resets.countByUserAndCreatedAtAfter(u, now.minus(1, ChronoUnit.HOURS)) >= 3)
      return;
    resets.deleteExpiredForUser(u, now.minus(1, ChronoUnit.DAYS));
    resets.invalidateOutstanding(u, now);
    byte[] raw = new byte[32];
    RANDOM.nextBytes(raw);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    var t = new PasswordResetToken();
    t.user = u;
    t.tokenHash = hash(token);
    t.createdAt = now;
    t.expiresAt = now.plus(resetMinutes, ChronoUnit.MINUTES);
    resets.save(t);
    String link = frontendOrigin + "/reset-password?token=" + token;
    String email = u.email;
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        resetMail.enqueue(email, link, t.expiresAt);
      }
    });
  }

  @Transactional
  public void resetPassword(ResetPassword d) {
    AccessService.require(
        d.password().getBytes(StandardCharsets.UTF_8).length <= 72,
        "Password must be at most 72 UTF-8 bytes");
    String tokenHash = hash(d.token().trim());
    // Both issuance and redemption lock the account before changing its reset tokens.
    User u = resets.findUserIdByTokenHash(tokenHash)
        .flatMap(users::lockById)
        .orElseThrow(AuthService::invalidResetLink);
    var lockedToken = resets.lockByTokenHash(tokenHash);
    Instant now = Instant.now();
    lockedToken.filter(x -> x.usedAt == null && x.expiresAt.isAfter(now))
        .orElseThrow(AuthService::invalidResetLink);
    updatePassword(u, d.password());
  }

  private void updatePassword(User account, String replacement) {
    account.passwordHash = passwords.encode(replacement);
    account.tokenVersion = Math.incrementExact(account.version());
    // The bulk update flushes the managed account and invalidates links in the same transaction.
    resets.invalidateOutstanding(account, Instant.now());
  }

  private static ResponseStatusException invalidResetLink() {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST,
        "This reset link is invalid or has expired. Please request a new one.");
  }
}
