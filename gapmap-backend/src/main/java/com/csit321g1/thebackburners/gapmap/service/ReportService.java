package com.csit321g1.thebackburners.gapmap.service;

import static com.csit321g1.thebackburners.gapmap.service.AccessService.*;

import java.util.*;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.*;
import com.csit321g1.thebackburners.gapmap.entity.*;
import com.csit321g1.thebackburners.gapmap.repository.*;

@Service
@Transactional
public class ReportService {
  final AccessService access;
  final UserRepository users;
  final ClassRoomRepository classes;
  final AttemptRepository attempts;
  final PrerequisiteService prerequisites;
  final LearningGapRepository gaps;
  final RecommendationRepository recommendations;
  final AssessmentRepository assessments;
  final TeacherDashboardQueries dashboard;

  public ReportService(
      AccessService ac,
      UserRepository u,
      ClassRoomRepository c,
      AttemptRepository a,
      PrerequisiteService p,
      LearningGapRepository g,
      RecommendationRepository r,
      AssessmentRepository as,
      TeacherDashboardQueries dashboard) {
    access = ac;
    users = u;
    classes = c;
    attempts = a;
    prerequisites = p;
    gaps = g;
    recommendations = r;
    assessments = as;
    this.dashboard = dashboard;
  }

  private boolean visible(Topic t) {
    return access.current().role == Role.STUDENT || t.teacher.id.equals(access.current().id);
  }

  public StudentReport report(Long id) {
    User viewer = access.current();
    if (!viewer.id.equals(id)) {
      require(viewer.role == Role.TEACHER, "Access denied");
      boolean enrolled =
          classes.findByTeacherId(viewer.id).stream()
              .anyMatch(c -> c.students.stream().anyMatch(s -> s.id.equals(id)));
      if (!enrolled)
        throw new org.springframework.security.access.AccessDeniedException(
            "Student not in your classes");
    }
    User student = found(users.findById(id));
    require(student.role == Role.STUDENT, "Select a student");
    return new StudentReport(
        AuthService.view(student),
        attempts.findByStudentIdOrderBySubmittedAtAscIdAsc(id).stream()
            .filter(a -> viewer.role == Role.STUDENT || a.assessment.createdBy.id.equals(viewer.id))
            .map(AttemptService::view)
            .toList(),
        prerequisites.latest(id).values().stream()
            .filter(t -> visible(t.topic))
            .map(AttemptService::topicScore)
            .toList(),
        gaps.findByStudentIdOrderByIdDesc(id).stream()
            .filter(g -> visible(g.topic) && g.status != Status.RESOLVED)
            .map(
                g -> new GapView(g.id, g.topic.id, g.topic.name, g.gapType, g.status, g.attempt.id))
            .toList(),
        recommendations.findByStudentIdOrderByOrderIndexAscIdAsc(id).stream()
            .filter(r -> visible(r.gap.topic) && activeRecommendation(r))
            .map(ReportService::recommendationView)
            .toList());
  }

  public static RecommendationView recommendationView(Recommendation r) {
    return new RecommendationView(
        r.id,
        r.gap.topic.id,
        r.gap.topic.name,
        r.gap.gapType,
        CatalogService.materialView(r.material),
        r.explanation,
        r.orderIndex,
        r.status);
  }

  @Transactional(readOnly = true)
  public TeacherDashboard teacher() {
    var account = access.currentAccount();
    var roster = dashboard.roster(account.id());
    List<StudentReport> reports;
    if (account.role() == Role.TEACHER) {
      reports = teacherReports(account.id(), roster);
    } else {
      // A stale teacher authority still reaches this endpoint. Retain the per-report access checks.
      reports = roster.stream().map(UserView::id).distinct().map(this::report).toList();
    }
    return new TeacherDashboard(reports, classTopics(reports),
        Math.toIntExact(assessments.countByCreatedByIdAndArchivedFalse(account.id())));
  }

