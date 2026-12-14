# Screenshots of pets on the real client (Xvfb, software OpenGL): a wolf that sits through the game's own sit flag, the
# /pets list reply, and a pig that walks to its owner (moveTo). Run with arbor's scripts/run-test-client.sh:
#   scripts/client-steps-pets.sh seed <server-dir>            (once, before the server starts: the pets' records)
#   ARBOR_SERVER_DIR=<server-dir> ARBOR_SHOTS=<folder> ARBOR_SERVER_MODS=build/libs/pets.jar ARBOR_HELLO=0 \
#   ARBOR_CLIENT_STEPS=<pets>/scripts/client-steps-pets.sh <arbor>/scripts/run-test-client.sh
# Then crop: convert in.png -crop 854x480+85+80 +repage -strip out.png
# Sourced once the player is in the world with no screen open (1024x640 display, game window 854x480 at 85,80).
# ArborDev's offline uuid (md5 of "OfflinePlayer:ArborDev", version 3 bits) owns both pets; the entity uuids are fixed so the
# records seeded in arbor-data/pets/entities/ belong to the summoned mobs (the data lives in Arbor's per-entity data, not in them).
WOLF=5e1a0000-0000-4000-8000-000000000001
PIGGY=5e1a0000-0000-4000-8000-000000000002
if [ "${1:-}" = seed ]; then
  python3 -I - "$2" "$WOLF" "$PIGGY" <<'PY'
import hashlib, json, os, sys, uuid
d = bytearray(hashlib.md5(b"OfflinePlayer:ArborDev").digest())
d[6] = (d[6] & 0x0F) | 0x30
d[8] = (d[8] & 0x3F) | 0x80
owner = str(uuid.UUID(bytes=bytes(d)))
out = os.path.join(sys.argv[1], "arbor-data", "pets", "entities")
os.makedirs(out, exist_ok=True)
for ent, name, kind, mode in ((sys.argv[2], "Rex", "wolf", "stay"), (sys.argv[3], "Biscuit", "pig", "follow")):
    rec = {"format": "pet-core", "version": 1, "treats": 0, "lastDay": -1, "pets": [{
        "id": ent, "owner": owner, "name": name, "kind": kind, "mode": mode, "happiness": 0.5, "home": "",
        "fedDay": -1, "treatsDay": -1, "treatsToday": 0, "petDay": -1, "petsToday": 0, "adoptedDay": 0,
        "locked": False, "trusted": [], "extra": {"ownerName": "ArborDev"}}]}
    esc = json.dumps(rec, separators=(",", ":")).replace("\\", "\\\\").replace(":", "\\:").replace("=", "\\=")
    with open(os.path.join(out, ent + ".properties"), "w") as f:
        f.write("pet=" + esc + "\n")
print("seeded 2 pet records for", owner)
PY
  return 0 2>/dev/null || exit 0
fi
sleep 14
echo "op ArborDev" >&3
echo "gamemode creative ArborDev" >&3
sleep 2
# the wolf (stay, vanilla sit flag) and the pig (follow) next to the player; Arbor's entity load event re-attaches each record
echo "execute as ArborDev at @s run summon minecraft:wolf ~3 ~ ~ {UUID:[I;1578762240,16384,-2147483648,1],Tags:[\"petwolf\"]}" >&3
echo "execute as ArborDev at @s run summon minecraft:pig ~-3 ~ ~ {UUID:[I;1578762240,16384,-2147483648,2],Tags:[\"petpig\"]}" >&3
wait_for 'pet Rex (.*) loaded: re-attached, mode stay, sitting true' 30
wait_for 'pet Biscuit (.*) loaded: re-attached, mode follow' 30
sleep 3
# step back and look along +x (yaw -90), a little down, so the sitting wolf (summoned at ~3) is in the middle of the frame;
# "facing entity ... eyes" pointed the camera at the sky here
echo "execute as ArborDev at @s run tp @s ~-1 ~ ~ -90 20" >&3
sleep 1
echo "execute as ArborDev run pets list" >&3
wait_for 'Your pets (2/10)' 20
sleep 3
client_shot pets-01-sitting-wolf
# the owner walks 15 blocks away; the pig follows on its own legs
echo "execute as ArborDev at @s run tp @s ~ ~ ~15 facing entity @e[tag=petpig,limit=1] eyes" >&3
wait_for 'Biscuit follow: walking to owner' 40
sleep 4
client_shot pets-02-follow
echo "proof: pets screenshots taken"
