package com.csit321g1.thebackburners.gapmap.service;

import com.csit321g1.thebackburners.gapmap.dto.Dtos.Answer;
import com.csit321g1.thebackburners.gapmap.dto.Dtos.Submission;
import com.csit321g1.thebackburners.gapmap.entity.*;
import com.csit321g1.thebackburners.gapmap.repository.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "app.final-demo.mode")
public class FinalDemoSeed implements CommandLineRunner {
  private static final Logger log = LoggerFactory.getLogger(FinalDemoSeed.class);
  private static final String DOMAIN = "@final-demo-v2.gapmap.test";
  private static final String TEACHER = "Demo Teacher";
  private static final List<String> STUDENTS = List.of("Jamie", "Alex", "Morgan", "Taylor", "Casey");
  private static final List<String> CLASS_NAMES = List.of(
      "Programming Fundamentals", "Conditional Statements", "Loops and Iteration");
  private static final List<String> CODES = List.of("GMV2PF60", "GMV2CS60", "GMV2LI60");
  private static final List<Set<Integer>> ENROLLMENT = List.of(
      Set.of(0, 1, 2), Set.of(0, 1), Set.of(0, 2), Set.of(1, 2), Set.of(0));
  private static final List<Integer> JAMIE_RIGHT = List.of(5, 4, 3, 5, 3, 2, 3, 1, -1, 4, 3, 2, -1, -1);
  private static final String LIVE = "Programming Fundamentals Review";
  private static final String DRAFT = "Conditional Boundaries Mini-Quiz";

  private final UserRepository users;
  private final ClassRoomRepository classes;
  private final TopicRepository topics;
  private final AssessmentRepository assessments;
  private final LearningMaterialRepository materials;
  private final AttemptService attempts;
  private final StudyPathService paths;
  private final PasswordEncoder passwords;
  private final String mode;
  private final String password;

  public FinalDemoSeed(UserRepository users, ClassRoomRepository classes, TopicRepository topics,
      AssessmentRepository assessments, LearningMaterialRepository materials, AttemptService attempts,
      StudyPathService paths, PasswordEncoder passwords,
      @Value("${app.final-demo.mode}") String mode,
      @Value("${FINAL_DEMO_PASSWORD:}") String password) {
    this.users = users;
    this.classes = classes;
    this.topics = topics;
    this.assessments = assessments;
    this.materials = materials;
    this.attempts = attempts;
    this.paths = paths;
    this.passwords = passwords;
    this.mode = mode;
    this.password = password;
  }

  @Bean
  static BeanFactoryPostProcessor validateFinalDemoSettings(Environment env) {
    return factory -> {
      if (!Set.of("plan", "apply").contains(env.getProperty("app.final-demo.mode", ""))
          || env.getProperty("app.seed", Boolean.class, true)
          || env.getProperty("spring.flyway.enabled", Boolean.class, false)
          || !"validate".equals(env.getProperty("spring.jpa.hibernate.ddl-auto"))
          || !"never".equals(env.getProperty("spring.sql.init.mode"))
          || !env.getProperty("spring.datasource.url", "").startsWith("jdbc:postgresql:")) {
        throw new IllegalStateException(
            "Final demo requires plan or apply mode, PostgreSQL, schema validation only, and the legacy seed off");
      }
    };
  }

