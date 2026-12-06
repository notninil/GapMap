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

  interface StudentAssessmentSummary extends AssessmentSummary {
    Long getAttemptId();
    Double getScore();
    Long getCoveredTopicId();
    String getCoveredTopic();
    Long getPrerequisiteId();
    String getPrerequisite();
    MasteryLevel getPrerequisiteMastery();
  }

  String SUMMARY_FIELDS = """
      a.id as id, a.title as title, a.description as description,
      c.id as classRoomId, c.name as className,
      a.miniQuiz as miniQuiz, t.id as topicId, a.published as published,
      case when exists (select 1 from Attempt x where x.assessment = a)
           then true else false end as locked,
      (select count(q.id) from Question q where q.assessment = a) as questionCount
      """;

  @Query("select " + SUMMARY_FIELDS + """
      from Assessment a
      join a.classRoom c
      left join a.topic t
      where a.archived = false and a.createdBy.id = :userId
      order by a.id desc
      """)
  List<AssessmentSummary> listForTeacher(@Param("userId") Long userId);

  @Query("select distinct " + SUMMARY_FIELDS + """
      , latest.id as attemptId, latest.totalScore as score,
      covered.id as coveredTopicId, covered.name as coveredTopic,
      p.id as prerequisiteId, p.name as prerequisite, r.masteryLevel as prerequisiteMastery
      from Assessment a
      join a.classRoom c
      left join a.topic t
      left join a.questions question
      left join Topic covered on covered.id = coalesce(question.topic.id, t.id)
      left join covered.prerequisites p
      left join Attempt latest on latest.id = (
          select x.id from Attempt x where x.assessment = a and x.student.id = :userId
          order by x.submittedAt desc, x.id desc limit 1)
      left join TopicResult r on r.topic = p and r.attempt.id = (
          select n.id from TopicResult newer join newer.attempt n
          where newer.topic = p and n.student.id = :userId
          order by n.submittedAt desc, n.id desc limit 1)
      where a.archived = false and a.published = true
        and exists (select 1 from ClassRoom enrolled join enrolled.students s
                    where enrolled.id = c.id and s.id = :userId)
      order by a.id, covered.id, p.id
      """)
  List<StudentAssessmentSummary> listForStudent(@Param("userId") Long userId);

  List<Assessment> findByCreatedByIdAndArchivedFalseOrderByIdDesc(Long id);

  long countByCreatedByIdAndArchivedFalse(Long id);

  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from Assessment a where a.id=:id")
  Optional<Assessment> lockById(@Param("id") Long id);
}
