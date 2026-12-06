package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface LearningGapRepository extends JpaRepository<LearningGap, Long> {
  List<LearningGap> findByStudentIdOrderByIdDesc(Long id);

  @EntityGraph(attributePaths = "topic")
  List<LearningGap> findByStudentIdAndAttemptAssessmentClassRoomIdOrderByIdDesc(
      Long studentId, Long classRoomId);
}
