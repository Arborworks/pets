# Arbor API gaps found while porting Wild-Pets

1. **No hook for entity load/unload.** A pet in an unloaded chunk cannot be reached (`Server.entity` is empty), so
   `release-all` keeps its record and must be run again near it, and `locate` can only show the last position
   seen by the once-a-second upkeep. Proposed `Events.onEntityLoad(Consumer<EntityHandle>)` so a mod can re-apply or
   clear flags when a chunk loads.
2. **`CommandBuilder.literal` exists now (Arbor 0.6.0).** The mod still has the old shape: `/pets` is one command with an optional `WORD` and an optional
   `TEXT`, parsed by hand; tab completion shows no subcommand names and no help per subcommand.
3. **No per-entity data.** Ownership lives in a side store keyed by uuid, which is right for removal safety, but
   a pet that is cloned or moved to another server loses its record. A tag-based marker works (`EntityHandle.addTag`) but
   the mod avoids it to leave nothing behind.
4. **Taming needs an item cost and a chance in the original**; the API has no way to take a held stack of a given
   count from the main hand by vanilla id except `Player.take(id, n)` (any slot). Partly resolved: `Player.shrinkHeld(int)` (Arbor 0.4.0) takes from the held stack. Not needed for M1.
5. **No mob owner / sit flags.** Vanilla tameable mobs (wolves, cats, parrots) have an owner and a sitting state
   that `EntityHandle` does not expose, so `stay` is NoAI for every mob, which also stops animations.
6. **`EntityInteractEvent.hand()` is a `String`** ("MAIN_HAND"), so the caller compares text; an enum would be safer.
7. **No offline player lookup by name for a pet's owner in `list <player>`** is not a gap (0.4.0 has `playerId`), but
   `Player` handles are online-only, so `/pets list <player>` for offline owners is not offered.

## pet-core

- **No world-side follow movement.** `FollowController` returns MOVE/HOLD/TELEPORT; Arbor has no pathfinding or
  walk-to call on `EntityHandle`, so only TELEPORT is acted on (a following pet with AI on wanders like vanilla until
  the owner is too far). A `moveTo(location, speed)` on `EntityHandle` would let MOVE and poses work.
- **No per-pet arbor fields.** The owner's display name and the last-seen position are kept in the record's `extra` map,
  which works but is untyped.
- **Selection is not part of the save**; it is stored beside it (`selected.<owner>`).

Also under pet-core: the save sanitizes `kind` to letters, digits, `.`, `-`, `_` (`Ids.field`), so a namespaced
entity type id such as `minecraft:pig` cannot be stored. The mod keeps the path part only (`pig`); a mod that
needs the namespace must keep it in `extra`.
