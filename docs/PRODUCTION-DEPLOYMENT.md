# GapMap production deployment

For the selected Vercel Hobby deployment, use the [Vercel runbook](VERCEL-DEPLOYMENT.md).
This guide covers the portable Docker Compose deployment.

## Architecture and hosting prerequisites

The browser uses one canonical HTTPS origin. A TLS ingress serves that origin
and forwards traffic to Nginx. Nginx serves the React build, falls back to
`index.html` for client-side routes, and proxies `/api/*` unchanged to Spring
Boot on the Compose network. The Java 17 backend connects to the existing
Supabase PostgreSQL database over verified TLS.

Use a Linux-container engine with Docker Compose v2. On a single host, point the
host's HTTPS ingress at `127.0.0.1:8081` or the configured loopback port. With a
managed or containerized ingress, configure a private route from that ingress to
Nginx on container port `80`. Depending on the platform, this can require a
private network attachment or a Compose override for the loopback port mapping.
Keep the backend unpublished. The Compose network must allow outbound
connections from Spring Boot to the approved Supabase endpoint.

At the ingress, configure DNS and a publicly trusted TLS certificate for the
canonical hostname. Redirect HTTP to HTTPS, reject unexpected hostnames, and
preserve the accepted public `Host` (including any non-default port), request
path, `Origin`, cookies, and response `Set-Cookie`. Route the whole origin to
Nginx and exclude `/api/*` from shared caching.

The base Nginx config sends the scheme and peer address of its immediate
connection and clears alternate forwarded host, port, and prefix headers. If
TLS terminates at ingress and the next hop uses HTTP, the scheme at Nginx is
HTTP. Spring's production Compose configuration ignores forwarded headers.
GapMap sets its secure cookie explicitly and uses `FRONTEND_ORIGIN` for the
browser's origin and public links. If the selected host later requires public
scheme or client IP in Spring, configure the ingress to sanitize inbound
forwarding headers, restrict Nginx access to trusted ingress sources, and set
Spring's forwarding strategy only after testing the complete proxy chain.

## Runtime configuration

Use [`.env.production.example`](../.env.production.example) to prepare a
protected env file outside the checkout and build contexts. Set permissions so
only deployment operators can read it. Pass the file explicitly with
`--env-file`. Values exported by the calling shell can take precedence, so use
a deployment environment free of stale development settings. Treat access to
the Docker engine as privileged because container environment variables are
visible to engine administrators.

| Required name | Purpose |
| --- | --- |
| `SUPABASE_DB_URL` | Verified PostgreSQL JDBC connection URL, without login credentials |
| `SUPABASE_DB_USER` | Restricted application login for the selected Supabase endpoint |
| `SUPABASE_DB_PASSWORD` | Password for the runtime login |
| `SUPABASE_DB_CA_FILE` | Absolute path to the database CA file on the Docker engine host |
| `JWT_SECRET` | Random deployment-specific signing secret of at least 32 characters. Keep it consistent across replicas and releases to preserve active sessions. |
| `TEACHER_INVITE_CODE` | Deployment-specific invitation secret |
| `FRONTEND_ORIGIN` | Exact browser origin, with the HTTPS scheme, hostname and any non-default port. Omit the trailing slash and path. |

Optional settings are `SUPABASE_DB_POOL_SIZE` (default 5 per backend instance),
`RESET_EMAIL_API_KEY`, `RESET_EMAIL_FROM`, `RESET_TOKEN_MINUTES` (30),
`GAPMAP_HTTP_PORT` (8081 on loopback), and `GAPMAP_IMAGE_TAG` (production).
Set a unique image tag for every release and retain both images together.
There are no required frontend build variables.

Compose fixes `SPRING_PROFILES_ACTIVE` to `supabase`, `PORT` to `8080`, and
`SERVER_FORWARD_HEADERS_STRATEGY` to `none`. The Supabase profile validates the
existing schema and disables demo sign-in, seeding, SQL initialization and
runtime Flyway. Keep migration credentials and Windows DPAPI files out of the
runtime.

