package com.csit321g1.thebackburners.gapmap.repository;

import static com.csit321g1.thebackburners.gapmap.repository.TeacherDashboardQueries.*;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.*;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.springframework.stereotype.Repository;

/** Bounded projection queries for single-student dashboards and teacher student reports. */
@Repository
public class StudentReportQueries {
  private final EntityManager entities;
  private static final String ENROLLED_CLASSROOM = """
      and g.attempt.assessment.classRoom.id in
          (select c.id from ClassRoom c join c.students s where s.id = :student)
      """;

  public StudentReportQueries(EntityManager entities) {
    this.entities = entities;
  }

  public boolean isEnrolled(Long teacherId, Long studentId) {
    return !entities.createQuery("""
        select 1 from ClassRoom c join c.students s
        where c.teacher.id = :teacher and s.id = :student
        """, Integer.class)
        .setParameter("teacher", teacherId)
        .setParameter("student", studentId)
        .setMaxResults(1)
        .getResultList()
        .isEmpty();
  }

  public List<AttemptRow> attempts(Long studentId, Long teacherId) {
    String filter = teacherId == null
        ? "a.student.id = :student"
        : "a.student.id = :student and assessment.createdBy.id = :teacher";
    return rows(ATTEMPT_SELECT + " where " + filter + " order by a.submittedAt, a.id",
        AttemptRow.class, studentId, teacherId);
  }

  public List<OwnedScore> attemptScores(Long studentId, Long teacherId) {
    return rows(ATTEMPT_SCORE_SELECT + " where " + attemptFilter(teacherId) + " order by r.id",
        OwnedScore.class, studentId, teacherId);
  }

  public List<AttemptAnswer> answers(Long studentId, Long teacherId) {
    return rows(ANSWER_SELECT + " where " + attemptFilter(teacherId) + " order by r.id",
        AttemptAnswer.class, studentId, teacherId);
  }

  public List<TopicScore> latestScores(Long studentId, Long teacherId) {
    String filter = teacherId == null
        ? "a.student.id = :student"
        : "t.teacher.id = :teacher and a.student.id = :student";
    return rows("select " + TOPIC_SCORE + LATEST_SCORE_FROM
        + " where " + filter + " and " + LATEST_SCORE_NOT_OLDER
        + " order by a.submittedAt desc, a.id desc, r.id",
        TopicScore.class, studentId, teacherId);
  }

  public List<GapView> gaps(Long studentId, Long teacherId) {
    return gaps(studentId, teacherId, null);
  }

  public List<GapView> gaps(Long studentId, Long teacherId, Long classroomId) {
    String filter = teacherId == null
        ? "g.student.id = :student"
        : "t.teacher.id = :teacher and g.student.id = :student";
    var results = rows("select " + GAP_SELECT + " from LearningGap g join g.topic t "
        + " where " + filter + " and " + ACTIVE_GAP_FILTER + classroomFilter(teacherId, classroomId)
        + (classroomId == null ? " order by g.id desc" : " order by lower(t.name), t.id, g.id desc"),
        GapView.class, studentId, teacherId, classroomId);
    if (classroomId == null) return results;
    var seen = new java.util.HashSet<List<Object>>();
    return results.stream().filter(g -> seen.add(List.of(g.topicId(), g.gapType()))).toList();
  }

  public List<RecommendationView> recommendations(Long studentId, Long teacherId) {
    return recommendations(studentId, teacherId, null);
  }

  public List<RecommendationView> recommendations(Long studentId, Long teacherId, Long classroomId) {
    String filter = teacherId == null
        ? "r.student.id = :student"
        : "t.teacher.id = :teacher and r.student.id = :student";
    return rows("select " + RECOMMENDATION_SELECT
        + " from Recommendation r join r.gap g join g.topic t join r.material m "
        + " where " + filter + " and " + ACTIVE_RECOMMENDATION_FILTER
        + classroomFilter(teacherId, classroomId)
        + " order by r.orderIndex, r.id",
        RecommendationView.class, studentId, teacherId, classroomId);
  }

  private static String classroomFilter(Long teacherId, Long classroomId) {
    if (teacherId != null) return "";
    return ENROLLED_CLASSROOM + (classroomId == null ? "" : " and g.attempt.assessment.classRoom.id = :classroom");
  }

  private static String attemptFilter(Long teacherId) {
    return teacherId == null
        ? "a.student.id = :student"
        : "a.student.id = :student and a.assessment.createdBy.id = :teacher";
  }

  private <T> List<T> rows(String hql, Class<T> type, Long studentId, Long teacherId) {
    return rows(hql, type, studentId, teacherId, null);
  }

  private <T> List<T> rows(String hql, Class<T> type, Long studentId, Long teacherId, Long classroomId) {
    var query = entities.createQuery(hql, type).setParameter("student", studentId);
    if (teacherId != null) {
      query.setParameter("teacher", teacherId);
    }
    if (classroomId != null) {
      query.setParameter("classroom", classroomId);
    }
    return query.getResultList();
  }
}
