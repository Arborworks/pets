package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.fakes.Fakes;
import dev.danielstephenson.arbor.pets.petcore.PetMode;
import dev.danielstephenson.arbor.pets.petcore.PetRecord;
import dev.danielstephenson.arbor.pets.petcore.PetState;
import dev.danielstephenson.arbor.pets.petcore.SaveFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Plain checks (no game): the pet records, their move from the 0.1.x save and what a failed write leaves. */
public final class PetBookTest {
    static int failures;
    static final List<String> warnings = new ArrayList<>();

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    static final class World {
        final Fakes.Mem server = new Fakes.Mem();
        final Fakes.Stores entities = new Fakes.Stores();

        ModContext ctx() {
            ModLogger log = Fakes.proxy(ModLogger.class, Map.of("warn", a -> { warnings.add(String.valueOf(a[0])); return null; }));
            return Fakes.proxy(ModContext.class, Map.of(
                    "serverData", a -> server,
                    "entityData", a -> entities.of((UUID) a[0]),
                    "knownEntities", a -> {
                        Set<UUID> ids = new HashSet<>();
                        entities.byId.forEach((k, v) -> { if (!v.values.isEmpty()) { ids.add(k); } });
                        return ids;
                    },
                    "logger", a -> log));
        }

        PetBook open() {
            return new PetBook(ctx(), ctx().logger());
        }
    }

    static PetRecord pet(UUID id, UUID owner, String name) {
        PetRecord p = new PetRecord();
        p.id = id.toString();
        p.owner = owner.toString();
        p.name = name;
        p.kind = "wolf";
        p.mode = PetMode.WANDER;
        return p;
    }

    static String legacy(int n, UUID owner) {
        PetState s = new PetState();
        for (int i = 0; i < n; i++) {
            s.pets.add(pet(UUID.randomUUID(), owner, "Pet" + i));
        }
        return SaveFormat.write(s);
    }

    public static void main(String[] args) {
        UUID owner = UUID.randomUUID();

        // a record survives a restart
        World w = new World();
        PetBook book = w.open();
        UUID a = UUID.randomUUID();
        book.put(pet(a, owner, "Rex"));
        check(w.open().get(a).map(p -> p.name).orElse("").equals("Rex"), "a record is read back after a restart");

        // the 0.1.x save moves into per-entity data, and every pet moves, however many there are
        w = new World();
        w.server.values.put("save", legacy(70, owner));
        book = w.open();
        check(book.all().size() == 70, "all 70 pets of a legacy save are moved, not the first 64: " + book.all().size());
        check(w.server.values.containsKey("save.migrated") && !w.server.values.containsKey("save"), "the old save is kept as save.migrated");

        // a write that fails half way through the move leaves the old save in place, and the next start finishes it
        w = new World();
        w.server.values.put("save", legacy(5, owner));
        PetBook first = null;
        w.entities.of(UUID.randomUUID()); // unrelated store
        // fail the 3rd entity write
        UUID[] ids = new UUID[5];
        PetState legacyState = SaveFormat.read(w.server.values.get("save"));
        for (int i = 0; i < 5; i++) {
            ids[i] = UUID.fromString(legacyState.pets.get(i).id);
        }
        w.entities.of(ids[2]).failWriteIn = 1;
        try {
            first = w.open();
            check(false, "a failed write stops the move");
        } catch (RuntimeException e) {
            check(true, "a failed write stops the move: " + e.getClass().getSimpleName());
        }
        check(w.server.values.containsKey("save") && !w.server.values.containsKey("save.migrated"), "the old save is untouched after the failed move");
        w.entities.of(ids[2]).failWriteIn = 0;
        book = w.open();
        check(book.all().size() == 5 && w.server.values.containsKey("save.migrated"), "the next start finishes the move: " + book.all().size());

        // a record changed after the move is not overwritten by a second move (a crash before the old key was renamed)
        w = new World();
        String json = legacy(1, owner);
        PetState one = SaveFormat.read(json);
        UUID id0 = UUID.fromString(one.pets.get(0).id);
        w.server.values.put("save", json);
        w.open();
        PetBook b2 = w.open();   // second start: save.migrated exists, save does not
        PetRecord locked = b2.copyOf(b2.get(id0).get());
        locked.locked = true;
        b2.commit(locked);
        w.server.values.put("save", json);   // as if the rename of the old key had been lost in a crash
        check(w.open().get(id0).get().locked, "a second move never overwrites a newer record");

        // an unreadable record is kept as pet.broken, never deleted
        w = new World();
        UUID bad = UUID.randomUUID();
        w.entities.of(bad).values.put("pet", "{not json");
        book = w.open();
        check(w.entities.of(bad).values.containsKey("pet.broken") && book.all().isEmpty(), "an unreadable record is kept as pet.broken");

        // release-all marks a pet pending, and that survives a restart
        w = new World();
        book = w.open();
        UUID c = UUID.randomUUID();
        PetRecord rec = pet(c, owner, "Milo");
        book.put(rec);
        book.markPending(rec);
        check(PetBook.pending(w.open().get(c).get()), "a pending release survives a restart");

        // one entity file that cannot be read (locked, damaged by another program) does not stop the others from loading
        // and is not touched
        World w2 = new World();
        PetBook b3 = w2.open();
        UUID good = UUID.randomUUID();
        UUID lockedId = UUID.randomUUID();
        b3.put(pet(good, owner, "Good"));
        b3.put(pet(lockedId, owner, "Locked"));
        w2.entities.of(lockedId).unreadable = true;
        PetBook again = null;
        try {
            again = w2.open();
        } catch (RuntimeException e) {
            // reported by the check below
        }
        check(again != null && again.get(good).isPresent() && again.get(lockedId).isEmpty(), "an unreadable entity file skips that pet only");
        check(w2.entities.of(lockedId).values.containsKey("pet"), "the unreadable file was not changed");

        // a dead pet's record is kept as a tombstone, a failed first write changes nothing, and two saves later it is dropped
        World w3 = new World();
        PetBook b4 = w3.open();
        UUID dead = UUID.randomUUID();
        PetRecord dr = pet(dead, owner, "Dusty");
        b4.put(dr);
        w3.server.failWriteIn = 1;
        try {
            b4.gone(dr, "died");
            check(false, "a failed tombstone write throws");
        } catch (RuntimeException e) {
            check(b4.get(dead).isPresent() && w3.entities.of(dead).values.containsKey("pet"), "a failed tombstone write changed nothing");
        }
        b4.gone(dr, "died");
        check(b4.get(dead).isEmpty() && b4.tombstone(dead, "died").isPresent(), "a dead pet leaves a tombstone with its record");
        b4.worldSaved(false);
        check(b4.tombstone(dead, "died").isPresent(), "one save later the tombstone is still there");
        b4.worldSaved(false);
        check(b4.tombstone(dead, "died").isEmpty(), "two saves later it is dropped");

        if (failures > 0) {
            System.out.println(failures + " failure(s)");
            System.exit(1);
        }
        System.out.println("PetBookTest: PASS");
    }
}
