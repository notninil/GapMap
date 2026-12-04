# Deploying GapMap on Vercel Hobby

## Architecture and ownership

The Vercel Hobby project uses the repository root and its free `*.vercel.app`
HTTPS hostname. [`vercel.json`](../vercel.json) defines two services. The frontend
uses Node.js 24.x in the Vercel project settings, installs from the lockfile,
and publishes Vite's `dist` output. The Vercel Container Runtime builds Spring
Boot with Java 17 using [`Dockerfile.vercel`](../gapmap-backend/Dockerfile.vercel).
Vercel routes `/api/*` to Spring with the path intact and sends other requests
to the frontend, where the SPA fallback handles deep links. Separate API
requests share the frontend's public origin. [Vercel Services](https://vercel.com/docs/services)
· [Container Runtime](https://vercel.com/docs/functions/runtimes/container)

The GitHub owner of `notninil/GapMap` should connect the public repository to
their Hobby project and explicitly select `main` as the production branch.
The repository's GitHub default is `dev`. Use feature PRs into `dev`, then a
release PR into `main` after staging approval. The owner manages releases and
checks whether teammate-authored previews are eligible under Hobby's Git
author rules. Use only Hobby features and monitor the free allowances for
compute, requests, builds, transfer and image storage. [Git on Vercel](https://vercel.com/docs/git)
· [Hobby limits](https://vercel.com/docs/plans/hobby)

## Environment settings

Use [`.env.vercel.example`](../.env.vercel.example) as a list of names for
project settings. Put production values in the Production environment and mark
credentials and signing secrets as sensitive. Vercel Services share project
environment settings, so keep secrets out of frontend build logs, static
files and `VITE_*` variables. The frontend needs no API endpoint or Supabase
key in its build. [Vercel environment variables](https://vercel.com/docs/environment-variables)

| Name | Setting |
| --- | --- |
| `PORT` | Set `8080` in the project so Vercel and Spring listen on the same port. |
| `SUPABASE_DB_URL` | Base PostgreSQL JDBC URL without credentials or TLS parameters. |
| `SUPABASE_DB_USER` | Least-privilege runtime login in the format for the selected endpoint. |
| `SUPABASE_DB_PASSWORD` | Database runtime password. |
| `SUPABASE_DB_CA_PEM_B64` | Base64 of the approved public database CA in PEM format. |
| `JWT_SECRET` | Deployment-specific signing secret of at least 32 characters, shared by instances in that environment. |
| `TEACHER_INVITE_CODE` | Deployment-specific teacher invitation secret. |
| `FRONTEND_ORIGIN` | Exact assigned `https://<project>.vercel.app` hostname, without a path or trailing slash. |
| `SUPABASE_DB_POOL_SIZE` | Optional. The Vercel image defaults to one connection per JVM. |
| `RESET_EMAIL_API_KEY` | Optional. Resend HTTPS API key. Mark it sensitive and scope it to the intended environment. |
| `RESET_EMAIL_FROM` | Optional. Verified Resend sender address for that environment. |
| `RESET_TOKEN_MINUTES` | Optional. Password reset token lifetime, default 30 minutes. |

The image selects the `supabase` profile. This profile enables secure cookies
and schema validation and disables demo login, seeding, SQL initialization and
automatic Flyway migrations. The launcher checks that only the `supabase`
profile is active. Keep migration credentials outside the application runtime.

AUTH-03 password reset email is a Should Have. The Resend implementation and
JWT cookie fix are pending backend integration. After integration, supply both
email settings to enable delivery, or leave both unset. The backend team
reports that a reset request without email configuration returns HTTP 503
without creating a token. Actual delivery requires an approved, verified
Resend sender. Eligibility for a sender within the PHP 0 budget is unverified.
If there is no eligible sender, record AUTH-03 as deferred and proceed once
the required release checks pass. [Resend domain verification](https://resend.com/docs/dashboard/domains/introduction)

## Database TLS and connection limits

Use the trusted CA for the actual database endpoint. Encode the public PEM as
base64 and enter it in the appropriate Vercel environment. The launcher decodes
it in the container's temporary directory with owner-only permissions and
sets `sslmode=verify-full` and `sslrootcert` on the JDBC URL. It rejects
missing or malformed CA input before Java starts. Keep the PEM, Windows paths,
and credentials out of the repository and image. Redeploy when rotating the
CA. Verify the trust chain and hostname from the selected region during an
approved staging or database test. [Supabase TLS guidance](https://supabase.com/docs/guides/platform/ssl-enforcement)

Start in one Vercel region near Supabase. For Supavisor transaction mode, use
the dashboard's IPv4 endpoint on port `6543` and set `prepareThreshold=0` in
the JDBC URL. Verify schema validation and repeated transactions on staging.
Check the connection budget using peak running JVMs times connections per
JVM, including overlapping releases. Confirm the pooler and PostgreSQL
limits before increasing the pool size. If transaction pooling causes schema
or session-state problems, test session mode within its connection budget.
Hobby has no static egress IP. If the existing database requires an IP
allowlist, preserve it and verify that the chosen backend host can meet it.
[Supabase connections and pooling](https://supabase.com/docs/guides/database/connecting-to-postgres)

## Staging, release and rollback

1. After deployment approval, configure a dedicated staging Hobby project
   with its own stable `*.vercel.app` origin and isolated test database
   credentials. Set its origin explicitly. Scope production credentials to
   Production so branch and commit previews cannot use the existing
   production database.
2. Validate the hosted image build and optimization, the effective memory
   and request duration, and Spring startup on the configured port. Check
   `/api/health` for proxy availability and use an authenticated
   database-backed request to verify database access.
3. In the browser, reload a React deep link and check asset content types.
   Run the [authentication QA checklist](#authentication-qa-checklist) and a
   database-backed read. Verify that responses from the API are excluded
   from caching.
4. Measure cold and warm response times. Production containers may scale
   down after five idle minutes and previews after 30 seconds. Test the first
   browser API request after idle against the client's 20-second timeout and
   check the Hobby usage dashboard. Record the verified deployment and commit
   before promoting `main`.
5. For rollback, select an eligible known-good production deployment or
   redeploy its reviewed revision with the intended Production settings. Verify
   that it remains compatible with the existing schema. Recheck the production
   hostname, auth flow and a database-backed read. Database access, schema
   changes and recovery require separate approval.

## Authentication QA checklist

Run these checks after integrating the backend changes, using an approved
staging browser and disposable test accounts. Keep passwords, cookie values,
API keys and reset tokens out of logs and screenshots.

| Scenario | Expected result |
| --- | --- |
| Normal browser registration and login | Register a test account and sign in through the normal browser flow on the canonical HTTPS origin. Verify that the app shows the signed-in session. |
| Login with an expired or invalid JWT cookie | Try both an expired cookie for the test account and a malformed cookie, one at a time. With correct credentials, login succeeds and replaces the stale cookie. |
| Incorrect credentials | Login returns HTTP 401 and creates no authenticated session. |
| Authenticated `GET /api/auth/me` | Returns HTTP 200 and the expected signed-in test user. |
| Unauthorized access | `GET /api/auth/me` and a protected endpoint return HTTP 401 without a session. A signed-in user attempting an endpoint reserved for a different role receives HTTP 403. |
| Logout and browser session invalidation | Logout clears the session cookie. Reloading a protected route or calling `/api/auth/me` returns to the unauthenticated state. |
| Origin validation | A mutation with the exact configured `Origin` succeeds with valid inputs. Missing or mismatched origins receive HTTP 403. |
| Production cookie attributes | Verify `Secure`, `HttpOnly`, `SameSite=Strict`, `Path=/api`, and no `Domain` attribute. |
| Reset with email configuration absent | `POST /api/auth/forgot-password` returns HTTP 503 for a known test account without issuing a token. Verify token state only against disposable staging data. |
| Reset with an approved free sender | If a verified sender is available within PHP 0, request a reset for a staging account and confirm delivery to its test inbox. Verify the link uses the staging origin. Redeem through the app, confirm the token cannot be reused, and verify login with the new password. Defer this delivery check if there is no eligible sender. |

## Free fallback

If the Vercel container fails staging, retain the Vite frontend on Hobby and
evaluate a Render Free Java web service built from the existing backend
Dockerfile. Replace the internal API service rewrite with an HTTPS external
rewrite that preserves `/api`. Keep browser authentication on the Vercel
origin, verify cookie and `Origin` forwarding, disable external API rewrite
caching, and have the external ingress authenticate requests from Vercel
before accepting direct traffic. Render Free can take about a minute to wake
after idle, so verify the existing browser timeout before treating it as
suitable for the user-facing deployment.
[Vercel external rewrites](https://vercel.com/docs/routing/rewrites) · [Render Free limits](https://render.com/docs/free)
