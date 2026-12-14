# Arbor API gaps found while porting Wild-Pets

Resolved by Arbor 0.8.0 (the pets AI pack), now used by this mod:

1. ~~No hook for entity load/unload.~~ `Events.onEntityLoad` / `onEntityUnload` / `onEntityRemove`: records are re-attached when a pet's chunk loads and its last position is kept on unload.
2. ~~`CommandBuilder.literal`~~ Used: `/pets` has real subcommands.
3. ~~No per-entity data.~~ `ModContext.entityData(uuid)`: a side file per entity uuid, never entity NBT; deleted by Arbor when the entity is removed for good.
4. ~~Held stack by id.~~ Still open (see below).
5. ~~No mob owner / sit flags.~~ `EntityHandle.tameable()`, `ownerId()`, `setOwner(uuid)`, `sitting()`, `setSitting(boolean)`: stay on a wolf, cat or parrot is the game's sit flag. These are vanilla saved fields, valid without the mod.
6. ~~`EntityInteractEvent.hand()` is a `String`.~~ `handSide()` returns the new `Hand` enum (the text accessor stays).
7. ~~No world-side follow movement.~~ `EntityHandle.moveTo(Location, speed)` / `stopMoving()` / `moving()`: a following pet walks.

Still open:

- **Taming with an item cost and a chance** (the original) needs the held stack by vanilla id from the main hand without
  taking from any slot; only `Player.shrinkHeld(int)` and `Player.take(id, n)` exist.
- **Offline owners in `/pets list <player>`**: `Player` handles are online-only.
- **Cloned or moved pets**: per-entity data is keyed by uuid, so a pet copied to another server (new uuid) loses its record.
- **No per-pet typed fields** in pet-core's record: the owner's display name and last seen position live in the untyped `extra` map.
- **Selection is not part of the save**; it is stored beside it (`selected.<owner>` in the server data).
- The save sanitizes `kind` to letters, digits, `.`, `-`, `_` (`Ids.field`), so a namespaced entity type id such as `minecraft:pig`
  cannot be stored; the mod keeps the path part only (`pig`).
