package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import com.csit321g1.thebackburners.gapmap.config.AuthenticatedIdentity;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface UserRepository extends JpaRepository<User, Long> {
  Optional<User> findByEmail(String email);

  @Query("""
      select new com.csit321g1.thebackburners.gapmap.config.AuthenticatedIdentity(
          u.id, u.name, u.email, u.role, u.tokenVersion)
      from User u where u.id = :id
      """)
  Optional<AuthenticatedIdentity> findAuthenticatedIdentity(@Param("id") Long id);


  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query("select u from User u where u.email=:email")
  Optional<User> lockByEmail(@Param("email") String email);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query("select u from User u where u.id=:id")
  Optional<User> lockById(@Param("id") Long id);
}