  @Override
  @Transactional
  public void run(String... args) throws IOException {
    var specifications = content();
    var accountNames = new ArrayList<>(List.of(TEACHER));
    accountNames.addAll(STUDENTS);
    var existing = accountNames.stream().map(name -> users.findByEmail(email(name))).toList();
    var existingClasses = CODES.stream().map(classes::findByJoinCode).toList();
    if (existing.stream().anyMatch(Optional::isPresent)
        || existingClasses.stream().anyMatch(Optional::isPresent)) {
      var owner = existing.get(0).orElse(null);
      boolean ownSeed = owner != null && owner.role == Role.TEACHER
          && owner.name.equals(TEACHER)
          && java.util.stream.IntStream.range(0, STUDENTS.size()).allMatch(i ->
              existing.get(i + 1).filter(s -> s.role == Role.STUDENT && s.name.equals(STUDENTS.get(i))).isPresent())
          && existingClasses.stream().allMatch(c -> c.isPresent()
              && c.get().teacher.id.equals(owner.id));
      if (!ownSeed) throw new IllegalStateException("Final demo namespace has existing records");
      log.info("Final demo namespace already exists. No rows changed.");
      return;
    }

    printPlan(specifications);
    if (mode.equals("plan")) return;
    int bytes = password.getBytes(StandardCharsets.UTF_8).length;
    if (password.length() < 16 || bytes > 72) {
      throw new IllegalStateException("Set FINAL_DEMO_PASSWORD to 16 or more characters and at most 72 UTF-8 bytes");
    }
    var teacher = user(TEACHER, Role.TEACHER);
    var students = STUDENTS.stream().map(name -> user(name, Role.STUDENT)).toList();

    List<ClassRoom> rooms = new ArrayList<>();
    for (int i = 0; i < CLASS_NAMES.size(); i++) {
      var c = new ClassRoom();
      c.name = CLASS_NAMES.get(i);
      c.joinCode = CODES.get(i);
      c.teacher = teacher;
      for (int s = 0; s < STUDENTS.size(); s++) {
        if (ENROLLMENT.get(s).contains(i)) c.students.add(students.get(s));
      }
      rooms.add(classes.save(c));
    }

    List<Topic> topicRows = new ArrayList<>();
    List<Assessment> quizzes = new ArrayList<>();
    for (int i = 0; i < specifications.size(); i++) {
      var spec = specifications.get(i);
      var t = new Topic();
      t.teacher = teacher;
      t.name = spec.name();
      t.description = spec.lesson();
      for (int index : spec.prerequisites()) {
        if (index >= i) throw new IllegalStateException("Prerequisites must precede dependent topics");
        t.prerequisites.add(topicRows.get(index));
      }
      topicRows.add(topics.save(t));
      material(t, MaterialType.LESSON, spec.lesson());
      material(t, MaterialType.PRACTICE, spec.practice());
      quizzes.add(quiz(teacher, rooms.get(roomFor(i)), t, quizTitle(t.name), true, spec.questions()));
    }

    quiz(teacher, rooms.get(0), topicRows.get(0), LIVE, true, List.of(
        new Prompt("Which step should come first when calculating an average?",
            "Read the values", "Print the average", "Add the result to itself",
            "The calculation needs input values before it can produce any result."),
        new Prompt("For values 4 and 6, what should an average algorithm output?",
            "5", "10", "2", "Add the values and divide by how many values you added."),
        new Prompt("Why trace an algorithm with sample inputs?",
            "To check that each step leads to the expected output",
            "To remove the need for testing", "To change the programming language",
            "Tracing lets you compare intermediate values and the final result with your prediction.")));
    quiz(teacher, rooms.get(1), topicRows.get(5), DRAFT, false, List.of(
        new Prompt("Which test includes 18 in the eligible ages?", "age >= 18", "age > 18",
            "age < 18", "A greater-than-or-equal comparison includes the boundary."),
        new Prompt("Which comparison is true when n is 1?", "n <= 1", "n < 1", "n == 0",
            "One is equal to the inclusive upper bound."),
        new Prompt("When is print(n) reached in if (n != 0) { print(n); }?",
            "When n is nonzero", "Only when n is zero", "Whenever n is positive",
            "Every nonzero value satisfies inequality with zero, including negative numbers.")));

    Instant start = Instant.now().minus(28, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
    for (int s = 0; s < students.size(); s++) {
      User student = students.get(s);
      for (int i = 0; i < quizzes.size(); i++) {
        int correct = rightCount(s, i, specifications.get(i).questions().size());
        if (correct < 0) continue;
        Assessment a = quizzes.get(i);
        submit(student, a, correct, s, i, 1, start.plus(i + 5L, ChronoUnit.DAYS));
        if (i == 0) {
          // A later result supersedes the original attempt for this assessment only.
          submit(student, a, correct, s, i, 2, start.plus(22, ChronoUnit.DAYS));
        }
      }
      var path = paths.generateStudyPath(student.id);
      if (s == 0) {
        path.stream().filter(r -> r.gap.topic.name.equals("Operators and Expressions"))
            .findFirst().ifPresent(r -> r.status = Status.DONE);
      }
    }
    log.info("Final demo seed staged in a single transaction");
  }

  private void submit(User student, Assessment a, int correct, int s, int i, int round, Instant at) {
    int target = i == 0 && round == 1 ? Math.max(0, correct - 2) : correct;
    List<Answer> answers = new ArrayList<>();
    for (int q = 0; q < a.questions.size(); q++) {
      var question = a.questions.get(q);
      boolean right = (q + s + i) % a.questions.size() < target;
      var option = question.options.stream().filter(o -> o.correct == right).findFirst().orElseThrow();
      var confidence = ConfidenceLevel.values()[(q + s + i) % 3];
      answers.add(new Answer(question.id, option.id, confidence));
    }
    var submission = new Submission("final-demo-v2-" + i + "-" + round, a.id, answers);
    attempts.recordSubmission(student, a, submission, at, AttemptService.fingerprint(submission));
  }

  private Assessment quiz(User teacher, ClassRoom room, Topic topic, String title,
      boolean published, List<Prompt> prompts) {
    var a = new Assessment();
    a.title = title;
    a.description = title.equals(LIVE)
        ? "Live demonstration: trace a short algorithm and rate your confidence."
        : "Check your understanding of " + topic.name + " using short Java examples.";
    a.topic = topic;
    a.classRoom = room;
    a.createdBy = teacher;
    a.published = published;
    a.miniQuiz = true;
    for (var prompt : prompts) {
      var q = new Question();
      q.assessment = a;
      q.topic = topic;
      q.text = prompt.question();
      q.explanation = prompt.explanation();
      int index = a.questions.size();
      q.difficulty = index < 2 ? Difficulty.EASY : index < 4 ? Difficulty.MEDIUM : Difficulty.HARD;
      var choices = new ArrayList<>(List.of(prompt.correct(), prompt.firstWrong(), prompt.secondWrong()));
      Collections.rotate(choices, index % choices.size());
      for (String choice : choices) {
        var option = new QuestionOption();
        option.question = q;
        option.text = choice;
        option.correct = choice.equals(prompt.correct());
        q.options.add(option);
      }
      a.questions.add(q);
    }
    return assessments.saveAndFlush(a);
  }

  private User user(String name, Role role) {
    var u = new User();
    u.name = name;
    u.email = email(name);
    u.role = role;
    u.passwordHash = passwords.encode(password);
    return users.save(u);
  }

  private void material(Topic topic, MaterialType type, String content) {
    var material = new LearningMaterial();
    material.topic = topic;
    material.type = type;
    material.title = materialTitle(topic.name, type);
    material.urlOrContent = (type == MaterialType.LESSON ? "Introductory difficulty. " : "Intermediate difficulty. ")
        + content;
    materials.save(material);
  }

  private static String email(String name) {
    return (name.equals(TEACHER) ? "teacher" : name.toLowerCase(Locale.ROOT)) + DOMAIN;
  }

  private static String materialTitle(String topic, MaterialType type) {
    return (type == MaterialType.LESSON ? "Understand " : "Practice ") + topic;
  }

  private static int roomFor(int index) {
    return index < 4 ? 0 : index < 9 ? 1 : 2;
  }

  private static String quizTitle(String topic) {
    return (topic.equals("Nested Conditional Statements") ? "Nested Conditionals" : topic) + " Quiz";
  }

  private static int rightCount(int student, int topic, int questionCount) {
    if (!ENROLLMENT.get(student).contains(roomFor(topic))) return -1;
    return student == 0 ? JAMIE_RIGHT.get(topic) : (topic + student * 2) % (questionCount + 1);
  }

  private static List<TopicSpec> content() throws IOException {
    var input = Objects.requireNonNull(FinalDemoSeed.class.getResourceAsStream("/final-demo-questions.txt"));
    List<TopicSpec> topics = new ArrayList<>();
    try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
      for (String line; (line = reader.readLine()) != null; ) {
        if (line.isBlank() || line.startsWith("#")) continue;
        String[] parts = line.split("\\|", -1);
        if (line.startsWith("@ ")) {
          if (parts.length != 4) throw new IOException("Malformed demo topic: " + line);
          List<Integer> prerequisites = parts[1].isEmpty() ? List.of()
              : Arrays.stream(parts[1].split(",")).map(n -> Integer.parseInt(n) - 1).toList();
          topics.add(new TopicSpec(parts[0].substring(2), prerequisites, parts[2], parts[3], new ArrayList<>()));
        } else {
          if (parts.length != 5 || topics.isEmpty()) throw new IOException("Malformed demo question: " + line);
          topics.get(topics.size() - 1).questions().add(new Prompt(parts[0], parts[1], parts[2], parts[3], parts[4]));
        }
      }
    }
    if (topics.size() != JAMIE_RIGHT.size()) throw new IOException("Unexpected demo topic count");
    return topics;
  }

