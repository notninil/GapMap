import { useEffect, useRef, useState } from "react";
import LearningJourney from "../components/LearningJourney";
import { Link, useParams } from "react-router-dom";
import {
  ArrowRight,
  ArrowUpRight,
  Target,
  TrendingUp,
  ClipboardCheck,
  Route,
  CheckCircle2,
  BookOpen,
  Lightbulb,
  Download,
  Users,
  AlertTriangle,
  Check,
} from "lucide-react";
import { useAuth } from "../App";
import { api, errorMessage } from "../api/client";
import {
  useData,
  Load,
  Heading,
  Metric,
  TopicBars,
  ProgressChart,
  RecentAttempts,
  CardTitle,
  CardScroll,
  Badge,
  Empty,
  ErrorBox,
  percent,
  date,
  label,
  downloadCSV,
} from "../components/UI";
function startJourneyOrbits(art) {
  const tracks = [...art.querySelectorAll(".orbit")];
  const orbits = [
    { node: art.querySelector(".journey-node.middle"), track: 0, turn: 360, entrance: 2800, period: 28000 },
    { node: art.querySelector(".journey-node.last"), track: 1, turn: -360, entrance: 3300, period: 33000 },
  ];
  function measure({ node, track }) {
    const ring = tracks[track].getBoundingClientRect();
    const bounds = node.getBoundingClientRect();
    const transform = getComputedStyle(node).transform;
    const { e, f } = new DOMMatrix(transform === "none" ? undefined : transform);
    const x = ring.left + ring.width / 2 - (bounds.left + bounds.width / 2 - e);
    const y = ring.top + ring.height / 2 - (bounds.top + bounds.height / 2 - f);
    node.style.setProperty("--journey-x", `${x}px`);
    node.style.setProperty("--journey-y", `${y}px`);
    node.style.setProperty("--journey-radius", `${(ring.width + tracks[track + 1].offsetWidth) / 4}px`);
    return Math.atan2(-y, -x) * 180 / Math.PI;
  }

  const start = document.timeline.currentTime;
  const animations = orbits.flatMap((orbit) => {
    const { node, turn, entrance, period } = orbit;
    const angle = measure(orbit);
    // Counter-rotate the node so its icon stays upright as its center travels.
    const position = (degrees) =>
      `translate(var(--journey-x), var(--journey-y)) rotate(${degrees}deg) translateX(var(--journey-radius)) rotate(${-degrees}deg)`;
    const frames = [{ transform: position(angle) }, { transform: position(angle + turn) }];

    // Match the entrance's ending angular velocity to the linear orbit.
    const easing = `cubic-bezier(.35, 0, .6, ${1 - 0.4 * entrance / period})`;
    const intro = node.animate(frames, { duration: entrance, easing });
    const loop = node.animate(frames, { delay: entrance, duration: period, iterations: Infinity });
    intro.startTime = loop.startTime = start;
    return [intro, loop];
  });

  const observer = new ResizeObserver(() => orbits.forEach(measure));
  observer.observe(art);
  return () => {
    observer.disconnect();
    animations.forEach((animation) => animation.cancel());
  };
}

function animateStudentJourney(art) {
  if (!art) return;

  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
  let stop = () => {};

  function syncMotion() {
    stop();
    if (reducedMotion.matches) return;

    let cancelled = false;
    let frame;
    let stopOrbits;
    // The hero's height depends on its text wrapping after fonts load.
    document.fonts.ready.then(() => {
      if (cancelled || reducedMotion.matches) return;
      frame = requestAnimationFrame(() => {
        if (!reducedMotion.matches) stopOrbits = startJourneyOrbits(art);
      });
    });
    stop = () => {
      cancelled = true;
      cancelAnimationFrame(frame);
      stopOrbits?.();
    };
  }

  syncMotion();
  reducedMotion.addEventListener("change", syncMotion);
  return () => {
    stop();
    reducedMotion.removeEventListener("change", syncMotion);
  };
}

const nightGreeting = "Hello, night owl! Ready for a little late-night learning?";
const greetings = [
  [5, nightGreeting],
  [12, "Good morning! Ready to start your day with something new?"],
  [17, "Good afternoon! Let's make some progress today."],
  [21, "Good evening! There's always something new to discover."],
  [29, nightGreeting],
];

