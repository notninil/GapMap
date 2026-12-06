package com.csit321g1.thebackburners.gapmap.controller;

import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.*;
import com.csit321g1.thebackburners.gapmap.entity.Role;
import com.csit321g1.thebackburners.gapmap.service.*;

@RestController
@RequestMapping("/api")
public class ReportController {
  final AttemptService attempts;
  final ReportService reports;
  final AccessService access;
  final StudyPathService paths;

  public ReportController(AttemptService a, ReportService r, AccessService ac, StudyPathService p) {
    attempts = a;
    reports = r;
    access = ac;
    paths = p;
  }

  @PostMapping("/attempts")
  @PreAuthorize("hasRole('STUDENT')")
  public AttemptView submit(@Valid @RequestBody Submission d) {
    return attempts.submit(d);
  }

  @GetMapping({"/attempts/{id}", "/results/{id}"})
  public AttemptView result(@PathVariable Long id) {
    return attempts.result(id);
  }

  @GetMapping({"/dashboards/student", "/progress"})
  @PreAuthorize("hasRole('STUDENT')")
  public StudentReport student() {
    return reports.student();
  }

  @GetMapping("/gaps")
  @PreAuthorize("hasRole('STUDENT')")
  public List<GapView> gaps(@RequestParam(required = false) Long classroomId) {
    return reports.studentGaps(classroomId);
  }

  @PostMapping("/recommendations/refresh")
  @PreAuthorize("hasRole('STUDENT')")
  @org.springframework.transaction.annotation.Transactional
  public List<RecommendationView> refresh(@RequestParam(required = false) Long classroomId) {
    var u = access.lockCurrent(Role.STUDENT);
    reports.requireEnrollment(u.id, classroomId);
    if (classroomId == null) paths.generateStudyPath(u.id);
    else paths.generateStudyPath(u.id, classroomId);
    return reports.studentRecommendations(classroomId);
  }

  @GetMapping("/recommendations")
  @PreAuthorize("hasRole('STUDENT')")
  public List<RecommendationView> recommendations(@RequestParam(required = false) Long classroomId) {
    return reports.studentRecommendations(classroomId);
  }

  public record Completion(boolean done) {}

  @PatchMapping("/recommendations/{id}")
  @PreAuthorize("hasRole('STUDENT')")
  public RecommendationView done(@PathVariable Long id, @RequestBody Completion d) {
    return reports.done(id, d.done());
  }

  @GetMapping("/dashboards/teacher")
  @PreAuthorize("hasRole('TEACHER')")
  public TeacherDashboard teacher() {
    return reports.teacher();
  }

  @GetMapping("/students/{id}/report")
  @PreAuthorize("hasRole('TEACHER')")
  public StudentReport report(@PathVariable Long id) {
    return reports.report(id);
  }
}