AUTH-03 password reset email is a Should Have. The backend Resend changes are
pending integration. After integration, provide the Resend HTTPS API key and
verified sender address through `RESET_EMAIL_API_KEY` and `RESET_EMAIL_FROM`.
Compose passes both to the backend and starts with either setting unset. Leave
both unset if delivery is deferred. The backend team reports that requests
without email configuration return HTTP 503 without creating a reset token.
Eligibility for a verified sender within the PHP 0 budget is unverified.
Record any deferral without holding the release once required checks pass.

## Database TLS and CA mount

1. Choose the direct endpoint if the host can reach it. For IPv4-only hosting,
   use the Supabase session pooler and confirm the project-specific username
   format. Check any database network allowlist and size the total connection
   pool across app instances.
2. Obtain a trusted CA for the selected endpoint. On the Docker engine host,
   provide an existing certificate file readable by the backend container user
   (UID `10001`). Compose mounts it read-only at `/run/gapmap/db-ca.crt` and
   rejects a missing bind source at container creation. This CA is for outbound
   database TLS. The public HTTPS certificate belongs at ingress.
3. Set `SUPABASE_DB_URL` with the endpoint hostname and both TLS parameters.
   For example, use the following shape with a real, approved hostname.

   ```text
   jdbc:postgresql://db.example.invalid:5432/postgres?sslmode=verify-full&sslrootcert=/run/gapmap/db-ca.crt
   ```

4. After approval for database access, verify endpoint reachability, TLS chain
   and hostname, private `gapmap` schema, runtime role grants and Flyway
   history. If the schema needs changes, use a separately approved job with the
   migrator role. See the [PostgreSQL runbook](POSTGRESQL.md).

## Build and start

Run these commands from the release checkout. Replace the env-file path with
the protected file for that release. `config --quiet` validates the Compose
model without printing resolved secrets. Build uses the existing Dockerfiles.
Use a Compose v2 release that supports long bind-mount options and
`up --wait`.

```sh
docker compose --env-file /secure/gapmap-production.env -f compose.production.yaml config --quiet
docker compose --env-file /secure/gapmap-production.env -f compose.production.yaml build
```

The next command starts the backend and connects to the database. Run it only
on the approved host after the database, ingress, and release have been approved.

```sh
docker compose --env-file /secure/gapmap-production.env -f compose.production.yaml up -d --no-build --pull never --wait
docker compose --env-file /secure/gapmap-production.env -f compose.production.yaml ps
```

## Health checks and smoke tests

- The backend probes its own `GET /api/health`. The frontend waits for backend
  health and probes both its static root and the proxied health route. These
  probes check process and routing health. They do not test database access
  after startup. Check the public `/api/health` through ingress and expect HTTP
  200, `status: ok`, and `demoLogin: false`.
- Open `/login` directly over HTTPS and reload a client-side route. Confirm that
  assets and API requests stay on the canonical origin and that an
  unauthenticated `GET /api/auth/me` returns 401.
- Run the [shared authentication QA checklist](VERCEL-DEPLOYMENT.md#authentication-qa-checklist)
  against the approved Compose staging HTTPS origin after backend integration.
- Use the authenticated test account to load a known record through
  `GET /api/classes` or `GET /api/assessments`. In disposable staging, run a
  full assessment submission with test data and verify its result persists
  after a new login. For the existing production database, use only an
  approved test account and read-only workflow unless a write test has been
  explicitly approved.

## Integration, deployment and rollback

1. Submit deployment and application work from feature branches into `dev`
   via reviewed PRs. Build and test the integrated candidate, including the
   Java 17 image, the frontend image and the full HTTPS flow against an
   isolated staging database.
2. Promote the approved `dev` revision to `main` via a release PR. Record the
   release commit, unique image tag or digests for both images, deployment
   configuration revision, and previous known-good release. Verify the images
   being deployed correspond to the approved revision.
3. For an approved deployment, run the startup command with the selected
   release and verify public HTTPS, proxy and static health, login/logout,
   and a database-backed read. Monitor application errors and database
   connections after rollout.
4. To roll back, use the prior release checkout and the prior release tag in
   the protected env file. Retain or restore both known-good images on the
   host and run the startup command with that configuration. Keep the Compose
   project name and the public origin consistent when replacing the failed
   release. Recheck public health and database-backed reads. Verify schema
   compatibility before rolling back the app. Database rollback requires a
   separate recovery plan and approval.
