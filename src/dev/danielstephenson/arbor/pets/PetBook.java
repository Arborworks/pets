package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.DataStore;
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
import java.util.Optional;
import java.util.UUID;

/**
 * Every pet and each owner's selected pet, in memory and in the mod's data store ({@code arbor-data/pets/}).
 * The pets are one pet-core save (key {@code save}, written with {@link SaveFormat}); a pet's id is its
 * entity uuid and its owner is the owner's uuid. Arbor-only facts (owner name, last seen) ride in the
 * record's {@code extra} map. Changes are written at once, except the last-seen position, which is only
 * written by {@link #flush()} (world save, server stop).
 */
final class PetBook {
    private static final String SAVE = "save";
    private static final String SELECTED = "selected.";

    private final DataStore store;
    private final PetState state;
    private final Map<UUID, UUID> selected = new HashMap<>();
    private boolean dirty;

    PetBook(DataStore store, ModLogger log) {
        this.store = store;
        PetState loaded = new PetState();
        String json = store.get(SAVE, "");
        if (!json.isEmpty()) {
            try {
                loaded = SaveFormat.read(json);
            } catch (RuntimeException e) {
                log.warn("the pet save is unreadable (" + e.getMessage() + "); kept as save.broken, starting empty");
                store.set("save.broken", json);
            }
        }
        state = loaded;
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

    List<PetRecord> ownedBy(UUID owner) {
        return state.pets.stream().filter(p -> p.owner.equals(owner.toString()))
                .sorted(Comparator.comparing((PetRecord p) -> p.name.toLowerCase(Locale.ROOT))).toList();
    }

    Optional<PetRecord> named(UUID owner, String name) {
        return ownedBy(owner).stream().filter(p -> p.name.equalsIgnoreCase(name)).findFirst();
    }

    /** Names the owner's other pets already use (for pet-core's name check). */
    List<String> namesOf(UUID owner, PetRecord except) {
        return ownedBy(owner).stream().filter(p -> p != except).map(p -> p.name).toList();
    }

    /** Adds or replaces the record and writes the save. */
    void put(PetRecord pet) {
        state.pets.removeIf(p -> p.id.equals(pet.id));
        state.pets.add(pet);
        write();
    }

    /** Writes the save after a record was changed in place. */
    void changed() {
        write();
    }

    void remove(UUID id) {
        PetRecord gone = state.get(id.toString());
        state.pets.removeIf(p -> p.id.equals(id.toString()));
        write();
        UUID owner = gone == null ? null : parse(gone.owner);
        if (owner != null && id.equals(selected.get(owner))) {
            deselect(owner);
        }
    }

    /** Remembers where a pet was seen; kept in memory until {@link #flush()}. */
    void seen(PetRecord pet, String dim, double x, double y, double z) {
        pet.extra.put("dim", dim);
        pet.extra.put("pos", x + "," + y + "," + z);
        dirty = true;
    }

    void flush() {
        if (dirty) {
            write();
        }
    }

    private void write() {
        store.set(SAVE, SaveFormat.write(state));
        dirty = false;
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
