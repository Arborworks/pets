package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.DataStore;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.pets.petcore.PetRecord;
import dev.danielstephenson.arbor.pets.petcore.PetState;
import dev.danielstephenson.arbor.pets.petcore.SaveFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Every pet and each owner's selected pet, in memory and in Arbor's per-entity data: a pet's record is one pet-core
 * save of one pet under the key {@code pet} in {@code arbor-data/pets/entities/<entity uuid>.properties}, so it is
 * found by the entity's uuid, survives restarts and chunk unloads, is deleted by Arbor when the entity is removed for
 * good, and is never written into the entity itself (without the mod the mob is an ordinary mob). The owner's selected
 * pet stays in the mod's server data. Arbor-only facts (owner name, last seen) ride in the record's {@code extra} map.
 * Changes are written at once, except the last-seen position, which is only written by {@link #flush()} (world save,
 * server stop, entity unload).
 *
 * <p>Pets 0.1.x kept everything in one {@code save} key of the server data; {@link #migrate} moves those records into
 * per-entity data on first start (the old key is kept as {@code save.migrated}).
 */
final class PetBook {
    private static final String PET = "pet";
    private static final String PENDING = "pending-release";
    private static final String LEGACY = "save";
    private static final String SELECTED = "selected.";
    /** {@code gone.<entity uuid>} in the server data: {@code "died <record>"} or {@code "freed <record>"} (see {@link #gone}). */
    private static final String GONE = "gone.";
    private static final int TOMBSTONE_SAVES = 2;
    /** The name the animal shows when a player gave it another one than the record's (a vanilla name tag). */
    private static final String SHOWN = "shown-name";

    private final ModContext ctx;
    private final DataStore store;
    private final PetState state = new PetState();
    private final Map<UUID, UUID> selected = new HashMap<>();
    private final Set<String> dirty = new HashSet<>();
    private final Map<UUID, Integer> goneAt = new HashMap<>();   // tombstones made in this run: the world-save count when made
    private int saves;
    private final ModLogger log;

    PetBook(ModContext ctx, ModLogger log) {
        this.ctx = ctx;
        this.log = log;
        this.store = ctx.serverData();
        migrate(log);
        for (UUID id : ctx.knownEntities()) {
            String json;
            try {
                json = ctx.entityData(id).get(PET, "");
            } catch (RuntimeException e) {
                // the file cannot be read (damaged, locked): it is left exactly as it is, and that one pet is not loaded
                log.warn("the data file of entity " + id + " cannot be read (" + e.getMessage() + "); left untouched, its pet is not loaded");
                continue;
            }
            if (json.isEmpty()) {
                continue;
            }
            try {
                state.pets.addAll(SaveFormat.read(json).pets);
            } catch (RuntimeException e) {
                log.warn("the pet record of " + id + " is unreadable (" + e.getMessage() + "); kept as pet.broken");
                ctx.entityData(id).set("pet.broken", json);
                ctx.entityData(id).remove(PET);
            }
        }
        reconcile();
        for (String key : store.keys()) {
            if (key.startsWith(SELECTED)) {
                UUID owner = parse(key.substring(SELECTED.length()));
                UUID pet = parse(store.get(key, ""));
                if (owner != null && pet != null) {
                    if (state.get(pet.toString()) == null) {
                        // a selection whose pet is gone (the process stopped between two writes): drop only the pointer
                        log.info("dropped the selection of " + owner + ": its pet " + pet + " has no record");
                        try {
                            store.remove(key);
                        } catch (RuntimeException e) {
                            log.warn("could not drop the dangling selection " + key + ": " + e.getMessage());
                        }
                        continue;
                    }
                    selected.put(owner, pet);
                }
            }
        }
    }

    /**
     * A stop between the two writes of a release or a death can leave a record next to its tombstone. A freed pet
     * keeps its record (the release did not finish: the tombstone is dropped); a dead one loses it (Arbor was about to).
     */
    private void reconcile() {
        for (String key : new ArrayList<>(store.keys())) {
            if (!key.startsWith(GONE)) {
                continue;
            }
            UUID id = parse(key.substring(GONE.length()));
            String value = store.get(key, "");
            if (id == null || state.get(id.toString()) == null) {
                continue;
            }
            try {
                if (value.startsWith("died ")) {
                    state.pets.removeIf(p -> p.id.equals(id.toString()));
                    ctx.entityData(id).remove(PET);
                    log.info("pet " + id + " had died: its record was left behind by a stop and is removed (kept for a restore until its animal is seen)");
                } else {
                    store.remove(key);
                    log.info("pet " + id + ": a release was cut short, the pet stays as it was");
                }
            } catch (RuntimeException e) {
                log.warn("could not finish the cleanup for " + id + ": " + e.getMessage());
            }
        }
    }

    /**
     * Moves the 0.1.x one-key save into per-entity data. Every pet is written and read back before the old key
     * is renamed to {@code save.migrated}; any pet that cannot be moved leaves the old key untouched.
     */
    private void migrate(ModLogger log) {
        String json = store.get(LEGACY, "");
        if (json.isEmpty()) {
            return;
        }
        PetState old;
        try {
            // pet-core's default read stops after 64 pets: the move must take every pet the old save holds
            SaveFormat.Options all = new SaveFormat.Options();
            all.maxPets = Integer.MAX_VALUE;
            old = SaveFormat.read(json, all);
        } catch (RuntimeException e) {
            log.warn("the pet save is unreadable (" + e.getMessage() + "); kept as save.broken, starting empty");
            store.set("save.broken", json);
            store.remove(LEGACY);
            return;
        }
        int moved = 0;
        for (PetRecord pet : old.pets) {
            UUID id = parse(pet.id);
            if (id == null) {
                log.warn("pet " + pet.name + " has an id that is not a uuid (" + pet.id + "); left in save.migrated only");
                continue;
            }
            if (ctx.entityData(id).get(PET).isEmpty()) {
                ctx.entityData(id).set(PET, writeOne(pet));
            }
            if (ctx.entityData(id).get(PET).isEmpty()) {
                throw new IllegalStateException("could not write the record of pet " + pet.name);
            }
            moved++;
        }
        store.set(LEGACY + ".migrated", json);
        store.remove(LEGACY);
        log.info("migrated " + moved + " pet record(s) from the 0.1.x save into per-entity data (old save kept as save.migrated)");
    }

    private static String writeOne(PetRecord pet) {
        PetState one = new PetState();
        one.pets.add(pet);
        return SaveFormat.write(one);
    }

    static UUID parse(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    Optional<PetRecord> get(UUID id) {
        return Optional.ofNullable(state.get(id.toString()));
    }

    List<PetRecord> all() {
        return new ArrayList<>(state.pets);
    }

    /** A pet {@code /pets release-all} could not reach (its chunk was unloaded): it is released when its entity next loads. */
    static boolean pending(PetRecord pet) {
        return pet.extra.containsKey(PENDING);
    }

    /** Marks the pet as pending release and writes the record at once (before any reply says so). */
    void markPending(PetRecord pet) {
        PetRecord next = copyOf(pet);
        next.extra.put(PENDING, "1");
        commit(next);
    }

    int pendingCount() {
        return (int) state.pets.stream().filter(PetBook::pending).count();
    }

    /** The owner's pets (a pet pending release is no longer theirs to command and is left out). */
    List<PetRecord> ownedBy(UUID owner) {
        return state.pets.stream().filter(p -> p.owner.equals(owner.toString()) && !pending(p))
                .sorted(Comparator.comparing((PetRecord p) -> p.name.toLowerCase(Locale.ROOT))).toList();
    }

    Optional<PetRecord> named(UUID owner, String name) {
        return ownedBy(owner).stream().filter(p -> p.name.equalsIgnoreCase(name)).findFirst();
    }

    /** Names the owner's other pets already use (for pet-core's name check). */
    List<String> namesOf(UUID owner, PetRecord except) {
        return ownedBy(owner).stream().filter(p -> p != except).map(p -> p.name).toList();
    }

    /** Adds or replaces the record: written first, and only when that worked is it held in memory (a failed write throws, nothing changed). */
    void put(PetRecord pet) {
        write(pet);
        state.pets.removeIf(p -> p.id.equals(pet.id));
        state.pets.add(pet);
        dropTombstone(pet.id);
    }

    /** A copy to change: the record in use is only replaced by {@link #commit}, after the copy was written. */
    PetRecord copyOf(PetRecord pet) {
        PetRecord c = SaveFormat.read(writeOne(pet)).pets.get(0);
        c.extra.putAll(pet.extra);
        return c;
    }

    /** Writes the changed copy and then makes it the record in use; if the write throws, nothing changed. */
    PetRecord commit(PetRecord next) {
        write(next);
        state.pets.removeIf(p -> p.id.equals(next.id));
        state.pets.add(next);
        return next;
    }

    /** Forgets a pet that is not tamed after all (taming was undone); no tombstone. */
    void discard(UUID id) {
        ctx.entityData(id).remove(PET);
        state.pets.removeIf(p -> p.id.equals(id.toString()));
        dirty.remove(id.toString());
    }

    /**
     * The pet is gone as a pet: it died, was removed, or was set free. The record's text is first kept in the
     * server data as {@code gone.<uuid>} ("died ..." or "freed ..."), then the record is deleted, then memory forgets
     * it. Chunk files are saved at their own times: if the process stops before the animal's chunk was saved, the
     * old animal comes back with no record, and {@link #tombstone} lets the load put a dead pet's record back or
     * finish a freed pet's release. A failed first write throws and nothing changed.
     */
    void gone(PetRecord pet, String kind) {
        UUID id = UUID.fromString(pet.id);
        store.set(GONE + id, kind + " " + writeOne(pet));
        goneAt.put(id, saves);
        try {
            ctx.entityData(id).remove(PET);
        } catch (RuntimeException e) {
            goneAt.remove(id);
            try {
                store.remove(GONE + id);
            } catch (RuntimeException ignored) {
                // reconcile() at the next start treats a record next to a "freed" tombstone as not released
            }
            throw e;
        }
        state.pets.removeIf(p -> p.id.equals(pet.id));
        dirty.remove(pet.id);
        UUID owner = parse(pet.owner);
        if (owner != null && id.equals(selected.get(owner))) {
            try {
                deselect(owner);
            } catch (RuntimeException e) {
                log.warn("could not clear the selection of " + owner + ": " + e.getMessage() + " (dropped at the next start)");
            }
        }
    }

    /** The record of a pet that is gone but whose animal may still come back from an older world save. */
    Optional<PetRecord> tombstone(UUID id, String kind) {
        String v = store.get(GONE + id, "");
        if (!v.startsWith(kind + " ")) {
            return Optional.empty();
        }
        try {
            return Optional.of(SaveFormat.read(v.substring(kind.length() + 1)).pets.get(0));
        } catch (RuntimeException e) {
            log.warn("the tombstone of " + id + " is unreadable (" + e.getMessage() + "); left alone");
            return Optional.empty();
        }
    }

    /** Whether the pet went in this run: its animal is then what the running world says, not an older save of it. */
    boolean goneThisRun(UUID id) {
        return goneAt.containsKey(id);
    }

    /**
     * A freed animal of an earlier run was found and cleaned. Its tombstone now only has to last until the clean
     * animal is in a world save; kept longer, every later load would strip the name a player gave the animal since.
     */
    void cleanedAgain(UUID id) {
        goneAt.put(id, saves);
    }

    /** The name the pet's animal should show: the one a player gave it with a name tag, else the record's. */
    static String shownName(PetRecord pet) {
        return pet.extra.getOrDefault(SHOWN, pet.name);
    }

    /** Remembers the name a live pet shows, if a name tag changed it; saved with the last-seen position. */
    static void noteShownName(PetRecord pet, Optional<String> live) {
        if (live.isEmpty() || live.get().equals(pet.name)) {
            pet.extra.remove(SHOWN);
        } else {
            pet.extra.put(SHOWN, live.get());
        }
    }

    void dropTombstone(String id) {
        UUID u = parse(id);
        if (u != null && store.get(GONE + u).isPresent()) {
            try {
                store.remove(GONE + u);
            } catch (RuntimeException e) {
                log.warn("could not drop the tombstone of " + id + ": " + e.getMessage());
            }
            goneAt.remove(u);
        }
    }

    /**
     * A world save finished. Tombstones made in this run are dropped once two saves have passed since (a save does not
     * always reach the disk before the next one starts), or at once for the save at shutdown. Tombstones left by an
     * earlier run stay until their animal is seen (see {@link #cleanedAgain}).
     */
    void worldSaved(boolean shutdown) {
        saves++;
        List<String> drop = new ArrayList<>();
        for (var e : new ArrayList<>(goneAt.entrySet())) {
            if (shutdown || saves - e.getValue() >= TOMBSTONE_SAVES) {
                drop.add(GONE + e.getKey());
            }
        }
        if (!drop.isEmpty()) {
            store.removeAll(drop);
            drop.forEach(k -> goneAt.remove(UUID.fromString(k.substring(GONE.length()))));
        }
    }

    /** Remembers where a pet was seen; kept in memory until {@link #flush()}. */
    void seen(PetRecord pet, String dim, double x, double y, double z) {
        pet.extra.put("dim", dim);
        pet.extra.put("pos", x + "," + y + "," + z);
        dirty.add(pet.id);
    }

    /** Writes the records whose last-seen position changed. */
    void flush() {
        for (String id : new ArrayList<>(dirty)) {
            PetRecord pet = state.get(id);
            if (pet != null) {
                try {
                    write(pet);
                } catch (RuntimeException e) {
                    log.warn("could not save the last-seen position of " + pet.name + ": " + e.getMessage() + " (tried again at the next save)");
                    continue;
                }
            }
            dirty.remove(id);
        }
    }

    private void write(PetRecord pet) {
        ctx.entityData(UUID.fromString(pet.id)).set(PET, writeOne(pet));
        dirty.remove(pet.id);
    }

    Optional<PetRecord> selectedOf(UUID owner) {
        return Optional.ofNullable(selected.get(owner)).flatMap(this::get);
    }

    void select(UUID owner, UUID pet) {
        store.set(SELECTED + owner, pet.toString());
        selected.put(owner, pet);
    }

    void deselect(UUID owner) {
        store.remove(SELECTED + owner);
        selected.remove(owner);
    }
}
