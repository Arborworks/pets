#!/usr/bin/env bash
# The one-command check for pets: builds pets.jar against an arbor checkout (composite build),
# builds arbor's agent, then proves the mod on a real 26.3 server on a fresh temporary world
# (scripts/run-pets-test.sh), deleted afterwards.
#
#   JAVA_HOME=<jdk 25> [ARBOR_REPO=<arbor checkout, default ../arbor, else ../mc-arbor>] ./check.sh
#
# Game files are never in this repo: MC_SERVER_JAR (default $ARBOR_DL/jar/server.jar,
# ARBOR_DL default /root/scratch/arbor-dl). EULA: the server only starts if eula=true is in
# $ARBOR_EULA_FILE (the maintainer's accepted file, default /root/scratch/arbor-server/eula.txt).
# ARBOR_SKIP_SERVER=1 stops after the build.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO=../arbor; [ -d "$ARBOR_REPO" ] || ARBOR_REPO=../mc-arbor; fi
export ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DL="${ARBOR_DL:-/root/scratch/arbor-dl}"
export MC_SERVER_JAR="${MC_SERVER_JAR:-$DL/jar/server.jar}"

step() { printf '\n== %s\n' "$*"; }

step "build pets.jar (against $ARBOR_REPO) and the arbor agent"
./gradlew --console=plain -q -ParborRepo="$ARBOR_REPO" jar
(cd "$ARBOR_REPO" && ./gradlew --console=plain -q jars)
unzip -l build/libs/pets.jar | grep -q 'META-INF/services/dev.danielstephenson.arbor.api.ArborMod' \
  || { echo "pets.jar has no service file" >&2; exit 1; }

step "unit checks (no game)"
scripts/unit-test.sh

if [ "${ARBOR_SKIP_SERVER:-}" = 1 ]; then
  step "real server skipped (ARBOR_SKIP_SERVER=1)"
  exit 0
fi

step "real 26.3 server with the bot (fresh world)"
[ -f "$MC_SERVER_JAR" ] || { echo "no server jar at $MC_SERVER_JAR" >&2; exit 1; }
WORK="$(mktemp -d "${TMPDIR:-/tmp}/pets-check.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
EULA_FILE="${ARBOR_EULA_FILE:-/root/scratch/arbor-server/eula.txt}"
if grep -qs '^eula=true' "$EULA_FILE"; then cp "$EULA_FILE" "$WORK/eula.txt"; fi
ARBOR_SERVER_DIR="$WORK" scripts/run-pets-test.sh

step "check.sh: PASS"