  private static void printPlan(List<TopicSpec> specifications) {
    log.info("Final demo {} and student accounts {}", email(TEACHER), STUDENTS.stream().map(FinalDemoSeed::email).toList());
    for (int i = 0; i < CLASS_NAMES.size(); i++) {
      final int room = i;
      log.info("Class {} [{}], students {}", CLASS_NAMES.get(i), CODES.get(i),
          STUDENTS.stream().filter(name -> ENROLLMENT.get(STUDENTS.indexOf(name)).contains(room)).toList());
    }
    for (int i = 0; i < specifications.size(); i++) {
      var spec = specifications.get(i);
      log.info("{} / {} / published / {} questions / prerequisites {} / materials [{}, {}]",
          CLASS_NAMES.get(roomFor(i)), quizTitle(spec.name()), spec.questions().size(),
          spec.prerequisites().stream().map(index -> specifications.get(index).name()).toList(),
          materialTitle(spec.name(), MaterialType.LESSON), materialTitle(spec.name(), MaterialType.PRACTICE));
      for (int s = 0; s < STUDENTS.size(); s++) {
        int right = rightCount(s, i, spec.questions().size());
        if (right >= 0) {
          log.info("  Attempt for {}: {} correct of {}", STUDENTS.get(s), right, spec.questions().size());
          if (i == 0) log.info("  Earlier attempt for {}: {} correct", STUDENTS.get(s), Math.max(0, right - 2));
        }
      }
    }
    log.info("{} / {} / published / 3 questions / reserved live quiz", CLASS_NAMES.get(0), LIVE);
    log.info("{} / {} / draft / 3 questions", CLASS_NAMES.get(1), DRAFT);
    log.info("Topic results, scores, gaps and study paths will be calculated by existing services.");
  }

  private record Prompt(String question, String correct, String firstWrong, String secondWrong, String explanation) {}

  private record TopicSpec(String name, List<Integer> prerequisites, String lesson,
      String practice, List<Prompt> questions) {}
}
