import {
  ResponsiveContainer,
  LineChart,
  Line,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  Legend,
} from "recharts";
import { date, percent, Empty } from "./UI";
const colors = [
  "#3b82f6",
  "#10b981",
  "#f59e0b",
  "#0ea5e9",
  "#6366f1",
  "#64748b",
];

function topicColor(index) {
  return colors[index % colors.length];
}

function ProgressLegend({ topics }) {
  return (
    <div className="progress-legend" role="region" aria-label="Chart topics" tabIndex={0}>
      <ul>
        {topics.map((topic, index) => (
          <li key={topic.topicId}>
            <span
              className="progress-legend-marker"
              style={{ backgroundColor: topicColor(index) }}
              aria-hidden="true"
            />
            <span>{topic.topic}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

export default function ProgressChart({
  attempts = [],
  topics = [],
  height = 280,
}) {
  const rows = attempts.map((a, i) => ({
    name: `${date(a.submittedAt)} · ${i + 1}`,
    ...Object.fromEntries(a.topics.map((t) => [t.topic, t.scorePercent])),
  }));
  return rows.length ? (
    <div style={{ width: "100%", height, minWidth: 0 }}>
      <ResponsiveContainer>
        <LineChart
          data={rows}
          margin={{ top: 12, right: 20, bottom: 8, left: -18 }}
        >
          <CartesianGrid
            strokeDasharray="3 5"
            vertical={false}
            stroke="#a3b1c6"
            strokeOpacity={0.6}
          />
          <XAxis
            dataKey="name"
            tick={{ fontSize: 11, fill: "#4a5568" }}
            axisLine={false}
            tickLine={false}
          />
          <YAxis
            domain={[0, 100]}
            tick={{ fontSize: 11, fill: "#4a5568" }}
            axisLine={false}
            tickLine={false}
          />
          <Tooltip
            formatter={(v) => percent(v)}
            contentStyle={{
              background: "var(--base)",
              border: "none",
              borderRadius: 12,
              boxShadow: "var(--raise-sm)",
              fontSize: 12,
              color: "var(--ink)",
            }}
          />
          {topics.length > 0 && (
            <Legend
              content={<ProgressLegend topics={topics} />}
              wrapperStyle={{ left: 0, width: "100%" }}
            />
          )}
          {topics.map((t, i) => (
            <Line
              key={t.topicId}
              type="monotone"
              dataKey={t.topic}
              stroke={topicColor(i)}
              strokeWidth={2.5}
              dot={{ r: 3 }}
              connectNulls={false}
            />
          ))}
        </LineChart>
      </ResponsiveContainer>
    </div>
  ) : (
    <Empty title="Every step counts">
      Your progress will appear after your first assessment.
    </Empty>
  );
}
