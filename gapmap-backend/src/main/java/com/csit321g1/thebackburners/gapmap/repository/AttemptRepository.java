package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface AttemptRepository extends JpaRepository<Attempt, Long> {
  @Query("""
      select distinct a from Attempt a
      left join fetch a.responses response left join fetch response.question
      where a.id in :ids
      """)
  List<Attempt> loadResponses(@Param("ids") Collection<Long> ids);
  List<Attempt> findByStudentIdOrderBySubmittedAtAscIdAsc(Long id);

  Optional<Attempt> findByStudentIdAndSubmissionKey(Long id, String key);

  boolean existsByAssessmentId(Long id);
}
