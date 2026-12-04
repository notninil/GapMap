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
flyway_image=redgate/flyway:13.13.0
db_host=aws-render-validation.pooler.supabase.com
migrations="$PWD/gapmap-backend/src/main/resources/db/migration/postgresql"
work=$(mktemp -d "${RUNNER_TEMP:?}/gapmap-render-validation.XXXXXX")

cleanup() {
  local result=$?
  set +e
  if docker container inspect "$app" >/dev/null 2>&1; then
    docker stats --no-stream --format 'Final memory {{.MemUsage}}; CPU {{.CPUPerc}}' "$app"
    docker stop --time 15 "$app" >/dev/null 2>&1
    docker inspect --format 'App exit={{.State.ExitCode}}, OOMKilled={{.State.OOMKilled}}' "$app"
    if (( result != 0 )); then
      docker logs --tail 60 "$app" 2>&1
    fi
  fi
  if (( result != 0 )) && docker container inspect "$database" >/dev/null 2>&1; then
    docker logs --tail 40 "$database" 2>&1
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
docker build --file Dockerfile.render --tag "$image" .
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
for secret in "$POSTGRES_PASSWORD" "$MIGRATOR_PASSWORD" "$RUNTIME_PASSWORD" "$JWT_SECRET" "$TEACHER_INVITE_CODE"; do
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
until docker exec "$database" pg_isready -h 127.0.0.1 -q; do
  if (( SECONDS >= deadline )); then
    echo 'Disposable PostgreSQL did not become ready.' >&2
    exit 1
  fi
  sleep 2
done
db_ip=$(docker inspect --format "{{(index .NetworkSettings.Networks \"$network\").IPAddress}}" "$database")
[[ "$db_ip" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]

# Unix-socket administration of this disposable container only. Runtime has no DDL grants.
docker exec -i --env MIGRATOR_PASSWORD --env RUNTIME_PASSWORD "$database" \
  psql -X -U postgres -d postgres -v ON_ERROR_STOP=1 >/dev/null <<'SQL'
\getenv migrator_password MIGRATOR_PASSWORD
\getenv runtime_password RUNTIME_PASSWORD
CREATE ROLE gapmap_runtime NOLOGIN;
CREATE ROLE gapmap_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE "gapmap_app.validation" LOGIN PASSWORD :'runtime_password';
GRANT gapmap_runtime TO "gapmap_app.validation";
CREATE SCHEMA gapmap AUTHORIZATION gapmap_migrator;
REVOKE ALL ON SCHEMA gapmap FROM PUBLIC;
SQL

# Resolve the launcher-compatible hostname to the disposable IP, without external DNS.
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
  "$flyway_image" migrate
unset FLYWAY_PASSWORD MIGRATOR_PASSWORD POSTGRES_PASSWORD

export SUPABASE_DB_PASSWORD="$RUNTIME_PASSWORD"
export SUPABASE_DB_CA_PEM_B64
SUPABASE_DB_CA_PEM_B64=$(base64 -w 0 "$work/ca.pem")
started=$SECONDS
docker run -d --name "$app" --network "$network" \
  --add-host "$db_host:$db_ip" --dns 127.0.0.1 \
  --memory=512m --memory-swap=512m --cpus=0.1 \
  --env PORT=10000 --env FRONTEND_ORIGIN=https://gapmap-validation.onrender.com \
  --env "SUPABASE_DB_URL=jdbc:postgresql://$db_host:5432/postgres" \
  --env SUPABASE_DB_USER=gapmap_app.validation --env SUPABASE_DB_POOL_SIZE=1 \
  --env SUPABASE_DB_PASSWORD --env SUPABASE_DB_CA_PEM_B64 \
  --env JWT_SECRET --env TEACHER_INVITE_CODE \
  "$image" >/dev/null
unset SUPABASE_DB_PASSWORD SUPABASE_DB_CA_PEM_B64 RUNTIME_PASSWORD JWT_SECRET TEACHER_INVITE_CODE

request() {
  local path=$1
  shift
  docker exec "$app" curl --silent --show-error --max-time 5 "$@" "http://127.0.0.1:10000$path"
}

deadline=$((started + 300))
until request /api/health --fail > /dev/null 2>&1; do
  if [[ $(docker inspect --format '{{.State.Running}}' "$app") != true ]] || (( SECONDS >= deadline )); then
    echo 'The memory- and CPU-limited application did not become healthy.' >&2
    exit 1
  fi
  sleep 2
done
printf 'Readiness at %s seconds.\n' "$((SECONDS - started))"
[[ $(docker exec "$app" id -u) == 10001 ]]
[[ $(docker inspect --format '{{.HostConfig.Memory}} {{.HostConfig.NanoCpus}}' "$app") == '536870912 100000000' ]]
[[ $(docker exec "$database" psql -XAt -U postgres -d postgres -v ON_ERROR_STOP=1 -c "
  SELECT EXISTS (
    SELECT 1 FROM pg_stat_activity a JOIN pg_stat_ssl s USING (pid)
    WHERE a.usename = 'gapmap_app.validation' AND s.ssl
  )") == t ]]

root=$(request / --fail)
grep -qF 'id="root"' <<< "$root"
for page in /login /classes /assessments/42/edit /reset-password; do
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

docker stats --no-stream --format 'Post-smoke memory {{.MemUsage}}; CPU {{.CPUPerc}}' "$app"
echo 'Render container smoke checks passed with the production launcher and a disposable TLS database.'
