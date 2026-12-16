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

    private final ModContext ctx;
    private final DataStore store;
    private final PetState state = new PetState();
    private final Map<UUID, UUID> selected = new HashMap<>();
    private final Set<String> dirty = new HashSet<>();

    PetBook(ModContext ctx, ModLogger log) {
        this.ctx = ctx;
        this.store = ctx.serverData();
        migrate(log);
        for (UUID id : ctx.knownEntities()) {
            String json = ctx.entityData(id).get(PET, "");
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
        for (String key : store.keys()) {
            if (key.startsWith(SELECTED)) {
                UUID owner = parse(key.substring(SELECTED.length()));
                UUID pet = parse(store.get(key, ""));
                if (owner != null && pet != null) {
                    selected.put(owner, pet);
                }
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
        pet.extra.put(PENDING, "1");
        write(pet);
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

    /** Adds or replaces the record and writes it. */
    void put(PetRecord pet) {
        state.pets.removeIf(p -> p.id.equals(pet.id));
        state.pets.add(pet);
        write(pet);
    }

    /** Writes a record after it was changed in place. */
    void changed(PetRecord pet) {
        write(pet);
    }

    void remove(UUID id) {
        PetRecord gone = state.get(id.toString());
        state.pets.removeIf(p -> p.id.equals(id.toString()));
        dirty.remove(id.toString());
        ctx.entityData(id).remove(PET);
        UUID owner = gone == null ? null : parse(gone.owner);
        if (owner != null && id.equals(selected.get(owner))) {
            deselect(owner);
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
                write(pet);
            }
        }
        dirty.clear();
    }

    private void write(PetRecord pet) {
        ctx.entityData(UUID.fromString(pet.id)).set(PET, writeOne(pet));
        dirty.remove(pet.id);
    }

    Optional<PetRecord> selectedOf(UUID owner) {
        return Optional.ofNullable(selected.get(owner)).flatMap(this::get);
    }

    void select(UUID owner, UUID pet) {
        selected.put(owner, pet);
        store.set(SELECTED + owner, pet.toString());
    }

    void deselect(UUID owner) {
        selected.remove(owner);
        store.remove(SELECTED + owner);
    }
}
