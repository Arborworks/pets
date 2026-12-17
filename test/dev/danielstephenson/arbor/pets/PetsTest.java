package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.EntityHandle;
import dev.danielstephenson.arbor.api.EntityInteractEvent;
import dev.danielstephenson.arbor.api.Events;
import dev.danielstephenson.arbor.api.Location;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.fakes.Fakes;
import dev.danielstephenson.arbor.pets.petcore.PetRecord;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Plain checks (no game): taming, release and re-attach, driven through the mod's own event handlers. */
public final class PetsTest {
    static int failures;
    static Consumer<EntityInteractEvent> interact;
    static Consumer<EntityHandle> loaded;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    /** A wolf with the state the mod reads and writes. */
    static final class Wolf {
        final UUID id = UUID.randomUUID();
        UUID owner;
        boolean sitting;
        String name;
        boolean persistent;
        int setOwnerCalls;

        EntityHandle handle() {
            Map<String, Fakes.Handler> h = new HashMap<>();
            h.put("uuid", a -> id);
            h.put("typeId", a -> "minecraft:wolf");
            h.put("tameable", a -> true);
            h.put("ownerId", a -> Optional.ofNullable(owner));
            h.put("setOwner", a -> { owner = (UUID) a[0]; setOwnerCalls++; return true; });
            h.put("sitting", a -> sitting);
            h.put("setSitting", a -> { sitting = (Boolean) a[0]; return true; });
            h.put("setPersistent", a -> { persistent = (Boolean) a[0]; return true; });
            h.put("persistent", a -> persistent);
            h.put("setCustomName", a -> { name = (String) a[0]; return true; });
            h.put("clearCustomName", a -> { name = null; return true; });
            h.put("location", a -> new Location("minecraft:overworld", 1, 64, 1, 0f, 0f));
            h.put("alive", a -> true);
            return Fakes.proxy(EntityHandle.class, h);
        }
    }

    static Player player(UUID id, String name) {
        return Fakes.proxy(Player.class, Map.of("uuid", a -> id, "name", a -> name));
    }

    static EntityInteractEvent click(Player who, EntityHandle target) {
        return Fakes.proxy(EntityInteractEvent.class, Map.of("player", a -> who, "target", a -> target, "hand", a -> "MAIN_HAND"));
    }

    @SuppressWarnings("unchecked")
    static Pets load(Fakes.Mem server, Fakes.Stores entities, Map<UUID, Wolf> live) throws Exception {
        Map<String, Fakes.Handler> ev = new HashMap<>();
        ev.put("onBeforeEntityInteract", a -> { interact = (Consumer<EntityInteractEvent>) a[0]; return null; });
        ev.put("onEntityLoad", a -> { loaded = (Consumer<EntityHandle>) a[0]; return null; });
        Events events = Fakes.proxy(Events.class, ev);
        dev.danielstephenson.arbor.api.Server srv = Fakes.proxy(dev.danielstephenson.arbor.api.Server.class, Map.of(
                "entity", a -> Optional.ofNullable(live.get((UUID) a[0])).map(Wolf::handle)));
        ModContext ctx = Fakes.proxy(ModContext.class, Map.of("serverData", a -> server, "events", a -> events, "server", a -> srv,
                "entityData", a -> entities.of((UUID) a[0]),
                "knownEntities", a -> {
                    Set<UUID> ids = new HashSet<>();
                    entities.byId.forEach((k, v) -> { if (!v.values.isEmpty()) { ids.add(k); } });
                    return ids;
                }));
        Pets pets = new Pets();
        pets.onLoad(ctx);
        return pets;
    }

    static void startTaming(Pets pets, UUID who) throws Exception {
        Field f = Pets.class.getDeclaredField("taming");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<UUID> taming = (Set<UUID>) f.get(pets);
        taming.add(who);
    }

    public static void main(String[] args) throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        // taming a wolf another player already owns in the game must not take it from them
        Fakes.Mem server = new Fakes.Mem();
        Fakes.Stores entities = new Fakes.Stores();
        Pets pets = load(server, entities, new HashMap<>());
        Wolf theirs = new Wolf();
        theirs.owner = alice;
        startTaming(pets, bob);
        interact.accept(click(player(bob, "Bob"), theirs.handle()));
        check(alice.equals(theirs.owner), "a wolf owned by another player keeps its owner: " + theirs.owner);
        check(entities.byId.values().stream().noneMatch(m -> m.values.containsKey("pet")), "no record is made for it");

