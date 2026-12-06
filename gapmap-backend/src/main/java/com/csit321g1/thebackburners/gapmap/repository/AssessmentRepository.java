package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface AssessmentRepository extends JpaRepository<Assessment, Long> {
  interface AssessmentSummary {
    Long getId();
    String getTitle();
    String getDescription();
    Long getClassRoomId();
    String getClassName();
    boolean getMiniQuiz();
    Long getTopicId();
    boolean getPublished();
    boolean getLocked();
    long getQuestionCount();
  }

  String SUMMARY_QUERY = """
      select a.id as id, a.title as title, a.description as description, c.id as classRoomId, c.name as className,
             a.miniQuiz as miniQuiz, t.id as topicId, a.published as published,
             case when exists (select 1 from Attempt x where x.assessment = a)
                  then true else false end as locked,
             (select count(q.id) from Question q where q.assessment = a) as questionCount
      from Assessment a
      join a.classRoom c
      left join a.topic t
      where a.archived = false
      """;

  @Query(SUMMARY_QUERY + " and a.createdBy.id = :userId order by a.id desc")
  List<AssessmentSummary> listForTeacher(@Param("userId") Long userId);

  @Query(SUMMARY_QUERY + """
       and a.published = true
       and exists (select 1 from ClassRoom enrolled join enrolled.students s
                   where enrolled.id = c.id and s.id = :userId)
       order by a.id asc
      """)
  List<AssessmentSummary> listForStudent(@Param("userId") Long userId);

  List<Assessment> findByCreatedByIdAndArchivedFalseOrderByIdDesc(Long id);

  long countByCreatedByIdAndArchivedFalse(Long id);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from Assessment a where a.id=:id")
  Optional<Assessment> lockById(@Param("id") Long id);
}
