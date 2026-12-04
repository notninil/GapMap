# GapMap on Render Free

Render builds one Linux image from [`Dockerfile.render`](../Dockerfile.render).
Node builds the React/Vite assets, Maven packages them under
`BOOT-INF/classes/static/` in the Java 17 Spring Boot JAR, and the final image
runs Spring Boot as UID `10001`. Render serves the React shell, static assets,
and relative `/api` requests on the same HTTPS origin. The `render` Spring
profile forwards the routes declared in `App.jsx` to `index.html` for direct
navigation and refresh. API requests keep Spring's authorization, CORS,
error handling, and no-store response policy. When a new frontend route
needs to support direct navigation, update the Render route list with it.

## Render dashboard settings

Use these settings only after deployment approval.

| Field | Value |
| --- | --- |
| Service type | Web Service |
| Source | Public Git Repository, `https://github.com/notninil/GapMap` |
| Branch | `main` for production |
| Runtime | Docker |
| Region | Singapore |
| Instance type | Free, 0.1 CPU and 512 MB RAM |
| Root Directory | Leave blank to use the repository root |
| Dockerfile Path | `./Dockerfile.render` |
| Docker Build Context Directory | `.` |
| Docker Command and pre-deploy command | Leave blank. The image entrypoint handles startup. |
| Health Check Path | `/api/health` |
| Auto-deploy | Off. Public repository URL deployments are manual. |
| Public origin | Render-assigned `https://<service>.onrender.com` |
| TLS | Render-managed. No application TLS certificate or persistent disk is needed. |

