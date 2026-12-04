import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Link } from "react-router-dom";
import { ArrowRight, ArrowUpRight, Check, CheckCircle2, Lightbulb, Play, X } from "lucide-react";
import { Badge, ErrorBox, label } from "./UI";

function ActivityDetails({ activity, quiz, expanded, onExpand, busy, onToggle, error, onClose, headingId, panelId, panelRef, onEnter, onLeave }) {
  const { material } = activity;
  return (
    <section
      id={panelId}
      ref={panelRef}
      role="dialog"
      aria-labelledby={headingId}
      className="card journey-details"
      onPointerEnter={onEnter}
      onPointerLeave={onLeave}
      onFocus={onEnter}
    >
      <div className="journey-details-header">
        <Badge value={activity.gapType} />
        <Badge value={activity.status} />
        <button type="button" className="icon-button" aria-label="Close activity details" onClick={onClose}>
          <X size={16} />
        </button>
      </div>
      <p className="muted">{activity.topic} · {label(material.type)}</p>
      <h2 id={headingId}>{material.title}</h2>
      <div className="why">
        <Lightbulb size={17} />
        <div>
          <strong>Why am I seeing this?</strong>
          <p>{activity.explanation}</p>
        </div>
      </div>
      <ErrorBox error={error} />
      <button type="button" className="text-link" aria-expanded={expanded} onClick={onExpand}>
        {expanded ? "Close activity" : "Open activity"} <ArrowRight size={16} />
      </button>
      {expanded && (
        <div className="lesson-content">
          {["LINK", "VIDEO"].includes(material.type) ? (
            <a href={material.urlOrContent} target="_blank" rel="noreferrer" className="text-link">
              Open learning resource <ArrowUpRight size={16} />
            </a>
          ) : (
            <p>{material.urlOrContent}</p>
          )}
        </div>
      )}
      <div className="path-actions">
        <button
          type="button"
          disabled={busy}
          className={activity.status === "DONE" ? "secondary" : "primary"}
          onClick={() => onToggle(activity)}
        >
          <CheckCircle2 size={16} />
          {activity.status === "DONE" ? "Mark as incomplete" : "Mark complete"}
        </button>
        {quiz && (
          <Link className="secondary" to={"/quiz/" + quiz.id}>
            <Play size={15} /> Check understanding
          </Link>
        )}
      </div>
    </section>
  );
}

