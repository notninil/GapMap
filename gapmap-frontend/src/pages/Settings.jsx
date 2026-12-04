import { useRef, useState } from "react";
import { Check, Eye, EyeOff } from "lucide-react";
import { version } from "../../package.json";
import { api } from "../api/client";
import { useAuth } from "../auth";
import { Heading } from "../components/UI";
import { ThemeSwitch } from "../components/ThemeToggle";
import { palettes, useTheme } from "../preferences";

const fields = [
  ["currentPassword", "Current password", "current-password"],
  ["newPassword", "New password", "new-password"],
  ["confirmPassword", "Confirm new password", "new-password"],
];

function PasswordInput({ name, label, autoComplete, error, clearFeedback }) {
  const [visible, setVisible] = useState(false);
  const description = [
    name === "newPassword" && "password-rules",
    error && `${name}-error`,
  ].filter(Boolean).join(" ");

  return (
    <div className="settings-password-input">
      <label htmlFor={name}>{label}</label>
      <div className="password-field">
        <input
          id={name}
          name={name}
          required
          type={visible ? "text" : "password"}
          autoComplete={autoComplete}
          aria-invalid={Boolean(error)}
          aria-describedby={description || undefined}
          onChange={clearFeedback}
        />
        <button
          type="button"
          className="icon-button"
          aria-label={`${visible ? "Hide" : "Show"} ${label.toLowerCase()}`}
          aria-controls={name}
          onClick={() => setVisible(!visible)}
        >
          {visible ? <EyeOff size={17} /> : <Eye size={17} />}
        </button>
      </div>
      {name === "newPassword" && <p className="field-hint" id="password-rules">Use at least 8 characters and no more than 72 UTF-8 bytes.</p>}
      {error && <p className="settings-field-error" id={`${name}-error`}>{error}</p>}
    </div>
  );
}

const passwordValidationMessages = new Map([
  ["Enter your current password", ["currentPassword", "Enter your current password."]],
  ["Current password is incorrect", ["currentPassword", "Current password is incorrect."]],
  ["New password must contain at least 8 characters", ["newPassword", "Use at least 8 characters."]],
  ["New password must be at most 72 UTF-8 bytes", ["newPassword", "Use no more than 72 UTF-8 bytes."]],
  ["Choose a password different from your current password", ["newPassword", "Choose a password different from your current password."]],
]);

