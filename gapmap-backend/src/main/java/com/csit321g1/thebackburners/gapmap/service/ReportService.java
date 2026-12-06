package com.csit321g1.thebackburners.gapmap.service;

import static com.csit321g1.thebackburners.gapmap.service.AccessService.*;

import com.csit321g1.thebackburners.gapmap.config.AuthenticatedAccount;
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
  final RecommendationRepository recommendations;
  final AssessmentRepository assessments;
  final TeacherDashboardQueries dashboard;
  final StudentReportQueries studentReports;
  final ClassRoomRepository classrooms;

  public ReportService(
      AccessService ac,
      UserRepository u,
      RecommendationRepository r,
      AssessmentRepository as,
      TeacherDashboardQueries dashboard,
      StudentReportQueries studentReports,
      ClassRoomRepository classrooms) {
    access = ac;
    users = u;
    recommendations = r;
    assessments = as;
    this.dashboard = dashboard;
    this.studentReports = studentReports;
    this.classrooms = classrooms;
  }

  @Transactional(readOnly = true)
  public StudentReport student() {
    var account = currentStudent();
    return studentReport(
        new UserView(account.id(), account.name(), account.email(), account.role()), null);
  }

  @Transactional(readOnly = true)
  public List<GapView> studentGaps(Long classroomId) {
    Long studentId = currentStudent().id();
    requireEnrollment(studentId, classroomId);
    return studentReports.gaps(studentId, null, classroomId);
  }

  @Transactional(readOnly = true)
  public List<RecommendationView> studentRecommendations(Long classroomId) {
    Long studentId = currentStudent().id();
    requireEnrollment(studentId, classroomId);
    return studentReports.recommendations(studentId, null, classroomId);
  }

  public void requireEnrollment(Long studentId, Long classroomId) {
    if (classroomId != null && !classrooms.existsByIdAndStudentsId(classroomId, studentId)) {
      throw new org.springframework.security.access.AccessDeniedException("Join this class first");
    }
  }

  private AuthenticatedAccount currentStudent() {
    var account = access.currentAccount();
    require(account.role() == Role.STUDENT, "Select a student");
    return account;
  }

  @Transactional(readOnly = true)
  public StudentReport report(Long id) {
    var viewer = access.currentAccount();
    if (!viewer.id().equals(id)) {
      require(viewer.role() == Role.TEACHER, "Access denied");
      if (!studentReports.isEnrolled(viewer.id(), id)) {
        throw new org.springframework.security.access.AccessDeniedException(
            "Student not in your classes");
      }
    }
    UserView student;
    if (viewer.id().equals(id)) {
      require(viewer.role() == Role.STUDENT, "Select a student");
      student = new UserView(viewer.id(), viewer.name(), viewer.email(), viewer.role());
    } else {
      User target = found(users.findById(id));
      require(target.role == Role.STUDENT, "Select a student");
      student = AuthService.view(target);
    }
    Long teacherFilter = viewer.role() == Role.STUDENT ? null : viewer.id();
    return studentReport(student, teacherFilter);
  }

  private StudentReport studentReport(UserView student, Long teacherId) {
    var attemptRows = studentReports.attempts(student.id(), teacherId);
    List<AttemptView> history;
    if (attemptRows.isEmpty()) {
      history = List.of();
    } else {
      var scores = group(studentReports.attemptScores(student.id(), teacherId),
          TeacherDashboardQueries.OwnedScore::ownerId, TeacherDashboardQueries.OwnedScore::score);
      var answers = group(studentReports.answers(student.id(), teacherId),
          TeacherDashboardQueries.AttemptAnswer::attemptId,
          TeacherDashboardQueries.AttemptAnswer::answer);
      history = attemptRows.stream()
          .map(row -> row.view(
              scores.getOrDefault(row.id(), List.of()),
              answers.getOrDefault(row.id(), List.of())))
          .toList();
    }
    return new StudentReport(
        student,
        history,
        studentReports.latestScores(student.id(), teacherId),
        studentReports.gaps(student.id(), teacherId),
        studentReports.recommendations(student.id(), teacherId));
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
    if (account.role() != Role.TEACHER) {
      throw new org.springframework.security.access.AccessDeniedException("Access denied");
    }
    var roster = dashboard.roster(account.id());
    List<StudentReport> reports = teacherReports(account.id(), roster);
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
    User student = access.lockCurrent(Role.STUDENT);
    Recommendation r = found(recommendations.findById(id));
    if (!r.student.id.equals(student.id))
      throw new org.springframework.security.access.AccessDeniedException(
          "This recommendation belongs to another student");
    requireEnrollment(student.id, r.gap.attempt.assessment.classRoom.id);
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
