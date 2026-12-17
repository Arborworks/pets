#!/usr/bin/env bash
# Real-server proof of the pets crash safety: kill -9 the server right after a burst of pet actions (or a death, or a
# release-all), with the world saved or not, start it again on the same world and arbor-data, and compare every animal
# with its record. The record lives in arbor-data, the animal in the world's entity files, and the game saves those at
# other times: after the restart each pig must agree with what /pets list says, and what the server told the player
# ("tamed", "renamed", "will stay", "is free", "Released 3") must still be true.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout, built: ./gradlew jars> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> /root/scratch/heavy-run.sh scripts/run-pets-crash-test.sh
#
# Needs build/libs/pets.jar (./gradlew jar) and the arbor agent jar. One fresh world per scenario
# (PETS_CRASH_SCENARIOS="A B D E F G" by default). Baseline: PetOwner tames pigs Pig, Pig2, Pig3 (tags p1 p2 p3), a
# fourth pig (p4) is untamed; `save-all flush`. Then:
#   A/B  burst: tame p4, rename Pig to Ann, Pig2 stays, lock Pig4, set Pig3 free. A: kill -9 straight after the last
#        success line (world unsaved). B: the same, then `save-all flush`, then kill -9.
#   D/E  Ann's pig (p1) dies (/kill). D: kill -9 straight after; E: after a flush. A dead pet whose death was not in
#        the saved world is alive again after the restart: its record must be back (the tombstone), or both gone.
#   F/G  /pets release-all (3 pets). F: kill straight after; G: after a flush. All three pigs must end up free.
# Known and only reported (NOTE, not a failure): a pet tamed AFTER the last world save whose animal was never saved has a
# record and no animal (an orphan record) -- the burst uses a pig that was summoned before the baseline save.
# Loopback only (127.0.0.1), offline mode; only our own server PID is killed.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO="$HERE/../mc-arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="${ARBOR_SERVER_DIR:?}"
PORT="${ARBOR_PORT:-25706}"
SCENARIOS="${PETS_CRASH_SCENARIOS:-A B D E F G}"
export DO_NOT_TRACK=1
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
[ -f "$HERE/build/libs/pets.jar" ] || { echo "build/libs/pets.jar missing: run ./gradlew jar first" >&2; exit 1; }
[ -f "$ARBOR_REPO/build/jars/arbor-agent.jar" ] || { echo "arbor agent jar missing: run ./gradlew jars in $ARBOR_REPO" >&2; exit 1; }
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT="$ARBOR_REPO/scripts/join_bot.py"
as() { echo "execute as $1 run ${*:2}" >&3; }
cue() { echo "tellraw $1 \"arbor-cue $2\"" >&3; }
mkdir -p "$DIR"
cd "$DIR"
trap arbor_cleanup EXIT

