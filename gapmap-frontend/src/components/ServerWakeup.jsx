import { AlertCircle, LoaderCircle } from "lucide-react";

// Render Free may sleep between visits. Show a nonblocking, theme-aware
// readiness state without altering authentication or retrying mutations.
export default function ServerWakeup({ state, onRetry }) {
  const unavailable = state === "unavailable";
  return (
    <div className="state" role="status" aria-live="polite" style={{ minHeight: "60vh", display: "flex", flexDirection: "column", alignItems: "center", justifyContent: "center", gap: 12, textAlign: "center", padding: 24 }}>
      {unavailable ? <AlertCircle size={28} /> : <LoaderCircle className="spin" size={28} />}
      <h2 style={{ margin: 0 }}>
        {unavailable ? "GapMap is taking longer than expected" : "Connecting to GapMap..."}
      </h2>
      <p className="muted" style={{ maxWidth: 430, margin: 0 }}>
        {unavailable
          ? "The server is temporarily unavailable. Your session has not been cleared. Please try again."
          : "Our server may be waking up after a period of inactivity. This can take a few minutes."}
      </p>
      {unavailable && <button type="button" onClick={onRetry}>Try again</button>}
    </div>
  );
}
