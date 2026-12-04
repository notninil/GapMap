import { useId } from "react";

const authRings = [
  {
    name: "outer",
    radius: 170,
    fontSize: 7,
    coverage: 0.98,
    duration: 49,
    text: "a² + b² = c²  ·  π ≈ 3.14159  ·  sin, cos, tan  ·  x + y = 10  ·  slope  ·  derivative  ·  integral  ·  probability  ·  statistics  ·  geometry  ·  algebra  ·  mean, median, mode  ·  symmetry  ·  sequences  ·  √2",
  },
  {
    name: "progress",
    radius: 151,
    fontSize: 9,
    coverage: 0.82,
    duration: 41,
    text: "E = mc²  ·  H₂O  ·  CO₂  ·  photosynthesis  ·  gravity  ·  force = mass × acceleration  ·  Newton’s laws  ·  atoms  ·  velocity  ·  energy",
  },
  {
    name: "topics",
    radius: 132,
    fontSize: 6,
    coverage: 0.96,
    duration: 37,
    accent: true,
    reverse: true,
    text: "noun  ·  verb  ·  adjective  ·  metaphor  ·  context clues  ·  summary  ·  thesis  ·  grammar  ·  comprehension  ·  point of view  ·  evidence  ·  inference  ·  vocabulary  ·  interpretation  ·  narrative",
  },
  {
    name: "middle",
    radius: 112,
    fontSize: 10,
    coverage: 0.94,
    duration: 29,
    accent: true,
    reverse: true,
    text: "democracy  ·  constitution  ·  culture  ·  timeline  ·  revolution  ·  geography  ·  latitude  ·  longitude",
  },
  {
    name: "review",
    radius: 91,
    fontSize: 7,
    coverage: 0.70,
    duration: 32,
    reverse: true,
    text: "observations  ·  evidence  ·  hypothesis  ·  experiment  ·  measurement  ·  analysis",
  },
  {
    name: "inner",
    radius: 70,
    fontSize: 11,
    coverage: 0.96,
    duration: 23,
    text: "concept  ·  lesson  ·  assessment  ·  feedback  ·  growth  ·  progress",
  },
  {
    name: "next",
    radius: 48,
    fontSize: 7,
    coverage: 0.82,
    duration: 21,
    accent: true,
    text: "reasoning  ·  discovery  ·  learning path  ·  understanding",
  },
  {
    name: "center",
    radius: 26,
    fontSize: 8,
    coverage: 0.96,
    duration: 17,
    text: "knowledge  ·  confidence  ·  mastery",
  },
];

const marks = Array.from({ length: 24 }, (_, index) => ({
  angle: index * 15,
  end: index % 3 === 0 ? 12 : 9,
}));

const workspaceRings = [
  {
    name: "learn",
    radius: 160,
    fontSize: 11,
    coverage: 0.92,
    duration: 62,
    text: "LEARN  ·  GROW  ·  EXPLORE  ·  DISCOVER  ·  LEARN  ·  GROW  ·  EXPLORE  ·  DISCOVER",
  },
  {
    name: "practice",
    radius: 127,
    fontSize: 10,
    coverage: 0.86,
    duration: 51,
    accent: true,
    reverse: true,
    text: "PRACTICE  ·  IMPROVE  ·  THINK  ·  CREATE  ·  PROGRESS  ·  PRACTICE  ·  IMPROVE",
  },
  {
    name: "progress",
    radius: 94,
    fontSize: 9,
    coverage: 0.84,
    duration: 43,
    text: "THINK  ·  CREATE  ·  DISCOVER  ·  GROW  ·  PROGRESS",
  },
];

export default function AuthCodeOrbit({ workspace = false }) {
  const id = useId();
  const rings = workspace ? workspaceRings : authRings;

  return (
    <div className={workspace ? "auth-code-orbit workspace-orbit" : "auth-code-orbit"} aria-hidden="true">
      <svg viewBox="0 0 360 360" focusable="false">
        <defs>
          {rings.map(({ name, radius }) => (
            <path
              key={name}
              id={`${id}-${name}`}
              d={`M180 ${180 - radius} a${radius} ${radius} 0 1 1 0 ${2 * radius} a${radius} ${radius} 0 1 1 0 ${-2 * radius}`}
            />
          ))}
        </defs>
        {!workspace && (
          <>
            <g className="auth-code-orbit__marks">
              {marks.map(({ angle, end }) => (
                <path
                  key={angle}
                  d={`M180 5 V${end}`}
                  transform={`rotate(${angle} 180 180)`}
                />
              ))}
            </g>
            <path
              className="auth-code-orbit__guides"
              d="M180 20 a160 160 0 0 1 139 80 M280 280 a141 141 0 0 1 -136 36 M180 99 a81 81 0 0 1 70 40 M139 222 a59 59 0 0 1 -10 -72"
            />
          </>
        )}
        {rings.map(({ name, radius, fontSize, coverage, duration, accent, reverse, text }) => (
          <text
            key={name}
            className={`auth-code-orbit__ring${accent ? " auth-code-orbit__ring--accent" : ""}`}
            style={{
              fontSize,
              animationDuration: `${duration}s`,
              animationDirection: reverse ? "reverse" : "normal",
            }}
          >
            <textPath href={`#${id}-${name}`} textLength={2 * Math.PI * radius * coverage}>
              {text}
            </textPath>
          </text>
        ))}
      </svg>
    </div>
  );
}
