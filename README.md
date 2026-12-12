# Pets (Arbor mod)

A port of the Spigot plugin [Wild Pets](https://github.com/Dans-Plugins/Wild-Pets) (Dans-Plugins) to
[Arbor](https://github.com/Arborworks) on Minecraft 26.3. Tame a mob, name it, make it follow or stay, lock it
against other players. This is a clean-room rewrite from the plugin's documented behaviour (its commands and
user guide); none of its code is used. Wild Pets is GPL-licensed and credit for the design is its authors'.

**Needs the unreleased Arbor A2/A3 API** (`EntityHandle`, `DamageEvent.attacker()`, `Events.onBeforeEntityInteract`).
The jar says `requires-arbor=0.4.0`; until an Arbor with those lands in a release, build and run it against an
Arbor checkout (`ARBOR_REPO=...`, see `check.sh`).

## Commands

One root, `/pets` (no `/wp` alias). A pet is *selected* by taming it, by `/pets select <name>` or by right-clicking it.

| Command | What it does |
| --- | --- |
| `/pets tame` | Arm taming: your next right-click on a mob tames it (`/pets tame cancel` to stop). Players cannot be tamed. |
| `/pets select <name>` | Select one of your pets. |
| `/pets list` / `info` / `locate` | Your pets; the selected pet's details; where it is (last seen position if not loaded). |
| `/pets rename <name>` | One word, at most 20 characters, unique among your pets. |
| `/pets follow` / `stay` / `wander` | Follow: teleported to you when more than `follow-distance` blocks away, checked each second. Stay: AI off. Wander: AI on. |
| `/pets call` | Teleport the selected pet to you. |
| `/pets lock` / `unlock` | A locked pet refuses every other player's right-click. |
| `/pets setfree` | Give the selected pet back to vanilla and forget it. |
| `/pets release-all [all]` | Clear name, persistence, NoAI and Invulnerable on all your pets (with `all`, level 3 or the console: everyone's). Run it before removing the mod. |

Tamed pets are persistent (they do not despawn) and wear their name. Pets take no damage from players other
than their owner (melee or the shooter of a projectile); a pet's death deletes its record.

## Data and config

Records are one pet-core save (`save`, written with pet-core's `SaveFormat`) in `arbor-data/pets/`: each pet's id is the entity's uuid, with owner, mode, lock and last position, never in
the world. `config/pets.properties`: `pet-limit` (10), `follow-distance` (10).

## Removing the mod

Run `/pets release-all` (or `release-all all` as an administrator) first: pets then lose the name, persistence and
NoAI the mod gave them. A pet in an unloaded chunk cannot be reached; its record is kept, run it again near it.
Even without that, the world loads in the plain game (only vanilla flags were set); `check.sh` proves it.

## Not in this first version

Item cost and chance for taming, `trade`, `gather`, `checkaccess`, `stats`, `config show/set`, and per-pet access
lists. See `docs/arbor-api-gaps.md`.

## Check

`JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor checkout> ./check.sh` builds `pets.jar` and runs a real 26.3 server with
Arbor's scripted bots (`scripts/run-pets-test.sh`).

## Built on pet-core

The pet rules are [pet-core](https://github.com/Preponderous-Software/pet-core) (MIT; also used by Wild Pets): the pet
record and save format, the taming gate, lock and trust access, name validation, modes and the follow controller.
Its Java client is vendored unedited in `vendor/pet-core/` (`PIN` is the commit, `SHA256SUMS` the file hashes,
`update.sh` re-vendors). Arbor loads every mod jar through one shared class loader, so the build copies the sources with
the package moved to `dev.danielstephenson.arbor.pets.petcore` and compiles them with plain lint (they are Java 8 code);
the mod code stays under `-Xlint:all -Werror`. The Arbor glue only reads the game and acts on pet-core's decisions.