function greetingAt(time) {
  return greetings.find(([end]) => time.getHours() < end);
}

function useLocalGreeting() {
  const [message, setMessage] = useState(() => greetingAt(new Date())[1]);

  useEffect(() => {
    let timer;
    function sync() {
      clearTimeout(timer);
      const now = new Date();
      const [end, text] = greetingAt(now);
      setMessage(text);
      const next = new Date(now);
      next.setHours(end, 0, 0, 0);
      timer = setTimeout(sync, Math.max(100, next - now));
    }
    sync();
    document.addEventListener("visibilitychange", sync);
    window.addEventListener("focus", sync);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", sync);
      window.removeEventListener("focus", sync);
    };
  }, []);

  return message;
}

export function StudentDashboard() {
  const state = useData("/dashboards/student");
  const { user } = useAuth();
  const greeting = useLocalGreeting();
  const firstName = user?.name?.trim().split(/\s+/)[0];
  return (
    <Load state={state}>
      {(d) => {
        const strong = d.mastery.filter(
          (t) => t.masteryLevel === "STRONG",
        ).length;
        const pending = d.recommendations.filter((r) => r.status === "PENDING");
        const latest = d.attempts.at(-1);
        return (
          <>
            <Heading
              className="student-dashboard-greeting"
              eyebrow={false}
              title={firstName ? `Hi, ${firstName}!` : "Hi there!"}
              description={greeting}
            >
              <Link className="primary" to="/assessments">
                Take an assessment <ArrowUpRight size={17} />
              </Link>
            </Heading>
            <div className="hero-card">
              <div>
                <span className="pill">YOUR NEXT CHAPTER</span>
                <h2>
                  {pending.length
                    ? "A small step toward a stronger foundation."
                    : "You’re ready for your next challenge."}
                </h2>
                <p>
                  {pending.length
                    ? `Start with ${pending[0].topic}. Your learning path puts the foundations first, so every next step feels a little easier.`
                    : "Take an assessment to discover your strengths and find the topics worth practicing."}
                </p>
                <Link
                  to={pending.length ? "/study-path" : "/assessments"}
                  className="hero-link"
                >
                  {pending.length
                    ? "Continue my learning path"
                    : "Explore assessments"}{" "}
                  <ArrowRight size={17} />
                </Link>
              </div>
              <div className="journey-art" ref={animateStudentJourney} aria-hidden="true">
                <div className="orbit one" />
                <div className="orbit two" />
                <div className="orbit three" />
                <span className="journey-node first">
                  <Check size={20} />
                </span>
                <span className="journey-node middle">
                  <BookOpen size={25} />
                </span>
                <span className="journey-node last">
                  <Target size={23} />
                </span>
                <span className="art-label">One step closer.</span>
              </div>
            </div>
            <div className="metrics student-dashboard-metrics">
              <Metric
                title="Latest assessment"
                countUp
                value={latest ? percent(latest.totalScore) : "—"}
                note={latest ? latest.assessment : "Your starting point awaits"}
                icon={ClipboardCheck}
              />
              <Metric
                title="Strong topics"
                countUp
                value={`${strong} / ${d.mastery.length}`}
                note="Keep building on what you know"
                icon={Target}
              />
              <Metric
                title="Topics to work on"
                countUp
                value={new Set(d.gaps.map((g) => g.topicId)).size}
                note="Opportunities for your next step"
                icon={Route}
              />
              <Metric
                title="Activities completed"
                countUp
                value={
                  d.recommendations.filter((r) => r.status === "DONE").length
                }
                note="In your current learning path"
                icon={CheckCircle2}
              />
            </div>
            <div className="dashboard-grid">
              <section className="card">
                <CardTitle
                  title="Your topic map"
                  subtitle="Based on your latest result in each topic"
                  to="/progress"
                  link="Explore"
                />
                {d.mastery.length > 0 ? (
                  <CardScroll label="Your topic map" className="overview-topic-list">
                    <TopicBars topics={d.mastery} />
                  </CardScroll>
                ) : (
                  <TopicBars topics={d.mastery} />
                )}
                <div className="legend">
                  <span className="green-dot" />
                  Strong
                  <span className="amber-dot" />
                  Developing
                  <span className="red-dot" />
                  Needs practice
                </div>
              </section>
              <section className="card">
                <CardTitle
                  title="Progress, one attempt at a time"
                  subtitle="Every attempt is another step forward"
                  to="/progress"
                  link="Details"
                />
                <ProgressChart attempts={d.attempts} topics={d.mastery} />
                <div className="insight">
                  <Lightbulb size={19} />
                  <p>
                    Progress is personal. Focus on understanding one topic at a
                    time.
                  </p>
                </div>
              </section>
            </div>
            <div className="dashboard-grid wide-left">
              <section className="card">
                <CardTitle
                  title="Recent assessments"
                  subtitle="A little reflection goes a long way"
                />
                <RecentAttempts attempts={d.attempts} />
              </section>
              <section className="card next-card">
                <div className="icon-box">
                  <Route />
                </div>
                <p className="eyebrow">UP NEXT FOR YOU</p>
                <h2>
                  {pending[0]?.material.title || "Find your starting point"}
                </h2>
                <p>
                  {pending[0]?.explanation ||
                    "Your first assessment will help us build a path around your needs."}
                </p>
                <Link
                  className="secondary"
                  to={pending.length ? "/study-path" : "/assessments"}
                >
                  Let’s get started <ArrowRight size={16} />
                </Link>
              </section>
            </div>
          </>
        );
      }}
    </Load>
  );
}
export function TeacherDashboard() {
  const state = useData("/dashboards/teacher");
  const classes = useData("/classes");
  const [classroom, setClassroom] = useState("");
  const [search, setSearch] = useState("");
  const memberships = new Map();
  for (const c of classes.data ?? []) {
    for (const student of c.students) {
      if (!memberships.has(student.id)) memberships.set(student.id, []);
      memberships.get(student.id).push(c);
    }
  }
  return (
    <Load state={state}>
      {(d) => {
        const visibleStudents = d.students.filter(({ student }) =>
          student.name.toLowerCase().includes(search.trim().toLowerCase()) &&
          (!classroom || memberships.get(student.id)?.some((c) => String(c.id) === classroom)),
        );
        const classroomMastery = new Map();
        const assessedTopics = new Set();
        if (classroom) {
          for (const student of visibleStudents) {
            const latest = new Map();
            for (const attempt of student.attempts) {
              if (String(attempt.classRoomId) !== classroom) continue;
              for (const topic of attempt.topics) {
                latest.set(topic.topicId, topic);
                assessedTopics.add(topic.topicId);
              }
            }
            classroomMastery.set(student.student.id, latest);
          }
        }
        const mapTopics = classroom
          ? d.topics.filter((topic) => assessedTopics.has(topic.topicId))
          : d.topics;
        const support = d.students.filter((s) =>
          s.mastery.some((t) => t.masteryLevel === "NEEDS_PRACTICE"),
        );
        return (
          <>
            <Heading
              eyebrow="SEE THE PATTERNS. SUPPORT THE PERSON."
              title="A clearer view of your classroom."
              description="Turn learning insights into meaningful next steps."
            >
              <Link to="/assessments/new" className="primary">
                Create assessment <ArrowUpRight size={17} />
              </Link>
            </Heading>
            <div className="metrics">
              <Metric
                title="Students"
                countUp
                value={d.students.length}
                note="Across your classes"
                icon={Users}
              />
              <Metric
                title="Assessments"
                countUp
                value={d.assessmentCount}
                note="Including topic mini-quizzes"
                icon={ClipboardCheck}
              />
              <Metric
                title="May need support"
                countUp
                value={support.length}
                note="At least one topic needs practice"
                icon={Target}
              />
              <Metric
                title="Topics assessed"
                countUp
                value={d.topics.length}
                note="Based on latest student results"
                icon={TrendingUp}
              />
            </div>
            <section className="card">
              <CardTitle
                title="The classroom learning map"
                subtitle="Latest mastery by student and topic. Select a name to see their report."
              />
              <div className="toolbar assessment-filters">
                <Load state={classes}>
                  {(owned) => (
                    <label>
                      Classroom
                      <select value={classroom} onChange={(e) => setClassroom(e.target.value)}>
                        <option value="">All Classrooms</option>
                        {owned.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                      </select>
                    </label>
                  )}
                </Load>
                <label>
                  Search students
                  <input value={search} onChange={(e) => setSearch(e.target.value)} />
                </label>
              </div>
              <p className="muted" role="status">
                {visibleStudents.length} matching {visibleStudents.length === 1 ? "student" : "students"}
              </p>
              {visibleStudents.length ? (
                <CardScroll label="Classroom learning map" className="table-wrap">
                  <table className="heatmap">
                    <thead>
                      <tr>
                        <th>Student</th>
                        {mapTopics.map((t) => (
                          <th key={t.topicId}>{t.topic}</th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {visibleStudents.map((s) => (
                        <tr key={s.student.id}>
                          <td>
                            <Link
                              className="text-link"
                              to={"/students/" + s.student.id}
                            >
                              {s.student.name} <ArrowUpRight size={13} />
                            </Link>
                            <div className="muted">
                              {memberships.get(s.student.id)?.map((c) => c.name).join(", ")}
                            </div>
                          </td>
                          {mapTopics.map((t) => {
                            const result = classroom
                              ? classroomMastery.get(s.student.id)?.get(t.topicId)
                              : s.mastery.find((m) => m.topicId === t.topicId);
                            return (
                              <td key={t.topicId}>
                                {result ? (
                                  <span
                                    title={label(result.masteryLevel)}
                                    className={
                                      "heat-cell " +
                                      result.masteryLevel.toLowerCase()
                                    }
                                  >
                                    {percent(result.scorePercent)}
                                  </span>
                                ) : (
                                  <span title="Not assessed" className="muted">
                                    —
                                  </span>
                                )}
                              </td>
                            );
                          })}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </CardScroll>
              ) : (
                <Empty title={d.students.length ? "No matching students" : "Invite your first students"}>
                  {d.students.length
                    ? "Try another classroom or search."
                    : "Create a class and share its join code."}
                </Empty>
              )}
              <div className="legend">
                <span className="green-dot" />
                Strong
                <span className="amber-dot" />
                Developing
                <span className="red-dot" />
                Needs practice
              </div>
            </section>
            <div className="dashboard-grid">
              <section className="card">
                <CardTitle
                  title="Where support matters most"
                  subtitle="Topics ordered from lowest to highest class average"
                />
                {d.topics.length ? (
                  <CardScroll label="Topics needing support">
                    {d.topics.map((t) => (
                      <div className="weak-topic" key={t.topicId}>
                        <div className="row">
                          <strong>{t.topic}</strong>
                          <b>{percent(t.average)}</b>
                        </div>
                        <div className="track">
                          <div
                            className="developing"
                            style={{ width: t.average + "%" }}
                          />
                        </div>
                        <small>
                          {t.needsSupport} need practice · {t.misconceptions}{" "}
                          possible misconceptions · {t.assessed} assessed
                        </small>
                      </div>
                    ))}
                  </CardScroll>
                ) : (
                  <Empty title="No results yet">
                    Class insights appear after students submit.
                  </Empty>
                )}
              </section>
              <section className="card">
                <CardTitle
                  title="A little extra attention"
                  subtitle="Students with a topic currently below Developing"
                />
                {support.length ? (
                  <CardScroll label="Students needing support">
                    {support.map((s) => (
                      <Link
                        key={s.student.id}
                        to={"/students/" + s.student.id}
                        className="student-row"
                      >
                        <div className="avatar">{s.student.name[0]}</div>
                        <div>
                          <strong>{s.student.name}</strong>
                          <small>
                            {s.mastery
                              .filter((t) => t.masteryLevel === "NEEDS_PRACTICE")
                              .map((t) => t.topic)
                              .join(", ")}
                          </small>
                        </div>
                        <ArrowUpRight size={18} />
                      </Link>
                    ))}
                  </CardScroll>
                ) : (
                  <Empty title="No support flags">
                    No assessed students currently have a topic marked Needs
                    practice.
                  </Empty>
                )}
              </section>
            </div>
          </>
        );
      }}
    </Load>
  );
}
export function Progress() {
  const state = useData("/progress");
  return (
    <Load state={state}>
      {(d) => (
        <>
          <Heading
            title="Look how far you’ve come."
            description="Your complete assessment history, topic by topic."
          />
          <section className="card">
            <CardTitle
              title="Your learning over time"
              subtitle="Gaps in a line mean that topic was not assessed in that attempt."
            />
            <ProgressChart
              attempts={d.attempts}
              topics={d.mastery}
              height={350}
            />
          </section>
          <div className="dashboard-grid">
            <section className="card">
              <CardTitle title="Current topic mastery" />
              <CardScroll label="Current topic mastery">
                <TopicBars topics={d.mastery} />
              </CardScroll>
            </section>
            <section className="card">
              <CardTitle title="All attempts" />
              {d.attempts.length ? (
                <CardScroll label="All attempts" className="attempt-list">
                  {[...d.attempts].reverse().map((a) => (
                    <Link
                      to={"/results/" + a.id}
                      key={a.id}
                      className="student-row"
                    >
                      <div>
                        <strong>{a.assessment}</strong>
                        <small>
                          {date(a.submittedAt)} ·{" "}
                          {a.miniQuiz ? "Mini-quiz" : "Assessment"}
                        </small>
                      </div>
                      <b>{percent(a.totalScore)}</b>
                      <ArrowUpRight size={16} />
                    </Link>
                  ))}
                </CardScroll>
              ) : (
                <Empty />
              )}
            </section>
          </div>
        </>
      )}
    </Load>
  );
}
export function StudentReport() {
  const { id } = useParams(),
    state = useData("/students/" + id + "/report");
  return (
    <Load state={state}>
      {(d) => (
        <>
          <Heading
            eyebrow="INDIVIDUAL LEARNING REPORT"
            title={d.student.name}
            description={d.student.email}
          >
            <button
              className="secondary"
              onClick={() =>
                downloadCSV("gapmap-student-report.csv", [
                  ["Student", "Topic", "Latest score", "Mastery"],
                  ...d.mastery.map((t) => [
                    d.student.name,
                    t.topic,
                    t.scorePercent,
                    t.masteryLevel,
                  ]),
                ])
              }
            >
              <Download size={17} /> Export CSV
            </button>
          </Heading>
          <div className="dashboard-grid">
            <section className="card">
              <CardTitle title="Latest topic mastery" />
              <CardScroll label="Latest topic mastery">
                <TopicBars topics={d.mastery} />
              </CardScroll>
            </section>
            <section className="card">
              <CardTitle title="Progress over time" />
              <ProgressChart attempts={d.attempts} topics={d.mastery} />
            </section>
          </div>
          <section className="card">
            <CardTitle
              title="Identified learning gaps"
              subtitle="Possible misconceptions are signals to investigate, not diagnoses."
            />
            {d.gaps.length ? (
              <CardScroll label="Identified learning gaps">
                <div className="gap-chips">
                  {d.gaps.map((g) => (
                    <div key={g.id}>
                      <strong>{g.topic}</strong>
                      <Badge value={g.gapType} />
                    </div>
                  ))}
                </div>
              </CardScroll>
            ) : (
              <Empty title="No current gaps" />
            )}
          </section>
          <section className="card">
            <CardTitle title="Assessment history" />
            <RecentAttempts attempts={d.attempts} />
          </section>
          <section className="card">
            <CardTitle title="Recommended next steps" />
            <CardScroll label="Recommended next steps">
              {d.recommendations.map((r) => (
                <div className="report-rec" key={r.id}>
                  <span className="step-number">{r.orderIndex}</span>
                  <div>
                    <strong>{r.material.title}</strong>
                    <p>{r.explanation}</p>
                  </div>
                  <Badge value={r.status} />
                </div>
              ))}
            </CardScroll>
          </section>
        </>
      )}
    </Load>
  );
}
export function Results() {
  const { id } = useParams(),
    state = useData("/results/" + id);
  return (
    <Load state={state}>
      {(d) => (
        <>
          <Heading
            eyebrow="ASSESSMENT REFLECTION"
            title={d.assessment}
            description={`Completed ${new Date(d.submittedAt).toLocaleString()}`}
          >
            <span className="result-score">
              {percent(d.totalScore)}
              <small>Overall score</small>
            </span>
          </Heading>
          <section className="card">
            <CardTitle
              title="The story behind your score"
              subtitle="Each topic is a new opportunity to understand a little more."
            />
            <CardScroll label="Topic scores">
              <TopicBars topics={d.topics} />
            </CardScroll>
          </section>
          <section className="card">
            <CardTitle
              title="Review your thinking"
              subtitle="Compare your answer, confidence, and the explanation."
            />
            <CardScroll label="Review your thinking" className="card-scroll--review">
              {d.answers.map((a, i) => (
                <div
                  className={
                    "answer-review " + (a.correct ? "correct" : "incorrect")
                  }
                  key={a.questionId}
                >
                  <div className="row">
                    <span className="eyebrow">QUESTION {i + 1}</span>
                    <Badge value={a.correct ? "CORRECT" : "INCORRECT"} />
                  </div>
                  <h3>{a.question}</h3>
                  <p>
                    Your answer: <strong>{a.selected}</strong>
                  </p>
                  {!a.correct && (
                    <p>
                      Correct answer: <strong>{a.correctAnswer}</strong>
                    </p>
                  )}
                  <small>Confidence: {label(a.confidence)}</small>
                  {a.misconception && (
                    <div className="misconception">
                      <Lightbulb size={17} />
                      Possible misconception: you were very sure of this incorrect
                      answer.
                    </div>
                  )}
                  <div className="explanation">{a.explanation}</div>
                </div>
              ))}
            </CardScroll>
          </section>
          <Link className="secondary" to="/">
            Back to overview <ArrowRight size={17} />
          </Link>
        </>
      )}
    </Load>
  );
}
export function StudyPath() {
  const classes = useData("/classes");
  const [selectedClassroom, setSelectedClassroom] = useState(() => {
    try {
      return sessionStorage.getItem("gapmap-selected-learning-classroom") || "";
    } catch {
      return "";
    }
  });
  const gaps = useData(selectedClassroom ? `/gaps?classroomId=${selectedClassroom}` : null);
  const recommendations = useData(
    selectedClassroom ? `/recommendations?classroomId=${selectedClassroom}` : null,
  );
  const quizzes = useData("/assessments");
  const [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  const requestInFlight = useRef(false);

  useEffect(() => {
    if (!classes.data?.length) return;
    if (
      selectedClassroom &&
      classes.data.some((c) => String(c.id) === selectedClassroom)
    ) return;
    const enrolled = [...classes.data].sort((a, b) =>
      a.id === b.id ? a.name.localeCompare(b.name) : a.id - b.id
    );
    setSelectedClassroom(String(enrolled[0].id));
  }, [classes.data, selectedClassroom]);

  useEffect(() => {
    if (!selectedClassroom) return;
    try {
      sessionStorage.setItem("gapmap-selected-learning-classroom", selectedClassroom);
    } catch {}
  }, [selectedClassroom]);

  async function updatePath(request) {
    if (requestInFlight.current || gaps.loading || recommendations.loading) return;
    requestInFlight.current = true;
    setBusy(true);
    setError("");
    try {
      await request();
      gaps.reload();
      recommendations.reload();
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      requestInFlight.current = false;
      setBusy(false);
    }
  }

  function toggle(activity) {
    updatePath(() =>
      api.patch("/recommendations/" + activity.id, {
        done: activity.status !== "DONE",
      })
    );
  }

  return (
    <Load state={classes}>
      {(enrolled) => {
        if (!enrolled.length) {
          return (
            <>
              <Heading
                eyebrow="YOUR PERSONALIZED STUDY PATH"
                title="A little direction goes a long way."
                description="Start with the foundations. Build toward the bigger picture."
              />
              <Empty title="Join a classroom to begin">
                Enroll in a classroom to receive a personalized learning journey.
              </Empty>
            </>
          );
        }
        const selected = enrolled.find((c) => String(c.id) === selectedClassroom);
        const pathState = gaps.loading || recommendations.loading
          ? { loading: true }
          : gaps.error
            ? { loading: false, error: gaps.error }
            : recommendations.error
              ? { loading: false, error: recommendations.error }
              : { loading: false, data: { gaps: gaps.data || [], recommendations: recommendations.data || [] } };
        return (
          <Load state={pathState}>
            {(d) => {
              const done = d.recommendations.filter((r) => r.status === "DONE").length;
              const percentage = d.recommendations.length
                ? Math.round((done / d.recommendations.length) * 100)
                : 0;
              const uniqueGaps = [...new Map(
                d.gaps.map((g) => [`${g.topicId}:${g.gapType}`, g]),
              ).values()];
              const grouped = [
                ["ROOT", "Root Gaps", "Strengthen foundational concepts first."],
                ["DIRECT", "Direct Gaps", "Improve topics that require additional practice."],
                ["MISCONCEPTION", "Possible Misconceptions",
                  "Review concepts that may have been misunderstood."],
              ].map(([type, title, subtitle]) => [
                type,
                title,
                subtitle,
                uniqueGaps
                  .filter((g) => g.gapType === type)
                  .sort((a, b) => a.topic.localeCompare(b.topic) || a.topicId - b.topicId),
              ]);
              return (
                <>
                  <Heading
                    eyebrow="YOUR PERSONALIZED STUDY PATH"
                    title="A little direction goes a long way."
                    description="Start with the foundations. Build toward the bigger picture."
                  >
                    <button
                      className="secondary"
                      disabled={busy || gaps.loading || recommendations.loading}
                      onClick={() =>
                        updatePath(() =>
                          api.post(`/recommendations/refresh?classroomId=${selectedClassroom}`)
                        )
                      }
                    >
                      Refresh learning path
                    </button>
                  </Heading>
                  <div className="toolbar assessment-filters study-path-classroom">
                    <label>
                      Classroom
                      <select
                        value={selectedClassroom}
                        onChange={(event) => setSelectedClassroom(event.target.value)}
                      >
                        {enrolled.map((c) => (
                          <option key={c.id} value={c.id}>{c.name}</option>
                        ))}
                      </select>
                    </label>
                    {selected && <span className="muted">{selected.name}</span>}
                  </div>
                  <div className="path-summary">
                    <div className="icon-box"><Route /></div>
                    <div>
                      <h2>{done} of {d.recommendations.length} activities complete</h2>
                      <p>Root gaps first, then direct gaps, then possible misconceptions.</p>
                    </div>
                    <span className="score-pill">{percentage}%</span>
                  </div>
                  <ErrorBox error={error} />
                  <div className="learning-gap-sections">
                    {grouped.map(([type, title, subtitle, items]) => (
                      <section className="card learning-gap-section" key={type}>
                        <CardTitle title={`${title} (${items.length})`} subtitle={subtitle} />
                        {items.length ? (
                          <CardScroll label={title}>
                            <div className="gap-chips study-path-topics">
                              {items.map((g) => (
                                <div key={`${g.topicId}:${g.gapType}`}>
                                  <strong>{g.topic}</strong>
                                  <Badge value={g.gapType} />
                                </div>
                              ))}
                            </div>
                          </CardScroll>
                        ) : (
                          <Empty title={`No ${title.toLowerCase()}`} />
                        )}
                      </section>
                    ))}
                  </div>
                  {!d.recommendations.length && (
                    <Empty
                      title={d.gaps.length ? "Materials are being prepared" : "Your next step starts with an assessment"}
                    >
                      {d.gaps.length
                        ? "Your teacher has not added materials for these gaps yet."
                        : "Complete an assessment to receive a study path."}
                    </Empty>
                  )}
                  {d.recommendations.length > 0 && (
                    <LearningJourney
                      activities={d.recommendations}
                      quizzes={quizzes.data}
                      busy={busy || gaps.loading || recommendations.loading}
                      onToggle={toggle}
                      error={error}
                    />
                  )}
                </>
              );
            }}
          </Load>
        );
      }}
    </Load>
  );
}
