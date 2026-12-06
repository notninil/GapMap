package com.csit321g1.thebackburners.gapmap.service;

import static com.csit321g1.thebackburners.gapmap.service.AccessService.*;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.*;
import com.csit321g1.thebackburners.gapmap.entity.*;
import com.csit321g1.thebackburners.gapmap.repository.*;

@Service
@Transactional
public class CatalogService {
  final AccessService access;
  final AnalysisService analysis;
  final TopicRepository topics;
  final ClassRoomRepository classes;
  final AssessmentRepository assessments;
  final AttemptRepository attempts;
  final LearningMaterialRepository materials;

  public CatalogService(
      AccessService a,
      TopicRepository t,
      ClassRoomRepository c,
      AssessmentRepository q,
      AttemptRepository at,
      LearningMaterialRepository m, AnalysisService analysis) {
    this.analysis = analysis;
    access = a;
    topics = t;
    classes = c;
    assessments = q;
    attempts = at;
    materials = m;
  }

  public List<ClassView> classes() {
    var u = access.current();
    return (u.role == Role.TEACHER ? classes.findByTeacherId(u.id) : classes.findByStudentsId(u.id))
        .stream().map(this::classView).toList();
  }

  public ClassView classView(ClassRoom c) {
    return new ClassView(
        c.id,
        c.name,
        access.current().role == Role.TEACHER ? c.joinCode : null,
        access.current().role == Role.TEACHER
            ? c.students.stream().map(AuthService::view).toList()
            : List.of());
  }

  public ClassView createClass(ClassInput d) {
    ClassRoom c = new ClassRoom();
    c.name = d.name();
    c.teacher = access.lockCurrent(Role.TEACHER);
    c.joinCode = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    return classView(classes.save(c));
  }

  public ClassView join(JoinInput d) {
    User student = access.lockCurrent(Role.STUDENT);
    ClassRoom c = found(classes.findByJoinCode(d.code().trim().toUpperCase()));
    c.students.add(student);
    return classView(c);
  }

  public List<Topic> visibleTopics() {
    var u = access.current();
    if (u.role == Role.TEACHER) return topics.findByTeacherIdOrderById(u.id);
    Set<Long> teachers = new HashSet<>();
    classes.findByStudentsId(u.id).forEach(c -> teachers.add(c.teacher.id));
    return topics.findAll().stream().filter(t -> teachers.contains(t.teacher.id)).toList();
  }

  public Topic ownedTopic(Long id) {
    Topic t = found(topics.findById(id));
    access.teacher(t.teacher);
    return t;
  }

  public List<TopicView> topics() {
    return visibleTopics().stream().map(CatalogService::topicView).toList();
  }

  public static TopicView topicView(Topic t) {
    return new TopicView(
        t.id, t.name, t.description, t.prerequisites.stream().map(p -> p.id).toList());
  }

  public TopicView saveTopic(Long id, TopicInput d) {
    User teacher = access.lockCurrent(Role.TEACHER);
    Topic t = id == null ? new Topic() : ownedTopic(id);
    t.name = d.name();
    t.description = d.description();
    t.teacher = teacher;
    var pre = new LinkedHashSet<Topic>();
    for (Long p : d.prerequisiteIds()) {
      Topic item = ownedTopic(p);
      require(
          !Objects.equals(id, p) && !reaches(item, id, new HashSet<>()),
          "Prerequisites cannot form a cycle");
      pre.add(item);
    }
    t.prerequisites = pre;
    return topicView(topics.save(t));
  }

  public static boolean reaches(Topic t, Long target, Set<Long> visited) {
    if (target == null) return false;
    if (t.id.equals(target)) return true;
    if (!visited.add(t.id)) return false;
    return t.prerequisites.stream().anyMatch(p -> reaches(p, target, visited));
  }

  public void deleteTopic(Long id) {
    access.lockCurrent(Role.TEACHER);
    Topic t = ownedTopic(id);
    require(
        topics.findAll().stream().noneMatch(x -> x.prerequisites.contains(t)),
        "Remove this topic from prerequisite links first");
    topics.delete(t);
    topics.flush();
  }

  @Transactional(readOnly = true)
  public List<AssessmentView> assessments() {
    var account = access.currentAccount();
    if (account.role() == Role.TEACHER) {
      return assessments.listForTeacher(account.id()).stream()
          .map(a -> summary(a, List.of(), null)).toList();
    }

    Map<Long, AssessmentRepository.StudentAssessmentSummary> summaries = new LinkedHashMap<>();
    Map<Long, List<AssessmentDependency>> dependencies = new HashMap<>();
    for (var row : assessments.listForStudent(account.id())) {
      summaries.putIfAbsent(row.getId(), row);
      if (row.getCoveredTopicId() != null) {
        dependencies.computeIfAbsent(row.getId(), ignored -> new ArrayList<>())
            .add(new AssessmentDependency(row.getCoveredTopicId(), row.getCoveredTopic(),
                row.getPrerequisiteId(), row.getPrerequisite(), row.getPrerequisiteMastery()));
      }
    }
    return summaries.values().stream().map(row -> summary(row,
        dependencies.getOrDefault(row.getId(), List.of()),
        row.getAttemptId() == null ? null : new AssessmentPerformance(
            row.getAttemptId(), row.getScore(), analysis.classify(row.getScore())))).toList();
  }

