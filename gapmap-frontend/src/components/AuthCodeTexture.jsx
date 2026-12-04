import { useId } from "react";

const lines = [
  "a² + b² = c² · π ≈ 3.14159 · sin, cos, tan",
  "photosynthesis · carbon dioxide · water · light",
  "noun · verb · adjective · metaphor · context clues",
  "democracy · constitution · culture · timeline",
  "x + y = 10 · slope · derivative · integral",
  "E = mc² · H₂O · CO₂ · atoms · energy",
  "thesis · evidence · summary · comprehension",
  "geography · latitude · longitude · hemisphere",
  "probability · statistics · mean · median · mode",
  "force = mass × acceleration · Newton’s laws",
  "grammar · inference · vocabulary · point of view",
  "revolution · primary sources · cause and effect",
  "observations · hypothesis · experiment · analysis",
  "concept · lesson · assessment · feedback · growth",
  "reasoning · understanding · discovery · learning path",
  "knowledge · progress · confidence · mastery",
];

const patternWidth = 584;
const rowLength = 570;
const rowOffsets = [16, 105, 49, 188, 76, 247, 137, 33, 173, 60, 220, 119, 271, 92, 152, 204];

export default function AuthCodeTexture() {
  const patternId = useId();
  return (
    <span className="auth-code-texture" aria-hidden="true">
      <svg focusable="false">
        <defs>
          <pattern id={patternId} width={patternWidth} height="198" patternUnits="userSpaceOnUse">
            {lines.map((line, index) => {
              const offset = rowOffsets[index];
              const row = `${line} · ${lines[(index + 5) % lines.length]} ·`;

              return (
                <g key={line}>
                  {/* Continue each offset row across the tile edge. */}
                  <text x={offset - patternWidth} y={13 + index * 12} textLength={rowLength}>
                    {row}
                  </text>
                  <text x={offset} y={13 + index * 12} textLength={rowLength}>
                    {row}
                  </text>
                </g>
              );
            })}
          </pattern>
        </defs>
        <rect width="100%" height="100%" fill={`url(#${patternId})`} />
      </svg>
    </span>
  );
}