export default function LearningJourney({ activities, quizzes, busy, onToggle, error }) {
  const [selection, setSelection] = useState(null);
  const [expanded, setExpanded] = useState(null);
  const panel = useRef(null);
  const scroller = useRef(null);
  const milestones = useRef(new Map());
  const closeTimer = useRef();
  const panelId = useId();
  const headingId = useId();
  const activity = activities.find((entry) => entry.id === selection?.id);
  const activeId = activity?.id;
  const pinned = selection?.pinned;

  function cancelClose() {
    window.clearTimeout(closeTimer.current);
  }

  function closeOnLeave(event) {
    if (event.pointerType !== "mouse" || pinned || panel.current?.contains(document.activeElement)) return;
    cancelClose();
    closeTimer.current = window.setTimeout(() => setSelection(null), 320);
  }

  function closeDetails() {
    cancelClose();
    milestones.current.get(activeId)?.focus({ preventScroll: true });
    setSelection(null);
  }

  useEffect(() => () => window.clearTimeout(closeTimer.current), []);

  useLayoutEffect(() => {
    const anchor = milestones.current.get(activeId);
    const details = panel.current;
    const viewport = scroller.current;
    if (!anchor || !details || !viewport) return;

    function position(event) {
      if (event?.target instanceof Node && details.contains(event.target)) return;
      const bounds = anchor.getBoundingClientRect();
      const track = viewport.getBoundingClientRect();
      const inset = 12;
      const gap = 7;
      const visible = bounds.right > Math.max(0, track.left) && bounds.left < Math.min(window.innerWidth, track.right) &&
        bounds.bottom > 0 && bounds.top < window.innerHeight;
      if (!visible) {
        setSelection(null);
        return;
      }

      const width = details.offsetWidth;
      const above = bounds.top - gap - inset;
      const below = window.innerHeight - bounds.bottom - gap - inset;
      const placeBelow = below >= details.scrollHeight || below >= above;
      const maxHeight = Math.max(0, placeBelow ? below : above);
      const availableLeft = Math.max(inset, track.left);
      const availableRight = Math.min(window.innerWidth - inset, track.right);
      const fitsTrack = availableRight - availableLeft >= width;
      const minLeft = fitsTrack ? availableLeft : inset;
      const maxLeft = (fitsTrack ? availableRight : window.innerWidth - inset) - width;
      const centered = bounds.left + (bounds.width - width) / 2;
      details.style.left = `${Math.max(minLeft, Math.min(centered, maxLeft))}px`;
      details.style.maxHeight = `${maxHeight}px`;
      details.style.top = `${placeBelow ? bounds.bottom + gap : bounds.top - gap - details.offsetHeight}px`;
    }

    function onOutside(event) {
      if (!details.contains(event.target) && !anchor.closest("li").contains(event.target)) setSelection(null);
    }

    function onEscape(event) {
      if (event.key !== "Escape") return;
      if (pinned || details.contains(document.activeElement)) anchor.focus({ preventScroll: true });
      setSelection(null);
    }

    position();
    if (pinned) details.querySelector("button")?.focus({ preventScroll: true });
    const observer = new ResizeObserver(position);
    observer.observe(details);
    observer.observe(viewport);
    window.addEventListener("resize", position);
    window.addEventListener("scroll", position, true);
    document.addEventListener("pointerdown", onOutside);
    document.addEventListener("keydown", onEscape);
    return () => {
      observer.disconnect();
      window.removeEventListener("resize", position);
      window.removeEventListener("scroll", position, true);
      document.removeEventListener("pointerdown", onOutside);
      document.removeEventListener("keydown", onEscape);
    };
  }, [activeId, pinned]);

  function navigate(event, index) {
    const targets = { ArrowLeft: index - 1, ArrowRight: index + 1, Home: 0, End: activities.length - 1 };
    if (!Object.hasOwn(targets, event.key)) return;
    event.preventDefault();
    cancelClose();
    setSelection(null);
    const target = activities[Math.max(0, Math.min(targets[event.key], activities.length - 1))];
    const button = milestones.current.get(target.id);
    button?.focus({ preventScroll: true });
    button?.scrollIntoView({ block: "nearest", inline: "nearest" });
  }

  return (
    <section className="card learning-journey" aria-label="Learning activities">
      <div className="card-title">
        <div>
          <h2>Learning activities</h2>
          <p>Scroll sideways or use the arrow keys to explore your activities.</p>
        </div>
      </div>
      <div className="journey-scroll" ref={scroller}>
        <ol className="journey-track">
          {activities.map((entry, index) => (
            <li
              key={entry.id}
              onPointerEnter={(event) => {
                if (event.pointerType !== "mouse" || pinned) return;
                cancelClose();
                setSelection({ id: entry.id, pinned: false });
              }}
              onPointerLeave={closeOnLeave}
            >
              {index < activities.length - 1 && (
                <svg className="journey-connector" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
                  <path d={index % 2 === 0 ? "M0 0 L100 100" : "M0 100 L100 0"} vectorEffect="non-scaling-stroke" />
                </svg>
              )}
              <button
                type="button"
                className="journey-milestone"
                data-status={entry.status}
                aria-haspopup="dialog"
                aria-expanded={activeId === entry.id}
                aria-controls={activeId === entry.id ? panelId : undefined}
                ref={(button) => {
                  if (button) milestones.current.set(entry.id, button);
                  else milestones.current.delete(entry.id);
                }}
                onKeyDown={(event) => navigate(event, index)}
                onClick={() => {
                  cancelClose();
                  setSelection(pinned && activeId === entry.id ? null : { id: entry.id, pinned: true });
                }}
              >
                <span className="journey-node-ring" aria-hidden="true">
                  {entry.status === "DONE" ? <Check size={21} /> : index + 1}
                </span>
                <span className="sr-only">Activity {index + 1}</span>
                <strong>{entry.topic}</strong>
                <span className="journey-status">{label(entry.status)}</span>
              </button>
            </li>
          ))}
        </ol>
      </div>
      {activity && createPortal(
        <ActivityDetails
          key={activity.id}
          activity={activity}
          quiz={quizzes?.find((entry) => entry.miniQuiz && entry.topicId === activity.topicId)}
          expanded={expanded === activity.id}
          onExpand={() => setExpanded(expanded === activity.id ? null : activity.id)}
          busy={busy}
          onToggle={onToggle}
          error={error}
          onClose={closeDetails}
          headingId={headingId}
          panelId={panelId}
          panelRef={panel}
          onEnter={cancelClose}
          onLeave={closeOnLeave}
        />,
        document.body,
      )}
    </section>
  );
}
