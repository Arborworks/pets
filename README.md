# Pets (Arbor mod)

A port of the Spigot plugin [Wild Pets](https://github.com/Dans-Plugins/Wild-Pets) (Dans-Plugins) to
[Arbor](https://github.com/Arborworks) on Minecraft 26.3. Tame a mob, name it, make it follow or stay, lock it
against other players. This is a clean-room rewrite from the plugin's documented behaviour (its commands and
user guide); none of its code is used. Wild Pets is GPL-licensed and credit for the design is its authors'.

**Needs Arbor 0.8.0 or later** (the pets AI pack: `Events.onEntityLoad`, `ModContext.entityData`, `EntityHandle.moveTo`,
`setSitting`, `setOwner`); the jar says `requires-arbor=0.8.0`. Pets 0.1.0 data is migrated on first start.

## Commands

One root, `/pets` (no `/wp` alias). A pet is *selected* by taming it, by `/pets select <name>` or by right-clicking it.

| Command | What it does |
| --- | --- |
| `/pets tame` | Arm taming: your next right-click on a mob tames it (`/pets tame cancel` to stop). Players cannot be tamed. |
| `/pets select <name>` | Select one of your pets. |
| `/pets list` / `info` / `locate` | Your pets; the selected pet's details; where it is (last seen position if not loaded). |
| `/pets rename <name>` | One word, at most 20 characters, unique among your pets. |
| `/pets follow` / `stay` / `wander` | Follow: walks to you with its own navigation when more than `follow-distance` blocks away (teleported only past `teleport-distance`, in another dimension, or with no path), checked each second. Stay: a wolf, cat or parrot sits through the game's own sit flag (AI stays on); any other mob gets NoAI. Wander: AI on, standing. |
| `/pets call` | Teleport the selected pet to you. |
| `/pets lock` / `unlock` | A locked pet refuses every other player's right-click. |
| `/pets setfree` | Give the selected pet back to vanilla and forget it. Asks first, naming the pet, with a clickable **[Confirm]** that runs `/pets setfree confirm <pet>` (valid for 30 seconds, for that pet only); `confirm` without a matching request does nothing. |
| `/pets release-all [all]` | Clear name, persistence, NoAI and Invulnerable on all your pets (with `all`, level 3 or the console: everyone's). Asks first (how many pets, which), then `/pets release-all [all] confirm` acts if the same pets are still affected. Run it before removing the mod. |

### In the game (Arbor 0.8.0 pets AI pack)

A wolf in `stay` mode sits through the game's own sit flag, and a pig in `follow` mode walks to its owner (screenshots from the real client on a headless display, `scripts/client-steps-pets.sh`):

![Rex the wolf sitting next to the player, with the /pets list reply in chat](docs/media/pets-ai-sitting-wolf.png)

![Biscuit the pig, in follow mode, has walked up to the player who moved 15 blocks away](docs/media/pets-ai-follow.png)


`/pets tame` arms taming, and says so; the next right-click on a mob tames it:

![/pets tame answered with "Right-click the mob you want to tame (/pets tame cancel to stop)." with a cow in front of the player](docs/media/pets-tame-armed.png)

Right-clicking the cow tames it; it gets its mob type as the first name, shown above it:

![After the right-click: "You tamed the cow. It is called Cow." and the name tag Cow above the cow](docs/media/pets-tamed.png)

`/pets rename <name>` gives it a name, which the cow then wears:

![/pets rename Bessie answered with "Cow is now called Bessie." and the name tag Bessie above the cow](docs/media/pets-renamed.png)

With a second pet (a pig, named Truffle), `/pets list` shows both, with their mode and which one is selected:

![/pets list: "Your pets (2/10):", "- Bessie (cow, wander)" and "- Truffle (pig, wander, selected)", with the pig Truffle in front of the player](docs/media/pets-list.png)

`/pets info` describes the selected pet:

![/pets info: "Truffle: pig, owner ArborDev, wander, unlocked, loaded"](docs/media/pets-info.png)

`/pets lock` makes the pet refuse other players:

![/pets lock answered with "Truffle is now locked: only you can interact with it."](docs/media/pets-lock.png)

`/pets locate` says where the pet is:

![/pets locate: "Truffle is at 0, -60, 3 in minecraft:overworld."](docs/media/pets-locate.png)

The screenshots are from the real 26.3 client on a fresh flat world, with the test player in survival on peaceful difficulty; the cow and the pig were summoned without AI so that they stand still.

Tamed pets are persistent (they do not despawn) and wear their name. Pets take no damage from players other
than their owner (melee or the shooter of a projectile); a pet's death deletes its record.

## Data and config

Each pet's record (owner, mode, lock, last position) is one pet-core save of one pet in **Arbor's per-entity data**:
`arbor-data/pets/entities/<entity uuid>.properties`, keyed by the entity's uuid. It is never written into the mob, so
without the mod the world holds ordinary mobs; Arbor deletes the file when the entity is removed for good, and a leftover
one is harmless. When the entity comes into a loaded chunk (after a restart too) the mod finds its record by uuid and
applies the mode again. Taming a wolf, cat or parrot sets the game's own owner flag, and `stay` its sit flag: those two are
vanilla data the game saves itself, valid without the mod. The selected pet of each owner stays in `arbor-data/pets/server.properties`.
`config/pets.properties`: `pet-limit` (10), `follow-distance` (4: how close a following pet stays), `teleport-distance` (24).

Upgrading from 0.1.0: the old single `save` record is moved into per-entity data on the first start (the old key is kept as
`save.migrated`; `scripts/run-pets-migrate-test.sh` proves it field by field on a world made by 0.1.0).

## Removing the mod

Run `/pets release-all` (or `release-all all` as an administrator) first: pets then lose the name, persistence,
NoAI and Invulnerable the mod gave them. Pets in unloaded chunks cannot be reached at once: they are marked pending
(in their record, written before the reply), the command says how many, and each is released when its chunk next loads,
**while the mod is still installed**. The log at start says how many are still pending. Keep the mod until that count
is 0 (`/pets release-all` reports the pending number again), or the pets stay as the mod left them.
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
