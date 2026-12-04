import { Sun, Moon } from "lucide-react";
import { useTheme } from "../preferences";

export default function ThemeToggle({ floating = false }) {
  const { mode, canSelect, toggleTheme } = useTheme();
  if (!canSelect) return null;

  return <ThemeSwitch dark={mode === "dark"} onToggle={toggleTheme} floating={floating} />;
}

export function ThemeSwitch({ dark, onToggle, floating = false }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={dark}
      aria-label="Dark mode"
      title={dark ? "Switch to light mode" : "Switch to dark mode"}
      className={"theme-toggle" + (floating ? " floating" : "")}
      onClick={onToggle}
    >
      <span className="tt-track">
        <span className="tt-knob">
          {dark ? <Moon size={14} /> : <Sun size={14} />}
        </span>
      </span>
    </button>
  );
}