        // a wolf the player tamed in the game before the mod is still theirs after the mod lets it go
        server = new Fakes.Mem();
        entities = new Fakes.Stores();
        Map<UUID, Wolf> live = new HashMap<>();
        pets = load(server, entities, live);
        Wolf mine = new Wolf();
        mine.owner = bob;
        live.put(mine.id, mine);
        startTaming(pets, bob);
        interact.accept(click(player(bob, "Bob"), mine.handle()));
        check(entities.of(mine.id).values.containsKey("pet"), "the player's own tamed wolf can be taken into the mod");
        Field bookF = Pets.class.getDeclaredField("book");
        bookF.setAccessible(true);
        java.lang.reflect.Method m = Pets.class.getDeclaredMethod("releaseAll", dev.danielstephenson.arbor.api.CommandSender.class, String.class);
        m.setAccessible(true);
        Map<String, Fakes.Handler> sender = new HashMap<>();
        sender.put("player", a -> Optional.of(player(bob, "Bob")));
        sender.put("name", a -> "Bob");
        m.invoke(pets, Fakes.proxy(dev.danielstephenson.arbor.api.CommandSender.class, sender), "");
        m.invoke(pets, Fakes.proxy(dev.danielstephenson.arbor.api.CommandSender.class, sender), "confirm");
        check(!entities.of(mine.id).values.containsKey("pet"), "release-all freed the pet");
        check(bob.equals(mine.owner), "release-all leaves the game's own owner of a wolf that was tamed before the mod: " + mine.owner);

        // release-all with the pet in an unloaded chunk: pending, written at once; released when the chunk loads
        server = new Fakes.Mem();
        entities = new Fakes.Stores();
        live = new HashMap<>();
        pets = load(server, entities, live);
        Wolf far = new Wolf();
        far.owner = bob;
        far.name = "Wolf";
        far.persistent = true;
        live.put(far.id, far);
        startTaming(pets, bob);
        interact.accept(click(player(bob, "Bob"), far.handle()));
        check(entities.of(far.id).values.containsKey("pet"), "tamed");
        live.clear();   // its chunk is unloaded now
        m.invoke(pets, Fakes.proxy(dev.danielstephenson.arbor.api.CommandSender.class, sender), "");
        m.invoke(pets, Fakes.proxy(dev.danielstephenson.arbor.api.CommandSender.class, sender), "confirm");
        check(entities.of(far.id).values.get("pet").contains("pending-release"), "pending is written before the reply");
        pets = load(server, entities, live);   // the server restarts before the chunk loads
        far.owner = bob;
        loaded.accept(far.handle());
        check(!entities.of(far.id).values.containsKey("pet"), "the pending pet is released when its chunk loads, after a restart");
        check(far.name == null && !far.persistent, "its name and persistence were cleared: name=" + far.name + " persistent=" + far.persistent);

        // a restart re-attaches a pet that sits: the record puts the sit flag back
        server = new Fakes.Mem();
        entities = new Fakes.Stores();
        live = new HashMap<>();
        pets = load(server, entities, live);
        Wolf sitter = new Wolf();
        sitter.owner = bob;
        live.put(sitter.id, sitter);
        startTaming(pets, bob);
        interact.accept(click(player(bob, "Bob"), sitter.handle()));
        PetRecord rec = ((PetBook) bookF.get(pets)).get(sitter.id).get();
        rec = ((PetBook) bookF.get(pets)).copyOf(rec);
        rec.mode = dev.danielstephenson.arbor.pets.petcore.PetMode.STAY;
        ((PetBook) bookF.get(pets)).commit(rec);
        pets = load(server, entities, live);   // restart
        sitter.sitting = false;                // the game lost the flag
        loaded.accept(sitter.handle());
        check(sitter.sitting, "a staying pet sits again when it loads");

        if (failures > 0) {
            System.out.println(failures + " failure(s)");
            System.exit(1);
        }
        System.out.println("PetsTest: PASS");
    }
}
