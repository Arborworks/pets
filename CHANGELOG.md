# Changelog

## Unreleased

- `/pets setfree` asks first: the reply has a clickable [Confirm] (or the command to type) that runs `/pets setfree confirm <pet>`, valid for 30 seconds for the pet it named (the question names that pet, not whichever is selected later). `confirm` without a matching request does nothing.
- `/pets release-all [all]` asks first too: the question says how many pets and which; `/pets release-all [all] confirm` acts only if the same pets are still affected. Scripts or command blocks that ran these commands now get a question.

## 0.2.1 (2026-12-16)

- Fixed: after a server crash, a pet that had been set free could come back named, frozen and owned by nobody, and a pet that had died could come back without its record. A freed pet is cleaned again when it loads; a dead pet that the older world save brings back is its owner's pet again.
- Fixed: when the server could not save (a full disk), a rename, mode, lock, taming or release was kept in the running game only. Nothing is changed now, and the player is told so.
- Fixed: one unreadable pet file no longer stops the whole mod from loading.
- Changed: after a crash a pet's name and mode are set from its record. A name given with a vanilla name tag is remembered and kept; `/pets rename` replaces it.

## 0.2.0 (2026-12-15)

- Fixed: the 0.1.0 save is migrated in full (pets 65 and up were left behind, because the 64-pet limit applied while reading it).
- Fixed: `/pets tame` no longer takes over a wolf, cat or parrot that another player owns, and releasing a pet that was tamed the
  vanilla way leaves that taming alone.
- Requires Arbor 0.8.0 (the pets AI pack).
- Pets really follow: a following pet walks to its owner with its own navigation (`EntityHandle.moveTo`) instead of being teleported;
  teleport is only for another dimension, no path, or beyond the new `teleport-distance` (24). `follow-distance` now means how close it stays (default 4).
- Stay uses the game's own sit flag for wolves, cats and parrots (animations and AI keep working); other mobs still get NoAI.
  Taming a wolf, cat or parrot sets the game's owner flag (vanilla data); `setfree` and `release-all` clear it again.
- Pet records live in Arbor's per-entity data (`arbor-data/pets/entities/<uuid>.properties`), found by uuid when the entity loads;
  the 0.1.0 `save` key is migrated on first start (kept as `save.migrated`). A restart or chunk reload re-attaches each pet.
- `/pets` has real subcommands (`CommandBuilder.literal`): tab completion lists them, `rename` and `select` take a name argument.
- `/pets release-all` no longer leaves pets in unloaded chunks behind: they are marked pending (durably, before the reply), the reply counts released and pending,
  and the entity load event releases each pending pet when its chunk next loads (the mod must still be installed); the start log reports the pending count.
- Checks: per-entity NBT free of mod keys, follow by walking, a wolf's own `Sitting`/`Owner`, restart re-attach, and `scripts/run-pets-migrate-test.sh`.

## 0.1.0 (2026-12-11)

- Requires Arbor 0.5.0.

- First version: `/pets tame`, `select`, `list`, `info`, `locate`, `rename`, `follow`, `stay`, `wander`, `call`, `lock`, `unlock`, `setfree`, `release-all`.
- Pets are persistent and named; records in `arbor-data/pets/`; locked pets refuse other players; pets are protected from other players' damage; a death removes the record.
