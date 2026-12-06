package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface TopicResultRepository extends JpaRepository<TopicResult, Long> {
  List<TopicResult> findByAttemptStudentIdOrderByAttemptSubmittedAtDescAttemptIdDesc(Long id);

  @EntityGraph(attributePaths = {"topic", "attempt", "attempt.student"})
  List<TopicResult> findByAttemptStudentIdAndAttemptAssessmentClassRoomIdOrderByAttemptSubmittedAtDescAttemptIdDesc(
      Long studentId, Long classRoomId);

  @EntityGraph(attributePaths = {"topic.teacher", "attempt.student", "attempt.responses.question.topic"})
  @Query("""
      select r from TopicResult r join r.attempt a
      where a.student.id = :student and a.assessment.classRoom.id = :classroom
        and not exists (
          select 1 from TopicResult newer join newer.attempt n
          where newer.topic = r.topic and n.student = a.student
            and n.assessment.classRoom.id = :classroom
            and (n.submittedAt > a.submittedAt or (n.submittedAt = a.submittedAt and n.id > a.id)))
      order by r.topic.id, r.id
      """)
  List<TopicResult> latestInClassroom(Long student, Long classroom);
}