wait_count() { # file pattern n seconds: at least n matching lines in the file
  for _ in $(seq 1 $(( $4 * ${ARBOR_WAIT_SCALE:-3} ))); do
    [ "$(grep -c -- "$2" "$1" || true)" -ge "$3" ] && return 0
    kill -0 "$PID" 2>/dev/null || { echo "server exited early" >&2; tail -30 "$LOG" >&2; exit 1; }
    sleep 1
  done
  echo "timed out waiting for $3 x: $2 (in $1)" >&2; tail -30 "$LOG" >&2; exit 1
}
kill_hard() { # kill -9 our own server PID: no save, no shutdown hook
  kill -9 "$PID"; wait "$PID" 2>/dev/null || true; exec 3>&-; rm -f console.in; PID=""
}
fresh_server() {
  rm -rf "${DIR:?}/world" "${DIR:?}/arbor-data"
  rm -f "${DIR:?}"/*.log
  mkdir -p "${DIR:?}/mods"
  arbor_prepare_dir "$DIR" "$PORT" 1
  rm -f "${DIR:?}"/mods/*.jar
  cp "$HERE/build/libs/pets.jar" "$DIR/mods/"
  if [ -n "${ARBOR_TEST_REQUIRES:-}" ]; then
    python3 -I - "$DIR/mods/pets.jar" "$ARBOR_TEST_REQUIRES" <<'PY'
import sys, zipfile, shutil, re
jar, ver = sys.argv[1], sys.argv[2]
tmp = jar + ".tmp"
with zipfile.ZipFile(jar) as zin, zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as zout:
    for i in zin.infolist():
        data = zin.read(i.filename)
        if i.filename == "arbor-mod.properties":
            data = re.sub(rb"(?m)^requires-arbor=.*$", b"requires-arbor=" + ver.encode(), data)
        zout.writestr(i, data)
shutil.move(tmp, jar)
PY
  fi
}
join_owner() { # log suffix
  python3 -I "$BOT" "$PORT" PetOwner 400 --events > "owner$1.log" 2>&1 &
  OWNER_PID=$!
  wait_for 'PetOwner joined the game' 40
  sleep 3
}
owner_leave() {
  if [ -n "$PID" ]; then cue PetOwner leave; fi
  wait "$OWNER_PID" 2>/dev/null || true
}
# summon a pig with a tag next to the owner and wait until the bot has seen it added
summon_pig() { # tag n (the n-th pig this bot sees)
  echo "execute at PetOwner run summon minecraft:pig ~1 ~ ~ {Tags:[\"$1\"]}" >&3
  wait_count owner-"$S"-1.log 'bot: entity [0-9]* added (pig)' "$2" 60
  sleep 1
}
# tame the pig that was added last: the bot's interact cue clicks the last pig it saw
tame_last() { # expected name
  local asked; asked=$(grep -c 'Right-click the mob you want to tame' "$LOG" || true)
  as PetOwner pets tame
  wait_count "$LOG" 'Right-click the mob you want to tame' $((asked + 1)) 20
  cue PetOwner interact
  wait_count "$LOG" "PetOwner tamed minecraft:pig as $1 (" 1 30
}
# the live data of one tagged pig as one console line ("No entity was found" when it is not in the world)
NBTPAT='has the following entity data\|No entity was found'
nbt_of() { # tag
  local n; n=$(grep -c "$NBTPAT" "$LOG" || true)
  echo "data get entity @e[tag=$1,limit=1]" >&3
  wait_count "$LOG" "$NBTPAT" $((n + 1)) 30
  grep "$NBTPAT" "$LOG" | tail -1
}

# what a pig must look like after the restart, by scenario: kind:name:mode:locked
#   pet            record and animal agree: named, persistent, listed, NoAI only when staying
#   pet-or-gone    the same, or the animal is gone and unlisted (a death that the saved world did not hold)
#   free           a plain pig: no name, not persistent, no NoAI, not listed under its old name
declare -A EXP
set_expectations() { # scenario
  EXP=()
  case "$1" in
    A|B) EXP[p1]="pet:Ann:wander:-"; EXP[p2]="pet:Pig2:stay:-"; EXP[p3]="free:Pig3"; EXP[p4]="pet:Pig4:wander:L" ;;
    D|E) EXP[p1]="pet-or-gone:Pig:wander:-"; EXP[p2]="pet:Pig2:wander:-"; EXP[p3]="pet:Pig3:wander:-"; EXP[p4]="free:" ;;
    F|G) EXP[p1]="free:Pig"; EXP[p2]="free:Pig2"; EXP[p3]="free:Pig3"; EXP[p4]="free:" ;;
  esac
}

fail=0
for S in $SCENARIOS; do
  echo "== scenario $S"
  fresh_server
  start_server "console-$S-1.log"
  wait_for 'loaded: /pets (0 pets on record' 60
  wait_for 'Done (' 240
  join_owner "-$S-1"
  # baseline: three tamed pigs and one untamed, then a flush: this is what the saved world holds
  summon_pig p1 1; tame_last Pig
  summon_pig p2 2; tame_last Pig2
  summon_pig p3 3; tame_last Pig3
  summon_pig p4 4
  # let the bot see every pig settle before and after the flush: the interact cue clicks the LAST pig it saw, and in the
  # first run the bot saw four new entity ids after the flush and the click on p4 timed out; settle time before and after
  sleep 3; echo "save-all flush" >&3; wait_for 'Saved the game' 60; sleep 5
  case "$S" in
    A|B)
      echo "execute as @e[tag=p4,limit=1] at PetOwner run tp @s ~1 ~ ~" >&3; sleep 6
      tame_last Pig4
      as PetOwner pets select Pig;  wait_for 'reply to PetOwner: Selected Pig\.' 20
      as PetOwner pets rename Ann;  wait_for 'PetOwner renamed Pig to Ann' 20
      as PetOwner pets select Pig2; wait_for 'reply to PetOwner: Selected Pig2\.' 20
      as PetOwner pets stay;        wait_for 'Pig2 mode stay: ai enabled false' 20
      as PetOwner pets select Pig4; wait_for 'reply to PetOwner: Selected Pig4\.' 20
      as PetOwner pets lock;        wait_for 'PetOwner locked Pig4' 20
      as PetOwner pets select Pig3; wait_for 'reply to PetOwner: Selected Pig3\.' 20
      as PetOwner pets setfree;     wait_for 'PetOwner was asked to confirm setting Pig3 free' 20
      as PetOwner pets setfree confirm Pig3; wait_for 'PetOwner set Pig3 free' 20
      ;;
    D|E)
      echo "kill @e[tag=p1,limit=1]" >&3
      wait_for 'pet Pig (.*) died: record removed' 30
      ;;
    F|G)
      as PetOwner pets release-all; wait_for 'PetOwner was asked to confirm release-all of 3 pets' 30
      as PetOwner pets release-all confirm; wait_for 'reply to PetOwner: Released 3 pets' 30
      ;;
  esac
  if [ "$S" = B ] || [ "$S" = E ] || [ "$S" = G ]; then
    echo "save-all flush" >&3; wait_count "$LOG" 'Saved the game' 2 60
  fi
  kill_hard      # straight after the last success line (A, D, F) or after the second flush (B, E, G)
  owner_leave
  echo "arbor-data/pets after the kill:"; find arbor-data/pets -type f | sort | sed 's/^/  /'
  find arbor-data -name '*.tmp' | sed 's/^/NOTE leftover temp file (harmless, replaced by the next save): /'

  # restart on the same world and arbor-data
  start_server "console-$S-2.log"
  wait_for 'loaded: /pets (' 60
  wait_for 'Done (' 240
  join_owner "-$S-2"
  sleep 3
  as PetOwner pets list
  wait_for 'reply to PetOwner: Your pets (\|reply to PetOwner: You have no pets' 20
  listed=$(grep -o 'reply to PetOwner: Your pets ([0-9]*' "$LOG" | grep -o '[0-9]*$' || echo 0)
  [ "$listed" -gt 0 ] && wait_count "$LOG" 'reply to PetOwner:  - ' "$listed" 20
  grep 'reply to PetOwner:  - ' "$LOG" > "list-$S.txt" || true
  for t in p1 p2 p3 p4; do nbt_of "$t" > "nbt-$t-$S.txt"; done
  set_expectations "$S"
  echo "after the restart, /pets list says:"; sed 's/^/  /' "list-$S.txt"
  echo "mod log lines about repairs:"; grep -E 'is back:|set free before its chunk|loaded with another name|had died|release was cut short|dropped the selection' "console-$S-2.log" | sed 's/^/  /' || true
  S_NAME="$S" EXP_p1="${EXP[p1]}" EXP_p2="${EXP[p2]}" EXP_p3="${EXP[p3]}" EXP_p4="${EXP[p4]}" python3 -I - <<'PY' || fail=1
import os, re, sys
scen = os.environ["S_NAME"]
lst = open("list-%s.txt" % scen).read().splitlines()
lines = [l.split("reply to PetOwner:", 1)[1].strip() for l in lst]   # "- Name (pig, mode[, locked][, selected])"
ok = True
def bad(msg):
    global ok
    print("FAIL[%s]: %s" % (scen, msg)); ok = False
expected_listed = 0
seen_names = set()
for tag in ("p1", "p2", "p3", "p4"):
    kind, *rest = os.environ["EXP_" + tag].split(":")
    nbt = open("nbt-%s-%s.txt" % (tag, scen)).read()
    gone = "No entity was found" in nbt
    named = re.search(r'CustomName: "([^"]*)"', nbt)
    persistent = "PersistenceRequired: 1b" in nbt
    noai = "NoAI: 1b" in nbt
    def listed(name):
        return [l for l in lines if l.startswith("- %s (" % name)]
    if kind == "free":
        name = rest[0] if rest else ""
        if gone: bad("%s: the pig is gone, it should be a plain pig" % tag)
        else:
            if named: bad("%s: a freed pig still has the name %s" % (tag, named.group(1)))
            if persistent: bad("%s: a freed pig is still persistent" % tag)
            if noai: bad("%s: a freed pig still has NoAI" % tag)
        if name and listed(name): bad("%s: %s is freed but still listed: %s" % (tag, name, listed(name)))
        continue
    name, mode, locked = rest[0], rest[1], rest[2] == "L"
    if kind == "pet-or-gone" and gone:
        if listed(name):
            print("NOTE[%s]: %s has a record but no animal in the world (orphan record): %s" % (scen, tag, listed(name)))
        continue
    if gone:
        if listed(name):
            print("NOTE[%s]: %s has a record but no animal in the world (orphan record): %s" % (scen, tag, listed(name)))
        else:
            bad("%s: the pet %s was told done but is gone with its record" % (tag, name))
        continue
    expected_listed += 1
    if not named or named.group(1) != name: bad("%s: expected the name %s, the animal says %s" % (tag, name, named.group(1) if named else None))
    if not persistent: bad("%s: a pet that is not persistent" % tag)
    if noai != (mode == "stay"): bad("%s: NoAI is %s but the mode is %s" % (tag, noai, mode))
    rows = listed(name)
    if len(rows) != 1: bad("%s: expected %s to be listed once, got %s" % (tag, name, rows))
    elif ("(pig, %s" % mode) not in rows[0] or (", locked" in rows[0]) != locked:
        bad("%s: the list says %r, expected mode %s%s" % (tag, rows[0], mode, ", locked" if locked else ""))
if len(lines) < expected_listed: bad("%d pets listed, at least %d expected" % (len(lines), expected_listed))
print(("ok   [%s] every animal agrees with its record and with what the server said" if ok else "FAIL[%s] see above") % scen)
sys.exit(0 if ok else 1)
PY
  owner_leave
  stop_server
done
if [ "$fail" != 0 ]; then echo "pets crash test: FAIL" >&2; exit 1; fi
trap - EXIT
echo "pets crash test: PASS"