function passwordChangeFailure(error) {
  const status = error.response?.status;
  if (!status) {
    return { message: "The connection was interrupted. If you submitted a change, try signing in with your new password before retrying." };
  }
  if (status === 400) {
    const validation = passwordValidationMessages.get(error.response.data?.message);
    if (validation) {
      const [field, message] = validation;
      return { field, message };
    }
    return { message: "The server rejected the password change. Check the password requirements and try again." };
  }
  if (status === 401) return { message: "Your session expired. Sign in again to change your password." };
  if (status === 403) return { message: "The server blocked this request. Open GapMap from its configured address and try again." };
  if (status === 404 || status === 405) {
    return { message: "Password changes are unavailable on this server. Contact the GapMap administrator." };
  }
  if (status === 409) return { message: "The account changed while this request was being processed. Sign in again before retrying." };
  return { message: "The server could not confirm the password change. Try signing in with your new password before retrying, or contact the GapMap administrator." };
}
function ChangePassword() {
  const [errors, setErrors] = useState({});
  const [feedback, setFeedback] = useState(null);
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  const [formVersion, setFormVersion] = useState(0);

  async function submit(event) {
    event.preventDefault();
    if (submitting.current) return;
    const form = event.currentTarget;
    const values = new FormData(form);
    const currentPassword = values.get("currentPassword");
    const newPassword = values.get("newPassword");
    const confirmPassword = values.get("confirmPassword");
    const next = {};
    const bytes = new TextEncoder();
    if (!currentPassword.trim()) next.currentPassword = "Enter your current password.";
    else if (bytes.encode(currentPassword).length > 72) next.currentPassword = "Current password is incorrect.";
    if (!newPassword.trim()) next.newPassword = "Enter a new password.";
    else if (newPassword.length < 8) next.newPassword = "Use at least 8 characters.";
    else if (bytes.encode(newPassword).length > 72) next.newPassword = "Use no more than 72 UTF-8 bytes.";
    else if (newPassword === currentPassword) next.newPassword = "Choose a password different from your current password.";
    if (!confirmPassword) next.confirmPassword = "Confirm your new password.";
    else if (confirmPassword !== newPassword) next.confirmPassword = "The new passwords do not match.";

    setErrors(next);
    setFeedback(null);
    const firstInvalid = Object.keys(next)[0];
    if (firstInvalid) {
      form.elements.namedItem(firstInvalid).focus();
      return;
    }

    submitting.current = true;
    setBusy(true);
    try {
      await api.post("/auth/change-password", { currentPassword, newPassword });
      setFormVersion((value) => value + 1);
      setFeedback({ success: true, message: "Password updated. Other sessions have been signed out." });
    } catch (error) {
      const { field, message } = passwordChangeFailure(error);
      if (field) setErrors({ [field]: message });
      setFeedback({ success: false, message });
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  return (
    <form className="settings-password" noValidate aria-busy={busy} onSubmit={submit}>
      <h3>Change password</h3>
      <fieldset disabled={busy} aria-label="Password fields" key={formVersion}>
        {fields.map(([name, label, autoComplete]) => (
          <PasswordInput key={name} {...{ name, label, autoComplete }} error={errors[name]} clearFeedback={() => {
            if (errors[name] || errors.confirmPassword) {
              setErrors((previous) => ({ ...previous, [name]: undefined, confirmPassword: undefined }));
            }
            if (feedback) setFeedback(null);
          }} />
        ))}
      </fieldset>
      <div aria-live="polite" role="status">
        {busy && <p className="muted">Updating password…</p>}
        {feedback && <p className={feedback.success ? "settings-success" : "settings-field-error"}>{feedback.message}</p>}
        {!busy && !feedback && Object.values(errors).some(Boolean) && <p className="settings-field-error">Check the highlighted fields.</p>}
      </div>
      <button className="primary" type="submit" disabled={busy}>Update password</button>
    </form>
  );
}

function Appearance() {
  const { palette: active, mode, selectPalette, toggleTheme } = useTheme();
  return (
    <section className="card settings-card" aria-labelledby="appearance">
      <h2 id="appearance">Appearance</h2>
      <p className="muted">Your theme is saved for this account in this browser.</p>
      <div className="settings-mode">
        <span>{mode === "dark" ? "Dark mode" : "Light mode"}</span>
        <ThemeSwitch dark={mode === "dark"} onToggle={toggleTheme} />
      </div>
      <div className="settings-palettes" role="radiogroup" aria-labelledby="appearance">
        {palettes.map(({ id, name, description, [mode]: colors }) => (
          <label className="settings-palette" key={id}>
            <input type="radio" name="palette" checked={active === id} onChange={() => selectPalette(id)} aria-label={name} aria-describedby={`palette-${id}-description`} />
            <span className="settings-palette-name">{name}{active === id && <Check size={16} aria-hidden="true" />}</span>
            <span className="settings-swatches" aria-hidden="true">
              {Object.entries(colors).map(([token, color]) => <span key={token} style={{ backgroundColor: color }} />)}
            </span>
            <span id={`palette-${id}-description`} className="muted">{description}</span>
          </label>
        ))}
      </div>
    </section>
  );
}

export default function Settings() {
  const { user } = useAuth();
  return (
    <>
      <Heading title="Settings" eyebrow={false} />
      <div className="settings-sections">
        <section className="card settings-card" aria-labelledby="account">
          <h2 id="account">Account &amp; Security</h2>
          <dl className="settings-account">
            <div><dt>Full name</dt><dd>{user.name || "Unavailable"}</dd></div>
            <div><dt>Email address</dt><dd>{user.email}</dd></div>
            <div><dt>Account role</dt><dd>{user.role === "TEACHER" ? "Teacher" : "Student"}</dd></div>
          </dl>
          <ChangePassword />
        </section>
        <Appearance />
        <section className="card settings-card" aria-labelledby="about">
          <h2 id="about">About GapMap</h2>
          <p>GapMap helps students identify learning gaps and find their next steps through assessments, progress reports, and personalized learning paths.</p>
          <p className="muted">Version {version}</p>
        </section>
      </div>
    </>
  );
}
