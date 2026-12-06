package com.csit321g1.thebackburners.gapmap.repository;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.*;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class TeacherDashboardQueries {
  private static final String ENROLLED = """
      in (select s.id from ClassRoom c join c.students s where c.teacher.id = :teacher)
      """;
  private static final String VISIBLE_ATTEMPT = "a.assessment.createdBy.id = :teacher and a.student.id " + ENROLLED;

  static final String ATTEMPT_SELECT = """
      select a.student.id, a.id, assessment.id, assessment.title, assessment.miniQuiz,
             a.submittedAt, a.totalScore, assessment.classRoom.id
      from Attempt a join a.assessment assessment
      """;
  static final String ANSWER_SELECT = """
      select a.id, new com.csit321g1.thebackburners.gapmap.dto.Dtos$AnswerView(
          q.id, q.text, selected.text,
          case when correctOption.id is null then '' else correctOption.text end,
          r.correct, r.confidenceLevel,
          case when r.correct = false and r.confidenceLevel = VERY_SURE then true else false end,
          q.explanation)
      from Response r join r.attempt a join r.question q join r.selectedOption selected
      left join q.options correctOption on correctOption.id =
          (select min(o.id) from QuestionOption o where o.question = q and o.correct = true)
      """;
  static final String TOPIC_SCORE = """
      new com.csit321g1.thebackburners.gapmap.dto.Dtos$TopicScore(
          t.id, t.name, r.scorePercent, r.masteryLevel)
      """;
  static final String ATTEMPT_SCORE_SELECT =
      "select a.id, " + TOPIC_SCORE + " from TopicResult r join r.attempt a join r.topic t ";
  static final String LATEST_SCORE_FROM = """
      from TopicResult r join r.attempt a join r.topic t
      """;
  static final String LATEST_SCORE_NOT_OLDER = """
      not exists (
          select 1 from TopicResult newer join newer.attempt n
          where newer.topic = t and n.student = a.student
            and (n.submittedAt > a.submittedAt or (n.submittedAt = a.submittedAt and n.id > a.id)))
      """;
  static final String GAP_SELECT = """
      new com.csit321g1.thebackburners.gapmap.dto.Dtos$GapView(
          g.id, t.id, t.name, g.gapType, g.status, g.attempt.id)
      """;
  static final String ACTIVE_GAP_FILTER = "(g.status is null or g.status <> RESOLVED)";
  static final String RECOMMENDATION_SELECT = """
      new com.csit321g1.thebackburners.gapmap.dto.Dtos$RecommendationView(
          r.id, t.id, t.name, g.gapType,
          new com.csit321g1.thebackburners.gapmap.dto.Dtos$MaterialView(
              m.id, t.id, t.name, m.title, m.type, m.urlOrContent),
          r.explanation, r.orderIndex, r.status)
      """;
  static final String ACTIVE_RECOMMENDATION_FILTER = """
      m.topic = t and m.archived = false
        and (g.status is null or g.status <> RESOLVED)
        and (r.status is null or r.status <> RESOLVED)
      """;

  private final EntityManager entities;

  public TeacherDashboardQueries(EntityManager entities) {
    this.entities = entities;
  }

  public List<UserView> roster(Long teacher) {
    return rows("""
        select s.id, s.name, s.email, s.role
        from ClassRoom c join c.students s
        where c.teacher.id = :teacher
        order by c.id, s.id
        """, UserView.class, teacher);
  }

  public record AttemptRow(Long studentId, Long id, Long assessmentId, String title,
                           boolean miniQuiz, Instant submittedAt, double totalScore, Long classRoomId) {
    public AttemptView view(List<TopicScore> scores, List<AnswerView> answers) {
      return new AttemptView(id, assessmentId, title, miniQuiz, submittedAt, totalScore, scores, answers, classRoomId);
    }
  }

  public List<AttemptRow> attempts(Long teacher) {
    return rows(ATTEMPT_SELECT + " where " + VISIBLE_ATTEMPT + " order by a.submittedAt, a.id",
        AttemptRow.class, teacher);
  }

  public record AttemptAnswer(Long attemptId, AnswerView answer) {}

  public List<AttemptAnswer> answers(Long teacher) {
    return rows(ANSWER_SELECT + " where " + VISIBLE_ATTEMPT + " order by r.id",
        AttemptAnswer.class, teacher);
  }

  public record OwnedScore(Long ownerId, TopicScore score) {}

  public List<OwnedScore> attemptScores(Long teacher) {
    return rows(ATTEMPT_SCORE_SELECT + " where " + VISIBLE_ATTEMPT + " order by r.id",
        OwnedScore.class, teacher);
  }

  public List<OwnedScore> latestScores(Long teacher) {
    // Mastery includes results for the teacher's topics even when the attempt belongs to another teacher.
    return rows("select a.student.id, " + TOPIC_SCORE + LATEST_SCORE_FROM
        + " where t.teacher.id = :teacher and a.student.id " + ENROLLED
        + " and " + LATEST_SCORE_NOT_OLDER
        + " order by a.submittedAt desc, a.id desc, r.id", OwnedScore.class, teacher);
  }

  public record StudentGap(Long studentId, GapView gap) {}

  public List<StudentGap> gaps(Long teacher) {
    return rows("select g.student.id, " + GAP_SELECT + " from LearningGap g join g.topic t "
        + " where t.teacher.id = :teacher and " + ACTIVE_GAP_FILTER
        + " and g.student.id " + ENROLLED + " order by g.id desc", StudentGap.class, teacher);
  }

  public record StudentRecommendation(Long studentId, RecommendationView recommendation) {}

  public List<StudentRecommendation> recommendations(Long teacher) {
    return rows("select r.student.id, " + RECOMMENDATION_SELECT
        + " from Recommendation r join r.gap g join g.topic t join r.material m "
        + " where t.teacher.id = :teacher and " + ACTIVE_RECOMMENDATION_FILTER
        + " and r.student.id " + ENROLLED + " order by r.orderIndex, r.id",
        StudentRecommendation.class, teacher);
  }

  private <T> List<T> rows(String hql, Class<T> type, Long teacher) {
    return entities.createQuery(hql, type).setParameter("teacher", teacher).getResultList();
  }
}
