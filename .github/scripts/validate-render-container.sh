#!/usr/bin/env bash
set -euo pipefail
umask 077

run_id="${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"
network="gapmap-render-validation-$run_id"
database="$network-db"
migration="$network-migrate"
app="$network-app"
image="gapmap-render-validation:$run_id"
postgres_image=postgres:17-alpine
flyway_image=flyway/flyway:12.4.0@sha256:5be18367a9b3979a9f37234c371b80da457a448fb9577bd94d4bf24d923fafac
db_host=aws-render-validation.pooler.supabase.com
origin=https://gapmap-validation.onrender.com
migrations="$PWD/gapmap-backend/src/main/resources/db/migration/postgresql"
work=$(mktemp -d "${RUNNER_TEMP:?}/gapmap-render-validation.XXXXXX")
phase='image build and fixture setup'

sample_resources() {
  printf 'Resource sample (%s)\n' "$1"
  docker stats --no-stream --format 'Memory {{.MemUsage}}; CPU {{.CPUPerc}}' "$app"
}

startup_diagnostics() {
  # Report known milestones and exception types only. Application messages can contain request or JDBC data.
  docker logs --tail 250 "$app" 2>&1 | awk '
    /Starting GapMapApplication/ { print "Spring Boot startup began" }
    /HikariPool-1 - Start completed/ { print "Hikari initialized" }
    /Initialized JPA EntityManagerFactory/ { print "JPA initialized" }
    /Tomcat started on port/ { print "Tomcat started" }
    /Started GapMapApplication/ { print "Spring Boot startup completed" }
    /Schema-validation:/ { print "Hibernate reported a schema validation error" }
    /OutOfMemoryError/ { print "JVM reported an out-of-memory error" }
    /^Caused by: [A-Za-z0-9_.$]+:/ {
      sub(/^Caused by: /, ""); sub(/:.*/, ""); print "Startup exception type " $0
    }
  '
}

