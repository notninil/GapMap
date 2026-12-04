#!/bin/sh
set -eu

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

[ "${SPRING_PROFILES_ACTIVE:-}" = supabase ] || fail 'Vercel requires the supabase profile alone.'
: "${PORT:?Set PORT in the Vercel project}"
: "${SUPABASE_DB_URL:?Set the base PostgreSQL JDBC URL}"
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

case "$FRONTEND_ORIGIN$SUPABASE_DB_URL" in
    *[[:space:][:cntrl:]]*) fail 'FRONTEND_ORIGIN and SUPABASE_DB_URL must not contain whitespace or control characters.' ;;
esac
printf '%s\n' "$FRONTEND_ORIGIN" | grep -Eq '^https://[a-z0-9]([a-z0-9-]*[a-z0-9])?\.vercel\.app$' ||
    fail 'FRONTEND_ORIGIN must be the canonical HTTPS vercel.app origin.'

case "$SUPABASE_DB_URL" in
    *'#'*) fail 'SUPABASE_DB_URL must not contain a URL fragment.' ;;
    jdbc:postgresql://*\?*)
        separator='&'
        query=${SUPABASE_DB_URL#*\?}
        case "&$query&" in
            *'&ssl'*)
                fail 'Omit TLS parameters from SUPABASE_DB_URL. The launcher sets verified TLS.'
                ;;
        esac
        if printf '%s\n' "$query" | grep -Eq '(^|&)[^=&]*%[^=&]*='; then
            fail 'Use literal JDBC parameter names in SUPABASE_DB_URL.'
        fi
        ;;
    jdbc:postgresql://*) separator='?' ;;
    *) fail 'SUPABASE_DB_URL must be a PostgreSQL JDBC URL.' ;;
esac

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
export SUPABASE_DB_URL="${SUPABASE_DB_URL}${separator}sslmode=verify-full&sslrootcert=${ca_file}"

exec java -jar /app/app.jar
