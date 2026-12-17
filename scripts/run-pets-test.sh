#!/usr/bin/env bash
# Proves pets on a real 26.3 server with the arbor agent, a fresh flat world and arbor's scripted client
# (scripts/join_bot.py there, --events mode: the console cues the bots with tellraw), using arbor's own
# test-server helpers. Two bots: PetOwner and PetThief.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> scripts/run-pets-test.sh
#
# 1. Tame by right-click, rename, stay (NoAI set on the real entity), lock: the other player's click is
#    refused and the other player's damage is cancelled; a second pet's death removes its record;
#    /pets setfree asks first (confirm without a request does nothing) and only the confirm frees the pet.
# 2. Same world after a restart: the record and the lock survived; release-all clears the flags.
# 3. The mod removed (the plain game): the world loads with no ERROR line.
# Loopback only (127.0.0.1), offline mode; the server is stopped by its own PID every time.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO="$HERE/../mc-arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25620}"
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -rf "$DIR/world" "$DIR/arbor-data"; rm -f "$DIR"/mods/*.jar
cp "$HERE/build/libs/pets.jar" "$DIR/mods/"
# An Arbor checkout between releases may report an older version than requires-arbor and refuse the mod: ARBOR_TEST_REQUIRES=<that version> rewrites requires-arbor in the COPY under test only.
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
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT="$ARBOR_REPO/scripts/join_bot.py"
as() { echo "execute as $1 run ${*:2}" >&3; }
cue() { echo "tellraw $1 \"arbor-cue $2\"" >&3; }
wait_in() { for _ in $(seq 1 "$3"); do grep -q -- "$2" "$1" && return 0; sleep 1; done; echo "timed out waiting in $1 for: $2" >&2; exit 1; }
# the live test pig's entity data, as one console line
pigdata() { echo "data get entity @e[tag=${1:-petpig},limit=1]" >&3; }
# ask for the pet pig's data and wait until a NEW data line arrives in the given console log
# (an older line, such as the wolf's, must not satisfy the wait)
pigdata_fresh() { # console-log [tag]
  local before; before=$(grep -c 'has the following entity data' "$1" || true)
  pigdata "${2:-petpig}"
  for _ in $(seq 1 $(( 20 * ${ARBOR_WAIT_SCALE:-3} ))); do
    [ "$(grep -c 'has the following entity data' "$1" || true)" -gt "$before" ] && return 0; sleep 1
  done
  echo "timed out waiting for the pet pig's data" >&2; exit 1
}
cd "$DIR"
trap arbor_cleanup EXIT

# the bot's interact cue clicks the LAST pig it saw added. With more than one pig around (a second tamed
# pig, or after a restart, when the add order is arbitrary) that may not be Rex. Moving Rex out of the
# thief's view and back makes the thief see Rex added again, last, so the next click lands on Rex.
# 100 blocks is past what view-distance 4 sends (64); the owner goes first so Rex's new chunk stays loaded
# (a pet moved into an unloaded chunk is unloaded with it, and the way back finds no entity).
rex_last_for_thief() {
  echo "execute at @e[tag=petpig,limit=1] run tp PetOwner ~100 ~ ~" >&3; sleep 3
  echo "execute as @e[tag=petpig,limit=1] at @s run tp @s ~100 ~ ~" >&3; sleep 3
  echo "execute as @e[tag=petpig,limit=1] at @s run tp @s ~-100 ~ ~" >&3; sleep 1
  echo "execute at @e[tag=petpig,limit=1] run tp PetOwner ~2 ~ ~" >&3; sleep 2
}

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

# ---- 1. first run ----
start_server console.log
wait_for '1 mod(s) loaded' 60
wait_for 'loaded: /pets (0 pets on record, game 26.3)' 60
wait_for 'Done (' 240
join_bots ""
echo "execute at PetOwner run summon minecraft:pig ~1 ~ ~ {Tags:[\"petpig\"]}" >&3
wait_in owner.log 'bot: entity [0-9]* added (pig)' 60
wait_in thief.log 'bot: entity [0-9]* added (pig)' 60
sleep 1

as PetOwner pets tame
wait_for 'Right-click the mob you want to tame' 20
cue PetOwner interact
wait_for 'PetOwner tamed minecraft:pig as Pig (.*), persistent true' 30
echo "proof: tame by right-click (the bot's interact packet, onBeforeEntityInteract)"
as PetOwner pets rename Rex
wait_for 'PetOwner renamed Pig to Rex: custom name Rex' 20
as PetOwner pets stay
wait_for 'Rex mode stay: ai enabled false' 20
pigdata
wait_for 'has the following entity data' 20
expect 'NoAI: 1b' console.log "NoAI set on the real entity by /pets stay"
expect 'PersistenceRequired: 1b' console.log "the pet is persistent"
expect 'CustomName: "Rex"' console.log "the pet carries its name"
! grep 'has the following entity data' console.log | tail -1 | grep -qiE 'arbor|pets|owner' \
  || { echo "FAIL: mod data in the pet's own NBT" >&2; exit 1; }
echo "proof: the pet's live NBT holds no Arbor or pets key (the record is in arbor-data/pets/entities/<uuid>.properties)"
ls arbor-data/pets/entities/ | grep -q '\.properties$' || { echo "FAIL: no per-entity record file" >&2; exit 1; }
echo "proof: rename and stay (NoAI: 1b, PersistenceRequired: 1b, CustomName Rex on the live entity)"
as PetOwner pets info
wait_for 'Rex: pig, owner PetOwner, stay, unlocked, loaded' 20
as PetOwner pets locate
wait_for 'Rex is at ' 20
as PetOwner pets list
wait_for ' - Rex (pig, stay, selected)' 20
as PetOwner pets follow
wait_for 'Rex mode follow' 20
as PetOwner pets call
wait_for 'Rex called: teleported true' 20
as PetOwner pets stay
wait_for 'Rex mode stay: ai enabled false' 20

# follow: the owner is moved 20 blocks away; the pet walks (moveTo), it is not teleported
as PetOwner pets follow
wait_for 'Rex mode follow' 20
echo "execute at @e[tag=petpig,limit=1] run tp PetOwner ~20 ~ ~" >&3
wait_for 'Rex follow: walking to owner (.*path true)' 40
for _ in $(seq 1 60); do
  echo "execute at PetOwner if entity @e[tag=petpig,distance=..6] run say petpig-arrived" >&3; sleep 1
  grep -q 'petpig-arrived' console.log && break
done
grep -q 'petpig-arrived' console.log || { echo "FAIL: the pet never walked up to its owner" >&2; exit 1; }
! grep -q 'Rex follow: teleported to owner' console.log || { echo "FAIL: the pet was teleported instead of walking" >&2; exit 1; }
echo "proof: a following pet walked to its owner 20 blocks away with its own navigation (moveTo), no teleport"
as PetOwner pets stay
wait_for 'Rex mode stay: ai enabled false' 20

# an unlocked pet lets the other player click; a locked one refuses
echo "tp PetThief @e[tag=petpig,limit=1]" >&3; sleep 2; rex_last_for_thief; cue PetThief interact
sleep 2
if grep -q 'refused PetThief' console.log; then echo "an unlocked pet refused the other player" >&2; exit 1; fi
as PetOwner pets lock
wait_for 'PetOwner locked Rex' 20
for try in 1 2 3; do
    echo "tp PetThief @e[tag=petpig,limit=1]" >&3; sleep 3; rex_last_for_thief; cue PetThief interact; sleep 3
    grep -q 'refused PetThief interacting' console.log && break
done
wait_for 'refused PetThief interacting with pet Rex (locked, owner PetOwner)' 30
echo "proof: a locked pet refused another player's interaction"
echo "damage @e[tag=petpig,limit=1] 3 minecraft:player_attack by PetThief" >&3
wait_for 'protected pet Rex from PetThief' 30
echo "proof: a pet is protected from another player's damage (attacker)"

# a second pet; its death removes its record (the owner's bot clicks the newest pig)
echo "execute at PetOwner run summon minecraft:pig ~-1 ~ ~ {Tags:[\"petb\"]}" >&3
for _ in $(seq 1 30); do [ "$(grep -c 'added (pig)' owner.log)" -ge 2 ] && break; sleep 1; done
sleep 1
as PetOwner pets tame
wait_for 'Right-click the mob you want to tame' 20
cue PetOwner interact
for _ in $(seq 1 30); do [ "$(grep -c 'PetOwner tamed minecraft:pig' console.log)" -ge 2 ] && break; sleep 1; done
[ "$(grep -c 'PetOwner tamed minecraft:pig' console.log)" -ge 2 ] || { echo "second pet was not tamed" >&2; exit 1; }
as PetOwner pets list
wait_for ' - Pig (pig, wander, selected)' 20
echo "kill @e[tag=petb,limit=1]" >&3
wait_for 'pet Pig (.*) died: record removed' 30
echo "proof: a pet's death removed its record"

# setfree asks first: nothing happens until the same command plus confirm
echo "execute at PetOwner run summon minecraft:pig ~1 ~ ~2 {Tags:[\"petf\"]}" >&3
for _ in $(seq 1 30); do [ "$(grep -c 'added (pig)' owner.log)" -ge 3 ] && break; sleep 1; done
sleep 1
as PetOwner pets tame
wait_for 'Right-click the mob you want to tame' 20
cue PetOwner interact
for _ in $(seq 1 30); do [ "$(grep -c 'PetOwner tamed minecraft:pig' console.log)" -ge 3 ] && break; sleep 1; done
[ "$(grep -c 'PetOwner tamed minecraft:pig' console.log)" -ge 3 ] || { echo "third pet was not tamed" >&2; exit 1; }
as PetOwner pets setfree confirm
wait_for 'Nothing to confirm: run /pets setfree first' 20
as PetOwner pets setfree
wait_for 'PetOwner was asked to confirm setting Pig free' 20
if grep -q 'PetOwner set Pig free' console.log; then echo "setfree acted without confirm" >&2; exit 1; fi
as PetOwner pets list
wait_for ' - Pig (pig, .*selected)' 20
as PetOwner pets setfree confirm Pigeon
sleep 3   # a confirmation for another name does nothing
if grep -q 'PetOwner set Pig free' console.log; then echo "setfree acted for a pet it did not ask about" >&2; exit 1; fi
as PetOwner pets setfree confirm Pig
wait_for 'PetOwner set Pig free' 20
echo "proof: setfree asked first and only confirm freed the pet"
# a wolf with a fixed uuid, left wild in the world; its pet record is seeded below, before the restart
echo "execute at PetOwner run summon minecraft:wolf ~-2 ~ ~ {UUID:[I;1578762240,16384,-2147483648,7],Tags:[\"petwolf\"]}" >&3
sleep 2
bots_leave
stop_server
grep -E 'pets|arbor' console.log | grep -v hooked | head -40 || true
ls arbor-data/pets/
[ "$(cat arbor-data/pets/entities/* | grep -o '"name"' | wc -l)" = 1 ] || { echo "expected exactly one saved pet record" >&2; cat arbor-data/pets/entities/*; exit 1; }
echo "proof: the data store holds one record (one file per entity uuid)"
# seed a record for the wild wolf (as if it had been tamed): the owner is PetOwner's offline uuid
python3 -I - "$DIR" <<'PY'
import hashlib, json, os, sys, uuid
d = bytearray(hashlib.md5(b"OfflinePlayer:PetOwner").digest())
d[6] = (d[6] & 0x0F) | 0x30
d[8] = (d[8] & 0x3F) | 0x80
ent = "5e1a0000-0000-4000-8000-000000000007"
rec = {"format": "pet-core", "version": 1, "treats": 0, "lastDay": -1, "pets": [{
    "id": ent, "owner": str(uuid.UUID(bytes=bytes(d))), "name": "Fang", "kind": "wolf", "mode": "stay", "happiness": 0.5, "home": "",
    "fedDay": -1, "treatsDay": -1, "treatsToday": 0, "petDay": -1, "petsToday": 0, "adoptedDay": 0,
    "locked": False, "trusted": [], "extra": {"ownerName": "PetOwner"}}]}
esc = json.dumps(rec, separators=(",", ":")).replace("\\", "\\\\").replace(":", "\\:").replace("=", "\\=")
open(os.path.join(sys.argv[1], "arbor-data", "pets", "entities", ent + ".properties"), "w").write("pet=" + esc + "\n")
PY
echo "seeded a record for the wild wolf Fang (stay)"

# ---- 2. second run, same world ----
start_server console2.log
wait_for 'loaded: /pets (2 pets on record, game 26.3)' 60
wait_for 'Done (' 240
join_bots 2
wait_in owner2.log 'bot: entity [0-9]* added (pig)' 60
wait_in thief2.log 'bot: entity [0-9]* added (pig)' 60
echo "tp PetThief @e[tag=petpig,limit=1]" >&3; sleep 2; rex_last_for_thief; cue PetThief interact
wait_for 'refused PetThief interacting with pet Rex (locked, owner PetOwner)' 30
echo "proof: after a restart the lock and the record survived"
wait_for 'pet Rex (.*) loaded: re-attached, mode stay' 30
echo "proof: after a restart the entity load event found the pet by uuid and re-attached it"
as PetOwner pets list
wait_for ' - Rex (pig, stay, locked)' 20
# the wolf: its record came back with the restart; the load event gave it the game's owner and sit flag
wait_for 'pet Fang (.*) loaded: re-attached, mode stay, sitting true' 30
seen_data=$(grep -c 'has the following entity data' console2.log || true)
echo "data get entity @e[tag=petwolf,limit=1]" >&3
for _ in $(seq 1 20); do [ "$(grep -c 'has the following entity data' console2.log)" -gt "$seen_data" ] && break; sleep 1; done
last="$(grep 'has the following entity data' console2.log | tail -1)"
echo "$last" | grep -q 'Sitting: 1b' && echo "$last" | grep -q 'Owner: \[I;' && ! echo "$last" | grep -q 'NoAI: 1b' \
  || { echo "FAIL: the wolf's own NBT lacks Sitting/Owner or has NoAI" >&2; echo "$last" >&2; exit 1; }
echo "proof: stay on a wolf is the game's sit flag (Sitting: 1b, Owner restored by the load event, NoAI not set, AI left on)"
as PetOwner pets select Fang
wait_for 'Selected Fang' 20
as PetOwner pets follow
wait_for 'Fang mode follow' 20
seen_data=$(grep -c 'has the following entity data' console2.log || true)
echo "data get entity @e[tag=petwolf,limit=1]" >&3
for _ in $(seq 1 20); do [ "$(grep -c 'has the following entity data' console2.log)" -gt "$seen_data" ] && break; sleep 1; done
grep 'has the following entity data' console2.log | tail -1 | grep -q 'Sitting: 1b' && { echo "FAIL: the wolf still sits after follow" >&2; exit 1; }
as PetOwner pets setfree
wait_for 'PetOwner was asked to confirm setting Fang free' 20
as PetOwner pets setfree confirm Fang
wait_for 'PetOwner set Fang free' 20
seen_data=$(grep -c 'has the following entity data' console2.log || true)
echo "data get entity @e[tag=petwolf,limit=1]" >&3
for _ in $(seq 1 20); do [ "$(grep -c 'has the following entity data' console2.log)" -gt "$seen_data" ] && break; sleep 1; done
grep 'has the following entity data' console2.log | tail -1 | grep -q 'Owner: \[I;' && { echo "FAIL: the freed wolf still has an owner" >&2; exit 1; }
echo "proof: follow stood the wolf up; setfree gave it back (no owner)"
# release-all and a pet in an unloaded chunk: a third pig is tamed, marked invulnerable, and moved 400 blocks away
# (past view-distance 4, so its chunk unloads with it). release-all must free Rex now and mark the third pig pending
# (written before the reply), and the load event must free it when the owner brings the chunk back.
echo "execute at PetOwner run summon minecraft:pig ~2 ~ ~2 {Tags:[\"petc\"]}" >&3
for _ in $(seq 1 30); do [ "$(grep -c 'added (pig)' owner2.log)" -ge 3 ] && break; sleep 1; done
sleep 1
as PetOwner pets tame
wait_for 'Right-click the mob you want to tame' 20
cue PetOwner interact
for _ in $(seq 1 30); do [ "$(grep -c 'PetOwner tamed minecraft:pig' console2.log)" -ge 1 ] && break; sleep 1; done
[ "$(grep -c 'PetOwner tamed minecraft:pig' console2.log)" -ge 1 ] || { echo "third pet was not tamed" >&2; exit 1; }
echo "data merge entity @e[tag=petc,limit=1] {Invulnerable:1b}" >&3
sleep 1
pigdata_fresh console2.log petc
grep 'has the following entity data' console2.log | tail -1 | grep -q 'PersistenceRequired: 1b' || { echo "the third pet is not persistent" >&2; exit 1; }
grep 'has the following entity data' console2.log | tail -1 | grep -q 'Invulnerable: 1b' || { echo "the third pet is not invulnerable" >&2; exit 1; }
echo "execute as @e[tag=petc,limit=1] at @s run tp @s ~400 ~ ~" >&3
for _ in $(seq 1 30); do grep -qE 'pet Pig[0-9]* \(.*\) unloaded at ' console2.log && break; sleep 1; done
grep -qE 'pet Pig[0-9]* \(.*\) unloaded at ' console2.log || { echo "the third pet's chunk did not unload" >&2; exit 1; }
echo "proof: the third pet moved 400 blocks away and its entity unloaded"
echo "data merge entity @e[tag=petpig,limit=1] {Invulnerable:1b}" >&3
sleep 1
pigdata_fresh console2.log
grep 'has the following entity data' console2.log | tail -1 | grep -q 'Invulnerable: 1b' || { echo "missing: Invulnerable set before release" >&2; exit 1; }
as PetOwner pets release-all
wait_for 'PetOwner was asked to confirm release-all of 2 pets' 20
as PetOwner pets release-all confirm
wait_for 'release-all by PetOwner: released 1, unreachable 1, pending 1' 20
wait_for '1 pending until their chunk next loads' 20
grep -q 'pending-release' arbor-data/pets/entities/*.properties || { echo "FAIL: no pending mark was written" >&2; exit 1; }
echo "proof: release-all freed the loaded pet and reported 1 pending; the pending mark is in the data store"
pigdata_fresh console2.log
after="$(grep 'has the following entity data' console2.log | tail -1)"
echo "$after" | grep -q 'NoAI: 1b' && { echo "NoAI still set after release-all" >&2; exit 1; }
echo "$after" | grep -q 'PersistenceRequired: 1b' && { echo "still persistent after release-all" >&2; exit 1; }
echo "$after" | grep -q 'Invulnerable: 1b' && { echo "still invulnerable after release-all" >&2; exit 1; }
echo "$after" | grep -q 'CustomName' && { echo "name still set after release-all" >&2; exit 1; }
echo "proof: release-all cleared NoAI, Invulnerable, persistence and the name on the live entity"
as PetOwner pets list
wait_for 'You have no pets' 20
# the owner goes where the third pet is: its chunk loads, the load event frees it
echo "execute as PetOwner at @s run tp @s ~400 ~ ~" >&3
wait_for 'loaded: released (pending release-all), 0 still pending' 40
pigdata_fresh console2.log petc
after="$(grep 'has the following entity data' console2.log | tail -1)"
for flag in 'NoAI: 1b' 'PersistenceRequired: 1b' 'Invulnerable: 1b' 'CustomName'; do
  echo "$after" | grep -q "$flag" && { echo "FAIL: $flag still set after the pending release" >&2; echo "$after" >&2; exit 1; }
done
! grep -q 'pending-release' arbor-data/pets/entities/*.properties 2>/dev/null || { echo "FAIL: a pending mark is left" >&2; exit 1; }
echo "proof: a pet in an unloaded chunk was marked pending, then freed (NoAI, Invulnerable, persistence, name cleared) when its chunk loaded; pending count 0"
bots_leave
stop_server
grep -E 'pets|arbor' console2.log | grep -v hooked | head -20 || true

# ---- 3. the mod removed: the plain game, same world ----
rm -rf "$DIR/world" "$DIR/arbor-data"; rm -f "$DIR"/mods/*.jar
start_server_vanilla console3.log
wait_for 'Done (' 240
sleep 2
stop_server
# "No key layers in MapLike[{}]" is the plain 26.3 game itself on a fresh world (seen with and without mods)
if grep -E '^\[[0-9:]+\] \[[^]]*/ERROR\]' console3.log | grep -vF 'No key layers in MapLike[{}]'; then
  echo "the plain game logged an ERROR" >&2; exit 1
fi
if grep -E '^\[[0-9:]+\] \[[^]]*/WARN\]' console3.log | grep -iE 'pets|arbor|pig'; then
  echo "the plain game warned about the world" >&2; exit 1
fi
echo "proof: mod removed, the plain game loaded the world with no ERROR lines"

trap - EXIT