  private List<StudentReport> teacherReports(Long teacher, List<UserView> roster) {
    if (roster.isEmpty()) return List.of();
    var students = new LinkedHashMap<Long, UserView>();
    for (var student : roster) {
      require(student.role() == Role.STUDENT, "Select a student");
      students.putIfAbsent(student.id(), student);
    }
    var scores = group(dashboard.attemptScores(teacher),
        TeacherDashboardQueries.OwnedScore::ownerId, TeacherDashboardQueries.OwnedScore::score);
    var answers = group(dashboard.answers(teacher),
        TeacherDashboardQueries.AttemptAnswer::attemptId, TeacherDashboardQueries.AttemptAnswer::answer);
    var history = group(dashboard.attempts(teacher), TeacherDashboardQueries.AttemptRow::studentId,
        attempt -> attempt.view(scores.getOrDefault(attempt.id(), List.of()),
            answers.getOrDefault(attempt.id(), List.of())));
    var mastery = group(dashboard.latestScores(teacher),
        TeacherDashboardQueries.OwnedScore::ownerId, TeacherDashboardQueries.OwnedScore::score);
    var gaps = group(dashboard.gaps(teacher),
        TeacherDashboardQueries.StudentGap::studentId, TeacherDashboardQueries.StudentGap::gap);
    var paths = group(dashboard.recommendations(teacher),
        TeacherDashboardQueries.StudentRecommendation::studentId,
        TeacherDashboardQueries.StudentRecommendation::recommendation);
    return students.values().stream()
        .map(student -> new StudentReport(student, history.getOrDefault(student.id(), List.of()),
            mastery.getOrDefault(student.id(), List.of()), gaps.getOrDefault(student.id(), List.of()),
            paths.getOrDefault(student.id(), List.of())))
        .toList();
  }

  private static <R, V> Map<Long, List<V>> group(
      List<R> rows, Function<R, Long> key, Function<R, V> value) {
    Map<Long, List<V>> groups = new HashMap<>();
    for (R row : rows) {
      groups.computeIfAbsent(key.apply(row), ignored -> new ArrayList<>()).add(value.apply(row));
    }
    return groups;
  }

  private static List<ClassTopic> classTopics(List<StudentReport> reports) {
    Map<Long, List<TopicScore>> byTopic = new LinkedHashMap<>();
    Map<Long, Integer> misconceptions = new HashMap<>();
    for (var report : reports) {
      report.mastery().forEach(t -> byTopic.computeIfAbsent(t.topicId(), k -> new ArrayList<>()).add(t));
      report.gaps().stream()
          .filter(gap -> gap.gapType() == GapType.MISCONCEPTION)
          .map(GapView::topicId).distinct()
          .forEach(topic -> misconceptions.merge(topic, 1, Integer::sum));
    }
    List<ClassTopic> scores = new ArrayList<>();
    for (var e : byTopic.entrySet())
      scores.add(
          new ClassTopic(
              e.getKey(),
              e.getValue().get(0).topic(),
              e.getValue().stream().mapToDouble(TopicScore::scorePercent).average().orElse(0),
              e.getValue().size(),
              (int)
                  e.getValue().stream()
                      .filter(s -> s.masteryLevel() == MasteryLevel.NEEDS_PRACTICE)
                      .count(),
              misconceptions.getOrDefault(e.getKey(), 0)));
    scores.sort(Comparator.comparingDouble(ClassTopic::average));
    return scores;
  }

  public RecommendationView done(Long id, boolean done) {
    Recommendation r = found(recommendations.findById(id));
    if (!r.student.id.equals(access.current().id))
      throw new org.springframework.security.access.AccessDeniedException(
          "This recommendation belongs to another student");
    require(activeRecommendation(r), "This recommendation is no longer active");
    r.status = done ? Status.DONE : Status.PENDING;
    return recommendationView(r);
  }

  private static boolean activeRecommendation(Recommendation r) {
    return r.gap.status != Status.RESOLVED
        && r.status != Status.RESOLVED
        && !r.material.archived
        && r.gap.topic.id.equals(r.material.topic.id);
  }
}
