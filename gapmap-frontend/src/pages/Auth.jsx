import { useEffect, useRef, useState } from "react";
import {
  Link,
  Navigate,
  Outlet,
  useOutletContext,
  useLocation,
  useNavigate,
  useSearchParams,
} from "react-router-dom";
import {
  ArrowUpRight,
  CheckCircle2,
  Eye,
  EyeOff,
  GraduationCap,
  KeyRound,
  MailCheck,
  ShieldCheck,
  Waypoints,
} from "lucide-react";
import { api, errorMessage, clearDrafts } from "../api/client";
import { useAuth } from "../auth";
import { ErrorBox } from "../components/UI";
import { ThemeSwitch } from "../components/ThemeToggle";
import AuthCodeTexture from "../components/AuthCodeTexture";
import AuthCodeOrbit from "../components/AuthCodeOrbit";

function Notice({ children }) {
  return children ? (
    <div role="status" className="success">
      <CheckCircle2 size={17} />
      <span>{children}</span>
    </div>
  ) : null;
}

function PasswordField({
  label,
  name,
  value,
  onChange,
  autoComplete,
  placeholder = "Enter your password",
  hint,
  minLength,
}) {
  const [show, setShow] = useState(false);
  return (
    <label>
      {label}
      <span className="password-field">
        <input
          name={name}
          type={show ? "text" : "password"}
          value={value}
          onChange={onChange}
          required
          minLength={minLength}
          maxLength={72}
          autoComplete={autoComplete}
          placeholder={placeholder}
        />
        <button
          type="button"
          className="icon-button"
          onClick={() => setShow(!show)}
          aria-label={show ? "Hide password" : "Show password"}
          aria-pressed={show}
        >
          {show ? <EyeOff size={16} /> : <Eye size={16} />}
        </button>
      </span>
      {hint && <small className="field-hint">{hint}</small>}
    </label>
  );
}

function LearningJourney() {
  return (
    <div className="auth-journey" role="img" aria-label="Your learning journey: Assess, Analyze, Improve">
      <svg viewBox="0 0 390 146" aria-hidden="true" focusable="false">
        <path className="auth-journey__connector" d="M77 48.2 L167 64.8 M223 64.8 L313 48.2" />
        <circle className="auth-journey__ring auth-journey__ring--assess" cx="49" cy="43" r="29" />
        <circle className="auth-journey__ring auth-journey__ring--analyze" cx="195" cy="70" r="29" />
        <circle className="auth-journey__ring auth-journey__ring--improve" cx="341" cy="43" r="29" />
        <text x="49" y="93" textAnchor="middle">Assess</text>
        <text x="195" y="120" textAnchor="middle">Analyze</text>
        <text x="341" y="93" textAnchor="middle">Improve</text>
      </svg>
    </div>
  );
}

export function AuthRoutes() {
  const [dark, setDark] = useState(false);
  return <Outlet context={{ dark, toggleTheme: () => setDark((value) => !value) }} />;
}

function AuthShell({ icon: Icon = GraduationCap, eyebrow, title, subtitle, showJourney = false, children }) {
  const { dark, toggleTheme } = useOutletContext();
  return (
    <div className="auth-page" data-auth-theme={dark ? "dark" : "light"}>
      {showJourney && <AuthCodeOrbit />}
      <ThemeSwitch floating dark={dark} onToggle={toggleTheme} />
      <aside className={`auth-story${showJourney ? " auth-story--journey" : ""}`}>
        <AuthCodeTexture />
        <Link className="brand" to="/">
          <Waypoints />
          <span>
            GapMap<span className="brand-dot">.</span>
          </span>
        </Link>
        <div>
          <div className="pill">A LITTLE CLARITY. A LOT OF POSSIBILITY.</div>
          <h1>
            Every learning gap
            <br />
            is a place
            <br />
            <em>to grow.</em>
          </h1>
          <p>
            Understand where you are. Discover what comes next. Build
            confidence, one topic at a time.
          </p>
          {showJourney ? (
            <LearningJourney />
          ) : (
            <div className="map-art">
              <span>Variables <b>✓</b></span>
              <i />
              <span>Loops <b>↗</b></span>
              <i />
              <span>Arrays <b>○</b></span>
            </div>
          )}
        </div>
        <small>GAPMAP / LEARNING WITH DIRECTION{showJourney && "."}</small>
      </aside>
      <main className="auth-form">
        <div>
          <div className="icon-box">
            <Icon />
          </div>
          <p className="eyebrow">{eyebrow}</p>
          <h1>{title}</h1>
          <p className="muted">{subtitle}</p>
          {children}
        </div>
      </main>
    </div>
  );
}

