#!/bin/sh
set -eu

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

[ "${SPRING_PROFILES_ACTIVE:-}" = supabase,render ] ||
    fail 'Render requires the supabase,render profiles.'
: "${PORT:?Render must provide PORT}"
: "${SUPABASE_DB_URL:?Set the base session-pooler JDBC URL}"
: "${SUPABASE_DB_USER:?Set the database runtime login}"
: "${SUPABASE_DB_PASSWORD:?Set the database runtime password}"
: "${SUPABASE_DB_CA_PEM_B64:?Set the base64-encoded database CA PEM}"
: "${JWT_SECRET:?Set the JWT signing secret}"
: "${TEACHER_INVITE_CODE:?Set the teacher invitation code}"
: "${FRONTEND_ORIGIN:?Set the canonical HTTPS origin}"

case "$PORT" in
    *[!0-9]*|??????*) fail 'PORT must be an integer from 1 to 65535.' ;;
esac
[ "$PORT" -ge 1 ] && [ "$PORT" -le 65535 ] ||
    fail 'PORT must be an integer from 1 to 65535.'

case "$FRONTEND_ORIGIN$SUPABASE_DB_URL$SUPABASE_DB_USER" in
    *[[:space:][:cntrl:]]*) fail 'Origin, database URL and login must not contain whitespace or control characters.' ;;
esac
printf '%s\n' "$FRONTEND_ORIGIN" | grep -Eq '^https://[a-z0-9]([a-z0-9-]*[a-z0-9])?\.onrender\.com$' ||
    fail 'FRONTEND_ORIGIN must be the canonical HTTPS onrender.com origin.'
printf '%s\n' "$SUPABASE_DB_URL" | grep -Eq '^jdbc:postgresql://aws-[a-z0-9-]+\.pooler\.supabase\.com:5432/postgres$' ||
    fail 'Use the approved Supabase session-pooler JDBC URL on port 5432 without query parameters.'
printf '%s\n' "$SUPABASE_DB_USER" | grep -Eq '^gapmap_app\.[a-z0-9]+$' ||
    fail 'Use the dedicated gapmap_app session-pooler login with its project suffix.'

umask 077
ca_file=$(mktemp "${TMPDIR:-/tmp}/gapmap-db-ca.XXXXXX") || fail 'Could not create a private database CA file.'
trap 'rm -f "$ca_file"' 0
trap 'exit 130' INT
trap 'exit 143' TERM
case "$ca_file" in
    *[!a-zA-Z0-9_./-]*) fail 'The database CA file path contains characters that are unsafe in a JDBC URL.' ;;
esac
if ! printf '%s' "$SUPABASE_DB_CA_PEM_B64" | base64 -d >"$ca_file" 2>/dev/null; then
    fail 'Database CA must be valid base64.'
fi
if ! openssl x509 -inform PEM -in "$ca_file" -noout >/dev/null 2>&1; then
    fail 'Database CA must contain a PEM certificate.'
fi
unset SUPABASE_DB_CA_PEM_B64
export SUPABASE_DB_URL="${SUPABASE_DB_URL}?sslmode=verify-full&sslrootcert=${ca_file}"

exec java -Xms64m -Xmx192m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=1 \
    -XX:MaxDirectMemorySize=32m -XX:ReservedCodeCacheSize=48m -XX:+ExitOnOutOfMemoryError \
    -jar /app/app.jar