cleanup() {
  local result=$?
  set +e
  if (( result != 0 )); then
    printf 'Validation failed during %s (exit %s).\n' "$phase" "$result" >&2
  fi
  if docker container inspect "$app" >/dev/null 2>&1; then
    docker inspect --format 'Before cleanup: running={{.State.Running}}, exit={{.State.ExitCode}}, OOMKilled={{.State.OOMKilled}}' "$app"
    startup_diagnostics
    docker stop --time 15 "$app" >/dev/null 2>&1
    docker inspect --format 'After cleanup stop: exit={{.State.ExitCode}}, OOMKilled={{.State.OOMKilled}}' "$app"
  fi
  docker rm -fv "$app" "$migration" "$database" >/dev/null 2>&1
  docker network rm "$network" >/dev/null 2>&1
  docker image rm "$image" >/dev/null 2>&1
  rm -rf -- "$work"
  exit "$result"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Build and fetch images before most of the test runs on the isolated network.
docker build --progress=plain --file Dockerfile.render --tag "$image" .
docker pull "$postgres_image"
docker pull "$flyway_image"
docker network create --internal "$network" >/dev/null

export POSTGRES_PASSWORD
export MIGRATOR_PASSWORD RUNTIME_PASSWORD
export JWT_SECRET TEACHER_INVITE_CODE
POSTGRES_PASSWORD=$(openssl rand -hex 24)
MIGRATOR_PASSWORD=$(openssl rand -hex 24)
RUNTIME_PASSWORD=$(openssl rand -hex 24)
JWT_SECRET=$(openssl rand -hex 32)
TEACHER_INVITE_CODE=$(openssl rand -hex 24)
student_password=$(openssl rand -hex 24)
for secret in "$POSTGRES_PASSWORD" "$MIGRATOR_PASSWORD" "$RUNTIME_PASSWORD" "$JWT_SECRET" "$TEACHER_INVITE_CODE" "$student_password"; do
  printf '::add-mask::%s\n' "$secret"
done
unset secret

mkdir "$work/server"
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -sha256 \
  -subj '/CN=GapMap disposable validation CA' \
  -addext 'basicConstraints=critical,CA:TRUE' \
  -addext 'keyUsage=critical,keyCertSign,cRLSign' \
  -keyout "$work/ca.key" -out "$work/ca.pem" 2>/dev/null
openssl req -new -newkey rsa:2048 -nodes \
  -subj "/CN=$db_host" -keyout "$work/server/server.key" -out "$work/server.csr" 2>/dev/null
printf 'subjectAltName=DNS:%s\nkeyUsage=digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\n' \
  "$db_host" > "$work/server.ext"
openssl x509 -req -sha256 -days 2 -in "$work/server.csr" \
  -CA "$work/ca.pem" -CAkey "$work/ca.key" -CAcreateserial \
  -extfile "$work/server.ext" -out "$work/server/server.crt"
openssl verify -CAfile "$work/ca.pem" -verify_hostname "$db_host" "$work/server/server.crt"
chmod 0444 "$work/ca.pem"
cat > "$work/server/pg_hba.conf" <<'HBA'
local   all all                  trust
hostssl all all 0.0.0.0/0       scram-sha-256
hostssl all all ::/0            scram-sha-256
HBA

# The only TCP database accepts TLS on an internal Docker network.
docker run -d --name "$database" --network "$network" \
  --env POSTGRES_PASSWORD --mount "type=bind,src=$work/server,dst=/fixture,readonly" \
  "$postgres_image" sh -ec '
    install -d -o postgres -g postgres -m 0750 /run/gapmap-tls
    install -o postgres -g postgres -m 0600 /fixture/server.key /run/gapmap-tls/server.key
    install -o postgres -g postgres -m 0644 /fixture/server.crt /run/gapmap-tls/server.crt
    install -o postgres -g postgres -m 0644 /fixture/pg_hba.conf /run/gapmap-tls/pg_hba.conf
    exec docker-entrypoint.sh postgres -c ssl=on \
      -c ssl_cert_file=/run/gapmap-tls/server.crt -c ssl_key_file=/run/gapmap-tls/server.key \
      -c hba_file=/run/gapmap-tls/pg_hba.conf
  ' >/dev/null

deadline=$((SECONDS + 90))
until docker exec "$database" pg_isready -h 127.0.0.1 -U postgres -d postgres -q; do
  if (( SECONDS >= deadline )); then
    echo 'Disposable PostgreSQL did not become ready.' >&2
    exit 1
  fi
  sleep 2
done
db_ip=$(docker inspect --format "{{(index .NetworkSettings.Networks \"$network\").IPAddress}}" "$database")
[[ "$db_ip" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]

# Unix-socket administration of this disposable container only. Runtime has no DDL grants.
if ! docker exec -i --env MIGRATOR_PASSWORD --env RUNTIME_PASSWORD "$database" \
  psql -X -U postgres -d postgres -v ON_ERROR_STOP=1 >"$work/bootstrap.log" 2>&1 <<'SQL'
\getenv migrator_password MIGRATOR_PASSWORD
\getenv runtime_password RUNTIME_PASSWORD
CREATE ROLE gapmap_runtime NOLOGIN;
CREATE ROLE gapmap_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE "gapmap_app.validation" LOGIN PASSWORD :'runtime_password';
GRANT gapmap_runtime TO "gapmap_app.validation";
CREATE SCHEMA gapmap AUTHORIZATION gapmap_migrator;
REVOKE ALL ON SCHEMA gapmap FROM PUBLIC;
REVOKE TEMPORARY ON DATABASE postgres FROM PUBLIC;
SQL
then
  echo 'Could not provision disposable PostgreSQL roles.' >&2
  exit 1
fi

# Resolve the launcher-compatible hostname to the disposable IP, without external DNS.
phase='verified-TLS Flyway migration'
export FLYWAY_URL="jdbc:postgresql://$db_host:5432/postgres?sslmode=verify-full&sslrootcert=/validation-ca.pem"
export FLYWAY_PASSWORD="$MIGRATOR_PASSWORD"
docker run --rm --name "$migration" --network "$network" \
  --add-host "$db_host:$db_ip" --dns 127.0.0.1 \
  --env FLYWAY_URL --env FLYWAY_USER=gapmap_migrator --env FLYWAY_PASSWORD \
  --env FLYWAY_SCHEMAS=gapmap --env FLYWAY_DEFAULT_SCHEMA=gapmap \
  --env FLYWAY_CREATE_SCHEMAS=false --env FLYWAY_CLEAN_DISABLED=true \
  --env FLYWAY_LOCATIONS=filesystem:/flyway/sql \
  --mount "type=bind,src=$migrations,dst=/flyway/sql,readonly" \
  --mount "type=bind,src=$work/ca.pem,dst=/validation-ca.pem,readonly" \
  "$flyway_image" migrate >"$work/flyway.log" 2>&1 || {
    echo 'Flyway 12 could not migrate the disposable database over verified TLS.' >&2
    exit 1
  }
unset FLYWAY_PASSWORD MIGRATOR_PASSWORD POSTGRES_PASSWORD

db_query() {
  docker exec "$database" psql -XAt -U postgres -d postgres -v ON_ERROR_STOP=1 -c "$1"
}

phase='database schema and privilege checks'
[[ $(db_query "select current_setting('server_version_num')::int / 10000") == 17 ]]
[[ $(db_query "select string_agg(version, ',' order by installed_rank) from gapmap.flyway_schema_history where success") == 1,2,3,4 ]]
[[ $(db_query "select count(*) from information_schema.tables where table_schema='gapmap' and table_name <> 'flyway_schema_history'") == 15 ]]
[[ $(db_query "
  select not (rolsuper or rolcreaterole or rolcreatedb or rolreplication or rolbypassrls)
     and not pg_has_role(rolname, 'gapmap_migrator', 'MEMBER')
     and not has_database_privilege(rolname, current_database(), 'TEMPORARY')
     and not has_schema_privilege(rolname, 'gapmap', 'CREATE')
     and not has_table_privilege(rolname, 'gapmap.flyway_schema_history', 'SELECT,INSERT,UPDATE,DELETE')
  from pg_roles where rolname='gapmap_app.validation'") == t ]]
[[ $(db_query "
  select count(*) = 13 and bool_and(
     has_sequence_privilege('gapmap_app.validation', c.oid, 'USAGE')
     and has_sequence_privilege('gapmap_app.validation', c.oid, 'SELECT')
     and not has_sequence_privilege('gapmap_app.validation', c.oid, 'UPDATE'))
  from pg_class c join pg_namespace n on n.oid = c.relnamespace
  where c.relkind='S' and n.nspname='gapmap'") == t ]]
echo 'PostgreSQL 17 has the 15 application tables, Flyway V1–V4, and a restricted runtime role.'

export SUPABASE_DB_PASSWORD="$RUNTIME_PASSWORD"
export SUPABASE_DB_CA_PEM_B64
SUPABASE_DB_CA_PEM_B64=$(base64 -w 0 "$work/ca.pem")
phase='Render startup and resource checks'
started=$SECONDS
docker run -d --name "$app" --network "$network" \
  --add-host "$db_host:$db_ip" --dns 127.0.0.1 \
  --memory=512m --memory-swap=512m --cpus=0.1 \
  --env PORT=10000 --env "FRONTEND_ORIGIN=$origin" \
  --env "SUPABASE_DB_URL=jdbc:postgresql://$db_host:5432/postgres" \
  --env SUPABASE_DB_USER=gapmap_app.validation --env SUPABASE_DB_POOL_SIZE=1 \
  --env SUPABASE_DB_PASSWORD --env SUPABASE_DB_CA_PEM_B64 \
  --env JWT_SECRET --env TEACHER_INVITE_CODE \
  "$image" >/dev/null
unset SUPABASE_DB_PASSWORD SUPABASE_DB_CA_PEM_B64 RUNTIME_PASSWORD JWT_SECRET TEACHER_INVITE_CODE

app_pid=$(docker inspect --format '{{.State.Pid}}' "$app")
[[ "$app_pid" =~ ^[1-9][0-9]*$ ]]
request() {
  local path=$1
  shift
  # Use runner curl in the application's network namespace, without publishing any port.
  sudo -n nsenter --target "$app_pid" --net -- curl --noproxy '*' --silent --show-error \
    --max-time 15 "$@" "http://127.0.0.1:10000$path"
}

deadline=$((started + 420))
next_sample=$SECONDS
until request /api/health --fail > /dev/null 2>&1; do
  if [[ $(docker inspect --format '{{.State.Running}}' "$app") != true ]] || (( SECONDS >= deadline )); then
    echo 'The memory- and CPU-limited application did not become healthy.' >&2
    exit 1
  fi
  if (( SECONDS >= next_sample )); then
    sample_resources startup
    next_sample=$((SECONDS + 20))
  fi
  sleep 2
done
printf 'Readiness at %s seconds.\n' "$((SECONDS - started))"
sample_resources readiness
[[ $(docker exec "$app" id -u) == 10001 ]]
java_version=$(docker exec "$app" java -version 2>&1)
grep -Eq 'version "17\.' <<< "$java_version"
[[ $(docker inspect --format '{{.HostConfig.Memory}} {{.HostConfig.MemorySwap}} {{.HostConfig.NanoCpus}}' "$app") == '536870912 536870912 100000000' ]]
jvm_args=$(docker exec "$app" sh -c 'tr "\000" "\n" </proc/1/cmdline')
for flag in -Xms64m -Xmx192m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=1 \
    -XX:MaxDirectMemorySize=32m -XX:ReservedCodeCacheSize=48m -XX:+ExitOnOutOfMemoryError; do
  grep -Fxq -- "$flag" <<< "$jvm_args"
done
[[ $(db_query "
  select count(*) = 1 and bool_and(s.ssl)
  from pg_stat_activity a join pg_stat_ssl s using (pid)
  where a.usename = 'gapmap_app.validation'") == t ]]

phase='SPA, asset, and anonymous API checks'
root=$(request / --fail)
grep -qF 'id="root"' <<< "$root"
for page in /login /classes /assessments/42/edit /reset-password /settings; do
  [[ $(request "$page" --fail) == "$root" ]]
done
asset=$(grep -oE '/assets/[^"]+\.js' <<< "$root" | head -n 1)
[[ -n "$asset" ]]
request "$asset" --fail >/dev/null
health=$(request /api/health --fail --include | tr -d '\r')
grep -Eq '"demoLogin"[[:space:]]*:[[:space:]]*false' <<< "$health"
grep -Eiq '^Cache-Control:.*no-store' <<< "$health"

for path in /api/auth/me /api/render-validation-missing; do
  response=$(request "$path" --include -H 'Accept: text/html' | tr -d '\r')
  grep -Eq '^HTTP/[0-9.]+ 401 ' <<< "$response"
  grep -Eiq '^Content-Type: application/json' <<< "$response"
  grep -Eiq '^Cache-Control:.*no-store' <<< "$response"
  if grep -qF 'id="root"' <<< "$response"; then
    echo "Unexpected SPA response for $path" >&2
    exit 1
  fi
done

headers="$work/response.headers"
body="$work/response.json"
check_response() {
  local path=$1 expected=$2
  shift 2
  : >"$headers"
  request "$path" --dump-header "$headers" "$@" >"$body"
  if ! grep -Eq "^HTTP/[0-9.]+ $expected[[:space:]]" "$headers"; then
    printf 'Unexpected HTTP status for %s (expected %s)\n' "$path" "$expected" >&2
    return 1
  fi
  grep -Eiq '^Cache-Control:.*no-store' "$headers"
}

check_session_cookie() {
  local line
  line=$(grep -Ei '^Set-Cookie: gapmap_session=' "$headers" | tr -d '\r')
  grep -Eiq ';[[:space:]]*Secure(;|$)' <<< "$line"
  grep -Eiq ';[[:space:]]*HttpOnly(;|$)' <<< "$line"
  grep -Eiq ';[[:space:]]*SameSite=Strict(;|$)' <<< "$line"
  grep -Eiq ';[[:space:]]*Path=/api(;|$)' <<< "$line"
}

phase='Origin and database-backed authentication checks'
check_response /api/auth/logout 403 --request POST \
  --header 'Origin: https://gapmap-validation-other.onrender.com'
if grep -qi '^Set-Cookie:' "$headers"; then
  echo 'Rejected Origin unexpectedly received a cookie.' >&2
  exit 1
fi

student_email=render-validation@example.invalid
# The credentials and response bodies stay in a private directory or on stdin.
printf '{"name":"Render CI Student","email":"%s","password":"%s","role":"STUDENT"}' \
  "$student_email" "$student_password" >"$work/register.json"
printf '{"email":"%s","password":"%s"}' "$student_email" "$student_password" >"$work/login.json"
unset student_password

check_response /api/auth/register 200 --header "Origin: $origin" \
  --header 'Content-Type: application/json' --data-binary @- <"$work/register.json"
check_session_cookie
student_id=$(jq -er 'select(.role == "STUDENT") | .id | select(type == "number")' "$body")
sample_resources registration

check_response /api/auth/login 200 --header "Origin: $origin" \
  --header 'Cookie: gapmap_session=invalid-validation-cookie' \
  --header 'Content-Type: application/json' --data-binary @- <"$work/login.json"
check_session_cookie
jq -e --argjson id "$student_id" '.id == $id and .role == "STUDENT"' "$body" >/dev/null
sed -nE 's/^[Ss]et-[Cc]ookie: (gapmap_session=[^;]+);.*/Cookie: \1/p' "$headers" >"$work/session.header"
test -s "$work/session.header"

check_response /api/auth/me 200 --header "@$work/session.header"
jq -e --argjson id "$student_id" --arg email "$student_email" \
  '.id == $id and .email == $email and .role == "STUDENT"' "$body" >/dev/null
check_response /api/progress 200 --header "@$work/session.header"
jq -e '.attempts == [] and .mastery == []' "$body" >/dev/null
[[ $(db_query "select count(*) = 1 from gapmap.users where email='render-validation@example.invalid' and role='STUDENT'") == t ]]

check_response /api/render-validation-missing 404 --header "@$work/session.header" --header 'Accept: text/html'
grep -Eiq '^Content-Type: application/json' "$headers"
jq -e '.message == "Not found"' "$body" >/dev/null

check_response /api/auth/logout 204 --request POST --header "Origin: $origin" --header "@$work/session.header"
check_session_cookie
grep -Eiq '^Set-Cookie:.*;[[:space:]]*Max-Age=0([;[:space:]]|$)' "$headers"
check_response /api/auth/me 401

[[ $(docker inspect --format '{{.State.Running}} {{.State.OOMKilled}}' "$app") == 'true false' ]]
sample_resources post-smoke
echo 'Render container smoke checks passed with the production launcher and a disposable TLS database.'