  private AssessmentView summary(AssessmentRepository.AssessmentSummary a,
      List<AssessmentDependency> dependencies, AssessmentPerformance performance) {
    return new AssessmentView(a.getId(), a.getTitle(), a.getClassRoomId(), a.getClassName(),
        a.getMiniQuiz(), a.getTopicId(), a.getPublished(), a.getLocked(),
        Math.toIntExact(a.getQuestionCount()), List.of(), dependencies, performance, a.getDescription());
  }

  public AssessmentView assessment(Long id) {
    Assessment a = found(assessments.findById(id));
    access.classroom(a.classRoom);
    require(
        !a.archived && (access.current().role == Role.TEACHER || a.published),
        "Assessment unavailable");
    return assessmentView(a, true);
  }

  public AssessmentView assessmentView(Assessment a, boolean details) {
    boolean teacher = access.current().role == Role.TEACHER;
    return new AssessmentView(
        a.id,
        a.title,
        a.classRoom.id,
        a.classRoom.name,
        a.miniQuiz,
        a.topic == null ? null : a.topic.id,
        a.published,
        attempts.existsByAssessmentId(a.id),
        a.questions.size(),
        details
            ? a.questions.stream()
                .map(
                    q ->
                        new QuestionView(
                            q.id,
                            q.topic.id,
                            q.topic.name,
                            q.difficulty,
                            q.text,
                            teacher ? q.explanation : null,
                            q.options.stream()
                                .map(o -> new OptionView(o.id, o.text, teacher ? o.correct : null))
                                .toList()))
                .toList()
            : List.of(), List.of(), null, a.description);
  }

  public AssessmentView saveAssessment(Long id, AssessmentInput d) {
    User teacher = access.lockCurrent(Role.TEACHER);
    ClassRoom c = found(classes.findById(d.classRoomId()));
    access.teacher(c.teacher);
    Assessment a = id == null ? new Assessment() : found(assessments.lockById(id));
    if (id != null) {
      access.teacher(a.createdBy);
      require(
          !attempts.existsByAssessmentId(id),
          "This assessment has submissions. Create a new version to preserve results.");
    }
    a.title = d.title();
    if (d.description() != null) a.description = d.description().trim();
    a.classRoom = c;
    a.createdBy = teacher;
    a.miniQuiz = d.miniQuiz();
    a.published = d.published();
    a.topic = d.topicId() == null ? null : ownedTopic(d.topicId());
    require(!a.miniQuiz || a.topic != null, "Select a topic for a mini-quiz");
    a.questions.clear();
    for (QuestionInput x : d.questions()) {
      require(
          x.options().stream().filter(OptionInput::correct).count() == 1,
          "Each question needs exactly one correct answer");
      Question q = new Question();
      q.assessment = a;
      q.topic = ownedTopic(x.topicId());
      require(
          !a.miniQuiz || q.topic.id.equals(a.topic.id), "Mini-quiz questions must use its topic");
      q.difficulty = x.difficulty();
      q.text = x.text();
      q.explanation = x.explanation();
      for (OptionInput oi : x.options()) {
        QuestionOption o = new QuestionOption();
        o.question = q;
        o.text = oi.text();
        o.correct = oi.correct();
        q.options.add(o);
      }
      a.questions.add(q);
    }
    return assessmentView(assessments.saveAndFlush(a), true);
  }

  public void deleteAssessment(Long id) {
    access.lockCurrent(Role.TEACHER);
    Assessment a = found(assessments.lockById(id));
    access.teacher(a.createdBy);
    if (attempts.existsByAssessmentId(id)) {
      a.archived = true;
      a.published = false;
    } else assessments.delete(a);
  }

  public static MaterialView materialView(LearningMaterial m) {
    return new MaterialView(m.id, m.topic.id, m.topic.name, m.title, m.type, m.urlOrContent);
  }

  public List<MaterialView> materials() {
    Set<Long> ids = new HashSet<>();
    visibleTopics().forEach(t -> ids.add(t.id));
    return materials.findAll().stream()
        .filter(m -> !m.archived && ids.contains(m.topic.id))
        .map(CatalogService::materialView)
        .toList();
  }

  public MaterialView saveMaterial(Long id, MaterialInput d) {
    access.lockCurrent(Role.TEACHER);
    LearningMaterial m = id == null ? new LearningMaterial() : found(materials.findById(id));
    if (id != null) access.teacher(m.topic.teacher);
    m.topic = ownedTopic(d.topicId());
    m.title = d.title();
    m.type = d.type();
    m.urlOrContent = d.urlOrContent();
    if (m.type == MaterialType.LINK || m.type == MaterialType.VIDEO)
      require(
          m.urlOrContent.matches("https?://[^\\s]+"), "Links must start with http:// or https://");
    return materialView(materials.save(m));
  }

  public void deleteMaterial(Long id) {
    access.lockCurrent(Role.TEACHER);
    var m = found(materials.findById(id));
    access.teacher(m.topic.teacher);
    m.archived = true;
  }
}