Render terminates public HTTPS, redirects public HTTP to HTTPS, and sends
HTTP to the web service. Spring listens on `0.0.0.0` at Render's `PORT`
(normally `10000`). The app uses its configured frontend origin and cookie
security settings, with Spring's forwarded-header processing disabled.
Browser login and redirects must be checked on the actual public origin.
`/api/health` checks that Spring answers. Use an authenticated database-backed
read separately to verify database access after startup.
[Web services](https://render.com/docs/web-services) · [Managed TLS](https://render.com/docs/tls)
· [Health checks](https://render.com/docs/health-checks)

## Runtime settings

Use [`.env.render.example`](../.env.render.example) as a reference and enter
values in the dashboard. Keep credentials out of Git, image build arguments,
frontend variables, and logs.

| Name | Value or source |
| --- | --- |
| `SUPABASE_DB_URL` | Required. Base JDBC URL for the approved session pooler, `jdbc:postgresql://<session-pooler-host>:5432/postgres`, without query parameters or credentials. |
| `SUPABASE_DB_USER` | Required. Dedicated pooler login, `gapmap_app.<project-ref>`. |
| `SUPABASE_DB_PASSWORD` | Required. Runtime-role password from the authorized owner. |
| `SUPABASE_DB_CA_PEM_B64` | Required. Base64 of the approved public database CA in PEM format. |
| `JWT_SECRET` | Required. Random signing secret of at least 32 characters, stable within the environment. |
| `TEACHER_INVITE_CODE` | Required. Deployment-specific invitation secret. |
| `FRONTEND_ORIGIN` | Required. Exact assigned HTTPS origin without a trailing slash or path. |
| `SUPABASE_DB_POOL_SIZE` | Optional. Defaults to one connection per JVM. |
| `RESET_TOKEN_MINUTES` | Optional. Defaults to 30 minutes. |
| `RESET_EMAIL_API_KEY`, `RESET_EMAIL_FROM` | Optional. Delivery requires both settings, a verified Resend sender, and the exact HTTPS `FRONTEND_ORIGIN`. |
| `PORT` | Render-provided. Keep its default unless the service has an approved port override. |
| `SPRING_PROFILES_ACTIVE` | Image-defined as `supabase,render`. |

The launcher validates the session-pooler URL, writes the decoded CA to a
private temporary file, and appends `sslmode=verify-full` and `sslrootcert`.
Spring validates the existing `gapmap` schema and keeps runtime Flyway, SQL
initialization, seeding, and demo sign-in disabled. Leave the existing pooler
and runtime role in place. Local JDBC verification did not establish reachability
from Singapore. Confirm the approved network policy from the hosted service
before release. Keep production credentials out of any staging service.

Password-reset email is a Should Have under AUTH-03. If a verified sender
cannot be used within PHP 0, leave the email variables unset and record email
delivery as deferred. Reset requests then return HTTP 503 without creating a
token, including in demo mode. Use the
[shared authentication QA checklist](VERCEL-DEPLOYMENT.md#authentication-qa-checklist).

## Free instance memory and latency

The launcher starts at a 64 MiB heap and caps it at 192 MiB. It uses 512 KiB
thread stacks, a 32 MiB direct-buffer limit, a 48 MiB code-cache reservation,
Serial GC, and one JVM-reported processor. The processor setting sizes JVM
ergonomics and does not give the Free instance an extra CPU. Tomcat starts
with two worker threads, caps its worker pool at 16, and uses a 32-entry accept
queue. Hikari starts with one connection, which keeps concurrent database work
limited on this instance.

For planning, reserve 96–120 MiB for metaspace and roughly 24 MiB for up to 48
thread stacks, including JVM and supporting threads. Those figures plus the
heap, direct-buffer limit and full code-cache reservation leave roughly
96–120 MiB for other native allocations, JVM overhead, and container memory
accounting. This is an estimate. Metaspace has no hard cap to avoid premature
class-loading failures. Monitor total instance memory and CPU on the Render
Metrics page through cold startup, login, assessment submission, and reports.
Check logs for JVM OOMs, container restarts, Base64/CA startup failures, slow
queries, and pool waits. Do not treat the instance as verified until it starts
and serves those workflows under the Free resource limits.
[Render service metrics](https://render.com/docs/service-metrics)

Render Free sleeps after 15 minutes without inbound traffic and takes about
a minute to wake. The frontend's 20-second Axios timeout can expire during
that interval. Coordinate any UX change with Member 1. A reasonable design
is a wake-up message with bounded polling of `GET /api/health`, an explicit
retry action, and a longer wait only for the wake-up check. Automatically
retry only safe reads. After a timed-out login, registration, or assessment
submission, reconcile the current session or submission state before asking
the user to retry. Render can suspend Free services for unusually high
service-initiated traffic, including external database traffic. Stay within
the Free allowances and check quota behavior if a payment method is attached.
[Render Free limitations](https://render.com/docs/free)

## Release, test and rollback

1. Integrate reviewed work into `dev`, run isolated tests, then promote the
   approved revision to `main`. Record the exact commit SHA. Using **Public
   Git Repository** provides manual deployments and no pull request previews.
2. After approval, create or configure the Free service with the settings
   above. In **Deploys → Manual Deploy → Deploy a specific commit**, select
   the approved SHA. Confirm the revision in the build logs and wait for the
   HTTP health check to pass. Verify TLS, the assigned origin, and the
   database connection before opening the service for use.
3. Reload `/login` and a protected React deep link directly, verify JS/CSS
   asset types, and check `/api/health` and `/api/auth/me`. Confirm that API
   errors remain API responses and carry no-store where expected. Run the
   shared auth checklist, including secure cookie attributes and exact origin
   checks. Use only approved test accounts and data for database-backed reads
   and submissions. Repeat after a cold start.
4. To roll back, use **Deploys → Rollback** on an eligible previous successful
   deploy. Free retains the two most recent previous rollback targets. If the
   target is unavailable, manually deploy the known-good SHA. Confirm
   environment settings and schema compatibility before reopening traffic.
   App rollback leaves the database in its current state.

[Manual deploys](https://render.com/docs/deploys) · [Rollbacks](https://render.com/docs/rollbacks)

## Isolated container validation

The manual workflow uses the standard `ubuntu-24.04` GitHub-hosted runner,
which is free for this public repository. It runs the 61 standard Java 17
tests and then the full 98-test `postgres-tests` profile. The second run
repeats the standard suite and adds 36 inherited PostgreSQL workflow tests
and one PostgreSQL migration and permission test. Maven receives a fresh
environment. Testcontainers supplies the loopback JDBC endpoint for its own
PostgreSQL 17 fixture. The fixture checks Flyway 12, Hibernate validation,
persisted enum constraints, identity sequence grants and the restricted runtime
role. Testcontainers uses local test transport. Verified JDBC TLS is exercised
by the image smoke test.
[GitHub-hosted runners](https://docs.github.com/en/actions/reference/runners/github-hosted-runners)

`Dockerfile.render` runs `npm ci` and the Vite production build, then packages
the Java 17 app. The smoke script applies V1–V3 with the digest-pinned open-source
Flyway 12.4.0 CLI to a fresh PostgreSQL 17 database on an internal Docker
network. A generated CA signs the fixture certificate. The hostname resolves
only to the disposable database IP, and the launcher and Flyway use
`sslmode=verify-full`. The database grants separate migrator and runtime access.
The app runs as UID 10001 with one Hikari connection, a 512 MiB memory limit,
no additional swap, 0.1 CPU, and its existing JVM flags. The runner probes the
container's network namespace. The app and database publish no ports.

The smoke covers SPA routes, assets, health, exact Origin rejection, registration,
login with a stale cookie, authenticated identity and progress, JSON 401/404,
no-store, cookie attributes, and logout. It records startup duration, sampled
memory and CPU, and container exit and OOM state. Logs expose fixed milestones
and exception types. Credentials, response bodies, and raw test logs stay out
of the public log and are never uploaded. The 35-minute job gives the constrained
app up to seven minutes to start and removes its disposable resources on exit.

### Register and dispatch an approved candidate

After approval, run from the reviewed candidate checkout. The first push creates
a dedicated validation branch. The registration PR adds only YAML to `dev`.
The workflow runs the candidate's source and scripts when that branch is selected.

```powershell
git fetch origin dev
$candidateSha = (git rev-parse HEAD).Trim()
$candidateBranch = 'ci/render-validation-4d1'
$registrationBranch = 'ci/register-render-validation-4d1'
$registrationWorktree = Join-Path (Split-Path -Parent (Get-Location).Path) 'GapMap-ci-registration-4d1'
$workflow = '.github/workflows/render-container-validation.yml'
git push origin "${candidateSha}:refs/heads/$candidateBranch"
git worktree add -b $registrationBranch $registrationWorktree origin/dev
git -C $registrationWorktree restore --source $candidateSha -- $workflow
git -C $registrationWorktree add -- $workflow
git -C $registrationWorktree diff --cached --name-only
git -C $registrationWorktree commit -m 'ci: register manual Render validation workflow'
git -C $registrationWorktree push origin $registrationBranch
```

1. Open a PR from `ci/register-render-validation-4d1` to `dev`. Verify its only
   file is `.github/workflows/render-container-validation.yml` before merging it.
2. Run `git ls-remote origin refs/heads/ci/render-validation-4d1` and check that
   the reported SHA equals `$candidateSha`.
3. Open **Actions → Render container validation → Run workflow**. Select
   `ci/render-validation-4d1` in the branch dropdown and paste the full reviewed
   SHA into `expected_sha`. The workflow rejects a different branch namespace
   or a SHA mismatch before checkout.
4. In the completed run, verify the branch and commit match, the first step
   printed the approved SHA, both test totals match, and the Render smoke passed.
   Save the run URL. The registration PR leaves `main` and unfinished feature
   branches untouched.

[GitHub manual dispatch](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)

## Backend integration

The integrated build uses the exact public API method/path exemptions for
session-cookie parsing and the `render`-only GET/HEAD allowlist for SPA paths
and assets. Maven keeps `postgres-tests` separate from the `render-package`
resource mapping into `static/`.

Spring Boot 4.1.3 keeps the Java 17 baseline and bundles Spring Security 7.1.3,
which includes the fix for CVE-2026-22732. The standard suite checks security
headers on API success and error responses, logout, and SPA forwarding. Spring
Boot manages Tomcat and PostgreSQL JDBC, and Spring Security supplies Nimbus.
The header-writing workaround would only have mitigated that advisory on the
previous stack, whose open-source support has ended.
[Spring Boot release](https://spring.io/blog/2026/11/20/spring-boot-4-1-3-available-now/) ·
[Spring Security advisory](https://spring.io/security/cve-2026-22732/)

Hibernate 7.4 requires PostgreSQL 14 or newer. The isolated workflow targets
PostgreSQL 17. Before release, run the disposable PostgreSQL suite and the
Render container validation with the upgraded image. Confirm Hibernate can
validate the V1–V3 schema under the restricted application role, and record
startup time and memory at the Free instance limits. Application startup
keeps Flyway, SQL initialization and seeding disabled under the Supabase profile.
[Hibernate dialect requirements](https://docs.hibernate.org/orm/7.4/dialect/)

## Local demonstration fallback

Use the existing [H2 demo instructions](../README.md#h2-demo-setup) with a
disposable local demo database when a hosted demonstration cannot tolerate a
cold start. For a local Render-style package check, build the frontend and
run Maven with `-Prender-package` from `gapmap-backend/`. Use `clean` when
switching package modes to clear previously copied assets. The existing
[Vercel](VERCEL-DEPLOYMENT.md) and [Compose](PRODUCTION-DEPLOYMENT.md) deployment
paths remain available.
