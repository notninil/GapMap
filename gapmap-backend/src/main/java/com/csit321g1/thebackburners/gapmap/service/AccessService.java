package com.csit321g1.thebackburners.gapmap.service;

import com.csit321g1.thebackburners.gapmap.config.AuthenticatedAccount;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.csit321g1.thebackburners.gapmap.entity.*;
import com.csit321g1.thebackburners.gapmap.repository.*;

@Service
public class AccessService {
  private final UserRepository users;

  public AccessService(UserRepository users) {
    this.users = users;
  }

  public User current() {
    return users
        .findById(Long.valueOf(SecurityContextHolder.getContext().getAuthentication().getName()))
        .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
  }

  public AuthenticatedAccount currentAccount() {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null && authentication.isAuthenticated()
        && authentication.getPrincipal() instanceof AuthenticatedAccount account) {
      return account;
    }
    throw new AccessDeniedException("Account unavailable");
  }

  public User lockCurrent() {
    var account = currentAccount();
    User user = users.lockById(account.id())
        .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
    if (user.role != account.role() || user.version() != account.tokenVersion()) {
      throw new AccessDeniedException("Session is no longer valid");
    }
    return user;
  }

  public User lockCurrent(Role expectedRole) {
    User user = lockCurrent();
    if (user.role != expectedRole) {
      throw new AccessDeniedException("Access denied");
    }
    return user;
  }

  public void teacher(User owner) {
    if (current().role != Role.TEACHER || !owner.id.equals(current().id))
      throw new AccessDeniedException("You do not own this resource");
  }

  public void classroom(ClassRoom c) {
    var u = current();
    if (u.role == Role.TEACHER) {
      teacher(c.teacher);
      return;
    }
    if (c.students.stream().noneMatch(s -> s.id.equals(u.id)))
      throw new AccessDeniedException("Join this class first");
  }

  public void student(User student, ClassRoom c) {
    var u = current();
    if (!u.id.equals(student.id)) {
      teacher(c.teacher);
    }
  }

  public static <T> T found(java.util.Optional<T> value) {
    return value.orElseThrow(
        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found"));
  }

  public static void require(boolean ok, String message) {
    if (!ok) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }
}
