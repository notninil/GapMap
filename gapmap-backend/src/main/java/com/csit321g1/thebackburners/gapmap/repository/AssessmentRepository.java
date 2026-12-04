package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface AssessmentRepository extends JpaRepository<Assessment, Long> {
  List<Assessment> findByCreatedByIdAndArchivedFalseOrderByIdDesc(Long id);


  interface AssessmentSummary {
    Long getId();
    String getTitle();
    Long getClassRoomId();
    String getClassName();
    boolean getMiniQuiz();
    Long getTopicId();
    boolean getPublished();
    boolean getLocked();
    int getQuestionCount();
  }

  String SUMMARY_SELECT = """
      select a.id, a.title, a.class_room_id as "classRoomId", c.name as "className",
             a.mini_quiz as "miniQuiz", a.topic_id as "topicId", a.published,
             exists (select 1 from attempts t where t.assessment_id = a.id) as locked,
             (select count(*) from questions q where q.assessment_id = a.id) as "questionCount"
      from assessments a
      join class_rooms c on c.id = a.class_room_id
      where a.archived = false
      """;

  @Query(value = SUMMARY_SELECT + """
      and a.published = true
      and exists (
        select 1 from enrollments e
        where e.class_room_id = a.class_room_id and e.student_id = :studentId
      )
      order by a.id asc
      """, nativeQuery = true)
  List<AssessmentSummary> summariesForStudent(@Param("studentId") Long studentId);

  @Query(value = SUMMARY_SELECT + """
      and a.created_by_id = :teacherId
      order by a.id desc
      """, nativeQuery = true)
  List<AssessmentSummary> summariesForTeacher(@Param("teacherId") Long teacherId);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from Assessment a where a.id=:id")
  Optional<Assessment> lockById(@Param("id") Long id);
}
