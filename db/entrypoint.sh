#!/bin/sh
# Runs golang-migrate against DATABASE_URL.
#   docker run --rm -e DATABASE_URL=... <image>            -> migrate up
#   docker run --rm -e DATABASE_URL=... <image> down 1     -> migrate down 1
#   docker run --rm -e DATABASE_URL=... <image> version    -> current version
#
# ADMIN_EMAIL / ADMIN_PASSWORD / ADMIN_PIN are passed to Postgres as session settings
# (app.admin_*) so the seed migration can hash them with BCrypt (pgcrypto).
set -eu

: "${DATABASE_URL:?DATABASE_URL is required, e.g. postgres://user:pass@postgres:5432/shop?sslmode=disable}"

# Escape backslashes and spaces for the PGOPTIONS "-c name=value" syntax
esc() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/ /\\ /g'; }

if [ -n "${ADMIN_EMAIL:-}" ]; then
  PGOPTIONS="-c app.admin_email=$(esc "$ADMIN_EMAIL") -c app.admin_password=$(esc "${ADMIN_PASSWORD:-}") -c app.admin_pin=$(esc "${ADMIN_PIN:-}")"
  export PGOPTIONS
fi

if [ "$#" -eq 0 ]; then
  set -- up
fi

echo "[migrate] running: migrate $*"
exec migrate -path /migrations -database "$DATABASE_URL" "$@"