function useAuthForm(initial) {
  const [form, setForm] = useState(initial),
    [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  const submitting = useRef(false);
  function beginSubmit() {
    if (submitting.current) return false;
    submitting.current = true;
    setBusy(true);
    setError("");
    return true;
  }
  function finishSubmit() {
    submitting.current = false;
    setBusy(false);
  }
  const update = (e) => {
    const { name, value } = e.target;
    setForm((current) => ({ ...current, [name]: value }));
    setError("");
  };
  return { form, update, error, setError, busy, beginSubmit, finishSubmit };
}

export function Login() {
  const { user, setUser } = useAuth(),
    navigate = useNavigate(),
    location = useLocation();
  const { form, update, error, setError, busy, beginSubmit, finishSubmit } = useAuthForm({
    email: "",
    password: "",
  });
  const [demo, setDemo] = useState(false);
  useEffect(() => {
    api
      .get("/health")
      .then((r) => setDemo(r.data.demoLogin))
      .catch(() => {});
  }, []);
  if (user) return <Navigate to="/" replace />;
  async function signIn(request) {
    if (!beginSubmit()) return;
    try {
      const { data } = await request();
      clearDrafts();
      setUser(data);
      navigate("/");
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      finishSubmit();
    }
  }
  const submit = (e) => {
    e.preventDefault();
    signIn(() => api.post("/auth/login", form));
  };
  return (
    <AuthShell
      showJourney
      eyebrow="LET’S FIND YOUR NEXT STEP"
      title="Welcome back."
      subtitle="Sign in to continue your learning journey."
    >
      <form onSubmit={submit} aria-busy={busy}>
        <Notice>{location.state?.notice}</Notice>
        <label>
          Email address
          <input
            name="email"
            type="email"
            value={form.email}
            onChange={update}
            required
            autoComplete="email"
            placeholder="you@example.com"
          />
        </label>
        <PasswordField
          label="Password"
          name="password"
          value={form.password}
          onChange={update}
          autoComplete="current-password"
        />
        <div className="auth-aside">
          <Link className="text-link" to="/forgot-password">
            Forgot password?
          </Link>
        </div>
        <ErrorBox error={error} />
        <button className="primary full" type="submit" disabled={busy}>
          {busy ? "Please wait…" : "Sign in"} <ArrowUpRight size={18} />
        </button>
      </form>
      <p className="auth-switch">
        New to GapMap?{" "}
        <Link className="text-link" to="/register">
          Create an account
        </Link>
      </p>
      {demo && (
        <div className="demo-box">
          <strong>Explore the demo</strong>
          <div className="form-actions">
            <button
              className="secondary"
              disabled={busy}
              onClick={() =>
                signIn(() => api.post("/auth/demo", { role: "STUDENT" }))
              }
            >
              Student demo
            </button>
            <button
              className="secondary"
              disabled={busy}
              onClick={() =>
                signIn(() => api.post("/auth/demo", { role: "TEACHER" }))
              }
            >
              Teacher demo
            </button>
          </div>
          <p>
            Student: student1@gapmap.test
            <br />
            Teacher: teacher@gapmap.test
            <br />
            Password: GapMap123!
          </p>
          <small>Available when the demo profile is enabled.</small>
        </div>
      )}
    </AuthShell>
  );
}

export function Register() {
  const { user, setUser } = useAuth(),
    navigate = useNavigate();
  const { form, update, error, setError, busy, beginSubmit, finishSubmit } = useAuthForm({
    name: "",
    email: "",
    password: "",
    confirm: "",
    role: "STUDENT",
    teacherCode: "",
  });
  if (user) return <Navigate to="/" replace />;
  async function submit(e) {
    e.preventDefault();
    if (form.password !== form.confirm) {
      setError("The two passwords don’t match.");
      return;
    }
    if (!beginSubmit()) return;
    try {
      const { confirm, ...payload } = form;
      if (payload.role !== "TEACHER") delete payload.teacherCode;
      const { data } = await api.post("/auth/register", payload);
      clearDrafts();
      setUser(data);
      navigate("/");
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      finishSubmit();
    }
  }
  return (
    <AuthShell
      eyebrow="LET’S FIND YOUR NEXT STEP"
      title="Start your learning journey"
      showJourney
      subtitle="Create an account to make learning more personal."
    >
      <form onSubmit={submit} aria-busy={busy}>
        <label>
          Full name
          <input
            name="name"
            value={form.name}
            onChange={update}
            required
            maxLength={100}
            autoComplete="name"
          />
        </label>
        <label>
          Email address
          <input
            name="email"
            type="email"
            value={form.email}
            onChange={update}
            required
            maxLength={200}
            autoComplete="email"
            placeholder="you@example.com"
          />
        </label>
        <PasswordField
          label="Password"
          name="password"
          value={form.password}
          onChange={update}
          autoComplete="new-password"
          minLength={8}
          placeholder="At least 8 characters"
          hint="Use 8–72 characters."
        />
        <PasswordField
          label="Confirm password"
          name="confirm"
          value={form.confirm}
          onChange={update}
          autoComplete="new-password"
          minLength={8}
          placeholder="Re-enter your password"
        />
        <label>
          I am a
          <select name="role" value={form.role} onChange={update}>
            <option value="STUDENT">Student</option>
            <option value="TEACHER">Teacher</option>
          </select>
        </label>
        {form.role === "TEACHER" && (
          <label>
            Teacher invitation code
            <input
              name="teacherCode"
              value={form.teacherCode}
              onChange={update}
              required
              autoComplete="off"
            />
          </label>
        )}
        <ErrorBox error={error} />
        <button className="primary full" type="submit" disabled={busy}>
          {busy ? "Please wait…" : "Create account"} <ArrowUpRight size={18} />
        </button>
      </form>
      <p className="auth-switch">
        Already have an account?{" "}
        <Link className="text-link" to="/login">
          Sign in
        </Link>
      </p>
    </AuthShell>
  );
}

export function ForgotPassword() {
  const { user } = useAuth();
  const { form, update, error, setError, busy, beginSubmit, finishSubmit } = useAuthForm({
    email: "",
  });
  const [sent, setSent] = useState(null);
  if (user) return <Navigate to="/" replace />;
  async function submit(e) {
    e.preventDefault();
    if (!beginSubmit()) return;
    try {
      const { data } = await api.post("/auth/forgot-password", form);
      setSent(data);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      finishSubmit();
    }
  }
  let demoLink = null;
  if (sent?.demoResetLink) {
    try {
      const u = new URL(sent.demoResetLink);
      demoLink = u.pathname + u.search;
    } catch {}
  }
  return (
    <AuthShell
      icon={sent ? MailCheck : KeyRound}
      eyebrow="NO WORRIES, IT HAPPENS"
      title={sent ? "Check your inbox" : "Reset your password"}
      subtitle={
        sent
          ? "If an account exists for that email, a reset link is on its way. It expires soon, so use it right away."
          : "Enter the email you signed up with and we’ll prepare a link to choose a new password."
      }
    >
      {sent ? (
        <>
          {demoLink && (
            <div className="demo-box">
              <strong>Demo mode</strong>
              <p>No mail server is connected, so here is your link:</p>
              <Link className="text-link" to={demoLink}>
                Open reset link <ArrowUpRight size={14} />
              </Link>
            </div>
          )}
          <p className="auth-switch">
            <Link className="text-link" to="/login">
              Back to sign in
            </Link>
          </p>
        </>
      ) : (
        <>
          <form onSubmit={submit} aria-busy={busy}>
            <label>
              Email address
              <input
                name="email"
                type="email"
                value={form.email}
                onChange={update}
                required
                autoComplete="email"
                placeholder="you@example.com"
              />
            </label>
            <ErrorBox error={error} />
            <button className="primary full" type="submit" disabled={busy}>
              {busy ? "Please wait…" : "Send reset link"}{" "}
              <ArrowUpRight size={18} />
            </button>
          </form>
          <p className="auth-switch">
            Remembered it?{" "}
            <Link className="text-link" to="/login">
              Sign in
            </Link>
          </p>
        </>
      )}
    </AuthShell>
  );
}

export function ResetPassword() {
  const { user } = useAuth(),
    navigate = useNavigate(),
    [params] = useSearchParams();
  const token = params.get("token") || "";
  const { form, update, error, setError, busy, beginSubmit, finishSubmit } = useAuthForm({
    password: "",
    confirm: "",
  });
  if (user) return <Navigate to="/" replace />;
  async function submit(e) {
    e.preventDefault();
    if (form.password !== form.confirm) {
      setError("The two passwords don’t match.");
      return;
    }
    if (!beginSubmit()) return;
    try {
      await api.post("/auth/reset-password", {
        token,
        password: form.password,
      });
      navigate("/login", {
        replace: true,
        state: { notice: "Password updated. Sign in with your new password." },
      });
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      finishSubmit();
    }
  }
  if (!token)
    return (
      <AuthShell
        icon={ShieldCheck}
        eyebrow="LINK PROBLEM"
        title="This link isn’t valid"
        subtitle="The reset link is missing or incomplete. Request a fresh one to continue."
      >
        <Link className="primary full" to="/forgot-password">
          Request a new link <ArrowUpRight size={18} />
        </Link>
      </AuthShell>
    );
  return (
    <AuthShell
      icon={ShieldCheck}
      eyebrow="ALMOST THERE"
      title="Choose a new password"
      subtitle="Pick something you haven’t used here before. You’ll be signed out everywhere else."
    >
      <form onSubmit={submit} aria-busy={busy}>
        <PasswordField
          label="New password"
          name="password"
          value={form.password}
          onChange={update}
          autoComplete="new-password"
          minLength={8}
          placeholder="At least 8 characters"
          hint="Use 8–72 characters."
        />
        <PasswordField
          label="Confirm new password"
          name="confirm"
          value={form.confirm}
          onChange={update}
          autoComplete="new-password"
          minLength={8}
          placeholder="Re-enter your password"
        />
        <ErrorBox error={error} />
        {error && error.includes("invalid or has expired") && (
          <p className="auth-switch">
            <Link className="text-link" to="/forgot-password">
              Request a new link
            </Link>
          </p>
        )}
        <button className="primary full" type="submit" disabled={busy}>
          {busy ? "Please wait…" : "Update password"} <ArrowUpRight size={18} />
        </button>
      </form>
    </AuthShell>
  );
}
