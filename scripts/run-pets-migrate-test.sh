#!/usr/bin/env bash
# Migration proof: pets 0.1.0 (previous release jar, OLD_PETS_JAR) tames, renames, stays and locks a pig on a fresh world and
# keeps its record in one `save` key of its server data; then the same world and arbor-data are started with this version
# (build/libs/pets.jar): the record must move into per-entity data without loss (name, owner, mode, lock, selection), the
# old save is kept as `save.migrated`, the entity load event re-attaches the pet, and a second start migrates nothing.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<server.jar> ARBOR_REPO=<arbor> OLD_PETS_JAR=<old pets.jar> ARBOR_SERVER_DIR=<folder with eula.txt> \
#     scripts/run-pets-migrate-test.sh
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
: "${OLD_PETS_JAR:?set OLD_PETS_JAR to the pets jar built from the previous release (git archive + gradlew jar)}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO="$HERE/../mc-arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25620}"
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -rf "$DIR/world" "$DIR/arbor-data"; rm -f "$DIR"/mods/*.jar
cp "$OLD_PETS_JAR" "$DIR/mods/pets.jar"   # pets 0.1.0 as released: makes the data the new version has to migrate
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT="$ARBOR_REPO/scripts/join_bot.py"
as() { echo "execute as $1 run ${*:2}" >&3; }
cue() { echo "tellraw $1 \"arbor-cue $2\"" >&3; }
wait_in() { for _ in $(seq 1 "$3"); do grep -q -- "$2" "$1" && return 0; sleep 1; done; echo "timed out waiting in $1 for: $2" >&2; exit 1; }
# the live test pig's entity data, as one console line
pigdata() { echo "data get entity @e[tag=petpig,limit=1]" >&3; }
cd "$DIR"
trap arbor_cleanup EXIT

join_bots() { # log suffix
  python3 -I "$BOT" "$PORT" PetOwner 150 --events > "owner$1.log" 2>&1 &
  OWNER_PID=$!
  python3 -I "$BOT" "$PORT" PetThief 150 --events > "thief$1.log" 2>&1 &
  THIEF_PID=$!
  wait_for 'PetOwner joined the game' 40
  wait_for 'PetThief joined the game' 40
  sleep 2
}
bots_leave() {
  cue PetOwner leave; cue PetThief leave
  wait "$OWNER_PID" "$THIEF_PID" || true
}

# ---- 1. the old version makes the data ----
start_server console.log
wait_for 'loaded: /pets (0 pets on record, game 26.3)' 60
wait_for 'Done (' 240
join_bots ""
echo "execute at PetOwner run summon minecraft:pig ~1 ~ ~ {Tags:[\"petpig\"]}" >&3
wait_in owner.log 'bot: entity [0-9]* added (pig)' 60
sleep 1
as PetOwner pets tame
wait_for 'Right-click the mob you want to tame' 20
cue PetOwner interact
wait_for 'PetOwner tamed minecraft:pig as Pig (.*), persistent true' 30
as PetOwner pets rename Rex
wait_for 'PetOwner renamed Pig to Rex' 20
as PetOwner pets stay
wait_for 'Rex mode stay: ai enabled false' 20
as PetOwner pets lock
wait_for 'PetOwner locked Rex' 20
PIG=$(grep -m1 'PetOwner tamed minecraft:pig' console.log | sed -E 's/.*\(([0-9a-f-]{36})\).*/\1/')
bots_leave
stop_server
grep -q '^save=' arbor-data/pets/server.properties || { echo "the old version did not write a save key" >&2; exit 1; }
cp arbor-data/pets/server.properties old-server.properties
echo "proof: pets 0.1.0 wrote its record in one save key (pig $PIG, Rex, stay, locked)"

# ---- 2. this version on the same world and data ----
cp "$HERE/build/libs/pets.jar" "$DIR/mods/pets.jar"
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
start_server console2.log
wait_for 'migrated 1 pet record(s) from the 0.1.x save into per-entity data' 60
wait_for 'loaded: /pets (1 pets on record, game 26.3)' 60
wait_for 'Done (' 240
echo "proof: migration moved 1 record on start"
[ -f "arbor-data/pets/entities/$PIG.properties" ] || { echo "FAIL: no per-entity file for $PIG" >&2; exit 1; }
grep -q '^save\.migrated=' arbor-data/pets/server.properties && ! grep -q '^save=' arbor-data/pets/server.properties \
  || { echo "FAIL: the old save key was not renamed" >&2; exit 1; }
python3 -I - old-server.properties arbor-data/pets/server.properties "arbor-data/pets/entities/$PIG.properties" <<'PY'
import sys, json
def props(path):
    d = {}
    for line in open(path, encoding="utf-8"):
        if line.startswith("#") or "=" not in line:
            continue
        k, v = line.rstrip("\n").split("=", 1)
        d[k] = v
    return d
old, new, ent = props(sys.argv[1]), props(sys.argv[2]), props(sys.argv[3])
unesc = lambda v: v.replace("\\:", ":").replace("\\=", "=").replace("\\\\", "\\")
a = json.loads(unesc(old["save"]))["pets"]
b = json.loads(unesc(ent["pet"]))["pets"]
assert len(a) == 1 and len(b) == 1, (a, b)
pa, pb = a[0], b[0]
for key in ("id", "owner", "name", "kind", "mode", "locked"):
    assert pa[key] == pb[key], (key, pa[key], pb[key])
assert new["save.migrated"] == old["save"], "the old save was not kept intact"
sel = [k for k in old if k.startswith("selected.")]
assert sel and all(new[k] == old[k] for k in sel), "selection lost"
print("migration check: id, owner, name, kind, mode, lock and selection are identical; old save kept as save.migrated")
PY
echo "proof: the migrated record equals the old one field by field"
join_bots 2
wait_for "pet Rex ($PIG) loaded: re-attached, mode stay" 60
echo "proof: the player's chunk loaded and the load event found the pig by uuid"
as PetOwner pets list
wait_for ' - Rex (pig, stay, locked, selected)' 30
as PetOwner pets info
wait_for 'Rex: pig, owner PetOwner, stay, locked, loaded' 30
echo "proof: /pets list and info show the migrated pet (Rex, stay, locked, selected, loaded)"
bots_leave
stop_server

# ---- 3. a second start migrates nothing ----
start_server console3.log
wait_for 'loaded: /pets (1 pets on record, game 26.3)' 60
! grep -q 'migrated' console3.log || { echo "FAIL: migrated again" >&2; exit 1; }
wait_for 'Done (' 240
stop_server
echo "proof: the second start found the records in per-entity data and migrated nothing"
trap - EXIT
echo "pets migration: PASS"
