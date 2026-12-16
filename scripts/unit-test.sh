#!/usr/bin/env bash
# Unit checks that need no game: compiles the mod, then runs test/**/*Test.java (plain main(), no JUnit)
# against arbor's api classes. JAVA_HOME=<jdk 25> [ARBOR_REPO=<arbor checkout>] scripts/unit-test.sh
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
ARBOR_REPO="${ARBOR_REPO:-../arbor}"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO=../mc-arbor
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
./gradlew --offline --max-workers=2 --console=plain -q -ParborRepo="$ARBOR_REPO" classes
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
cp_="build/classes/java/main:build/classes/java/petcore:$ARBOR_REPO/api/build/classes/java/main"
"$JAVA_HOME/bin/javac" -d "$out" -cp "$cp_" $(find test -name '*.java')
for t in $(cd test && find . -name '*Test.java' | sed 's|^\./||; s|\.java$||; s|/|.|g'); do
  "$JAVA_HOME/bin/java" -cp "$out:$cp_" "$t"
done
