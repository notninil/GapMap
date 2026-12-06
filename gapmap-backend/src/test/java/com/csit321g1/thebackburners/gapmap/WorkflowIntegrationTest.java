package com.csit321g1.thebackburners.gapmap;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import static org.mockito.Mockito.*;

import com.csit321g1.thebackburners.gapmap.entity.*;
import com.csit321g1.thebackburners.gapmap.repository.*;
import com.csit321g1.thebackburners.gapmap.service.AuthService;
import com.csit321g1.thebackburners.gapmap.service.PasswordResetMail;
import tools.jackson.databind.*;

import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:workflow;MODE=MySQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "app.jwt-secret=integration-test-secret-32-characters-minimum",
      "app.frontend-origin=" + WorkflowIntegrationTest.TEST_ORIGIN,
      "app.teacher-code=TEST-TEACHER",
      "app.seed=true",
      "app.seed-password=GapMap123!"
    })
@AutoConfigureMockMvc
class WorkflowIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired AttemptRepository attempts;
  @Autowired UserRepository users;
  @Autowired AuthService authService;
  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordResetTokenRepository resets;
  @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
  @Autowired com.csit321g1.thebackburners.gapmap.service.CatalogService catalog;
  @MockitoBean PasswordResetMail resetMail;
  @Autowired org.springframework.security.oauth2.jwt.JwtEncoder jwtEncoder;
  @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
  static final String TEST_ORIGIN = "https://gapmap.example.test";
  final String origin = TEST_ORIGIN;

  Cookie login(String email) throws Exception {
    var r =
        mvc.perform(
                post("/api/auth/login")
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(Map.of("email", email, "password", "GapMap123!"))))
            .andExpect(status().isOk())
            .andReturn();
    String cookie = r.getResponse().getHeader("Set-Cookie");
    assertTrue(cookie.contains("HttpOnly"));
    assertTrue(cookie.contains("SameSite=Strict"));
    return new Cookie("gapmap_session", cookie.split(";", 2)[0].split("=", 2)[1]);
  }

  JsonNode getJson(String url, Cookie c) throws Exception {
    return json.readTree(
        mvc.perform(get(url).cookie(c))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  @Test
  void authRolesAndOriginAreEnforced() throws Exception {
    mvc.perform(get("/api/topics")).andExpect(status().isUnauthorized());
    Cookie s = login("student1@gapmap.test");
    mvc.perform(get("/api/dashboards/teacher").cookie(s)).andExpect(status().isForbidden());
    mvc.perform(
            post("/api/topics")
                .cookie(s)
                .header("Origin", origin)
                .contentType("application/json")
                .content("{\"name\":\"Bad\",\"prerequisiteIds\":[]}"))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/auth/logout").cookie(s).header("Origin", "https://evil.example"))
        .andExpect(status().isForbidden());
  }

  @Test
  void invalidAndExpiredCookiesDoNotBlockPublicAuthenticationEndpoints() throws Exception {
    Cookie invalid = new Cookie("gapmap_session", "tampered-token");
    var past = java.time.Instant.now().minusSeconds(3600);
    String expiredToken =
        jwtEncoder
            .encode(
                org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
                    org.springframework.security.oauth2.jwt.JwsHeader.with(
                            org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256)
                        .build(),
                    org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
                        .subject("1")
                        .issuedAt(past.minusSeconds(3600))
                        .expiresAt(past)
                        .claim("role", "STUDENT")
                        .claim("tv", 0)
                        .build()))
            .getTokenValue();
    Cookie expired = new Cookie("gapmap_session", expiredToken);

    mvc.perform(get("/api/auth/me").cookie(invalid)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/auth/me").cookie(expired)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/assessments").cookie(invalid)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/assessments").cookie(expired)).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/auth/login")
                .cookie(
                    invalid,
                    new Cookie(
                        "gapmap_session",
                        authService.token(users.findByEmail("student1@gapmap.test").orElseThrow())))
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        Map.of("email", "student1@gapmap.test", "password", "GapMap123!"))))
        .andExpect(status().isOk())
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Path=/api")))
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("HttpOnly")))
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("SameSite=Strict")))
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=28800")));
    mvc.perform(
            post("/api/auth/login")
                .cookie(expired)
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        Map.of("email", "student1@gapmap.test", "password", "GapMap123!"))))
        .andExpect(status().isOk());
    mvc.perform(post("/api/auth/logout").cookie(expired).header("Origin", origin))
        .andExpect(status().isNoContent())
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")))
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Path=/api")))
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("HttpOnly")))
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("SameSite=Strict")));
    mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
  }

  @Test
  void registrationAndLoginValidateCredentialsAndHashPasswords() throws Exception {
    mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    send("/api/auth/register", Map.<String, Object>of(), 400);
    send(
        "/api/auth/register",
        Map.of(
            "name", "Invalid",
            "email", "invalid-email",
            "password", "ValidPassword123",
            "role", "STUDENT"),
        400);
    send(
        "/api/auth/register",
        Map.of(
            "name", "Invalid",
            "email", "invalid-role-" + UUID.randomUUID() + "@test.com",
            "password", "ValidPassword123",
            "role", "ADMIN"),
        400);
    send(
        "/api/auth/register",
        Map.of(
            "name", "Invalid",
            "email", "short-password-" + UUID.randomUUID() + "@test.com",
            "password", "short",
            "role", "STUDENT"),
        400);

    String email = "auth-" + UUID.randomUUID() + "@test.com";
    mvc.perform(
            post("/api/auth/register")
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "Auth Test",
                            "email", email,
                            "password", "ValidPassword123",
                            "role", "STUDENT"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value(email));
    var stored = users.findByEmail(email).orElseThrow();
    assertNotEquals("ValidPassword123", stored.passwordHash);
    assertTrue(passwords.matches("ValidPassword123", stored.passwordHash));

    send("/api/auth/login", Map.<String, Object>of(), 400);
    send("/api/auth/login", Map.of("email", email), 400);
    send(
        "/api/auth/login",
        Map.of("email", email, "password", "IncorrectPassword123"),
        401);
    send(
        "/api/auth/login",
        Map.of(
            "email", "missing-" + UUID.randomUUID() + "@test.com",
            "password", "ValidPassword123"),
        401);
  }

  @Test
  void dashboardTeacherCannotDistinguishUnenrolledAccountsByReportStatus() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var outsider = registerSubmissionUser(Role.STUDENT);
    var otherTeacher = registerSubmissionUser(Role.TEACHER);
    long outsiderId = getJson("/api/auth/me", outsider).get("id").asLong();
    long teacherId = getJson("/api/auth/me", otherTeacher).get("id").asLong();
    String path = "/api/students/";
    var denied = assessmentRequest(get(path + outsiderId + "/report"), teacher, null, 403);
    var nonStudent = assessmentRequest(get(path + teacherId + "/report"), teacher, null, 403);
    var missing = assessmentRequest(get(path + Long.MAX_VALUE + "/report"), teacher, null, 403);
    assertEquals(denied, nonStudent);
    assertEquals(denied, missing);
  }

  @Test
  void dashboardMetricsMatchDedicatedMultiClassFixtures() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var otherTeacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    var unassessed = registerSubmissionUser(Role.STUDENT);
    var foreignStudent = registerSubmissionUser(Role.STUDENT);
    long primary = masteryClassroom(teacher, student, peer);
    long secondary = masteryClassroom(teacher, student, unassessed);
    long foreignClass = masteryClassroom(otherTeacher, student, foreignStudent);
    long a = assessmentTopic(teacher), b = assessmentTopic(teacher), c = assessmentTopic(teacher);
    long foreignTopic = assessmentTopic(otherTeacher);
    mh4Material(teacher, b, "Developing resource");
    mh4Material(teacher, c, "Practice resource");
    mh4Material(otherTeacher, foreignTopic, "Other teacher's resource");

    var quiz = masteryQuiz(teacher, primary, List.of(a, a, b, b, c, c));
    long id = quiz.get("id").asLong();
    long draft = mh4MiniQuiz(teacher, secondary, a, false).get("id").asLong();
    long published = mh4MiniQuiz(teacher, secondary, b, true).get("id").asLong();
    var foreignQuiz = masteryQuiz(otherTeacher, foreignClass, List.of(foreignTopic));
    long foreignId = foreignQuiz.get("id").asLong();
    var studentIdentity = getJson("/api/auth/me", student);
    long studentId = studentIdentity.get("id").asLong();
    long peerId = getJson("/api/auth/me", peer).get("id").asLong();
    long unassessedId = getJson("/api/auth/me", unassessed).get("id").asLong();
    long foreignStudentId = getJson("/api/auth/me", foreignStudent).get("id").asLong();
    assertEquals("TEACHER", getJson("/api/auth/me", teacher).get("role").asText());
    var ownClasses = getJson("/api/classes", teacher);
    assertEquals(Set.of(primary, secondary), dashboardIds(ownClasses, "id"));
    assertEquals(List.of(2, 2), java.util.stream.StreamSupport.stream(ownClasses.spliterator(), false)
        .map(row -> row.get("students").size()).toList());
    var studentClasses = getJson("/api/classes", student);
    assertEquals(Set.of(primary, secondary, foreignClass), dashboardIds(studentClasses, "id"));
    studentClasses.forEach(row -> {
      assertTrue(row.get("joinCode").isNull());
      assertTrue(row.get("students").isEmpty());
    });
    assertEquals(Set.of(id, published, foreignId), dashboardIds(getJson("/api/assessments", student), "id"));
    assertEquals(Set.of(id, draft, published), dashboardIds(getJson("/api/assessments", teacher), "id"));

    var first = submitMastery(student, quiz, i -> i == 2 || i >= 4, true);
    var peerAttempt = submitMastery(peer, quiz, i -> i >= 2, false);
    var foreign = submitMastery(student, foreignQuiz, i -> false, true);
    var before = getJson("/api/dashboards/teacher", teacher);
    assertDashboardTopic(before, a, 0, 2, 2, 1);
    assertDashboardTopic(before, b, 75, 2, 0, 1);
    assertDashboardTopic(before, c, 100, 2, 0, 0);
    // Retake choices score 2/2 in A, 1/2 in B and 0/2 in C. Retry the identical key.
    var retakeAnswers = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < 6; i++) {
      var q = quiz.get("questions").get(i);
      retakeAnswers.add(Map.of("questionId", q.get("id").asLong(),
          "optionId", q.get("options").get(i < 3 ? 0 : 1).get("id").asLong(),
          "confidence", "VERY_SURE"));
    }
    var payload = Map.of("assessmentId", id, "submissionKey", UUID.randomUUID().toString(),
        "answers", retakeAnswers);
    var retake = assessmentRequest(post("/api/attempts"), student, payload, 200);
    assertEquals(retake.get("id"), assessmentRequest(post("/api/attempts"), student, payload, 200).get("id"));
    assertEquals(3, jdbc.queryForObject("select count(*) from attempts where student_id = ?", Integer.class,
        studentId));
    var assessmentList = getJson("/api/assessments", student);
    assertEquals(retake.get("id"), assessmentList.get(0).at("/performance/attemptId"));
    assertEquals("DEVELOPING", assessmentList.get(0).at("/performance/masteryLevel").asText());
    assertTrue(assessmentList.get(1).get("performance").isNull());
    assertEquals(0.0, assessmentList.get(2).at("/performance/score").asDouble());
    assertEquals("NEEDS_PRACTICE", assessmentList.get(2).at("/performance/masteryLevel").asText());
    assertEquals(primary, retake.get("classRoomId").asLong());

    String studentPath = "/api/dashboards/student";
    String teacherPath = "/api/dashboards/teacher";
    var dashboard = getJson(studentPath, student);
    assertEquals(studentIdentity, dashboard.get("student"));
    assertEquals(dashboard, getJson("/api/progress", student));
    var history = dashboard.get("attempts");
    assertEquals(List.of(first.get("id"), foreign.get("id"), retake.get("id")),
        java.util.stream.StreamSupport.stream(history.spliterator(), false).map(row -> row.get("id")).toList());
    assertEquals(50.0, history.get(2).get("totalScore").asDouble());
    assertEquals(0.0, history.get(1).get("totalScore").asDouble());
    assertEquals(50.0, history.get(0).get("totalScore").asDouble());
    assertEquals(4, dashboard.get("mastery").size());
    assertDashboardMastery(dashboard, a, 100, "STRONG");
    assertDashboardMastery(dashboard, b, 50, "DEVELOPING");
    assertDashboardMastery(dashboard, c, 0, "NEEDS_PRACTICE");
    assertDashboardMastery(dashboard, foreignTopic, 0, "NEEDS_PRACTICE");
    assertEquals(Set.of(b, c, foreignTopic), dashboardIds(dashboard.get("gaps"), "topicId"));
    assertEquals(6, dashboard.get("gaps").size());
    assertEquals(6, dashboard.get("recommendations").size());
    var rec = dashboard.get("recommendations").get(0);
    String recPath = "/api/recommendations/" + rec.get("id").asLong();
    assessmentRequest(patch(recPath), peer, Map.of("done", true), 403);
    assessmentRequest(patch(recPath), student, Map.of("done", true), 200);
    var completed = getJson(studentPath, student);
    assertEquals(1L, java.util.stream.StreamSupport.stream(completed.get("recommendations").spliterator(), false)
        .filter(row -> "DONE".equals(row.get("status").asText())).count());
    assertEquals(6, completed.get("recommendations").size());

    var teacherView = getJson(teacherPath, teacher);
    assertEquals(Set.of(studentId, peerId, unassessedId), dashboardIds(teacherView.get("students"), "student/id"));
    assertEquals(3, teacherView.get("students").size());
    assertEquals(3, teacherView.get("assessmentCount").asInt());
    assertEquals(3, teacherView.get("topics").size());
    assertDashboardTopic(teacherView, a, 50, 2, 1, 0);
    assertDashboardTopic(teacherView, b, 75, 2, 0, 1);
    assertDashboardTopic(teacherView, c, 50, 2, 1, 1);
    assertEquals(75.0, teacherView.at("/topics/2/average").asDouble());
    var otherView = getJson(teacherPath, otherTeacher);
    assertEquals(Set.of(studentId, foreignStudentId), dashboardIds(otherView.get("students"), "student/id"));
    assertEquals(1, otherView.get("assessmentCount").asInt());
    assertDashboardTopic(otherView, foreignTopic, 0, 1, 1, 1);

    String reportPath = "/api/students/" + studentId + "/report";
    var report = getJson(reportPath, teacher);
    assertEquals(studentIdentity, report.get("student"));
    assertEquals(Set.of(first.get("id").asLong(), retake.get("id").asLong()),
        dashboardIds(report.get("attempts"), "id"));
    assertEquals(Set.of(a, b, c), dashboardIds(report.get("mastery"), "topicId"));
    assertEquals(Set.of(b, c), dashboardIds(report.get("gaps"), "topicId"));
    assertEquals(4, report.get("recommendations").size());
    assertEquals(Set.of(b, c), dashboardIds(report.get("recommendations"), "topicId"));
    assertEquals(report, dashboardStudentReport(teacherView, studentId));
    var otherReport = getJson(reportPath, otherTeacher);
    assertEquals(Set.of(foreign.get("id").asLong()), dashboardIds(otherReport.get("attempts"), "id"));
    assertEquals(Set.of(foreignTopic), dashboardIds(otherReport.get("mastery"), "topicId"));
    assertEquals(Set.of(foreignTopic), dashboardIds(otherReport.get("gaps"), "topicId"));
    assertEquals(Set.of(foreignTopic), dashboardIds(otherReport.get("recommendations"), "topicId"));
    assertEquals(1, getJson("/api/students/" + peerId + "/report", teacher).get("attempts").size());
    assertEquals(0, getJson("/api/students/" + unassessedId + "/report", teacher).get("mastery").size());
    assertEquals(peerAttempt.get("answers"), getJson("/api/results/" + peerAttempt.get("id").asLong(),
        teacher).get("answers"));
    for (String path : List.of(studentPath, teacherPath, reportPath, "/api/classes")) {
      assessmentRequest(get(path), null, null, 401);
    }
    assessmentRequest(get(teacherPath), student, null, 403);
    assessmentRequest(get(studentPath), teacher, null, 403);
    assessmentRequest(get("/api/progress"), teacher, null, 403);
    assessmentRequest(get(reportPath), peer, null, 403);
    assessmentRequest(get("/api/students/" + foreignStudentId + "/report"), teacher, null, 403);
    assessmentRequest(get("/api/assessments/" + foreignId), teacher, null, 403);
    assessmentRequest(get("/api/results/" + first.get("id").asLong()), otherTeacher, null, 403);
    for (var data : List.of(completed, teacherView, report, otherReport)) assertDashboardPrivateFields(data);

    assessmentRequest(delete("/api/assessments/" + id), teacher, null, 200);
    assertEquals(Set.of(published, foreignId), dashboardIds(getJson("/api/assessments", student), "id"));
    var after = getJson(teacherPath, teacher);
    assertEquals(2, after.get("assessmentCount").asInt());
    assertEquals(teacherView.get("topics"), after.get("topics"));
    assertEquals(Set.of(studentId, peerId, unassessedId), dashboardIds(after.get("students"), "student/id"));
    for (long enrolledId : List.of(studentId, peerId, unassessedId)) {
      assertEquals(dashboardStudentReport(teacherView, enrolledId),
          dashboardStudentReport(after, enrolledId));
    }
    assertEquals(completed, getJson(studentPath, student));
    assertEquals(report, getJson(reportPath, teacher));
  }

  @Test
  void dashboardEmptyAccountsHaveValidPayloads() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var emptyStudent = getJson("/api/dashboards/student", student);
    assertEquals(getJson("/api/auth/me", student), emptyStudent.get("student"));
    for (String field : List.of("attempts", "mastery", "gaps", "recommendations")) {
      assertTrue(emptyStudent.get(field).isArray() && emptyStudent.get(field).isEmpty());
    }
    assertTrue(getJson("/api/classes", student).isEmpty());
    assertTrue(getJson("/api/assessments", student).isEmpty());
    var emptyTeacher = getJson("/api/dashboards/teacher", teacher);
    assertTrue(emptyTeacher.get("students").isEmpty());
    assertTrue(emptyTeacher.get("topics").isEmpty());
    assertEquals(0, emptyTeacher.get("assessmentCount").asInt());
    assertTrue(getJson("/api/classes", teacher).isEmpty());
  }

  private static Set<Long> dashboardIds(JsonNode rows, String pointer) {
    var ids = new HashSet<Long>();
    rows.forEach(row -> ids.add(row.at("/" + pointer).asLong()));
    return ids;
  }

  private static JsonNode dashboardStudentReport(JsonNode dashboard, long studentId) {
    for (var report : dashboard.get("students")) {
      if (report.at("/student/id").asLong() == studentId) return report;
    }
    fail("Missing dashboard report for student " + studentId);
    return null;
  }

  private static void assertDashboardMastery(
      JsonNode dashboard, long topicId, double score, String level) {
    var topic = masteryTopic(dashboard.get("mastery"), topicId);
    assertEquals(score, topic.get("scorePercent").asDouble());
    assertEquals(level, topic.get("masteryLevel").asText());
  }

  private static void assertDashboardTopic(
      JsonNode dashboard, long topicId, double average, int assessed, int needsSupport,
      int misconceptions) {
    var topic = masteryTopic(dashboard.get("topics"), topicId);
    assertEquals(average, topic.get("average").asDouble());
    assertEquals(assessed, topic.get("assessed").asInt());
    assertEquals(needsSupport, topic.get("needsSupport").asInt());
    assertEquals(misconceptions, topic.get("misconceptions").asInt());
  }

  private static void assertDashboardPrivateFields(JsonNode node) {
    for (String field : List.of("password", "passwordHash", "jwt", "token", "tokenVersion",
        "resetToken", "demoResetLink", "submissionKey", "payloadHash", "joinCode")) {
      assertNull(node.findValue(field), "Unexpected private field: " + field);
    }
  }

  @Test
  void seedAndDashboardAreReady() throws Exception {
    JsonNode t = getJson("/api/dashboards/teacher", login("teacher@gapmap.test"));
    assertTrue(t.get("students").size() >= 10);
    assertEquals(6, t.get("topics").size());
    assertEquals(7, t.get("assessmentCount").asInt());
    JsonNode s = getJson("/api/dashboards/student", login("student2@gapmap.test"));
    assertTrue(s.get("attempts").size() >= 3);
    assertEquals(6, s.get("mastery").size());
  }

  @Test
  void completeSubmissionIsAtomicIdempotentAndPrivate() throws Exception {
    Cookie s = login("student3@gapmap.test"), teacher = login("teacher@gapmap.test");
    JsonNode quizzes = getJson("/api/assessments", s);
    long aid = quizzes.get(0).get("id").asLong();
    JsonNode quiz = getJson("/api/assessments/" + aid, s),
        key = getJson("/api/assessments/" + aid, teacher);
    List<Map<String, Object>> answers = new ArrayList<>();
    for (JsonNode q : key.get("questions")) {
      long oid = 0;
      for (JsonNode o : q.get("options"))
        if (o.get("correct").asBoolean()) oid = o.get("id").asLong();
      answers.add(
          Map.of("questionId", q.get("id").asLong(), "optionId", oid, "confidence", "VERY_SURE"));
    }
    assertTrue(quiz.get("questions").get(0).get("options").get(0).get("correct").isNull());
    assertTrue(quiz.get("questions").get(0).get("explanation").isNull());
    String payload =
        json.writeValueAsString(
            Map.of(
                "submissionKey",
                UUID.randomUUID().toString(),
                "assessmentId",
                aid,
                "answers",
                answers));
    long before = attempts.count();
    String response =
        mvc.perform(
                post("/api/attempts")
                    .cookie(s)
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(payload))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode result = json.readTree(response);
    assertEquals(100, result.get("totalScore").asDouble());
    assertEquals(before + 1, attempts.count());
    String retry =
        mvc.perform(
                post("/api/attempts")
                    .cookie(s)
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(payload))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertEquals(result.get("id"), json.readTree(retry).get("id"));
    assertEquals(before + 1, attempts.count());
    mvc.perform(
            get("/api/results/" + result.get("id").asLong()).cookie(login("student4@gapmap.test")))
        .andExpect(status().isForbidden());
  }

  @Test
  void submissionRejectsNullAnswerEntries() throws Exception {
    var quiz = submissionFixture();
    var payload = quiz.payload(3);
    var answers = new ArrayList<>(quiz.answers(3));
    answers.set(1, null);
    payload.put("answers", answers);
    assertRejectedSubmission(quiz.student(), payload, 400);
  }

  @Test
  void submissionRejectsNumericConfidenceRatings() throws Exception {
    var quiz = submissionFixture();
    for (Object invalid : List.of(0, "0")) {
      var payload = quiz.payload(3);
      var answers = quiz.answers(3);
      answers.get(0).put("confidence", invalid);
      payload.put("answers", answers);
      assertRejectedSubmission(quiz.student(), payload, 400);
    }
  }

  @Test
  void submissionRecordsAllCorrectAllIncorrectAndMixedAnswers() throws Exception {
    var fixture = submissionFixture();
    long studentId = getJson("/api/auth/me", fixture.student()).get("id").asLong();
    for (int correct : List.of(3, 0, 1)) {
      var payload = fixture.payload(correct);
      var expectedAnswers = fixture.answers(correct);
      var submittedAnswers = fixture.answers(correct);
      // The request cannot decide the score or mark an answer as correct.
      payload.put("totalScore", -10);
      for (int i = 0; i < submittedAnswers.size(); i++) {
        submittedAnswers.get(i).put("correct", i >= correct);
      }
      payload.put("answers", submittedAnswers);

      Instant before = Instant.now();
      var result = assessmentRequest(post("/api/attempts"), fixture.student(), payload, 200);
      Instant after = Instant.now();
      long id = result.get("id").asLong();
      double expectedScore = 100.0 * correct / 3;
      var saved = getJson("/api/results/" + id, fixture.student());
      assertEquals(saved, getJson("/api/attempts/" + id, fixture.student()));
      assertEquals(expectedScore, result.get("totalScore").asDouble(), 0.000001);
      assertEquals(result.get("answers"), saved.get("answers"));
      assertEquals(result.get("totalScore"), saved.get("totalScore"));
      assertEquals(3, saved.get("answers").size());
      var attempt = jdbc.queryForMap(
          "select assessment_id, student_id, submitted_at, total_score from attempts where id = ?", id);
      assertEquals(fixture.id(), ((Number) attempt.get("assessment_id")).longValue());
      assertEquals(studentId, ((Number) attempt.get("student_id")).longValue());
      assertEquals(expectedScore, ((Number) attempt.get("total_score")).doubleValue(), 0.000001);
      Instant storedAt = jdbcInstant(attempt.get("submitted_at"));
      assertFalse(storedAt.isBefore(before.minusMillis(1)));
      assertFalse(storedAt.isAfter(after.plusMillis(1)));
      assertEquals(storedAt, Instant.parse(saved.get("submittedAt").asText()));
      var responses = jdbc.queryForList(
          "select question_id, selected_option_id, correct, confidence_level from responses "
              + "where attempt_id = ? order by question_id", id);
      assertEquals(3, responses.size());
      for (int i = 0; i < responses.size(); i++) {
        var row = responses.get(i);
        var expected = expectedAnswers.get(i);
        var answer = saved.get("answers").get(i);
        assertEquals(expected.get("questionId"), row.get("question_id"));
        assertEquals(expected.get("optionId"), row.get("selected_option_id"));
        assertEquals(i < correct, row.get("correct"));
        assertEquals(expected.get("confidence"), row.get("confidence_level"));
        assertEquals(((Number) expected.get("questionId")).longValue(), answer.get("questionId").asLong());
        assertEquals(expected.get("confidence"), answer.get("confidence").asText());
        assertEquals(i < correct, answer.get("correct").asBoolean());
        assertEquals(i < correct ? "First" : "Second", answer.get("selected").asText());
        assertEquals("First", answer.get("correctAnswer").asText());
      }
    }
  }

  @Test
  void submissionRejectsInvalidAnswersWithoutWritingPartialRecords() throws Exception {
    var fixture = submissionFixture();
    for (String field : List.of("submissionKey", "assessmentId", "answers")) {
      var payload = fixture.payload(3);
      payload.remove(field);
      assertRejectedSubmission(fixture.student(), payload, 400);
    }
    var payload = fixture.payload(3);
    payload.put("answers", List.of());
    assertRejectedSubmission(fixture.student(), payload, 400);
    var answers = fixture.answers(3);
    payload.put("answers", answers.subList(0, 2));
    assertRejectedSubmission(fixture.student(), payload, 400);
    answers.set(2, answers.get(0));
    payload.put("answers", answers);
    assertRejectedSubmission(fixture.student(), payload, 400);

    var other = submissionFixture();
    payload.put("answers", other.answers(3));
    assertRejectedSubmission(fixture.student(), payload, 400);
    for (String field : List.of("questionId", "optionId", "confidence")) {
      answers = fixture.answers(3);
      answers.get(2).remove(field);
      payload.put("answers", answers);
      assertRejectedSubmission(fixture.student(), payload, 400);
    }
    for (String field : List.of("questionId", "optionId")) {
      answers = fixture.answers(3);
      answers.get(2).put(field, Long.MAX_VALUE);
      payload.put("answers", answers);
      assertRejectedSubmission(fixture.student(), payload, 400);
    }
    answers = fixture.answers(3);
    answers.get(2).put("optionId", answers.get(0).get("optionId"));
    payload.put("answers", answers);
    assertRejectedSubmission(fixture.student(), payload, 400);
    answers = fixture.answers(3);
    answers.get(2).put("confidence", "UNKNOWN");
    payload.put("answers", answers);
    assertRejectedSubmission(fixture.student(), payload, 400);
    payload = fixture.payload(3);
    payload.put("assessmentId", Long.MAX_VALUE);
    assertRejectedSubmission(fixture.student(), payload, 404);
  }

  @Test
  void submissionRetriesRetakesAndResultOwnershipFollowTheExistingContract() throws Exception {
    var fixture = submissionFixture();
    var student = fixture.student();
    var teacher = fixture.assessment().teacher();
    var outsider = registerSubmissionUser(Role.STUDENT);
    var otherTeacher = registerSubmissionUser(Role.TEACHER);
    var payload = fixture.payload(3);
    assertRejectedSubmission(null, payload, 401);
    assertRejectedSubmission(teacher, payload, 403);
    assertRejectedSubmission(outsider, payload, 403);
    String assessmentPath = "/api/assessments/" + fixture.id();
    assessmentRequest(get(assessmentPath), outsider, null, 403);
    var studentQuiz = getJson(assessmentPath, student);
    assertEquals(3, studentQuiz.get("questions").size());
    studentQuiz.get("questions").forEach(question -> {
      assertTrue(question.get("explanation").isNull());
      question.get("options").forEach(option -> {
        assertFalse(option.get("text").asText().isBlank());
        assertTrue(option.get("correct").isNull());
      });
    });

    var draft = assessmentRequest(post("/api/assessments"), teacher, fixture.assessment().payload(), 200);
    assertRejectedSubmission(student, new SubmissionFixture(fixture.assessment(), student, draft).payload(1), 400);

    long attemptsBefore = attempts.count();
    Long responsesBefore = jdbc.queryForObject("select count(*) from responses", Long.class);
    var first = assessmentRequest(post("/api/attempts"), student, payload, 200);
    long id = first.get("id").asLong();
    assertEquals(id, assessmentRequest(post("/api/attempts"), student, payload, 200).get("id").asLong());
    var reordered = fixture.answers(3);
    Collections.reverse(reordered);
    payload.put("answers", reordered);
    assertEquals(id, assessmentRequest(post("/api/attempts"), student, payload, 200).get("id").asLong());
    assertEquals(attemptsBefore + 1, attempts.count());
    assertEquals(responsesBefore + 3, jdbc.queryForObject("select count(*) from responses", Long.class));
    payload.put("answers", fixture.answers(0));
    assertRejectedSubmission(student, payload, 400);
    var retake = assessmentRequest(post("/api/attempts"), student, fixture.payload(3), 200);
    assertNotEquals(id, retake.get("id").asLong());
    assertEquals(attemptsBefore + 2, attempts.count());
    assertEquals(responsesBefore + 6, jdbc.queryForObject("select count(*) from responses", Long.class));

    String resultPath = "/api/results/" + id;
    var persisted = getJson(resultPath, student);
    assertEquals(persisted, getJson(resultPath, teacher));
    assessmentRequest(post("/api/classes/join"), outsider,
        Map.of("code", fixture.assessment().classroom().get("joinCode").asText()), 200);
    assessmentRequest(get(resultPath), outsider, null, 403);
    assessmentRequest(get("/api/attempts/" + id), otherTeacher, null, 403);
    assessmentRequest(get(resultPath), null, null, 401);
    assessmentRequest(delete(assessmentPath), teacher, null, 200);
    assessmentRequest(get(assessmentPath), student, null, 400);
    assertRejectedSubmission(student, fixture.payload(3), 400);
    assertEquals(persisted, getJson(resultPath, student));
    payload.put("answers", fixture.answers(3));
    assertEquals(id, assessmentRequest(post("/api/attempts"), student, payload, 200).get("id").asLong());
    assertEquals(attemptsBefore + 2, attempts.count());
    assertEquals(responsesBefore + 6, jdbc.queryForObject("select count(*) from responses", Long.class));
  }

  private record SubmissionFixture(AssessmentFixture assessment, Cookie student, JsonNode quiz) {
    long id() {
      return quiz.get("id").asLong();
    }

    List<Map<String, Object>> answers(int correctCount) {
      var answers = new ArrayList<Map<String, Object>>();
      for (int i = 0; i < quiz.get("questions").size(); i++) {
        var question = quiz.at("/questions/" + i);
        int option = i < correctCount ? 0 : 1;
        answers.add(new HashMap<>(Map.of(
            "questionId", question.get("id").asLong(),
            "optionId", question.at("/options/" + option + "/id").asLong(),
            "confidence", ConfidenceLevel.values()[i].name())));
      }
      return answers;
    }

    Map<String, Object> payload(int correctCount) {
      return new HashMap<>(Map.of("assessmentId", id(),
          "submissionKey", UUID.randomUUID().toString(), "answers", answers(correctCount)));
    }
  }

  private SubmissionFixture submissionFixture() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var classroom = assessmentRequest(post("/api/classes"), teacher, Map.of("name", "MH2 class"), 200);
    var fixture = new AssessmentFixture(teacher, classroom, assessmentTopic(teacher));
    var student = registerSubmissionUser(Role.STUDENT);
    assessmentRequest(post("/api/classes/join"), student,
        Map.of("code", fixture.classroom().get("joinCode").asText()), 200);
    var payload = fixture.payload();
    payload.put("published", true);
    payload.put("miniQuiz", false);
    payload.remove("topicId");
    long anotherTopic = assessmentTopic(fixture.teacher());
    payload.put("questions", List.of(
        assessmentQuestion(fixture.topicId(), "EASY"),
        assessmentQuestion(anotherTopic, "MEDIUM"),
        assessmentQuestion(anotherTopic, "HARD")));
    var quiz = assessmentRequest(post("/api/assessments"), fixture.teacher(), payload, 200);
    return new SubmissionFixture(fixture, student, quiz);
  }

  private Cookie registerSubmissionUser(Role role) throws Exception {
    var registration = new HashMap<>(Map.of(
        "name", "MH2 " + role, "email", UUID.randomUUID() + "@test.com",
        "password", "GapMap123!", "role", role.name()));
    if (role == Role.TEACHER) registration.put("teacherCode", "TEST-TEACHER");
    return cookieOf(mvc.perform(post("/api/auth/register").header("Origin", origin)
            .contentType("application/json").content(json.writeValueAsString(registration)))
        .andExpect(status().isOk()).andReturn());
  }

  private void assertRejectedSubmission(Cookie caller, Object payload, int status) throws Exception {
    long attemptCount = attempts.count();
    Long responseCount = jdbc.queryForObject("select count(*) from responses", Long.class);
    assessmentRequest(post("/api/attempts"), caller, payload, status);
    assertEquals(attemptCount, attempts.count());
    assertEquals(responseCount, jdbc.queryForObject("select count(*) from responses", Long.class));
  }

  @Test
  void masteryThresholdsMatchIndependentlyCalculatedBoundaryScores() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long classroom = masteryClassroom(teacher, student);
    long topic = assessmentTopic(teacher);
    var quizzes = new HashMap<Integer, JsonNode>();
    for (int count : List.of(96, 99, 100)) {
      quizzes.put(count, masteryQuiz(teacher, classroom, Collections.nCopies(count, topic)));
    }
    // Closest representable scores on either side of each threshold with at most 100 questions.
    for (var expected : List.of(
        new MasteryCase(99, 49, 49.494949494949, "NEEDS_PRACTICE"),
        new MasteryCase(100, 50, 50.0, "DEVELOPING"),
        new MasteryCase(99, 50, 50.505050505051, "DEVELOPING"),
        new MasteryCase(99, 79, 79.797979797980, "DEVELOPING"),
        new MasteryCase(100, 80, 80.0, "STRONG"),
        new MasteryCase(96, 77, 80.208333333333, "STRONG"))) {
      var quiz = quizzes.get(expected.total());
      var result = submitMastery(student, quiz, i -> i < expected.correct(), false);
      assertEquals(1, result.get("topics").size());
      assertMastery(result, topic, expected);
      assertEquals(expected.percent(), result.get("totalScore").asDouble(), 1e-9);
    }
  }

  @Test
  void masterySnapshotsAndLatestReportsStayScopedAcrossRetakesAndArchive() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var otherTeacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    long classroom = masteryClassroom(teacher, student, peer);
    long foreignClassroom = masteryClassroom(otherTeacher, student);
    long a = assessmentTopic(teacher), b = assessmentTopic(teacher), c = assessmentTopic(teacher);
    long unused = assessmentTopic(teacher), foreignTopic = assessmentTopic(otherTeacher);
    var quiz = masteryQuiz(teacher, classroom, List.of(a, b, b, c, c, c));
    var foreignQuiz = masteryQuiz(otherTeacher, foreignClassroom, List.of(foreignTopic));
    var first = submitMastery(student, quiz, i -> i == 0 || i == 3 || i == 4, false);
    assertMastery(first, a, new MasteryCase(1, 1, 100, "STRONG"));
    assertMastery(first, b, new MasteryCase(2, 0, 0, "NEEDS_PRACTICE"));
    assertMastery(first, c, new MasteryCase(3, 2, 66.666666666667, "DEVELOPING"));
    assertEquals(50, first.get("totalScore").asDouble());
    assertEquals(3, first.get("topics").size());
    assertTrue(masteryTopic(first.get("topics"), unused).isMissingNode());

    var confidenceRetake = submitMastery(student, quiz, i -> i == 0 || i == 3 || i == 4, true);
    assertEquals(first.get("topics"), confidenceRetake.get("topics"));
    assertFalse(first.at("/answers/1/misconception").asBoolean());
    assertTrue(confidenceRetake.at("/answers/1/misconception").asBoolean());
    assertMastery(confidenceRetake, a, new MasteryCase(1, 1, 100, "STRONG"));
    assertMastery(confidenceRetake, b, new MasteryCase(2, 0, 0, "NEEDS_PRACTICE"));
    assertMastery(confidenceRetake, c, new MasteryCase(3, 2, 66.666666666667, "DEVELOPING"));

    var updated = submitMastery(student, quiz, i -> i >= 1 && i <= 3, false);
    assertMastery(updated, a, new MasteryCase(1, 0, 0, "NEEDS_PRACTICE"));
    assertMastery(updated, b, new MasteryCase(2, 2, 100, "STRONG"));
    assertMastery(updated, c, new MasteryCase(3, 1, 33.333333333333, "NEEDS_PRACTICE"));
    assertEquals(50, updated.get("totalScore").asDouble());
    var peerAttempt = submitMastery(peer, quiz, i -> true, false);
    assertMastery(peerAttempt, a, new MasteryCase(1, 1, 100, "STRONG"));
    assertMastery(peerAttempt, b, new MasteryCase(2, 2, 100, "STRONG"));
    assertMastery(peerAttempt, c, new MasteryCase(3, 3, 100, "STRONG"));
    var foreign = submitMastery(student, foreignQuiz, i -> true, false);
    assertMastery(foreign, foreignTopic, new MasteryCase(1, 1, 100, "STRONG"));

    String firstPath = "/api/results/" + first.get("id").asLong();
    assertEquals(first.get("topics"), getJson(firstPath, student).get("topics"));
    assertEquals(first.get("topics"), getJson(firstPath, teacher).get("topics"));
    assessmentRequest(get(firstPath), peer, null, 403);
    assessmentRequest(get(firstPath), otherTeacher, null, 403);
    assessmentRequest(get(firstPath), null, null, 401);
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    String reportPath = "/api/students/" + studentId + "/report";
    var teacherReport = getJson(reportPath, teacher);
    assertEquals(3, teacherReport.get("attempts").size());
    assertEquals(3, teacherReport.get("mastery").size());
    assertEquals(0, masteryTopic(teacherReport.get("mastery"), a).get("scorePercent").asDouble());
    assertTrue(masteryTopic(teacherReport.get("mastery"), foreignTopic).isMissingNode());
    assertEquals(1, getJson(reportPath, otherTeacher).get("mastery").size());
    assessmentRequest(get(reportPath), peer, null, 403);
    var unenrolledTeacher = registerSubmissionUser(Role.TEACHER);
    assessmentRequest(get(reportPath), unenrolledTeacher, null, 403);
    var progress = getJson("/api/progress", student);
    assertEquals(4, progress.get("attempts").size());
    assertEquals(4, progress.get("mastery").size());
    for (long topic : List.of(a, b, c)) {
      assertEquals(masteryTopic(updated.get("topics"), topic), masteryTopic(progress.get("mastery"), topic));
    }
    assertEquals(100, masteryTopic(getJson("/api/progress", peer).get("mastery"), a)
        .get("scorePercent").asDouble());
    var classTopic = masteryTopic(getJson("/api/dashboards/teacher", teacher).get("topics"), a);
    assertEquals(50, classTopic.get("average").asDouble());
    assertEquals(2, classTopic.get("assessed").asInt());
    assessmentRequest(delete("/api/assessments/" + quiz.get("id").asLong()), teacher, null, 200);
    assertEquals(progress, getJson("/api/progress", student));
    assertEquals(first.get("topics"), getJson(firstPath, student).get("topics"));
  }

  private record MasteryCase(int total, int correct, double percent, String level) {}

  private long masteryClassroom(Cookie teacher, Cookie... students) throws Exception {
    var classroom = assessmentRequest(post("/api/classes"), teacher, Map.of("name", "MH3 class"), 200);
    for (var student : students) {
      assessmentRequest(post("/api/classes/join"), student,
          Map.of("code", classroom.get("joinCode").asText()), 200);
    }
    return classroom.get("id").asLong();
  }

  private JsonNode masteryQuiz(Cookie teacher, long classroom, List<Long> topics) throws Exception {
    var questions = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < topics.size(); i++) {
      questions.add(assessmentQuestion(topics.get(i), Difficulty.values()[i % 3].name()));
    }
    return assessmentRequest(post("/api/assessments"), teacher, Map.of(
        "title", "MH3 scoring", "classRoomId", classroom, "published", true, "questions", questions), 200);
  }

  private JsonNode submitMastery(
      Cookie student, JsonNode quiz, java.util.function.IntPredicate correct, boolean verySure)
      throws Exception {
    var answers = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < quiz.get("questions").size(); i++) {
      var q = quiz.get("questions").get(i);
      answers.add(Map.of(
          "questionId", q.get("id").asLong(),
          "optionId", q.get("options").get(correct.test(i) ? 0 : 1).get("id").asLong(),
          "confidence", verySure ? "VERY_SURE" : i % 2 == 0 ? "FAIRLY_SURE" : "NOT_SURE",
          "correct", !correct.test(i)));
    }
    var result = assessmentRequest(post("/api/attempts"), student, Map.of(
        "assessmentId", quiz.get("id").asLong(), "submissionKey", UUID.randomUUID().toString(),
        "answers", answers, "totalScore", -1, "topics", List.of()), 200);
    long id = result.get("id").asLong();
    assertEquals(result.get("topics"), getJson("/api/attempts/" + id, student).get("topics"));
    return result;
  }

  private void assertMastery(JsonNode attempt, long topicId, MasteryCase expected) {
    long id = attempt.get("id").asLong();
    var topic = masteryTopic(attempt.get("topics"), topicId);
    assertEquals(expected.percent(), topic.get("scorePercent").asDouble(), 1e-9);
    assertEquals(expected.level(), topic.get("masteryLevel").asText());
    var stored = jdbc.queryForMap(
        "select score_percent, mastery_level from topic_results where attempt_id = ? and topic_id = ?",
        id, topicId);
    assertEquals(expected.percent(), ((Number) stored.get("score_percent")).doubleValue(), 1e-9);
    assertEquals(expected.level(), stored.get("mastery_level"));
    var counts = jdbc.queryForMap(
        "select count(*) as total_count, sum(case when r.correct then 1 else 0 end) as correct_count, "
            + "sum(case when r.correct then 0 else 1 end) as incorrect_count from responses r "
            + "join questions q on q.id = r.question_id where r.attempt_id = ? and q.topic_id = ?",
        id, topicId);
    assertEquals(expected.total(), ((Number) counts.get("total_count")).intValue());
    assertEquals(expected.correct(), ((Number) counts.get("correct_count")).intValue());
    assertEquals(expected.total() - expected.correct(), ((Number) counts.get("incorrect_count")).intValue());
  }

  private static JsonNode masteryTopic(JsonNode topics, long topicId) {
    for (var topic : topics) {
      if (topic.get("topicId").asLong() == topicId) return topic;
    }
    return tools.jackson.databind.node.MissingNode.getInstance();
  }

  @Test
  void malformedSubmissionDoesNotPersistAttempt() throws Exception {
    Cookie s = login("student5@gapmap.test");
    long before = attempts.count();
    mvc.perform(
            post("/api/attempts")
                .cookie(s)
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    "{\"assessmentId\":1,\"submissionKey\":\"invalid-one\",\"answers\":[{\"questionId\":1,\"optionId\":999999,\"confidence\":\"VERY_SURE\"}]}"))
        .andExpect(status().isBadRequest());
    assertEquals(before, attempts.count());
  }

  @Test
  void prerequisiteCycleRejectedAndOwnershipChecked() throws Exception {
    Cookie t = login("teacher@gapmap.test");
    JsonNode list = getJson("/api/topics", t);
    long first = list.get(0).get("id").asLong(), last = list.get(5).get("id").asLong();
    mvc.perform(
            put("/api/topics/" + first)
                .cookie(t)
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name",
                            "Variables",
                            "description",
                            "Foundations",
                            "prerequisiteIds",
                            List.of(last)))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void registrationDoesNotAllowTeacherWithoutInvitation() throws Exception {
    mvc.perform(
            post("/api/auth/register")
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    "{\"name\":\"Test\",\"email\":\"invalid-teacher@test.com\",\"password\":\"LongPassword123\",\"role\":\"TEACHER\",\"teacherCode\":\"wrong\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void teacherCrudAndNewStudentEnrollmentWork() throws Exception {
    Cookie teacher = login("teacher@gapmap.test");
    String code = UUID.randomUUID().toString();
    JsonNode topic =
        json.readTree(
            mvc.perform(
                    post("/api/topics")
                        .cookie(teacher)
                        .header("Origin", origin)
                        .contentType("application/json")
                        .content(
                            json.writeValueAsString(
                                Map.of(
                                    "name",
                                    "Test topic " + code,
                                    "description",
                                    "Test",
                                    "prerequisiteIds",
                                    List.of()))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    long tid = topic.get("id").asLong();
    JsonNode cl =
        json.readTree(
            mvc.perform(
                    post("/api/classes")
                        .cookie(teacher)
                        .header("Origin", origin)
                        .contentType("application/json")
                        .content("{\"name\":\"Integration class\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    var registration =
        mvc.perform(
                post("/api/auth/register")
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "name",
                                "New Student",
                                "email",
                                code + "@test.com",
                                "password",
                                "GapMap123!",
                                "role",
                                "STUDENT"))))
            .andExpect(status().isOk())
            .andReturn();
    String c = registration.getResponse().getHeader("Set-Cookie");
    Cookie student = new Cookie("gapmap_session", c.split(";", 2)[0].split("=", 2)[1]);
    mvc.perform(
            post("/api/classes/join")
                .cookie(student)
                .header("Origin", origin)
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", cl.get("joinCode").asText()))))
        .andExpect(status().isOk());
    Map<String, Object> payload = new HashMap<>();
    payload.put("title", "Mini assessment");
    payload.put("classRoomId", cl.get("id").asLong());
    payload.put("miniQuiz", true);
    payload.put("topicId", tid);
    payload.put("published", true);
    payload.put(
        "questions",
        List.of(
            Map.of(
                "topicId",
                tid,
                "difficulty",
                "EASY",
                "text",
                "Two plus two?",
                "explanation",
                "2 + 2 = 4",
                "options",
                List.of(
                    Map.of("text", "4", "correct", true), Map.of("text", "5", "correct", false)))));
    JsonNode quiz =
        json.readTree(
            mvc.perform(
                    post("/api/assessments")
                        .cookie(teacher)
                        .header("Origin", origin)
                        .contentType("application/json")
                        .content(json.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    long aid = quiz.get("id").asLong();
    payload.put("title", "Updated mini assessment");
    mvc.perform(
            put("/api/assessments/" + aid)
                .cookie(teacher)
                .header("Origin", origin)
                .contentType("application/json")
                .content(json.writeValueAsString(payload)))
        .andExpect(status().isOk());
    JsonNode updated = getJson("/api/assessments/" + aid, student);
    assertEquals("Updated mini assessment", updated.get("title").asText());
    mvc.perform(delete("/api/assessments/" + aid).cookie(teacher).header("Origin", origin))
        .andExpect(status().isOk());
    mvc.perform(get("/api/assessments/" + aid).cookie(student)).andExpect(status().isNotFound());
    mvc.perform(delete("/api/topics/" + tid).cookie(teacher).header("Origin", origin))
        .andExpect(status().isOk());
  }

  @Test
  void assessmentRejectsNullQuestions() throws Exception {
    var fixture = assessmentFixture();
    var payload = fixture.payload();
    payload.put("questions", Collections.singletonList(null));
    int before = getJson("/api/assessments", fixture.teacher()).size();
    assessmentRequest(post("/api/assessments"), fixture.teacher(), payload, 400);
    assertEquals(before, getJson("/api/assessments", fixture.teacher()).size());
  }

  @Test
  void assessmentRejectsNullOptions() throws Exception {
    var fixture = assessmentFixture();
    var payload = fixture.payload();
    var question = assessmentQuestion(fixture.topicId(), "EASY");
    question.put("options", Arrays.asList(Map.of("text", "Correct", "correct", true), null));
    payload.put("questions", List.of(question));
    assessmentRequest(post("/api/assessments"), fixture.teacher(), payload, 400);
  }

  @Test
  void assessmentRejectsNumericDifficulty() throws Exception {
    var fixture = assessmentFixture();
    var payload = fixture.payload();
    payload.put("questions", List.of(assessmentQuestion(fixture.topicId(), 0)));
    assessmentRequest(post("/api/assessments"), fixture.teacher(), payload, 400);
    payload.put("questions", List.of(assessmentQuestion(fixture.topicId(), "0")));
    assessmentRequest(post("/api/assessments"), fixture.teacher(), payload, 400);
  }

  @Test
  void assessmentDraftPublishUnpublishAndDeletePreserveExpectedVisibility() throws Exception {
    var fixture = assessmentFixture();
    var teacher = fixture.teacher();
    var student = login("student1@gapmap.test");
    var outsider = login("student2@gapmap.test");
    assessmentRequest(post("/api/classes/join"), student,
        Map.of("code", fixture.classroom().get("joinCode").asText()), 200);
    var payload = fixture.payload();
    var created = assessmentRequest(post("/api/assessments"), teacher, payload, 200);
    long id = created.get("id").asLong();
    String path = "/api/assessments/" + id;
    assertEquals(created, getJson(path, teacher));
    assertTrue(assessmentListed(teacher, id));
    assertFalse(assessmentListed(student, id));
    assessmentRequest(get(path), student, null, 400);
    assessmentRequest(get(path + "/questions"), student, null, 400);

    long newTopic = assessmentTopic(teacher);
    var revisedQuestion = assessmentQuestion(newTopic, "HARD");
    revisedQuestion.put("text", "Updated question");
    payload.put("title", "Updated assessment");
    payload.put("topicId", newTopic);
    payload.put("questions", List.of(revisedQuestion));
    payload.put("published", true);
    var revised = assessmentRequest(put(path), teacher, payload, 200);
    assertEquals(revised, getJson(path, teacher));
    assertTrue(revised.get("published").asBoolean());
    assertEquals(fixture.classroom().get("id"), revised.get("classRoomId"));
    assertEquals(newTopic, revised.get("topicId").asLong());
    assertEquals(1, revised.get("questionCount").asInt());
    var question = revised.at("/questions/0");
    assertEquals(newTopic, question.get("topicId").asLong());
    assertFalse(question.get("topic").asText().isBlank());
    assertEquals("HARD", question.get("difficulty").asText());
    assertEquals("Updated question", question.get("text").asText());
    assertEquals("The first option is correct.", question.get("explanation").asText());
    assertEquals("First", question.at("/options/0/text").asText());
    assertEquals("Second", question.at("/options/1/text").asText());
    assertTrue(question.at("/options/0/correct").asBoolean());
    assertFalse(question.at("/options/1/correct").asBoolean());
    assertEquals(0, jdbc.queryForObject("select count(*) from questions where id = ?", Integer.class,
        created.at("/questions/0/id").asLong()));
    assertEquals(0, jdbc.queryForObject(
        "select count(*) from question_options where id = ?", Integer.class,
        created.at("/questions/0/options/0/id").asLong()));
    assertTrue(assessmentListed(student, id));
    assertFalse(assessmentListed(outsider, id));
    assessmentRequest(get(path), outsider, null, 403);
    assessmentRequest(get(path + "/questions"), outsider, null, 403);
    var studentView = getJson(path, student);
    assertEquals("Updated assessment", studentView.get("title").asText());
    assertEquals(studentView.get("questions"), getJson(path + "/questions", student));
    var studentQuestion = studentView.at("/questions/0");
    assertEquals("First", studentQuestion.at("/options/0/text").asText());
    assertTrue(studentQuestion.get("explanation").isNull());
    studentQuestion.get("options").forEach(option -> assertTrue(option.get("correct").isNull()));

    payload.put("published", false);
    assessmentRequest(put(path), teacher, payload, 200);
    assertFalse(assessmentListed(student, id));
    assessmentRequest(get(path), student, null, 400);
    assessmentRequest(delete(path), teacher, null, 200);
    assertFalse(assessmentListed(teacher, id));
    assessmentRequest(get(path), teacher, null, 404);
  }

  @Test
  void assessmentValidationRejectsInvalidEditsWithoutPartialChanges() throws Exception {
    var fixture = assessmentFixture();
    var teacher = fixture.teacher();
    var original = assessmentRequest(post("/api/assessments"), teacher, fixture.payload(), 200);
    String path = "/api/assessments/" + original.get("id").asLong();
    var payload = fixture.payload();
    payload.put("published", true);
    payload.put("title", " ");
    assessmentRequest(put(path), teacher, payload, 400);
    payload.remove("classRoomId");
    payload.put("title", "Should never be saved");
    assessmentRequest(put(path), teacher, payload, 400);
    payload.put("classRoomId", fixture.classroom().get("id").asLong());
    payload.put("questions", List.of());
    assessmentRequest(put(path), teacher, payload, 400);
    payload.put("questions", List.of(assessmentQuestion(fixture.topicId(), "EXPERT")));
    assessmentRequest(put(path), teacher, payload, 400);
    var missingDifficulty = assessmentQuestion(fixture.topicId(), "MEDIUM");
    missingDifficulty.remove("difficulty");
    payload.put("questions", List.of(missingDifficulty));
    assessmentRequest(put(path), teacher, payload, 400);
    var incomplete = assessmentQuestion(fixture.topicId(), "MEDIUM");
    incomplete.remove("explanation");
    payload.put("questions", List.of(incomplete));
    assessmentRequest(put(path), teacher, payload, 400);
    incomplete.put("explanation", "Explanation");
    incomplete.put("options", List.of(Map.of("text", "Only option", "correct", true)));
    assessmentRequest(put(path), teacher, payload, 400);
    payload.remove("topicId");
    payload.put("questions", List.of(assessmentQuestion(fixture.topicId(), "EASY")));
    assessmentRequest(put(path), teacher, payload, 400);
    payload.put("topicId", fixture.topicId());
    payload.put("questions", List.of(assessmentQuestion(assessmentTopic(teacher), "MEDIUM")));
    assessmentRequest(put(path), teacher, payload, 400);
    payload.put("questions", List.of(assessmentQuestion(Long.MAX_VALUE, "EASY")));
    assessmentRequest(put(path), teacher, payload, 404);
    var invalid = assessmentQuestion(fixture.topicId(), "MEDIUM");
    for (boolean correct : List.of(false, true)) {
      invalid.put("options", List.of(Map.of("text", "A", "correct", correct),
          Map.of("text", "B", "correct", correct)));
      payload.put("questions", List.of(assessmentQuestion(fixture.topicId(), "EASY"), invalid));
      assessmentRequest(put(path), teacher, payload, 400);
    }
    assertEquals(original, getJson(path, teacher));
  }

  @Test
  void assessmentAuthorizationAndArchiveProtectHistoricalResults() throws Exception {
    var fixture = assessmentFixture();
    var teacher = fixture.teacher();
    var student = login("student3@gapmap.test");
    var registration = mvc.perform(post("/api/auth/register").header("Origin", origin)
            .contentType("application/json").content(json.writeValueAsString(Map.of(
                "name", "MH1 Other Teacher", "email", UUID.randomUUID() + "@test.com",
                "password", "GapMap123!", "role", "TEACHER", "teacherCode", "TEST-TEACHER"))))
        .andExpect(status().isOk()).andReturn();
    var other = cookieOf(registration);
    var otherClass = assessmentRequest(post("/api/classes"), other, Map.of("name", "Other class"), 200);
    var foreignPayload = fixture.payload();
    foreignPayload.put("classRoomId", otherClass.get("id").asLong());
    assessmentRequest(post("/api/assessments"), teacher, foreignPayload, 403);
    foreignPayload.put("classRoomId", fixture.classroom().get("id").asLong());
    foreignPayload.put("questions", List.of(assessmentQuestion(assessmentTopic(other), "EASY")));
    assessmentRequest(post("/api/assessments"), teacher, foreignPayload, 403);

    assessmentRequest(post("/api/classes/join"), student,
        Map.of("code", fixture.classroom().get("joinCode").asText()), 200);
    var payload = fixture.payload();
    payload.put("published", true);
    var created = assessmentRequest(post("/api/assessments"), teacher, payload, 200);
    long id = created.get("id").asLong();
    String path = "/api/assessments/" + id;
    assessmentRequest(get("/api/assessments"), null, null, 401);
    for (Cookie caller : Arrays.asList(null, student)) {
      int expected = caller == null ? 401 : 403;
      assessmentRequest(post("/api/assessments"), caller, payload, expected);
      assessmentRequest(put(path), caller, payload, expected);
      assessmentRequest(delete(path), caller, null, expected);
    }
    payload.put("classRoomId", otherClass.get("id").asLong());
    assertFalse(assessmentListed(other, id));
    assessmentRequest(get(path), other, null, 403);
    assessmentRequest(put(path), other, payload, 403);
    assessmentRequest(delete(path), other, null, 403);
    payload.put("classRoomId", fixture.classroom().get("id").asLong());

    var answers = List.of(Map.of("questionId", created.at("/questions/0/id").asLong(),
        "optionId", created.at("/questions/0/options/0/id").asLong(), "confidence", "VERY_SURE"));
    var result = assessmentRequest(post("/api/attempts"), student,
        Map.of("assessmentId", id, "submissionKey", UUID.randomUUID().toString(), "answers", answers), 200);
    assertEquals(100.0, result.get("totalScore").asDouble());
    String resultPath = "/api/results/" + result.get("id").asLong();
    var persistedResult = getJson(resultPath, student);
    assertEquals(result.get("answers"), persistedResult.get("answers"));
    assertEquals(result.get("totalScore"), persistedResult.get("totalScore"));
    var locked = getJson(path, teacher);
    assertTrue(locked.get("locked").asBoolean());
    payload.put("title", "Would corrupt historical results");
    assessmentRequest(put(path), teacher, payload, 400);
    assertEquals(locked, getJson(path, teacher));
    assessmentRequest(delete(path), teacher, null, 200);
    assertFalse(assessmentListed(student, id));
    assertFalse(assessmentListed(teacher, id));
    assessmentRequest(get(path), student, null, 400);
    assessmentRequest(get(path), teacher, null, 400);
    assessmentRequest(post("/api/attempts"), student,
        Map.of("assessmentId", id, "submissionKey", UUID.randomUUID().toString(), "answers", answers), 400);
    assertEquals(Boolean.TRUE, jdbc.queryForObject(
        "select archived from assessments where id = ?", Boolean.class, id));
    assertEquals(Boolean.FALSE, jdbc.queryForObject(
        "select published from assessments where id = ?", Boolean.class, id));
    assertEquals(persistedResult, getJson(resultPath, student));
  }

  @Test
  void assessmentListPreservesSummaryFieldsAndVisibilityAcrossClassrooms() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var otherTeacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    assertTrue(getJson("/api/assessments", student).isEmpty());
    assertTrue(getJson("/api/assessments", otherTeacher).isEmpty());

    long firstRoom = masteryClassroom(teacher, student);
    long secondRoom = masteryClassroom(teacher, student);
    long privateRoom = masteryClassroom(teacher, peer);
    long otherRoom = masteryClassroom(otherTeacher, student);
    long firstTopic = assessmentTopic(teacher);
    long secondTopic = assessmentTopic(teacher);
    long otherTopic = assessmentTopic(otherTeacher);

    var first = createListAssessment(teacher, firstRoom, firstTopic, true, 1);
    var second = createListAssessment(teacher, secondRoom, secondTopic, true, 2);
    var draft = createListAssessment(teacher, firstRoom, firstTopic, false, 1);
    var hidden = createListAssessment(teacher, privateRoom, firstTopic, true, 1);
    var foreign = createListAssessment(otherTeacher, otherRoom, otherTopic, true, 1);
    var archived = createListAssessment(teacher, firstRoom, firstTopic, true, 1);

    long firstId = first.get("id").asLong();
    long secondId = second.get("id").asLong();
    jdbc.update("update assessments set archived = true where id = ?", archived.get("id").asLong());
    jdbc.update("update assessments set topic_id = null where id = ?", secondId);
    long peerId = getJson("/api/auth/me", peer).get("id").asLong();
    jdbc.update("""
        insert into attempts
          (total_score, assessment_id, student_id, submitted_at, payload_hash, submission_key)
        values (0, ?, ?, current_timestamp, ?, ?)
        """, firstId, peerId, "0".repeat(64), UUID.randomUUID().toString());

    var studentRows = getJson("/api/assessments", student);
    var teacherRows = getJson("/api/assessments", teacher);
    assertEquals(json.valueToTree(List.of(
        studentListSummary(first, true, false, 1),
        studentListSummary(second, false, true, 2),
        studentListSummary(foreign, false, false, 1))), studentRows);
    assertEquals(json.valueToTree(List.of(
        listSummary(hidden, false, false, 1),
        listSummary(draft, false, false, 1),
        listSummary(second, false, true, 2),
        listSummary(first, true, false, 1))), teacherRows);

    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    jdbc.update("update users set token_version = coalesce(token_version, 0) + 1 where id = ?", studentId);
    mvc.perform(get("/api/assessments").cookie(student)).andExpect(status().isUnauthorized());
  }

  private JsonNode createListAssessment(
      Cookie teacher, long room, long topic, boolean published, int questions) throws Exception {
    return assessmentRequest(post("/api/assessments"), teacher, Map.of(
        "title", "Assessment list fixture", "classRoomId", room, "topicId", topic,
        "miniQuiz", true, "published", published,
        "questions", Collections.nCopies(questions, assessmentQuestion(topic, "EASY"))), 200);
  }

  private JsonNode studentListSummary(JsonNode detail, boolean locked, boolean nullTopic, int questionCount) {
    var summary = (tools.jackson.databind.node.ObjectNode) listSummary(detail, locked, nullTopic, questionCount);
    var question = detail.at("/questions/0");
    var covered = summary.withArray("dependencies").addObject();
    covered.set("topicId", question.get("topicId"));
    covered.put("topic", question.get("topic").asText());
    covered.putNull("prerequisiteId");
    covered.putNull("prerequisite");
    covered.putNull("prerequisiteMastery");
    return summary;
  }

  private JsonNode listSummary(JsonNode detail, boolean locked, boolean nullTopic, int questionCount) {
    var summary = (tools.jackson.databind.node.ObjectNode) detail.deepCopy();
    summary.putArray("questions");
    summary.put("locked", locked);
    summary.put("questionCount", questionCount);
    if (nullTopic) summary.putNull("topicId");
    return summary;
  }

  @Test
  void identityAndAssessmentListUseBoundedSelectsForBothRoles() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long teacherId = getJson("/api/auth/me", teacher).get("id").asLong();
    long firstRoom = masteryClassroom(teacher, student);
    long secondRoom = masteryClassroom(teacher, student);
    long firstTopic = assessmentTopic(teacher);
    long secondTopic = assessmentTopic(teacher);
    var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("org.hibernate.SQL");
    var previousLevel = logger.getLevel();
    var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
    try {
      for (var caller : List.of(student, teacher)) {
        appender.list.clear();
        assertTrue(getJson("/api/auth/me", caller).get("id").isIntegralNumber());
        assertEquals(1, selectCount(appender.list), "Profile SELECT count");
      }
      int inserted = 0;
      for (int size : List.of(7, 25, 100)) {
        while (inserted < size) {
          boolean first = inserted++ % 2 == 0;
          jdbc.update("""
              insert into assessments
                (title, class_room_id, created_by_id, topic_id, mini_quiz, published, archived, version)
              values (?, ?, ?, ?, false, true, false, 0)
              """, "Assessment " + inserted, first ? firstRoom : secondRoom, teacherId,
              first ? firstTopic : secondTopic);
        }
        for (var caller : List.of(student, teacher)) {
          appender.list.clear();
          assertEquals(size, getJson("/api/assessments", caller).size());
          assertEquals(2, selectCount(appender.list), "SELECT count with " + size + " assessments");
        }
      }
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previousLevel);
      appender.stop();
    }
  }

  @Test
  void teacherDashboardBatchesAcrossDuplicateEnrollmentsAndTiedAttemptTimes() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    String path = "/api/dashboards/teacher";
    var empty = json.readTree("{\"students\":[],\"topics\":[],\"assessmentCount\":0}");
    assertEquals(empty, getJson(path, teacher));
    masteryClassroom(teacher);
    assertEquals(empty, getJson(path, teacher));
    long room = masteryClassroom(teacher, student);
    long firstTopic = assessmentTopic(teacher);
    long secondTopic = assessmentTopic(teacher);
    var quiz = masteryQuiz(teacher, room, List.of(firstTopic, secondTopic));
    var first = submitMastery(student, quiz, i -> false, false);
    var last = submitMastery(student, quiz, i -> true, false);
    jdbc.update("update attempts set submitted_at = (select submitted_at from attempts where id = ?) where id = ?",
        first.get("id").asLong(), last.get("id").asLong());
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    String reportPath = "/api/students/" + studentId + "/report";
    var report = getJson(reportPath, teacher);
    assertEquals(List.of(first.get("id"), last.get("id")),
        List.of(report.at("/attempts/0/id"), report.at("/attempts/1/id")));
    assertDashboardMastery(report, firstTopic, 100, "STRONG");
    assertDashboardMastery(report, secondTopic, 100, "STRONG");
    assertEquals(report, getJson(path, teacher).at("/students/0"));

    var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("org.hibernate.SQL");
    var previousLevel = logger.getLevel();
    var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
    try {
      assertEquals(1, getJson(path, teacher).get("students").size());
      assertEquals(9, selectCount(appender.list));
      masteryClassroom(teacher, student, peer);
      for (int i = 0; i < 3; i++) submitMastery(student, quiz, answer -> false, false);
      appender.list.clear();
      var expanded = getJson(path, teacher);
      assertEquals(2, expanded.get("students").size());
      assertEquals(5, expanded.at("/students/0/attempts").size());
      assertTrue(expanded.at("/students/1/attempts").isEmpty());
      assertEquals(9, selectCount(appender.list));
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previousLevel);
      appender.stop();
    }
    long teacherId = getJson("/api/auth/me", teacher).get("id").asLong();
    jdbc.update("update users set role = 'STUDENT' where id = ?", teacherId);
    mvc.perform(get(path).cookie(teacher)).andExpect(status().isUnauthorized());
  }

  @Test
  void concurrentTeacherDashboardsKeepAuthorizedRostersSeparate() throws Exception {
    var firstTeacher = registerSubmissionUser(Role.TEACHER);
    var secondTeacher = registerSubmissionUser(Role.TEACHER);
    var firstStudent = registerSubmissionUser(Role.STUDENT);
    var secondStudent = registerSubmissionUser(Role.STUDENT);
    masteryClassroom(firstTeacher, firstStudent);
    masteryClassroom(secondTeacher, secondStudent);
    var firstId = getJson("/api/auth/me", firstStudent).get("id");
    var secondId = getJson("/api/auth/me", secondStudent).get("id");
    var barrier = new java.util.concurrent.CyclicBarrier(2);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> {
        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
        return getJson("/api/dashboards/teacher", firstTeacher);
      });
      var second = pool.submit(() -> {
        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
        return getJson("/api/dashboards/teacher", secondTeacher);
      });
      var firstResult = first.get(20, java.util.concurrent.TimeUnit.SECONDS).get("students");
      var secondResult = second.get(20, java.util.concurrent.TimeUnit.SECONDS).get("students");
      assertEquals(1, firstResult.size());
      assertEquals(1, secondResult.size());
      assertEquals(firstId, firstResult.at("/0/student/id"));
      assertEquals(secondId, secondResult.at("/0/student/id"));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void studentDashboardUsesBoundedSelectsAcrossAttemptHistoryAndTiedTimestamps() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var otherTeacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long room = masteryClassroom(teacher, student);
    long otherRoom = masteryClassroom(otherTeacher, student);
    long root = assessmentTopic(teacher);
    long child = assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "Student Bench Child " + UUID.randomUUID(), "prerequisiteIds", List.of(root)),
        200).get("id").asLong();
    long foreignTopic = assessmentTopic(otherTeacher);
    mh4Material(teacher, root, "Root lesson");
    mh4Material(teacher, child, "Child lesson");
    mh4Material(otherTeacher, foreignTopic, "Foreign lesson");
    var archivedMaterial = mh4Material(teacher, child, "Archived lesson").get("id").asLong();
    assessmentRequest(delete("/api/materials/" + archivedMaterial), teacher, null, 200);

    var quiz = masteryQuiz(teacher, room, List.of(root, root, child, child));
    var mini = mh4MiniQuiz(teacher, room, child, true);
    var foreignQuiz = masteryQuiz(otherTeacher, otherRoom, List.of(foreignTopic));
    var archivedQuiz = masteryQuiz(teacher, room, List.of(root));

    String studentPath = "/api/dashboards/student";
    var emptyHolder = new JsonNode[1];
    assertEquals(5, measureSelects(() -> emptyHolder[0] = getJson(studentPath, student)));
    var empty = emptyHolder[0];
    assertEquals(getJson("/api/progress", student), empty);
    assertTrue(empty.get("attempts").isEmpty());
    assertTrue(empty.get("mastery").isEmpty());
    assertTrue(empty.get("gaps").isEmpty());
    assertTrue(empty.get("recommendations").isEmpty());

    var archivedAttempt = submitMastery(student, archivedQuiz, i -> false, true);
    assessmentRequest(delete("/api/assessments/" + archivedQuiz.get("id").asLong()), teacher, null, 200);
    var first = submitMastery(student, quiz, i -> false, true);
    var second = submitMastery(student, mini, i -> true, false);
    var foreign = submitMastery(student, foreignQuiz, i -> false, true);
    // Tie second attempt timestamp to first; higher attempt id (second) must win child mastery.
    jdbc.update("update attempts set submitted_at = (select submitted_at from attempts where id = ?) where id = ?",
        first.get("id").asLong(), second.get("id").asLong());
    var refreshed = assessmentRequest(post("/api/recommendations/refresh"), student, null, 200);
    assertFalse(refreshed.isEmpty());
    assessmentRequest(patch("/api/recommendations/" + refreshed.get(0).get("id").asLong()),
        student, Map.of("done", true), 200);

    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    String reportPath = "/api/students/" + studentId + "/report";
    var reportHolder = new JsonNode[1];
    assertEquals(7, measureSelects(() -> reportHolder[0] = getJson(studentPath, student)));
    var report = reportHolder[0];
    assertEquals(report, getJson("/api/progress", student));
    assertEquals(List.of(archivedAttempt.get("id"), first.get("id"), second.get("id"), foreign.get("id")),
        java.util.stream.StreamSupport.stream(report.get("attempts").spliterator(), false)
            .map(a -> a.get("id")).toList());
    assertDashboardMastery(report, root, 0, "NEEDS_PRACTICE");
    assertDashboardMastery(report, child, 100, "STRONG");
    assertDashboardMastery(report, foreignTopic, 0, "NEEDS_PRACTICE");
    assertEquals(2, measureSelects(() -> assertEquals(report.get("gaps"), getJson("/api/gaps", student))));
    assertEquals(2, measureSelects(() ->
        assertEquals(report.get("recommendations"), getJson("/api/recommendations", student))));
    assertEquals(1L, java.util.stream.StreamSupport.stream(report.get("recommendations").spliterator(), false)
        .filter(r -> "DONE".equals(r.get("status").asText())).count());
    assertDashboardPrivateFields(report);

    var teacherHolder = new JsonNode[1];
    assertEquals(9, measureSelects(() -> teacherHolder[0] = getJson(reportPath, teacher)));
    assertEquals(3, teacherHolder[0].get("attempts").size());
    assertEquals(Set.of(root, child), dashboardIds(teacherHolder[0].get("mastery"), "topicId"));

    for (int i = 0; i < 11; i++) {
      submitMastery(student, quiz, idx -> idx % 2 == 0, i % 2 == 0);
    }
    assertEquals(7, measureSelects(() -> reportHolder[0] = getJson(studentPath, student)));
    assertEquals(15, reportHolder[0].get("attempts").size());
    assertEquals(9, measureSelects(() -> teacherHolder[0] = getJson(reportPath, teacher)));
    assertEquals(14, teacherHolder[0].get("attempts").size());
  }

  @Test
  void focusedReadsPreserveFiltersOrderingAndConstantQueriesAcrossAttemptHistory() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    long room = masteryClassroom(teacher, student);
    long topic = assessmentTopic(teacher);
    var quiz = masteryQuiz(teacher, room, List.of(topic));
    long quizId = quiz.get("id").asLong();
    long material = mh4Material(teacher, topic, "Active guide").get("id").asLong();
    long archived = mh4Material(teacher, topic, "Archived guide").get("id").asLong();
    assessmentRequest(delete("/api/materials/" + archived), teacher, null, 200);
    var empty = json.readTree("[]");
    assertFocusedSections(student, empty, empty);

    var attempt = submitMastery(student, quiz, i -> false, true);
    long attemptId = attempt.get("id").asLong();
    var generated = getJson("/api/dashboards/student", student);
    var gaps = generated.get("gaps");
    assertEquals(2, gaps.size());
    long activeGap = gaps.get(0).get("id").asLong();
    long otherGap = gaps.get(1).get("id").asLong();
    jdbc.update("update learning_gaps set status = 'RESOLVED' where id = ?", otherGap);
    jdbc.update("delete from recommendations where student_id = ?", studentId);
    insertFocusedRecommendation(studentId, activeGap, material, 2, "DONE", "First tied priority");
    insertFocusedRecommendation(studentId, activeGap, material, 1, "PENDING", "Highest priority");
    insertFocusedRecommendation(studentId, activeGap, material, 2, null, "Second tied priority");
    insertFocusedRecommendation(studentId, activeGap, material, 0, "RESOLVED", "Resolved path");
    insertFocusedRecommendation(studentId, otherGap, material, 0, "PENDING", "Resolved gap");
    insertFocusedRecommendation(studentId, activeGap, archived, 0, "PENDING", "Archived guide");

    int previous = 1;
    for (int count : List.of(1, 5, 10, 25, 100)) {
      for (int i = previous; i < count; i++) {
        jdbc.update("""
            insert into attempts (assessment_id, student_id, submitted_at, submission_key,
                                  payload_hash, total_score)
            values (?, ?, current_timestamp, ?, ?, 0)
            """, quizId, studentId, "focused-" + i, "0".repeat(64));
      }
      previous = count;
      var dashboard = getJson("/api/dashboards/student", student);
      assertEquals(count, dashboard.get("attempts").size());
      var visibleGaps = dashboard.get("gaps");
      var visiblePaths = dashboard.get("recommendations");
      assertEquals(1, visibleGaps.size());
      assertEquals(activeGap, visibleGaps.at("/0/id").asLong());
      assertEquals(attemptId, visibleGaps.at("/0/attemptId").asLong());
      assertEquals(3, visiblePaths.size());
      assertEquals("Highest priority", visiblePaths.at("/0/explanation").asText());
      assertEquals("First tied priority", visiblePaths.at("/1/explanation").asText());
      assertEquals("DONE", visiblePaths.at("/1/status").asText());
      assertEquals("Second tied priority", visiblePaths.at("/2/explanation").asText());
      assertTrue(visiblePaths.at("/2/status").isNull());
      assertFocusedSections(student, visibleGaps, visiblePaths);
    }
  }

  private void assertFocusedSections(Cookie student, JsonNode gaps, JsonNode paths) throws Exception {
    assertEquals(2, measureSelects(() -> assertEquals(gaps, getJson("/api/gaps", student))));
    assertEquals(2, measureSelects(() -> assertEquals(paths, getJson("/api/recommendations", student))));
  }

  private void insertFocusedRecommendation(
      long student, long gap, long material, int priority, String state, String explanation) {
    jdbc.update("""
        insert into recommendations (student_id, gap_id, material_id, order_index, status, explanation)
        values (?, ?, ?, ?, ?, ?)
        """, student, gap, material, priority, state, explanation);
  }

  @Test
  void concurrentStudentDashboardsKeepReportsAndIdentitiesIsolated() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var firstStudent = registerSubmissionUser(Role.STUDENT);
    var secondStudent = registerSubmissionUser(Role.STUDENT);
    long room = masteryClassroom(teacher, firstStudent, secondStudent);
    long topic = assessmentTopic(teacher);
    mh4Material(teacher, topic, "Shared topic guide");
    var quiz = masteryQuiz(teacher, room, List.of(topic, topic));
    submitMastery(firstStudent, quiz, i -> true, false);
    submitMastery(secondStudent, quiz, i -> false, true);
    var firstId = getJson("/api/auth/me", firstStudent).get("id");
    var secondId = getJson("/api/auth/me", secondStudent).get("id");

    var barrier = new java.util.concurrent.CyclicBarrier(2);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var firstTask = pool.submit(() -> {
        for (int round = 0; round < 5; round++) {
          barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
          var report = getJson("/api/dashboards/student", firstStudent);
          assertEquals(firstId, report.at("/student/id"));
          assertEquals(1, report.get("attempts").size());
          assertEquals(100.0, report.at("/mastery/0/scorePercent").asDouble());
          assertTrue(report.get("gaps").isEmpty());
          assertEquals(report.get("gaps"), getJson("/api/gaps", firstStudent));
          assertEquals(report.get("recommendations"), getJson("/api/recommendations", firstStudent));
          assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext()
              .getAuthentication());
        }
        return null;
      });
      var secondTask = pool.submit(() -> {
        for (int round = 0; round < 5; round++) {
          barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
          var report = getJson("/api/dashboards/student", secondStudent);
          assertEquals(secondId, report.at("/student/id"));
          assertEquals(1, report.get("attempts").size());
          assertEquals(0.0, report.at("/mastery/0/scorePercent").asDouble());
          assertEquals(2, report.get("gaps").size());
          assertFalse(report.get("recommendations").isEmpty());
          assertEquals(report.get("gaps"), getJson("/api/gaps", secondStudent));
          assertEquals(report.get("recommendations"), getJson("/api/recommendations", secondStudent));
          assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext()
              .getAuthentication());
        }
        return null;
      });
      firstTask.get(20, java.util.concurrent.TimeUnit.SECONDS);
      secondTask.get(20, java.util.concurrent.TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void studentDashboardEnforcesAuthTokensAndDatabaseRoleSemantics() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    String token = student.getValue();
    int sigStart = token.lastIndexOf('.') + 1;
    var tampered = new Cookie(student.getName(),
        token.substring(0, sigStart) + (token.charAt(sigStart) == 'A' ? 'B' : 'A')
            + token.substring(sigStart + 1));
    var past = Instant.now().minusSeconds(3600);
    var expired = new Cookie(student.getName(), jwtEncoder.encode(
        org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
            org.springframework.security.oauth2.jwt.JwsHeader.with(
                org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(),
            org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
                .subject(String.valueOf(studentId))
                .issuedAt(past.minusSeconds(3600))
                .expiresAt(past)
                .claim("role", "STUDENT")
                .claim("tv", 0)
                .build())).getTokenValue());

    for (String path : List.of("/api/dashboards/student", "/api/progress", "/api/gaps", "/api/recommendations")) {
      mvc.perform(get(path)).andExpect(status().isUnauthorized());
      mvc.perform(get(path).cookie(tampered)).andExpect(status().isUnauthorized());
      mvc.perform(get(path).cookie(expired)).andExpect(status().isUnauthorized());
      mvc.perform(get(path).cookie(teacher)).andExpect(status().isForbidden());
    }

    jdbc.update("update users set token_version = coalesce(token_version, 0) + 1 where id = ?", studentId);
    mvc.perform(get("/api/dashboards/student").cookie(student)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/progress").cookie(student)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/gaps").cookie(student)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/recommendations").cookie(student)).andExpect(status().isUnauthorized());

    var roleChanged = registerSubmissionUser(Role.STUDENT);
    long changedId = getJson("/api/auth/me", roleChanged).get("id").asLong();
    jdbc.update("update users set role = 'TEACHER' where id = ?", changedId);
    mvc.perform(get("/api/dashboards/student").cookie(roleChanged)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/progress").cookie(roleChanged)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/gaps").cookie(roleChanged)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/recommendations").cookie(roleChanged)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/dashboards/teacher").cookie(roleChanged)).andExpect(status().isUnauthorized());
    var refreshedSession = new Cookie(roleChanged.getName(),
        authService.token(users.findById(changedId).orElseThrow()));
    mvc.perform(get("/api/dashboards/teacher").cookie(refreshedSession)).andExpect(status().isOk());
    mvc.perform(get("/api/dashboards/student").cookie(refreshedSession)).andExpect(status().isForbidden());
  }

  private long measureSelects(ThrowingRunnable action) throws Exception {
    return measureSqlSelects(action, true);
  }

  private long measureSelectsDuringWrite(ThrowingRunnable action) throws Exception {
    return measureSqlSelects(action, false);
  }

  private long measureSqlSelects(ThrowingRunnable action, boolean readOnly) throws Exception {
    var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("org.hibernate.SQL");
    var previousLevel = logger.getLevel();
    var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
    try {
      action.run();
      long selects = selectCount(appender.list);
      if (readOnly) {
        assertEquals(selects, appender.list.size(), "Measured reads must execute only SELECT statements");
      }
      return selects;
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previousLevel);
      appender.stop();
    }
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  private static long selectCount(List<ch.qos.logback.classic.spi.ILoggingEvent> events) {
    return events.stream()
        .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
        .filter(sql -> sql.stripLeading().toLowerCase(Locale.ROOT).startsWith("select "))
        .count();
  }

  @Test
  void roleMismatchInvalidatesOutdatedJwtUntilUserReauthenticates() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    long room = masteryClassroom(teacher);
    createListAssessment(teacher, room, assessmentTopic(teacher), false, 1);
    var profile = getJson("/api/auth/me", teacher);
    assertEquals("TEACHER", profile.get("role").asText());
    assertEquals(1, getJson("/api/assessments", teacher).size());

    long teacherId = profile.get("id").asLong();
    jdbc.update("update users set role = ? where id = ?", "STUDENT", teacherId);
    mvc.perform(get("/api/auth/me").cookie(teacher)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/assessments").cookie(teacher)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/dashboards/student").cookie(teacher)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/dashboards/teacher").cookie(teacher)).andExpect(status().isUnauthorized());

    var reauthenticated = new Cookie(teacher.getName(),
        authService.token(users.findById(teacherId).orElseThrow()));
    assertEquals("STUDENT", getJson("/api/auth/me", reauthenticated).get("role").asText());
    assertTrue(getJson("/api/assessments", reauthenticated).isEmpty());
    mvc.perform(get("/api/dashboards/student").cookie(reauthenticated)).andExpect(status().isOk());
    mvc.perform(get("/api/dashboards/teacher").cookie(reauthenticated)).andExpect(status().isForbidden());
  }

  @Test
  void roleDowngradeAndPromotionPreventUnauthorizedReadsAndMutations() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var enrolledStudent = registerSubmissionUser(Role.STUDENT);
    long teacherId = getJson("/api/auth/me", teacher).get("id").asLong();
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    long enrolledId = getJson("/api/auth/me", enrolledStudent).get("id").asLong();
    long room = masteryClassroom(teacher, enrolledStudent);
    long topic = assessmentTopic(teacher);
    var quiz = masteryQuiz(teacher, room, List.of(topic));
    long quizId = quiz.get("id").asLong();
    String joinCode = getJson("/api/classes", teacher).get(0).get("joinCode").asText();

    long classCountBefore = jdbc.queryForObject("select count(*) from class_rooms", Long.class);
    long topicCountBefore = jdbc.queryForObject("select count(*) from topics", Long.class);
    long assessmentCountBefore = jdbc.queryForObject("select count(*) from assessments", Long.class);
    long materialCountBefore = jdbc.queryForObject("select count(*) from learning_materials", Long.class);
    long enrollmentCountBefore = jdbc.queryForObject("select count(*) from enrollments", Long.class);
    long attemptCountBefore = attempts.count();

    // Downgrade teacher -> STUDENT: stale TEACHER JWT must fail all teacher reads & mutations with 401.
    jdbc.update("update users set role = 'STUDENT' where id = ?", teacherId);
    for (String path : List.of("/api/dashboards/teacher", "/api/students/" + enrolledId + "/report")) {
      mvc.perform(get(path).cookie(teacher)).andExpect(status().isUnauthorized());
    }
    assessmentRequest(post("/api/classes"), teacher, Map.of("name", "Blocked class"), 401);
    assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "Blocked topic", "prerequisiteIds", List.of()), 401);
    assessmentRequest(put("/api/topics/" + topic), teacher,
        Map.of("name", "Blocked edit", "prerequisiteIds", List.of()), 401);
    assessmentRequest(post("/api/assessments"), teacher, Map.of(
        "title", "Blocked quiz", "classRoomId", room, "miniQuiz", true, "topicId", topic,
        "published", true, "questions", List.of(assessmentQuestion(topic, "EASY"))), 401);
    assessmentRequest(delete("/api/assessments/" + quizId), teacher, null, 401);
    assessmentRequest(post("/api/materials"), teacher,
        Map.of("topicId", topic, "title", "Blocked", "type", "LESSON", "urlOrContent", "Notes"), 401);

    // Promote student -> TEACHER: stale STUDENT JWT must not access student or teacher endpoints.
    jdbc.update("update users set role = 'TEACHER' where id = ?", studentId);
    for (String path : List.of("/api/dashboards/student", "/api/progress", "/api/dashboards/teacher")) {
      mvc.perform(get(path).cookie(student)).andExpect(status().isUnauthorized());
    }
    assessmentRequest(post("/api/classes/join"), student, Map.of("code", joinCode), 401);
    assessmentRequest(post("/api/classes"), student, Map.of("name", "Blocked promotion class"), 401);
    assessmentRequest(post("/api/topics"), student,
        Map.of("name", "Blocked promotion topic", "prerequisiteIds", List.of()), 401);
    assessmentRequest(post("/api/attempts"), student, Map.of(
        "assessmentId", quizId, "submissionKey", UUID.randomUUID().toString(),
        "answers", List.of(Map.of(
            "questionId", quiz.at("/questions/0/id").asLong(),
            "optionId", quiz.at("/questions/0/options/0/id").asLong(),
            "confidence", "VERY_SURE"))), 401);

    assertEquals(classCountBefore, jdbc.queryForObject("select count(*) from class_rooms", Long.class));
    assertEquals(topicCountBefore, jdbc.queryForObject("select count(*) from topics", Long.class));
    assertEquals(assessmentCountBefore, jdbc.queryForObject("select count(*) from assessments", Long.class));
    assertEquals(materialCountBefore, jdbc.queryForObject("select count(*) from learning_materials", Long.class));
    assertEquals(enrollmentCountBefore, jdbc.queryForObject("select count(*) from enrollments", Long.class));
    assertEquals(attemptCountBefore, attempts.count());

    // Re-authenticating grants only the new database role's permissions.
    var promotedSession = new Cookie(student.getName(),
        authService.token(users.findById(studentId).orElseThrow()));
    mvc.perform(get("/api/dashboards/teacher").cookie(promotedSession)).andExpect(status().isOk());
    mvc.perform(get("/api/dashboards/student").cookie(promotedSession)).andExpect(status().isForbidden());
    assessmentRequest(post("/api/classes"), promotedSession, Map.of("name", "Promoted Teacher Class"), 200);
    assessmentRequest(post("/api/classes/join"), promotedSession, Map.of("code", joinCode), 403);

    var downgradedSession = new Cookie(teacher.getName(),
        authService.token(users.findById(teacherId).orElseThrow()));
    mvc.perform(get("/api/dashboards/student").cookie(downgradedSession)).andExpect(status().isOk());
    mvc.perform(get("/api/dashboards/teacher").cookie(downgradedSession)).andExpect(status().isForbidden());
    assessmentRequest(post("/api/classes"), downgradedSession, Map.of("name", "Still Forbidden"), 403);
  }

  @Test
  void missingMalformedAndUnknownRoleClaimsAreRejectedBeforeControllers() throws Exception {
    var student = registerSubmissionUser(Role.STUDENT);
    var teacher = registerSubmissionUser(Role.TEACHER);
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    long teacherId = getJson("/api/auth/me", teacher).get("id").asLong();
    Instant now = Instant.now();

    var invalidRoleTokens = new ArrayList<Cookie>();
    for (Object badRole : Arrays.asList(null, "", "ADMIN", "student", "TEACHER", 123, List.of("STUDENT"))) {
      var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
          .subject(String.valueOf(studentId))
          .issuedAt(now)
          .expiresAt(now.plusSeconds(3600))
          .claim("tv", 0);
      if (badRole != null) {
        claims.claim("role", badRole);
      }
      String jwt = jwtEncoder.encode(
          org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
              org.springframework.security.oauth2.jwt.JwsHeader.with(
                  org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(),
              claims.build())).getTokenValue();
      invalidRoleTokens.add(new Cookie(student.getName(), jwt));
    }
    String mismatchedTeacher = jwtEncoder.encode(
        org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
            org.springframework.security.oauth2.jwt.JwsHeader.with(
                org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(),
            org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
                .subject(String.valueOf(teacherId))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(3600))
                .claim("role", "STUDENT")
                .claim("tv", 0)
                .build())).getTokenValue();
    invalidRoleTokens.add(new Cookie(teacher.getName(), mismatchedTeacher));

    for (String invalidClaim : List.of("expiration", "missingVersion", "overflowedVersion",
        "fractionalVersion", "stringVersion")) {
      var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
          .subject(String.valueOf(studentId)).issuedAt(now).claim("role", "STUDENT");
      if (!invalidClaim.equals("expiration")) claims.expiresAt(now.plusSeconds(3600));
      switch (invalidClaim) {
        case "expiration" -> claims.claim("tv", 0);
        case "overflowedVersion" -> claims.claim("tv", 4_294_967_296L);
        case "fractionalVersion" -> claims.claim("tv", 0.5);
        case "stringVersion" -> claims.claim("tv", "0");
        default -> { }
      }
      String jwt = jwtEncoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
          org.springframework.security.oauth2.jwt.JwsHeader.with(
              org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(),
          claims.build())).getTokenValue();
      invalidRoleTokens.add(new Cookie(student.getName(), jwt));
    }

    long classesBefore = jdbc.queryForObject("select count(*) from class_rooms", Long.class);
    for (Cookie badCookie : invalidRoleTokens) {
      for (String path : List.of("/api/auth/me", "/api/assessments",
          "/api/dashboards/student", "/api/dashboards/teacher")) {
        mvc.perform(get(path).cookie(badCookie)).andExpect(status().isUnauthorized());
      }
      assessmentRequest(post("/api/classes"), badCookie, Map.of("name", "Should fail"), 401);
    }
    assertEquals(classesBefore, jdbc.queryForObject("select count(*) from class_rooms", Long.class));
  }

  @Test
  void mutationLockRevalidatesAnAlreadyAuthenticatedRequestAfterACommittedChange() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var profile = getJson("/api/auth/me", teacher);
    long id = profile.get("id").asLong();
    var identity = new com.csit321g1.thebackburners.gapmap.config.AuthenticatedAccount(
        id, profile.get("name").asText(), profile.get("email").asText(), Role.TEACHER, 0);
    var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
    context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
        .authenticated(identity, null, identity.getAuthorities()));
    var input = new com.csit321g1.thebackburners.gapmap.dto.Dtos.ClassInput("Blocked in-flight write");
    long before = jdbc.queryForObject(
        "select count(*) from class_rooms where teacher_id = ?", Long.class, id);
    try {
      org.springframework.security.core.context.SecurityContextHolder.setContext(context);
      jdbc.update("update users set role = 'STUDENT' where id = ?", id);
      assertThrows(org.springframework.security.access.AccessDeniedException.class,
          () -> catalog.createClass(input));
      jdbc.update("update users set role = 'TEACHER', token_version = 1 where id = ?", id);
      assertThrows(org.springframework.security.access.AccessDeniedException.class,
          () -> catalog.createClass(input));
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
    assertEquals(before, jdbc.queryForObject(
        "select count(*) from class_rooms where teacher_id = ?", Long.class, id));
  }

  @Test
  void concurrentRoleDowngradePreventsPostCommitMutations() throws Exception {
    for (int round = 0; round < 5; round++) {
      var teacher = registerSubmissionUser(Role.TEACHER);
      long teacherId = getJson("/api/auth/me", teacher).get("id").asLong();
      var barrier = new java.util.concurrent.CyclicBarrier(2);
      var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
      try {
        var downgrade = pool.submit(() -> {
          barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
          jdbc.update("update users set role = 'STUDENT' where id = ?", teacherId);
          return null;
        });
        var createAttempt = pool.submit(() -> {
          barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
          return mvc.perform(post("/api/classes")
                  .cookie(teacher)
                  .header("Origin", origin)
                  .contentType("application/json")
                  .content("{\"name\":\"Concurrent Class\"}"))
              .andReturn()
              .getResponse()
              .getStatus();
        });
        downgrade.get(10, java.util.concurrent.TimeUnit.SECONDS);
        int status = createAttempt.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(status == 200 || status == 401 || status == 403,
            "Unexpected concurrent status: " + status);
        // After the downgrade has committed, every subsequent request with the old JWT must return 401.
        assessmentRequest(post("/api/classes"), teacher, Map.of("name", "Post-downgrade"), 401);
        mvc.perform(get("/api/dashboards/teacher").cookie(teacher)).andExpect(status().isUnauthorized());
      } finally {
        pool.shutdownNow();
      }
    }
  }

  @Test
  void missingAccountAndTamperedSignatureAreRejectedBeforeIdentityReuse() throws Exception {
    var student = registerSubmissionUser(Role.STUDENT);
    long id = getJson("/api/auth/me", student).get("id").asLong();
    String token = student.getValue();
    int signatureStart = token.lastIndexOf('.') + 1;
    char replacement = token.charAt(signatureStart) == 'A' ? 'B' : 'A';
    var tampered = new Cookie(student.getName(),
        token.substring(0, signatureStart) + replacement + token.substring(signatureStart + 1));
    var nonexistent = new User();
    nonexistent.id = Long.MAX_VALUE;
    nonexistent.role = Role.STUDENT;
    var missing = new Cookie(student.getName(), authService.token(nonexistent));
    mvc.perform(get("/api/auth/me").cookie(tampered)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/assessments").cookie(tampered)).andExpect(status().isUnauthorized());
    jdbc.update("delete from users where id = ?", id);
    for (var rejected : List.of(missing, student)) {
      mvc.perform(get("/api/auth/me").cookie(rejected)).andExpect(status().isUnauthorized());
      mvc.perform(get("/api/assessments").cookie(rejected)).andExpect(status().isUnauthorized());
    }
  }

  @Test
  void concurrentRequestsKeepEachIdentityIsolatedAndClearTheSecurityContext() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long room = masteryClassroom(teacher);
    createListAssessment(teacher, room, assessmentTopic(teacher), false, 1);
    var teacherProfile = getJson("/api/auth/me", teacher);
    var studentProfile = getJson("/api/auth/me", student);
    assertNotEquals(teacherProfile.get("id"), studentProfile.get("id"));
    var barrier = new java.util.concurrent.CyclicBarrier(2);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var teacherRequest = pool.submit(
          () -> assertRequestIdentity(teacher, teacherProfile, 1, barrier));
      var studentRequest = pool.submit(
          () -> assertRequestIdentity(student, studentProfile, 0, barrier));
      teacherRequest.get(20, java.util.concurrent.TimeUnit.SECONDS);
      studentRequest.get(20, java.util.concurrent.TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  private Void assertRequestIdentity(Cookie caller, JsonNode profile, int assessmentCount,
      java.util.concurrent.CyclicBarrier barrier) throws Exception {
    for (int i = 0; i < 5; i++) {
      barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
      assertEquals(profile, getJson("/api/auth/me", caller));
      assertEquals(assessmentCount, getJson("/api/assessments", caller).size());
      assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext()
          .getAuthentication());
      mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }
    return null;
  }

  private boolean assessmentListed(Cookie caller, long id) throws Exception {
    for (var item : getJson("/api/assessments", caller)) {
      if (item.get("id").asLong() == id) return true;
    }
    return false;
  }

  private record AssessmentFixture(Cookie teacher, JsonNode classroom, long topicId) {
    Map<String, Object> payload() {
      return new HashMap<>(Map.of(
          "title", "MH1 draft", "classRoomId", classroom.get("id").asLong(),
          "miniQuiz", true, "topicId", topicId, "published", false,
          "questions", List.of(assessmentQuestion(topicId, "EASY"))));
    }
  }

  private AssessmentFixture assessmentFixture() throws Exception {
    Cookie teacher = login("teacher@gapmap.test");
    var classroom = assessmentRequest(post("/api/classes"), teacher, Map.of("name", "MH1 class"), 200);
    return new AssessmentFixture(teacher, classroom, assessmentTopic(teacher));
  }

  private long assessmentTopic(Cookie teacher) throws Exception {
    return assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "MH1 " + UUID.randomUUID(), "prerequisiteIds", List.of()), 200)
        .get("id").asLong();
  }

  private static Map<String, Object> assessmentQuestion(long topicId, Object difficulty) {
    return new HashMap<>(Map.of(
        "topicId", topicId, "difficulty", difficulty, "text", "Which option is correct?",
        "explanation", "The first option is correct.",
        "options", List.of(Map.of("text", "First", "correct", true),
            Map.of("text", "Second", "correct", false))));
  }

  private JsonNode assessmentRequest(
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
      Cookie cookie, Object payload, int expected) throws Exception {
    request.header("Origin", origin);
    if (cookie != null) request.cookie(cookie);
    if (payload != null)
      request.contentType("application/json").content(json.writeValueAsString(payload));
    return json.readTree(mvc.perform(request).andExpect(status().is(expected))
        .andReturn().getResponse().getContentAsString());
  }

  @Test
  void otherTeachersCannotReadOrEditOwnedData() throws Exception {
    String email = UUID.randomUUID() + "@teacher.test";
    var r =
        mvc.perform(
                post("/api/auth/register")
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "name",
                                "Other Teacher",
                                "email",
                                email,
                                "password",
                                "GapMap123!",
                                "role",
                                "TEACHER",
                                "teacherCode",
                                "TEST-TEACHER"))))
            .andExpect(status().isOk())
            .andReturn();
    String c = r.getResponse().getHeader("Set-Cookie");
    Cookie teacher = new Cookie("gapmap_session", c.split(";", 2)[0].split("=", 2)[1]);
    mvc.perform(get("/api/assessments/1").cookie(teacher)).andExpect(status().isForbidden());
    mvc.perform(
            put("/api/topics/1")
                .cookie(teacher)
                .header("Origin", origin)
                .contentType("application/json")
                .content("{\"name\":\"Hacked\",\"prerequisiteIds\":[]}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/students/2/report").cookie(teacher)).andExpect(status().isForbidden());
  }

  @Test
  void mh4ArchivedMaterialCannotBeUpdatedThroughAStaleRecommendation() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long classroom = masteryClassroom(teacher, student);
    long topic = assessmentTopic(teacher);
    long material = mh4Material(teacher, topic, "Archive this").get("id").asLong();
    submitMastery(student, masteryQuiz(teacher, classroom, List.of(topic)), i -> false, false);
    long recommendation = getJson("/api/recommendations", student).get(0).get("id").asLong();
    assessmentRequest(delete("/api/materials/" + material), teacher, null, 200);
    assertTrue(getJson("/api/recommendations", student).isEmpty());
    assessmentRequest(patch("/api/recommendations/" + recommendation), student, Map.of("done", true), 400);
    assertEquals("PENDING", jdbc.queryForObject(
        "select status from recommendations where id = ?", String.class, recommendation));
  }

  @Test
  void mh4ReassignedMaterialDoesNotAppearUnderItsOldTopic() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long classroom = masteryClassroom(teacher, student);
    long topic = assessmentTopic(teacher), otherTopic = assessmentTopic(teacher);
    long material = mh4Material(teacher, topic, "Move this").get("id").asLong();
    submitMastery(student, masteryQuiz(teacher, classroom, List.of(topic)), i -> false, false);
    long recommendation = getJson("/api/recommendations", student).get(0).get("id").asLong();
    assessmentRequest(put("/api/materials/" + material), teacher,
        Map.of("topicId", otherTopic, "title", "Moved", "type", "LESSON", "urlOrContent", "New topic"), 200);
    assertTrue(getJson("/api/recommendations", student).isEmpty());
    assessmentRequest(patch("/api/recommendations/" + recommendation), student, Map.of("done", true), 400);
    assertEquals(1, getJson("/api/gaps", student).size());
  }

  private JsonNode mh4Material(Cookie teacher, long topic, String title) throws Exception {
    return assessmentRequest(post("/api/materials"), teacher,
        Map.of("topicId", topic, "title", title, "type", "LESSON", "urlOrContent", "Study notes"), 200);
  }

  @Test
  void mh4GapLifecycleUsesLatestEvidenceWithoutDuplicatingRows() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    var outsideTeacher = registerSubmissionUser(Role.TEACHER);
    long classroom = masteryClassroom(teacher, student, peer);
    long topic = assessmentTopic(teacher);
    long unassessed = assessmentTopic(teacher);
    long material = mh4Material(teacher, topic, "Lifecycle resource").get("id").asLong();
    mh4Material(teacher, unassessed, "Unassessed resource");
    var quiz = masteryQuiz(teacher, classroom, Collections.nCopies(10, topic));
    assertTrue(getJson("/api/gaps", student).isEmpty());
    assertTrue(getJson("/api/recommendations", student).isEmpty());
    assertTrue(assessmentRequest(post("/api/recommendations/refresh"), student, null, 200).isEmpty());
    for (String path : List.of("/api/gaps", "/api/recommendations")) {
      assessmentRequest(get(path), null, null, 401);
      assessmentRequest(get(path), teacher, null, 403);
    }
    assessmentRequest(post("/api/recommendations/refresh"), null, null, 401);

    var weak = submitMastery(student, quiz, i -> false, false);
    var gap = getJson("/api/gaps", student).get(0);
    var recommendation = getJson("/api/recommendations", student).get(0);
    long gapId = gap.get("id").asLong(), recId = recommendation.get("id").asLong();
    assertEquals("DIRECT", gap.get("gapType").asText());
    assertEquals(topic, gap.get("topicId").asLong());
    assertEquals(weak.get("id"), gap.get("attemptId"));
    assertEquals(material, recommendation.at("/material/id").asLong());
    assertEquals(topic, recommendation.at("/material/topicId").asLong());
    String recPath = "/api/recommendations/" + recId;
    assessmentRequest(patch(recPath), peer, Map.of("done", true), 403);
    assessmentRequest(patch(recPath), null, Map.of("done", true), 401);
    assertEquals("DONE", assessmentRequest(patch(recPath), student, Map.of("done", true), 200)
        .get("status").asText());
    var refreshed = assessmentRequest(post("/api/recommendations/refresh"), student, null, 200);
    assertEquals(1, refreshed.size());
    assertEquals(recId, refreshed.get(0).get("id").asLong());
    assertEquals("DONE", refreshed.get(0).get("status").asText());

    var developing = submitMastery(student, quiz, i -> i < 5, false);
    var developedGap = getJson("/api/gaps", student).get(0);
    assertEquals(gapId, developedGap.get("id").asLong());
    assertEquals(developing.get("id"), developedGap.get("attemptId"));
    assertEquals(recId, getJson("/api/recommendations", student).get(0).get("id").asLong());
    assertTrue(getJson("/api/recommendations", student).get(0).get("explanation").asText().contains("50%"));
    long studentId = getJson("/api/auth/me", student).get("id").asLong();
    String report = "/api/students/" + studentId + "/report";
    assertEquals(getJson("/api/gaps", student), getJson(report, teacher).get("gaps"));
    assessmentRequest(get(report), peer, null, 403);
    assessmentRequest(get(report), outsideTeacher, null, 403);
    submitMastery(peer, quiz, i -> true, false);
    assertTrue(getJson("/api/gaps", peer).isEmpty());
    assertTrue(getJson("/api/recommendations", peer).isEmpty());
    assertEquals(1, getJson("/api/gaps", student).size());

    submitMastery(student, quiz, i -> i < 8, false);
    assertTrue(getJson("/api/gaps", student).isEmpty());
    assertTrue(getJson("/api/recommendations", student).isEmpty());
    assertEquals("RESOLVED", jdbc.queryForObject(
        "select status from learning_gaps where id = ?", String.class, gapId));
    assessmentRequest(patch(recPath), student, Map.of("done", false), 400);

    var declined = submitMastery(student, quiz, i -> i < 2, false);
    var current = getJson("/api/gaps", student);
    assertEquals(1, current.size());
    assertEquals(gapId, current.get(0).get("id").asLong());
    assertEquals(declined.get("id"), current.get(0).get("attemptId"));
    assertEquals(recId, getJson("/api/recommendations", student).get(0).get("id").asLong());
    assertEquals(1, jdbc.queryForObject(
        "select count(*) from learning_gaps where student_id = ?", Integer.class, studentId));
    assertEquals(1, jdbc.queryForObject(
        "select count(*) from recommendations where student_id = ?", Integer.class, studentId));
    assertEquals(weak.get("topics"),
        getJson("/api/results/" + weak.get("id").asLong(), student).get("topics"));
  }

  @Test
  void mh4PrerequisiteOrderAndMiniQuizEligibilityMatchTheStudyPathContract() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    long classroom = masteryClassroom(teacher, student, peer);
    long inaccessibleClass = masteryClassroom(teacher);
    long root = assessmentTopic(teacher);
    long child = assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "MH4 Child", "prerequisiteIds", List.of(root)), 200).get("id").asLong();
    long noMaterial = assessmentTopic(teacher);
    long strong = assessmentTopic(teacher);
    long rootMaterial = mh4Material(teacher, root, "Prerequisite resource").get("id").asLong();
    long childMaterial = mh4Material(teacher, child, "Developing resource").get("id").asLong();
    mh4Material(teacher, strong, "Strong topic resource");
    var evidence = masteryQuiz(teacher, classroom, List.of(root, child, child, noMaterial, strong));
    submitMastery(student, evidence, i -> i == 1 || i == 4, true);
    var gaps = getJson("/api/gaps", student);
    var entries = new HashSet<String>();
    gaps.forEach(g -> entries.add(g.get("topicId").asLong() + ":" + g.get("gapType").asText()));
    assertEquals(Set.of(root + ":ROOT", root + ":MISCONCEPTION", child + ":DIRECT",
        child + ":MISCONCEPTION", noMaterial + ":DIRECT", noMaterial + ":MISCONCEPTION"), entries);
    assertEquals(entries.size(), gaps.size());
    var path = getJson("/api/recommendations", student);
    assertEquals(4, path.size());
    var kinds = List.of("ROOT", "DIRECT", "MISCONCEPTION", "MISCONCEPTION");
    var resources = List.of(rootMaterial, childMaterial, rootMaterial, childMaterial);
    for (int i = 0; i < path.size(); i++) {
      var item = path.get(i);
      assertEquals(kinds.get(i), item.get("gapType").asText());
      assertEquals(resources.get(i).longValue(), item.at("/material/id").asLong());
      assertEquals(item.get("topicId"), item.at("/material/topicId"));
      assertEquals(i + 1, item.get("orderIndex").asInt());
    }
    assertEquals(path, assessmentRequest(post("/api/recommendations/refresh"), student, null, 200));

    long valid = mh4MiniQuiz(teacher, classroom, child, true).get("id").asLong();
    long draft = mh4MiniQuiz(teacher, classroom, child, false).get("id").asLong();
    long excluded = mh4MiniQuiz(teacher, inaccessibleClass, child, true).get("id").asLong();
    var archived = mh4MiniQuiz(teacher, classroom, child, true);
    submitMastery(peer, archived, i -> true, false);
    long archivedId = archived.get("id").asLong();
    assessmentRequest(delete("/api/assessments/" + archivedId), teacher, null, 200);
    long unrelated = mh4MiniQuiz(teacher, classroom, root, true).get("id").asLong();
    var relevant = new ArrayList<Long>();
    getJson("/api/assessments", student).forEach(a -> {
      if (a.get("miniQuiz").asBoolean() && a.get("topicId").asLong() == child) {
        relevant.add(a.get("id").asLong());
      }
    });
    assertEquals(List.of(valid), relevant);
    assertTrue(assessmentListed(student, unrelated));
    assertFalse(assessmentListed(student, draft));
    assertFalse(assessmentListed(student, excluded));
    assertFalse(assessmentListed(student, archivedId));
    assertEquals(path, getJson("/api/recommendations", student));
  }

  @Test
  void mh4StrongMasteryCanStillHaveAnIndependentMisconception() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    long classroom = masteryClassroom(teacher, student);
    long topic = assessmentTopic(teacher);
    long material = mh4Material(teacher, topic, "Targeted explanation").get("id").asLong();
    var quiz = masteryQuiz(teacher, classroom, Collections.nCopies(5, topic));
    var result = submitMastery(student, quiz, i -> i < 4, true);
    assertEquals(80, result.get("totalScore").asDouble());
    var gaps = getJson("/api/gaps", student);
    assertEquals(1, gaps.size());
    assertEquals("MISCONCEPTION", gaps.get(0).get("gapType").asText());
    var path = getJson("/api/recommendations", student);
    assertEquals(1, path.size());
    assertEquals(material, path.get(0).at("/material/id").asLong());
    assertEquals("MISCONCEPTION", path.get(0).get("gapType").asText());
  }

  @Test
  void classroomStudyPathsStayIsolatedAcrossRegularAndMiniQuizRetakes() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    var student = registerSubmissionUser(Role.STUDENT);
    var peer = registerSubmissionUser(Role.STUDENT);
    var classA = assessmentRequest(post("/api/classes"), teacher, Map.of("name", "Path A"), 200);
    var classB = assessmentRequest(post("/api/classes"), teacher, Map.of("name", "Path B"), 200);
    var inaccessible = assessmentRequest(post("/api/classes"), teacher,
        Map.of("name", "Not enrolled"), 200);
    for (var classroom : List.of(classA, classB)) {
      for (var account : List.of(student, peer)) {
        assessmentRequest(post("/api/classes/join"), account,
            Map.of("code", classroom.get("joinCode").asText()), 200);
      }
    }

    long rootA = assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "Shared topic name", "prerequisiteIds", List.of()), 200).get("id").asLong();
    long childA = assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "Path A child", "prerequisiteIds", List.of(rootA)), 200).get("id").asLong();
    long topicB = assessmentRequest(post("/api/topics"), teacher,
        Map.of("name", "Shared topic name", "prerequisiteIds", List.of()), 200).get("id").asLong();
    long rootMaterial = mh4Material(teacher, rootA, "A root material").get("id").asLong();
    long childMaterial = mh4Material(teacher, childA, "A child material").get("id").asLong();
    long bMaterial = mh4Material(teacher, topicB, "B material").get("id").asLong();
    var unrelatedA = new ArrayList<Long>();
    for (int i = 0; i < 6; i++) {
      long topicId = assessmentTopic(teacher);
      unrelatedA.add(topicId);
      mh4Material(teacher, topicId, "A independent material " + i);
    }

    var topicsA = new ArrayList<>(List.of(rootA, childA));
    topicsA.addAll(unrelatedA);
    var regularA = masteryQuiz(teacher, classA.get("id").asLong(), topicsA);
    var miniB = mh4MiniQuiz(teacher, classB.get("id").asLong(), topicB, true);
    assertTrue(getJson("/api/gaps?classroomId=" + classA.get("id").asLong(), student).isEmpty());
    assertTrue(getJson("/api/recommendations?classroomId=" + classB.get("id").asLong(), student).isEmpty());

    long attemptCountBefore = attempts.count();
    var firstA = submitMastery(student, regularA, i -> false, false);
    var firstB = submitMastery(student, miniB, i -> false, false);
    assertEquals("NEEDS_PRACTICE", firstA.at("/topics/0/masteryLevel").asText());
    assertEquals("NEEDS_PRACTICE", firstB.at("/topics/0/masteryLevel").asText());
    var gapsA = getJson("/api/gaps?classroomId=" + classA.get("id").asLong(), student);
    var gapsB = getJson("/api/gaps?classroomId=" + classB.get("id").asLong(), student);
    Set<String> gapKeysA = new HashSet<>();
    List<Long> gapAIds = new ArrayList<>();
    for (int i = 0; i < gapsA.size(); i++) {
      var gap = gapsA.get(i);
      gapKeysA.add(gap.get("topicId").asLong() + ":" + gap.get("gapType").asText());
      gapAIds.add(gap.get("id").asLong());
    }
    assertEquals(8, gapKeysA.size());
    assertTrue(gapKeysA.contains(rootA + ":ROOT"));
    assertTrue(gapKeysA.contains(childA + ":DIRECT"));
    assertEquals(topicB, gapsB.get(0).get("topicId").asLong());
    boolean sameNameA = false;
    for (int i = 0; i < gapsA.size(); i++) {
      sameNameA |= gapsA.get(i).get("topic").asText().equals("Shared topic name");
    }
    assertTrue(sameNameA);
    assertEquals("Shared topic name", gapsB.get(0).get("topic").asText());

    var pathA = getJson("/api/recommendations?classroomId=" + classA.get("id").asLong(), student);
    var pathB = getJson("/api/recommendations?classroomId=" + classB.get("id").asLong(), student);
    assertEquals(8, pathA.size());
    assertEquals(rootMaterial, pathA.get(0).at("/material/id").asLong());
    assertEquals(childMaterial, pathA.get(1).at("/material/id").asLong());
    assertEquals("ROOT", pathA.get(0).get("gapType").asText());
    assertEquals("DIRECT", pathA.get(1).get("gapType").asText());
    assertEquals(1, pathB.size());
    assertEquals(bMaterial, pathB.get(0).at("/material/id").asLong());
    long bRecommendationId = pathB.get(0).get("id").asLong();
    assertEquals(3, measureSelects(() ->
        getJson("/api/gaps?classroomId=" + classA.get("id").asLong(), student).size()));
    assertEquals(3, measureSelects(() ->
        getJson("/api/recommendations?classroomId=" + classA.get("id").asLong(), student).size()));
    JsonNode[] refreshedA = new JsonNode[1];
    long refreshSelects = measureSelectsDuringWrite(() -> refreshedA[0] = assessmentRequest(
        post("/api/recommendations/refresh?classroomId=" + classA.get("id").asLong()),
        student, null, 200));
    assertTrue(refreshSelects <= 10, "Classroom refresh should keep prerequisite reads bounded");
    assertEquals(pathA, refreshedA[0]);
    assessmentRequest(patch("/api/recommendations/" + bRecommendationId), student,
        Map.of("done", true), 200);

    assessmentRequest(get("/api/gaps?classroomId=" + inaccessible.get("id").asLong()),
        student, null, 403);
    assessmentRequest(get("/api/recommendations?classroomId=" + inaccessible.get("id").asLong()),
        student, null, 403);
    assertTrue(getJson("/api/gaps?classroomId=" + classA.get("id").asLong(), peer).isEmpty());
    assertTrue(getJson("/api/recommendations?classroomId=" + classB.get("id").asLong(), peer).isEmpty());

    var improvedA = submitMastery(student, regularA, i -> true, false);
    assertEquals(100, improvedA.get("totalScore").asDouble());
    assertTrue(getJson("/api/gaps?classroomId=" + classA.get("id").asLong(), student).isEmpty());
    assertTrue(getJson("/api/recommendations?classroomId=" + classA.get("id").asLong(), student).isEmpty());
    assertEquals(bRecommendationId,
        getJson("/api/recommendations?classroomId=" + classB.get("id").asLong(), student)
            .get(0).get("id").asLong());
    assertEquals("DONE",
        getJson("/api/recommendations?classroomId=" + classB.get("id").asLong(), student)
            .get(0).get("status").asText());
    assertEquals(attemptCountBefore + 3, attempts.count());
    for (long gapId : gapAIds) {
      assertEquals("RESOLVED", jdbc.queryForObject(
          "select status from learning_gaps where id = ?", String.class, gapId));
    }
    var refreshedB = assessmentRequest(
        post("/api/recommendations/refresh?classroomId=" + classB.get("id").asLong()),
        student, null, 200);
    assertEquals(1, refreshedB.size());
    assertEquals(bRecommendationId, refreshedB.get(0).get("id").asLong());
    assertEquals("DONE", refreshedB.get(0).get("status").asText());
    assessmentRequest(post("/api/recommendations/refresh?classroomId=" + inaccessible.get("id").asLong()),
        student, null, 403);
  }

  private JsonNode mh4MiniQuiz(Cookie teacher, long classroom, long topic, boolean published)
      throws Exception {
    return assessmentRequest(post("/api/assessments"), teacher, Map.of(
        "title", "MH4 practice", "classRoomId", classroom, "miniQuiz", true, "topicId", topic,
        "published", published, "questions", List.of(assessmentQuestion(topic, "EASY"))), 200);
  }

  @Test
  void recommendationsCompleteAndMiniQuizAddsProgress() throws Exception {
    Cookie s = login("student6@gapmap.test");
    JsonNode report = getJson("/api/dashboards/student", s);
    assertTrue(report.get("recommendations").size() > 0);
    long rid = report.get("recommendations").get(0).get("id").asLong();
    mvc.perform(
            patch("/api/recommendations/" + rid)
                .cookie(s)
                .header("Origin", origin)
                .contentType("application/json")
                .content("{\"done\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("DONE"));
    mvc.perform(
            patch("/api/recommendations/" + rid)
                .cookie(login("student7@gapmap.test"))
                .header("Origin", origin)
                .contentType("application/json")
                .content("{\"done\":true}"))
        .andExpect(status().isForbidden());
    JsonNode list = getJson("/api/assessments", s);
    long aid = 0;
    for (JsonNode a : list)
      if (a.get("miniQuiz").asBoolean()) {
        aid = a.get("id").asLong();
        break;
      }
    assertTrue(aid > 0);
    JsonNode quiz = getJson("/api/assessments/" + aid, s);
    List<Map<String, Object>> answers = new ArrayList<>();
    for (JsonNode q : quiz.get("questions"))
      answers.add(
          Map.of(
              "questionId",
              q.get("id").asLong(),
              "optionId",
              q.get("options").get(0).get("id").asLong(),
              "confidence",
              "NOT_SURE"));
    mvc.perform(
            post("/api/attempts")
                .cookie(s)
                .header("Origin", origin)
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "assessmentId",
                            aid,
                            "submissionKey",
                            UUID.randomUUID().toString(),
                            "answers",
                            answers))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.miniQuiz").value(true));
    assertEquals(
        report.get("attempts").size() + 1, getJson("/api/progress", s).get("attempts").size());
  }

  @Test
  void concurrentRetriesPersistOnlyOneAttempt() throws Exception {
    Cookie s = login("student8@gapmap.test");
    JsonNode quiz = getJson("/api/assessments/1", s);
    List<Map<String, Object>> answers = new ArrayList<>();
    for (JsonNode q : quiz.get("questions"))
      answers.add(
          Map.of(
              "questionId",
              q.get("id").asLong(),
              "optionId",
              q.get("options").get(0).get("id").asLong(),
              "confidence",
              "FAIRLY_SURE"));
    Map<String, Object> body =
        new HashMap<>(
            Map.of(
                "assessmentId",
                1,
                "submissionKey",
                UUID.randomUUID().toString(),
                "answers",
                answers));
    String payload = json.writeValueAsString(body);
    long before = attempts.count();
    var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var barrier = new java.util.concurrent.CyclicBarrier(2);
      java.util.concurrent.Callable<Long> call =
          () -> {
            barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return json.readTree(
                      mvc.perform(
                              post("/api/attempts")
                                  .cookie(s)
                                  .header("Origin", origin)
                                  .contentType("application/json")
                                  .content(payload))
                          .andExpect(status().isOk())
                          .andReturn()
                          .getResponse()
                          .getContentAsString())
                  .get("id")
                  .asLong();
          };
      var f1 = executor.submit(call);
      var f2 = executor.submit(call);
      long id = f1.get(20, java.util.concurrent.TimeUnit.SECONDS);
      assertEquals(id, f2.get(20, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(before + 1, attempts.count());
      assertEquals(answers.size(), jdbc.queryForObject(
          "select count(*) from responses where attempt_id = ?", Integer.class, id));
    } finally {
      executor.shutdownNow();
    }
    body.put("assessmentId", 2);
    mvc.perform(
            post("/api/attempts")
                .cookie(s)
                .header("Origin", origin)
                .contentType("application/json")
                .content(json.writeValueAsString(body)))
        .andExpect(status().isBadRequest());
  }

  private static final String CHANGE_PASSWORD = "/api/auth/change-password";
  private static final String INITIAL_PASSWORD = "GapMap123!";
  private static final String REPLACEMENT_PASSWORD = "Replacement123!";

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void passwordChangeRotatesEverySessionAndInvalidatesOutstandingResetLinks(CapturedOutput output)
      throws Exception {
    var original = registerSubmissionUser(Role.STUDENT);
    var profile = getJson("/api/auth/me", original);
    long id = profile.get("id").asLong();
    String email = profile.get("email").asText();
    var other = registerSubmissionUser(Role.STUDENT);
    long otherId = getJson("/api/auth/me", other).get("id").asLong();
    var before = users.findById(id).orElseThrow();
    var otherBefore = users.findById(otherId).orElseThrow();
    assertNull(before.tokenVersion);
    var otherSession = sessionFor(before, Instant.now().minusSeconds(10), Role.STUDENT);
    assertNotEquals(original.getValue(), otherSession.getValue());
    assertEquals(profile, getJson("/api/auth/me", otherSession));
    String resetLink = insertPasswordReset(id);
    String replacement = "é".repeat(36);
    var request = Map.of("currentPassword", INITIAL_PASSWORD, "newPassword", replacement, "userId", otherId);
    var changed = mvc.perform(post(CHANGE_PASSWORD).cookie(original).header("Origin", origin)
            .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isOk()).andReturn();
    assertEquals(profile, json.readTree(changed.getResponse().getContentAsByteArray()));
    String header = changed.getResponse().getHeader("Set-Cookie");
    for (String flag : List.of("HttpOnly", "SameSite=Strict", "Path=/api", "Max-Age=28800")) {
      assertTrue(header.contains(flag));
    }
    var fresh = cookieOf(changed);
    var after = users.findById(id).orElseThrow();
    assertEquals(before.version() + 1, after.version());
    assertNotEquals(before.passwordHash, after.passwordHash);
    assertTrue(passwords.matches(replacement, after.passwordHash));
    assertEquals(otherBefore.passwordHash, users.findById(otherId).orElseThrow().passwordHash);
    assertEquals(otherBefore.version(), users.findById(otherId).orElseThrow().version());
    for (var stale : List.of(original, otherSession)) {
      mvc.perform(get("/api/auth/me").cookie(stale)).andExpect(status().isUnauthorized());
      mvc.perform(get("/api/gaps").cookie(stale)).andExpect(status().isUnauthorized());
      mvc.perform(get("/api/recommendations").cookie(stale)).andExpect(status().isUnauthorized());
      assessmentRequest(post(CHANGE_PASSWORD), stale, request, 401);
    }
    assertEquals(profile, getJson("/api/auth/me", fresh));
    assertEquals(otherId, getJson("/api/auth/me", other).get("id").asLong());
    send("/api/auth/login", Map.of("email", email, "password", INITIAL_PASSWORD), 401);
    send("/api/auth/login", Map.of("email", email, "password", replacement), 200);
    send("/api/auth/reset-password", Map.of("token", resetLink, "password", "Another123!"), 400);
    assertFalse(output.getAll().contains(INITIAL_PASSWORD));
    assertFalse(output.getAll().contains(replacement));
    assertFalse(output.getAll().contains(after.passwordHash));
  }

  @Test
  void passwordChangeRejectsInvalidInputsAndSessionsWithoutChangingAccount() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    long id = getJson("/api/auth/me", teacher).get("id").asLong();
    var before = users.findById(id).orElseThrow();
    var request = passwordChangeBody(REPLACEMENT_PASSWORD);
    assessmentRequest(post(CHANGE_PASSWORD), null, request, 401);
    for (var invalid : List.of(
        Map.of("newPassword", REPLACEMENT_PASSWORD),
        Map.of("currentPassword", INITIAL_PASSWORD),
        Map.of("currentPassword", true, "newPassword", REPLACEMENT_PASSWORD),
        Map.of("currentPassword", INITIAL_PASSWORD, "newPassword", 12345678),
        Map.of("currentPassword", "    ", "newPassword", REPLACEMENT_PASSWORD),
        Map.of("currentPassword", "incorrect", "newPassword", REPLACEMENT_PASSWORD),
        Map.of("currentPassword", "x".repeat(73), "newPassword", REPLACEMENT_PASSWORD),
        passwordChangeBody("short"), passwordChangeBody(" ".repeat(8)),
        passwordChangeBody("é".repeat(37)), passwordChangeBody(INITIAL_PASSWORD))) {
      var response = mvc.perform(post(CHANGE_PASSWORD).cookie(teacher).header("Origin", origin)
              .contentType("application/json").content(json.writeValueAsString(invalid)))
          .andExpect(status().isBadRequest()).andReturn().getResponse();
      assertNull(response.getHeader("Set-Cookie"));
      assertFalse(response.getContentAsString().contains(INITIAL_PASSWORD));
      assertFalse(response.getContentAsString().contains(REPLACEMENT_PASSWORD));
      assertFalse(response.getContentAsString().contains(before.passwordHash));
      if ("incorrect".equals(invalid.get("currentPassword"))) {
        assertEquals("Current password is incorrect",
            json.readTree(response.getContentAsByteArray()).get("message").asText());
      }
    }
    for (var invalidOrigin : List.of("", "https://other.example.test")) {
      var call = post(CHANGE_PASSWORD).cookie(teacher).contentType("application/json")
          .content(json.writeValueAsString(request));
      if (!invalidOrigin.isEmpty()) call.header("Origin", invalidOrigin);
      mvc.perform(call).andExpect(status().isForbidden());
    }
    var expired = sessionFor(before, Instant.now().minusSeconds(7200), Role.TEACHER);
    var mismatch = sessionFor(before, Instant.now(), Role.STUDENT);
    String token = teacher.getValue();
    int signature = token.lastIndexOf('.') + 1;
    var invalidSignature = new Cookie(teacher.getName(), token.substring(0, signature)
        + (token.charAt(signature) == 'A' ? 'B' : 'A') + token.substring(signature + 1));
    for (var invalid : List.of(expired, mismatch, invalidSignature)) {
      assessmentRequest(post(CHANGE_PASSWORD), invalid, request, 401);
    }
    var after = users.findById(id).orElseThrow();
    assertEquals(before.passwordHash, after.passwordHash);
    assertEquals(before.tokenVersion, after.tokenVersion);
  }

  @Test
  void concurrentPasswordChangesAndResetRedemptionHaveOneWinner() throws Exception {
    for (boolean raceReset : List.of(false, true)) {
      var teacher = registerSubmissionUser(Role.TEACHER);
      long id = getJson("/api/auth/me", teacher).get("id").asLong();
      String resetLink = insertPasswordReset(id);
      var barrier = new java.util.concurrent.CyclicBarrier(2);
      var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
      try {
        var first = pool.submit(() -> passwordRaceRequest(barrier, CHANGE_PASSWORD, teacher,
            passwordChangeBody(REPLACEMENT_PASSWORD)));
        var second = pool.submit(() -> passwordRaceRequest(barrier,
            raceReset ? "/api/auth/reset-password" : CHANGE_PASSWORD, teacher,
            raceReset ? Map.of("token", resetLink, "password", "Competing123!")
                : passwordChangeBody("Competing123!")));
        var left = first.get(20, java.util.concurrent.TimeUnit.SECONDS);
        var right = second.get(20, java.util.concurrent.TimeUnit.SECONDS);
        boolean changeWon = left.getResponse().getStatus() == 200;
        assertNotEquals(changeWon, right.getResponse().getStatus() == 200);
        var rejected = changeWon ? right.getResponse() : left.getResponse();
        assertTrue(Set.of(400, 401, 403).contains(rejected.getStatus()));
        assertNull(rejected.getHeader("Set-Cookie"));
        var account = users.findById(id).orElseThrow();
        assertEquals(1, account.version());
        assertTrue(passwords.matches(changeWon ? REPLACEMENT_PASSWORD : "Competing123!", account.passwordHash));
        if (changeWon || !raceReset) {
          assertEquals(id, getJson("/api/auth/me", cookieOf(changeWon ? left : right)).get("id").asLong());
        }
        mvc.perform(get("/api/auth/me").cookie(teacher)).andExpect(status().isUnauthorized());
        assessmentRequest(post("/api/classes"), teacher, Map.of("name", "Stale session"), 401);
        send("/api/auth/reset-password", Map.of("token", resetLink, "password", "Another123!"), 400);
      } finally {
        pool.shutdownNow();
      }
    }
  }

  @Test
  void passwordChangeRollsBackAndRevalidatesRoleVersionAndDeletedAccounts() throws Exception {
    var teacher = registerSubmissionUser(Role.TEACHER);
    long id = getJson("/api/auth/me", teacher).get("id").asLong();
    var before = users.findById(id).orElseThrow();
    String resetLink = insertPasswordReset(id);
    var principal = new com.csit321g1.thebackburners.gapmap.config.AuthenticatedAccount(
        id, before.name, before.email, before.role, before.version());
    var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
    context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
        .authenticated(principal, null, principal.getAuthorities()));
    var input = new com.csit321g1.thebackburners.gapmap.dto.Dtos.ChangePassword(
        INITIAL_PASSWORD, REPLACEMENT_PASSWORD);
    try {
      org.springframework.security.core.context.SecurityContextHolder.setContext(context);
      new org.springframework.transaction.support.TransactionTemplate(transactions)
          .executeWithoutResult(status -> {
            assertEquals(1, authService.changePassword(input).version());
            status.setRollbackOnly();
          });
      var rolledBack = users.findById(id).orElseThrow();
      assertEquals(before.passwordHash, rolledBack.passwordHash);
      assertEquals(before.tokenVersion, rolledBack.tokenVersion);
      assertEquals(1, jdbc.queryForObject(
          "select count(*) from password_reset_tokens where user_id = ? and used_at is null", Integer.class, id));
      jdbc.update("update users set role = 'STUDENT' where id = ?", id);
      assertThrows(org.springframework.security.access.AccessDeniedException.class,
          () -> authService.changePassword(input));
      jdbc.update("update users set role = 'TEACHER', token_version = 1 where id = ?", id);
      assertThrows(org.springframework.security.access.AccessDeniedException.class,
          () -> authService.changePassword(input));
      assertEquals(before.passwordHash, users.findById(id).orElseThrow().passwordHash);
      jdbc.update("update users set token_version = ? where id = ?", Integer.MAX_VALUE, id);
      var maximum = users.findById(id).orElseThrow();
      var maxSession = sessionFor(maximum, Instant.now(), Role.TEACHER);
      var failed = mvc.perform(post(CHANGE_PASSWORD).cookie(maxSession).header("Origin", origin)
              .contentType("application/json").content(json.writeValueAsString(passwordChangeBody(REPLACEMENT_PASSWORD))))
          .andExpect(status().isInternalServerError()).andReturn().getResponse();
      assertNull(failed.getHeader("Set-Cookie"));
      assertEquals(before.passwordHash, users.findById(id).orElseThrow().passwordHash);
      assertEquals(Integer.MAX_VALUE, users.findById(id).orElseThrow().version());
      jdbc.update("delete from password_reset_tokens where user_id = ?", id);
      jdbc.update("delete from users where id = ?", id);
      org.springframework.security.core.context.SecurityContextHolder.setContext(context);
      assertThrows(org.springframework.security.access.AccessDeniedException.class,
          () -> authService.changePassword(input));
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
    assessmentRequest(post(CHANGE_PASSWORD), teacher, passwordChangeBody(REPLACEMENT_PASSWORD), 401);
    send("/api/auth/reset-password", Map.of("token", resetLink, "password", "Another123!"), 400);
  }

  private Map<String, String> passwordChangeBody(String replacement) {
    return Map.of("currentPassword", INITIAL_PASSWORD, "newPassword", replacement);
  }

  private String insertPasswordReset(long id) throws Exception {
    String token = UUID.randomUUID().toString();
    String hash = HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    Instant now = Instant.now();
    jdbc.update("""
        insert into password_reset_tokens (user_id, token_hash, created_at, expires_at)
        values (?, ?, ?, ?)
        """, id, hash, Timestamp.from(now), Timestamp.from(now.plusSeconds(1800)));
    return token;
  }

  private Cookie sessionFor(User account, Instant issued, Role role) {
    var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
        .subject(account.id.toString()).issuedAt(issued).expiresAt(issued.plusSeconds(3600))
        .claim("role", role.name()).claim("tv", account.version()).build();
    String token = jwtEncoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
        org.springframework.security.oauth2.jwt.JwsHeader.with(
            org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(), claims))
        .getTokenValue();
    return new Cookie("gapmap_session", token);
  }

  private org.springframework.test.web.servlet.MvcResult passwordRaceRequest(
      java.util.concurrent.CyclicBarrier barrier, String path, Cookie session, Map<String, String> body)
      throws Exception {
    barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
    return mvc.perform(post(path).cookie(session).header("Origin", origin)
        .contentType("application/json").content(json.writeValueAsString(body))).andReturn();
  }

  Cookie cookieOf(org.springframework.test.web.servlet.MvcResult r) {
    String cookie = r.getResponse().getHeader("Set-Cookie");
    return new Cookie("gapmap_session", cookie.split(";", 2)[0].split("=", 2)[1]);
  }

  void send(String url, Map<String, Object> body, int expected) throws Exception {
    mvc.perform(
            post(url)
                .header("Origin", origin)
                .contentType("application/json")
                .content(json.writeValueAsString(body)))
        .andExpect(status().is(expected));
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void registerResetPasswordAndLogoutWork(CapturedOutput output) throws Exception {
    when(resetMail.available()).thenReturn(true);
    String email = "reset-" + UUID.randomUUID() + "@test.com";
    var reg =
        mvc.perform(
                post("/api/auth/register")
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "name", "Reset Tester",
                                "email", email,
                                "password", "OldPassword123",
                                "role", "STUDENT"))))
            .andExpect(status().isOk())
            .andReturn();
    Cookie old = cookieOf(reg);
    mvc.perform(get("/api/auth/me").cookie(old)).andExpect(status().isOk());
    send("/api/auth/register", Map.of("name", "Dup", "email", email, "password", "OldPassword123", "role", "STUDENT"), 400);

    var unknown = forgotPassword("nobody-" + UUID.randomUUID() + "@test.com", origin, 200);
    verify(resetMail, never()).enqueue(anyString(), anyString(), any());
    var known = forgotPassword(email, origin, 200);
    assertEquals(json.readTree(unknown), json.readTree(known));
    var response = json.readTree(known);
    assertEquals(1, response.size());
    assertTrue(response.hasNonNull("message"));
    String token = deliveredTokens(email, 1).get(0);
    assertEquals(32, Base64.getUrlDecoder().decode(token).length);
    String expectedHash = HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    assertTrue(resets.findUserIdByTokenHash(expectedHash).isPresent());
    assertTrue(resets.findUserIdByTokenHash(token).isEmpty());

    send("/api/auth/reset-password", Map.of("token", "not-a-real-token", "password", "NewPassword123"), 400);
    send("/api/auth/reset-password", Map.of("token", token, "password", "short"), 400);
    send("/api/auth/reset-password", Map.of("token", token, "password", "é".repeat(37)), 400);
    mvc.perform(post("/api/auth/reset-password")
            .cookie(new Cookie("gapmap_session", "invalid"))
            .header("Origin", "https://evil.example")
            .contentType("application/json")
            .content(json.writeValueAsString(Map.of("token", token, "password", "NewPassword123"))))
        .andExpect(status().isForbidden());
    String oldHash = users.findByEmail(email).orElseThrow().passwordHash;
    mvc.perform(post("/api/auth/reset-password")
            .cookie(new Cookie("gapmap_session", "invalid"))
            .header("Origin", origin)
            .contentType("application/json")
            .content(json.writeValueAsString(Map.of("token", token, "password", "NewPassword123"))))
        .andExpect(status().isOk());
    String newHash = users.findByEmail(email).orElseThrow().passwordHash;
    assertNotEquals(oldHash, newHash);
    assertNotEquals("NewPassword123", newHash);
    assertTrue(passwords.matches("NewPassword123", newHash));
    send("/api/auth/reset-password", Map.of("token", token, "password", "AnotherPass123"), 400);

    mvc.perform(get("/api/auth/me").cookie(old)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/gaps").cookie(old)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/recommendations").cookie(old)).andExpect(status().isUnauthorized());
    send("/api/auth/login", Map.of("email", email, "password", "OldPassword123"), 401);
    var fresh =
        mvc.perform(
                post("/api/auth/login")
                    .header("Origin", origin)
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of("email", email, "password", "NewPassword123"))))
            .andExpect(status().isOk())
            .andReturn();
    mvc.perform(get("/api/auth/me").cookie(cookieOf(fresh))).andExpect(status().isOk());

    // Logout works even for an expired or missing session and clears the cookie.
    mvc.perform(post("/api/auth/logout").header("Origin", origin))
        .andExpect(status().isNoContent())
        .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
    assertFalse(output.getAll().contains(token), "Reset token appeared in application logs");
  }

  @Test
  void resetExpiryReplacementAndRequestLimitAreEnforced() throws Exception {
    when(resetMail.available()).thenReturn(true);
    String email = "limits-" + UUID.randomUUID() + "@test.com";
    send("/api/auth/register",
        Map.of("name", "Reset Tester", "email", email, "password", "OldPassword123",
            "role", "STUDENT"), 200);
    forgotPassword(email, "https://evil.example", 403);
    var accepted = forgotPassword(email, origin, 200);
    forgotPassword(email, origin, 200);
    forgotPassword(email, origin, 200);
    assertEquals(accepted, forgotPassword(email, origin, 200));
    var tokens = deliveredTokens(email, 3);
    assertEquals(3, Set.copyOf(tokens).size());
    long userId = users.findByEmail(email).orElseThrow().id;
    var expiry = jdbc.queryForList(
        "select created_at, expires_at, used_at from password_reset_tokens where user_id = ? order by id",
        userId);
    assertEquals(3, expiry.size());
    assertNotNull(expiry.get(0).get("used_at"));
    assertNotNull(expiry.get(1).get("used_at"));
    assertNull(expiry.get(2).get("used_at"));
    Instant createdAt = jdbcInstant(expiry.get(2).get("created_at"));
    Instant expiresAt = jdbcInstant(expiry.get(2).get("expires_at"));
    assertEquals(java.time.Duration.ofMinutes(30), java.time.Duration.between(createdAt, expiresAt));
    send("/api/auth/reset-password",
        Map.of("token", tokens.get(0), "password", "NewPassword123"), 400);
    jdbc.update("update password_reset_tokens set expires_at = ? where user_id = ? and used_at is null",
        Timestamp.from(Instant.now().minusSeconds(1)), userId);
    send("/api/auth/reset-password",
        Map.of("token", tokens.get(2), "password", "NewPassword123"), 400);
    send("/api/auth/login", Map.of("email", email, "password", "OldPassword123"), 200);
  }

  private static Instant jdbcInstant(Object value) {
    if (value instanceof Timestamp timestamp) return timestamp.toInstant();
    return assertInstanceOf(java.time.OffsetDateTime.class, value).toInstant();
  }

  @Test
  void unconfiguredResetDeliveryReturnsSameUnavailableResponseForEveryAccount() throws Exception {
    long tokenCount = resets.count();
    var known = forgotPassword("student1@gapmap.test", origin, 503);
    assertEquals(known, forgotPassword("unknown@gapmap.test", origin, 503));
    assertEquals("Password reset is currently unavailable.", json.readTree(known).get("message").asText());
    assertEquals(tokenCount, resets.count());
    verify(resetMail, never()).enqueue(anyString(), anyString(), any());
  }

  private String forgotPassword(String email, String requestOrigin, int expected) throws Exception {
    return mvc.perform(post("/api/auth/forgot-password")
            .cookie(new Cookie("gapmap_session", "invalid"))
            .header("Origin", requestOrigin)
            .contentType("application/json")
            .content(json.writeValueAsString(Map.of("email", email))))
        .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
  }

  private List<String> deliveredTokens(String email, int count) {
    var links = ArgumentCaptor.forClass(String.class);
    verify(resetMail, times(count)).enqueue(eq(email), links.capture(), any(Instant.class));
    return links.getAllValues().stream().map(value -> {
      var link = URI.create(value);
      assertEquals(origin, link.getScheme() + "://" + link.getAuthority());
      assertEquals("/reset-password", link.getPath());
      assertTrue(link.getQuery().matches("token=[A-Za-z0-9_-]{43}"));
      return link.getQuery().substring("token=".length());
    }).toList();
  }
}
