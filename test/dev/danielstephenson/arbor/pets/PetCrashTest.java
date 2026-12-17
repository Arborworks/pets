package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.DataStore;
import dev.danielstephenson.arbor.api.EntityDeath;
import dev.danielstephenson.arbor.api.EntityHandle;
import dev.danielstephenson.arbor.api.EntityInteractEvent;
import dev.danielstephenson.arbor.api.Events;
import dev.danielstephenson.arbor.api.Location;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.api.WorldSaved;
import dev.danielstephenson.arbor.fakes.Fakes;
import dev.danielstephenson.arbor.pets.petcore.PetRecord;
import dev.danielstephenson.arbor.pets.petcore.PetState;
import dev.danielstephenson.arbor.pets.petcore.SaveFormat;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Kill harness for the pets mod (no game, one JVM). Every mutating action runs on a disk whose Nth write kills the
 * process (an {@link Error} nothing catches), for every N; then the mod is started again from what the disk held and
 * the animals are loaded back from the world as it was saved either before the action (old) or after it (new), in
 * every mix. A second run makes the Nth write throw instead and the mod keeps running (a full disk).
 *
 * <p>What this proves: the mod's own sequence of store writes and world changes leaves, after a restart, either the
 * state before the action or the state after it, with every animal and record agreeing. What it does not prove: a real
 * kill of a real server, or how the game saves chunks (the world is modelled as an all-or-nothing snapshot per animal).
 */
public final class PetCrashTest {
    static int failures;
    static int cases;
    static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000a11c");
    static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-0000000000b0");

    static final class Kill extends Error { }

    /** The persisted files: "server" and "e:<uuid>". A write that changes something is counted; the Nth kills or throws. */
    static final class Disk {
        final Map<String, TreeMap<String, String>> files = new HashMap<>();
        int writes;
        int killAt;
        int failAt;

        Disk copy() {
            Disk d = new Disk();
            files.forEach((k, v) -> d.files.put(k, new TreeMap<>(v)));
            return d;
        }

        TreeMap<String, String> file(String name) {
            return files.computeIfAbsent(name, k -> new TreeMap<>());
        }

        void write(String name, Map<String, String> changes) {
            TreeMap<String, String> next = new TreeMap<>(file(name));
            boolean changed = false;
            for (var e : changes.entrySet()) {
                String old = e.getValue() == null ? next.remove(e.getKey()) : next.put(e.getKey(), e.getValue());
                changed |= !java.util.Objects.equals(old, e.getValue());
            }
            if (!changed) {
                return;
            }
            writes++;
            if (writes == killAt) {
                throw new Kill();
            }
            if (writes == failAt) {
                throw new java.io.UncheckedIOException("injected: disk full", new java.io.IOException("disk full"));
            }
            files.put(name, next);
        }
    }

    static final class Store implements DataStore {
        final Disk disk;
        final String name;
        Store(Disk disk, String name) { this.disk = disk; this.name = name; }
        @Override public Optional<String> get(String key) { return Optional.ofNullable(disk.file(name).get(key)); }
        @Override public void set(String key, String value) {
            Map<String, String> m = new HashMap<>();
            m.put(key, value);
            disk.write(name, m);
        }
        @Override public void remove(String key) { set(key, null); }
        @Override public Set<String> keys() { return new TreeSet<>(disk.file(name).keySet()); }
        @Override public void setAll(Map<String, String> changes) { disk.write(name, changes); }
        @Override public void removeAll(Collection<String> keys) {
            Map<String, String> m = new HashMap<>();
            keys.forEach(k -> m.put(k, null));
            disk.write(name, m);
        }
    }

    /** One animal as the game would save it. */
    static final class Mob {
        final UUID id;
        final boolean tameable;
        UUID owner;
        boolean sitting;
        String name;
        boolean persistent;
        boolean ai = true;
        boolean alive = true;
        Mob(UUID id, boolean tameable) { this.id = id; this.tameable = tameable; }
        Mob copy() {
            Mob m = new Mob(id, tameable);
            m.owner = owner; m.sitting = sitting; m.name = name; m.persistent = persistent; m.ai = ai; m.alive = alive;
            return m;
        }
        EntityHandle handle() {
            Map<String, Fakes.Handler> h = new HashMap<>();
            h.put("uuid", a -> id);
            h.put("typeId", a -> tameable ? "minecraft:wolf" : "minecraft:cow");
            h.put("tameable", a -> tameable);
            h.put("ownerId", a -> Optional.ofNullable(owner));
            h.put("setOwner", a -> { owner = (UUID) a[0]; return true; });
            h.put("sitting", a -> sitting);
            h.put("setSitting", a -> { sitting = (Boolean) a[0]; return true; });
            h.put("setPersistent", a -> { persistent = (Boolean) a[0]; return true; });
            h.put("persistent", a -> persistent);
            h.put("setCustomName", a -> { name = (String) a[0]; return true; });
            h.put("clearCustomName", a -> { name = null; return true; });
            h.put("customName", a -> Optional.ofNullable(name));
            h.put("aiEnabled", a -> ai);
            h.put("setAiEnabled", a -> { ai = (Boolean) a[0]; return true; });
            h.put("location", a -> new Location("minecraft:overworld", 1, 64, 1, 0f, 0f));
            h.put("alive", a -> alive);
            return Fakes.proxy(EntityHandle.class, h);
        }
    }

    static final class World {
        final Map<UUID, Mob> mobs = new LinkedHashMap<>();
        World copy() {
            World w = new World();
            mobs.forEach((k, v) -> w.mobs.put(k, v.copy()));
            return w;
        }
    }

    /** One running mod on a disk and a world. */
    static final class H {
        final Disk disk;
        final World world;
        final List<String> replies = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        Pets pets;
        Consumer<EntityInteractEvent> interact;
        Consumer<EntityHandle> loaded;
        Consumer<EntityDeath> died;
        Consumer<EntityHandle> unloaded;
        Consumer<EntityHandle> removed;
        Consumer<WorldSaved> saved;

        H(Disk disk, World world) { this.disk = disk; this.world = world; }

        @SuppressWarnings("unchecked")
        void start() throws Exception {
            Map<String, Fakes.Handler> ev = new HashMap<>();
            ev.put("onBeforeEntityInteract", a -> { interact = (Consumer<EntityInteractEvent>) a[0]; return null; });
            ev.put("onEntityLoad", a -> { loaded = (Consumer<EntityHandle>) a[0]; return null; });
            ev.put("onEntityDeath", a -> { died = (Consumer<EntityDeath>) a[0]; return null; });
            ev.put("onEntityUnload", a -> { unloaded = (Consumer<EntityHandle>) a[0]; return null; });
            ev.put("onEntityRemove", a -> { removed = (Consumer<EntityHandle>) a[0]; return null; });
            ev.put("onWorldSaved", a -> { saved = (Consumer<WorldSaved>) a[0]; return null; });
            Events events = Fakes.proxy(Events.class, ev);
            ModLogger log = Fakes.proxy(ModLogger.class, Map.of("warn", a -> { warnings.add(String.valueOf(a[0])); return null; }));
            dev.danielstephenson.arbor.api.Server srv = Fakes.proxy(dev.danielstephenson.arbor.api.Server.class, Map.of(
                    "entity", a -> Optional.ofNullable(world.mobs.get((UUID) a[0])).filter(m -> m.alive).map(Mob::handle)));
            ModContext ctx = Fakes.proxy(ModContext.class, Map.of("serverData", a -> new Store(disk, "server"),
                    "events", a -> events, "server", a -> srv, "logger", a -> log,
                    "entityData", a -> new Store(disk, "e:" + a[0]),
                    "knownEntities", a -> {
                        Set<UUID> ids = new HashSet<>();
                        disk.files.forEach((k, v) -> { if (k.startsWith("e:") && !v.isEmpty()) { ids.add(UUID.fromString(k.substring(2))); } });
                        return ids;
                    }));
            pets = new Pets();
            pets.onLoad(ctx);
        }

        /** The animals come back from the world files: a load event for every living one. */
        void loadWorld() {
            for (Mob m : new ArrayList<>(world.mobs.values())) {
                if (m.alive) {
                    loaded.accept(m.handle());
                }
            }
        }

        Mob mob(boolean tameable) {
            Mob m = new Mob(new UUID(0xA0A0L, world.mobs.size() + 1), tameable);
            world.mobs.put(m.id, m);
            return m;
        }

        Player player(UUID id, String name) {
            return Fakes.proxy(Player.class, Map.of("uuid", a -> id, "name", a -> name));
        }

        CommandSender sender(UUID id, String name) {
            Map<String, Fakes.Handler> s = new HashMap<>();
            s.put("player", a -> Optional.of(player(id, name)));
            s.put("name", a -> name);
            s.put("hasPermission", a -> true);
            s.put("reply", a -> { replies.add(String.valueOf(a[0])); return null; });
            return Fakes.proxy(CommandSender.class, s);
        }

        void tame(UUID who, String name, Mob m) throws Exception {
            Field f = Pets.class.getDeclaredField("taming");
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            Set<UUID> taming = (Set<UUID>) f.get(pets);
            taming.add(who);
            Player p = Fakes.proxy(Player.class, Map.of("uuid", a -> who, "name", a -> name, "sendMessage", a -> { replies.add(String.valueOf(a[0])); return null; }));
            interact.accept(Fakes.proxy(EntityInteractEvent.class, Map.of("player", a -> p, "target", a -> m.handle(), "hand", a -> "MAIN_HAND")));
        }

        /** /pets setfree asks first, then the confirmation names the pet the question named. */
        void setFree(UUID who, String name) throws Exception {
            command(who, name, "setfree", "");
            Field f = Pets.class.getDeclaredField("book");
            f.setAccessible(true);
            PetBook book = (PetBook) f.get(pets);
            command(who, name, "setfree", "confirm " + book.selectedOf(who).orElseThrow().name);
        }

        /** /pets release-all asks first, then the same command plus confirm acts. */
        void releaseAll(UUID who, String name) throws Exception {
            command(who, name, "release-all", "");
            command(who, name, "release-all", "confirm");
        }

        void command(UUID who, String name, String sub, String arg) throws Exception {
            Method m = Pets.class.getDeclaredMethod("run", CommandSender.class, String.class, String.class);
            m.setAccessible(true);
            try {
                m.invoke(pets, sender(who, name), sub, arg);
            } catch (java.lang.reflect.InvocationTargetException e) {
                if (e.getCause() instanceof Error err) {
                    throw err;
                }
                if (e.getCause() instanceof RuntimeException re) {
                    throw re;
                }
                throw e;
            }
        }

        /** What Arbor does when an animal dies: the mod's listeners, then the per-entity record is deleted by Arbor. */
        void kill(Mob m) {
            m.alive = false;
            died.accept(new EntityDeath(Fakes.proxy(dev.danielstephenson.arbor.api.EntityRef.class, Map.of("uuid", a -> m.id)), Optional.empty(), "generic"));
            unloaded.accept(m.handle());
            removed.accept(m.handle());
            disk.write("e:" + m.id, Collections_nullMap("pet"));
            disk.write("e:" + m.id, Collections_nullMap("pet.broken"));
        }

        static Map<String, String> Collections_nullMap(String k) {
            Map<String, String> m = new HashMap<>();
            m.put(k, null);
            return m;
        }

        void select(UUID owner, String name) throws Exception {
            command(owner, "x", "select", name);
        }

        /** The records as the mod holds them in memory (what its commands act on). */
        Map<UUID, String> memory() throws Exception {
            Field f = Pets.class.getDeclaredField("book");
            f.setAccessible(true);
            Map<UUID, String> out = new TreeMap<>();
            for (PetRecord p : ((PetBook) f.get(pets)).all()) {
                out.put(UUID.fromString(p.id), view(p));
            }
            return out;
        }
    }

    static String view(PetRecord p) {
        return p.owner.substring(30) + "|" + p.name + "|" + p.mode + "|" + (p.locked ? "L" : "-") + "|" + (PetBook.pending(p) ? "pending" : "-");
    }

    /** The records on the disk: what a restart would read. */
    static Map<UUID, String> onDisk(Disk d) {
        Map<UUID, String> out = new TreeMap<>();
        d.files.forEach((k, v) -> {
            if (k.startsWith("e:") && v.containsKey("pet")) {
                for (PetRecord p : SaveFormat.read(v.get("pet")).pets) {
                    out.put(UUID.fromString(k.substring(2)), view(p));
                }
            }
        });
        return out;
    }

    /** A pending release is finished by the load that follows, so the records may legitimately lose them there. */
    static Map<UUID, String> withoutPending(Map<UUID, String> m) {
        Map<UUID, String> out = new TreeMap<>(m);
        out.values().removeIf(v -> v.endsWith("|pending"));
        return out;
    }

    /** Animals and records must agree. Returns the problems, empty when fine. */
    static List<String> agree(Map<UUID, String> records, World w, Disk d, boolean selections) {
        List<String> bad = new ArrayList<>();
        for (Mob m : w.mobs.values()) {
            if (!m.alive) {
                if (records.containsKey(m.id)) {
                    bad.add("record without an animal " + records.get(m.id));
                }
                continue;
            }
            String r = records.get(m.id);
            if (r == null) {
                if (m.name != null || m.persistent || !m.ai || m.sitting || (m.tameable && m.owner != null)) {
                    bad.add("animal lost its record: name=" + m.name + " persistent=" + m.persistent + " ai=" + m.ai + " sitting=" + m.sitting + " owner=" + (m.owner != null));
                }
                continue;
            }
            String[] f = r.split("\\|");
            if (!m.persistent) { bad.add("pet not persistent " + r); }
            if (!f[1].equals(m.name)) { bad.add("record says " + f[1] + " but the animal is called " + m.name); }
            if (m.tameable && (m.owner == null || !m.owner.toString().endsWith(f[0]))) { bad.add("game owner differs from record " + r); }
            boolean stay = f[2].equals("STAY");
            if (m.tameable ? m.sitting != stay : m.ai == stay) { bad.add("mode not applied to the animal " + r); }
        }
        for (UUID id : records.keySet()) {
            if (!w.mobs.containsKey(id)) {
                bad.add("record of an animal that is in no world file " + id);
            }
        }
        // a selection must point at an existing pet of that owner
        d.file("server").forEach((k, v) -> {
            if (selections && k.startsWith("selected.")) {
                String r = records.get(UUID.fromString(v));
                if (r == null || !k.endsWith(r.split("\\|")[0])) {
                    bad.add("selection " + k + " points at nothing or at someone else's pet");
                }
            }
        });
        return bad;
    }

    interface Scene {
        /** Sets up (no faults), returns nothing; the world and disk are then "saved". */
        void setup(H h) throws Exception;
        void act(H h) throws Exception;
    }

    static void check(boolean ok, String what) {
        cases++;
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    static int reds;

    /** Every kill point and every throw point of one action. */
    static void run(String name, String doneReply, Scene scene) throws Exception {
        // dry run: before and after states, number of writes
        H dry = new H(new Disk(), new World());
        dry.start();
        scene.setup(dry);
        Map<UUID, String> before = onDisk(dry.disk);
        World worldOld = dry.world.copy();
        dry.disk.writes = 0;
        dry.replies.clear();
        scene.act(dry);
        Map<UUID, String> after = onDisk(dry.disk);
        int total = dry.disk.writes;
        World worldNew = dry.world.copy();
        System.out.println(name + ": " + total + " write(s); before " + before.size() + " record(s), after " + after.size());
        List<String> problems = new ArrayList<>();

        for (int mode = 0; mode < 2; mode++) {            // 0 = the Nth write kills, 1 = the Nth write throws and the mod goes on
            for (int n = 1; n <= total; n++) {
                H h = new H(new Disk(), new World());
                h.start();
                scene.setup(h);
                World old = h.world.copy();
                h.disk.writes = 0;
                h.replies.clear();
                if (mode == 0) { h.disk.killAt = n; } else { h.disk.failAt = n; }
                boolean killed = false;
                boolean threw = false;
                try {
                    scene.act(h);
                } catch (Kill k) {
                    killed = true;
                } catch (RuntimeException e) {
                    threw = true;
                }
                String tag = name + " " + (mode == 0 ? "kill before write " : "write fails: ") + n + "/" + total;
                if (mode == 1) {
                    // the mod keeps running: memory, disk and animals must still agree, and "done" only if it is on disk
                    Map<UUID, String> mem = h.memory();
                    Map<UUID, String> disk = onDisk(h.disk);
                    if (!mem.equals(disk)) { problems.add(tag + ": memory " + mem.values() + " differs from disk " + disk.values()); }
                    for (String b : agree(mem, h.world, h.disk, false)) { problems.add(tag + " (running): " + b); }
                    boolean toldDone = h.replies.stream().anyMatch(r -> r.contains(doneReply));
                    if (toldDone && !disk.equals(after)) { problems.add(tag + ": player told '" + doneReply + "' but disk is not the after state"); }
                    if (!disk.equals(before) && !disk.equals(after)) { problems.add(tag + ": disk is neither before nor after: " + disk.values()); }
                }
                // restart from the disk, with every mix of old and new animals
                Disk persisted = h.disk.copy();
                persisted.killAt = 0; persisted.failAt = 0;
                List<UUID> ids = new ArrayList<>(worldNew.mobs.keySet());
                for (int mix = 0; mix < (mode == 0 ? 1 : (1 << ids.size())); mix++) {   // a killed tick never reached a world save: old animals only
                    World w = new World();
                    for (int i = 0; i < ids.size(); i++) {
                        UUID id = ids.get(i);
                        Mob m = ((mix >> i) & 1) == 0 ? (mode == 0 ? old : old).mobs.get(id) : h.world.mobs.get(id);
                        // "new" is the animal as it was in memory when the process died (or the action finished)
                        if (m != null) { w.mobs.put(id, m.copy()); }
                    }
                    Disk d2 = persisted.copy();
                    H r = new H(d2, w);
                    r.start();
                    r.loadWorld();
                    Map<UUID, String> disk = onDisk(d2);
                    String t2 = tag + " restart, animals " + Integer.toBinaryString(mix);
                    if (!disk.equals(before) && !disk.equals(after)) { problems.add(t2 + ": records are neither before nor after: " + disk.values()); }
                    for (String b : agree(r.memory(), w, d2, true)) { problems.add(t2 + ": " + b); }
                    if (!r.memory().equals(disk)) { problems.add(t2 + ": memory differs from disk after load"); }
                }
            }
        }
        // the finished action, restarted, with every mix as well (the world save may be older than the record)
        {
            List<UUID> ids = new ArrayList<>(worldNew.mobs.keySet());
            for (int mix = 0; mix < (1 << ids.size()); mix++) {
                World w = new World();
                for (int i = 0; i < ids.size(); i++) {
                    Mob m = ((mix >> i) & 1) == 0 ? worldOld.mobs.get(ids.get(i)) : worldNew.mobs.get(ids.get(i));
                    if (m != null) { w.mobs.put(ids.get(i), m.copy()); }
                }
                Disk d2 = dry.disk.copy();
                H r = new H(d2, w);
                r.start();
                r.loadWorld();
                for (String b : agree(r.memory(), w, d2, true)) { problems.add(name + " finished, restart, animals " + Integer.toBinaryString(mix) + ": " + b); }
                Map<UUID, String> loadedView = onDisk(d2);
                if (!loadedView.equals(after) && !loadedView.equals(withoutPending(after)) && !loadedView.equals(before)) { problems.add(name + " finished, restart " + Integer.toBinaryString(mix) + ": records changed by the load: " + onDisk(d2).values()); }
            }
        }
        cases += total * 2;
        if (problems.isEmpty()) {
            System.out.println("ok   " + name);
        } else {
            failures += problems.size();
            problems.stream().distinct().limit(12).forEach(p -> System.out.println("FAIL " + p));
            if (problems.size() > 12) { System.out.println("FAIL ... and " + (problems.size() - 12) + " more"); }
        }
    }

    public static void main(String[] args) throws Exception {
        run("tame a wolf", "tamed", new Scene() {
            @Override public void setup(H h) { h.mob(true); }
            @Override public void act(H h) throws Exception { h.tame(ALICE, "Alice", h.world.mobs.values().iterator().next()); }
        });
        run("tame a cow", "tamed", new Scene() {
            @Override public void setup(H h) { h.mob(false); }
            @Override public void act(H h) throws Exception { h.tame(ALICE, "Alice", h.world.mobs.values().iterator().next()); }
        });
        Scene tamedWolf = new Scene() {
            @Override public void setup(H h) throws Exception { h.mob(true); h.tame(ALICE, "Alice", h.world.mobs.values().iterator().next()); h.saved.accept(new WorldSaved(false)); }
            @Override public void act(H h) { }
        };
        run("rename", "is now called", new Scene() {
            @Override public void setup(H h) throws Exception { tamedWolf.setup(h); }
            @Override public void act(H h) throws Exception { h.command(ALICE, "Alice", "rename", "Rex"); }
        });
        run("stay (cow)", "will stay", new Scene() {
            @Override public void setup(H h) throws Exception { h.mob(false); h.tame(ALICE, "Alice", h.world.mobs.values().iterator().next()); }
            @Override public void act(H h) throws Exception { h.command(ALICE, "Alice", "stay", ""); }
        });
        run("follow (wolf)", "will follow", new Scene() {
            @Override public void setup(H h) throws Exception { tamedWolf.setup(h); }
            @Override public void act(H h) throws Exception { h.command(ALICE, "Alice", "follow", ""); }
        });
        run("lock", "is now locked", new Scene() {
            @Override public void setup(H h) throws Exception { tamedWolf.setup(h); }
            @Override public void act(H h) throws Exception { h.command(ALICE, "Alice", "lock", ""); }
        });
        run("set free (cow that was staying)", "is free", new Scene() {
            @Override public void setup(H h) throws Exception { h.mob(false); h.tame(ALICE, "Alice", h.world.mobs.values().iterator().next()); h.command(ALICE, "Alice", "stay", ""); }
            @Override public void act(H h) throws Exception { h.setFree(ALICE, "Alice"); }
        });
        run("set free (wolf)", "is free", new Scene() {
            @Override public void setup(H h) throws Exception { tamedWolf.setup(h); }
            @Override public void act(H h) throws Exception { h.setFree(ALICE, "Alice"); }
        });
        run("release-all, two live pets", "Released 2", new Scene() {
            @Override public void setup(H h) throws Exception {
                for (int i = 0; i < 2; i++) { Mob m = h.mob(i == 0); h.tame(ALICE, "Alice", m); }
            }
            @Override public void act(H h) throws Exception { h.releaseAll(ALICE, "Alice"); }
        });
        run("release-all with one pet in an unloaded chunk", "pending", new Scene() {
            @Override public void setup(H h) throws Exception { tamedWolf.setup(h); }
            @Override public void act(H h) throws Exception {
                Mob m = h.world.mobs.values().iterator().next();
                m.alive = false;   // its chunk is unloaded: the server cannot reach it (the file still holds it)
                try {
                    h.releaseAll(ALICE, "Alice");
                } finally {
                    m.alive = true;
                }
            }
        });
        run("a pet dies", "died", new Scene() {
            @Override public void setup(H h) throws Exception { tamedWolf.setup(h); }
            @Override public void act(H h) throws Exception { h.kill(h.world.mobs.values().iterator().next()); }
        });
        runMigration();
        runNamesGivenByPlayers();
        runConfirmBinding();
        if (failures > 0) {
            System.out.println(failures + " failure(s) in " + cases + " checks");
            System.exit(1);
        }
        System.out.println("PetCrashTest: PASS (" + cases + " checks)");
    }

    /** The confirmation frees only the pet the question named, and release-all acts only after its question. */
    static void runConfirmBinding() throws Exception {
        H h = new H(new Disk(), new World());
        h.start();
        Field limit = Pets.class.getDeclaredField("petLimit");
        limit.setAccessible(true);
        limit.setInt(h.pets, 5);
        Mob first = h.mob(false);
        h.tame(ALICE, "Alice", first);
        Mob second = h.mob(false);
        h.tame(ALICE, "Alice", second);
        Field f = Pets.class.getDeclaredField("book");
        f.setAccessible(true);
        PetBook book = (PetBook) f.get(h.pets);
        check(book.ownedBy(ALICE).size() == 2, "two pets tamed: " + h.replies);
        book.select(ALICE, UUID.fromString(book.ownedBy(ALICE).get(0).id));
        PetRecord asked = book.selectedOf(ALICE).orElseThrow();
        PetRecord other = book.ownedBy(ALICE).stream().filter(r -> !r.id.equals(asked.id)).findFirst().orElseThrow();
        h.command(ALICE, "Alice", "setfree", "");
        check(h.replies.stream().anyMatch(r -> r.contains(asked.name)) || book.ownedBy(ALICE).size() == 2, "the question was asked");
        h.replies.clear();
        h.command(ALICE, "Alice", "setfree", "confirm " + other.name);
        check(h.replies.stream().anyMatch(r -> r.contains("Nothing to confirm")), "a confirm for another pet does nothing");
        check(book.ownedBy(ALICE).size() == 2, "no pet was freed by the wrong confirm");
        h.command(ALICE, "Alice", "setfree", "confirm " + asked.name);
        check(book.ownedBy(ALICE).size() == 1 && book.ownedBy(ALICE).get(0).id.equals(other.id), "the asked pet, and only it, was freed");
        h.replies.clear();
        h.command(ALICE, "Alice", "release-all", "confirm");
        check(h.replies.stream().anyMatch(r -> r.contains("Nothing to confirm")) && book.ownedBy(ALICE).size() == 1, "release-all confirm without a question does nothing");
        h.command(ALICE, "Alice", "release-all", "");
        check(book.ownedBy(ALICE).size() == 1, "release-all only asks");
        h.command(ALICE, "Alice", "release-all", "confirm");
        check(book.ownedBy(ALICE).isEmpty(), "release-all confirm after the question frees the pets");
    }

    /** A name a player gives with a vanilla name tag stays: on an animal set free before a kill, and on a pet. */
    static void runNamesGivenByPlayers() throws Exception {
        H h = new H(new Disk(), new World());
        h.start();
        Mob cow = h.mob(false);
        h.tame(ALICE, "Alice", cow);
        World saved = h.world.copy();
        h.setFree(ALICE, "Alice");
        H r = new H(h.disk.copy(), saved);          // killed before the world was saved
        r.start();
        r.loadWorld();
        Mob free = r.world.mobs.get(cow.id);
        check(free.name == null && !free.persistent, "freed before a kill: cleaned at the first load");
        free.name = "Bessie";                        // a player's name tag, then the chunk unloads and loads
        free.persistent = true;
        r.unloaded.accept(free.handle());
        r.loadWorld();
        check("Bessie".equals(free.name) && free.persistent, "a freed animal keeps a name tag over a reload, has " + free.name);
        r.saved.accept(new WorldSaved(false));
        r.saved.accept(new WorldSaved(false));
        check(r.disk.file("server").keySet().stream().noneMatch(k -> k.startsWith("gone.")), "the tombstone of a cleaned animal is dropped after two world saves");
        H again = new H(r.disk.copy(), r.world.copy());
        again.start();
        again.loadWorld();
        check("Bessie".equals(again.world.mobs.get(cow.id).name), "a freed animal keeps a name tag over a restart");

        H p = new H(new Disk(), new World());
        p.start();
        Mob wolf = p.mob(true);
        p.tame(ALICE, "Alice", wolf);
        wolf.name = "Sir Barks";                     // the owner's name tag on a pet
        p.unloaded.accept(wolf.handle());
        p.loadWorld();
        check("Sir Barks".equals(wolf.name), "a pet keeps a name tag over a reload, has " + wolf.name);
        H p2 = new H(p.disk.copy(), p.world.copy());
        p2.start();
        p2.loadWorld();
        Mob wolf2 = p2.world.mobs.get(wolf.id);
        check("Sir Barks".equals(wolf2.name), "a pet keeps a name tag over a restart, has " + wolf2.name);
        p2.command(ALICE, "Alice", "rename", "Rex");
        p2.unloaded.accept(wolf2.handle());
        p2.loadWorld();
        check("Rex".equals(wolf2.name), "/pets rename replaces a name tag's name, has " + wolf2.name);
        check(p2.memory().equals(onDisk(p2.disk)), "memory and disk agree after the renames");
    }

    /** A 0.1.x save of 5 pets is moved with a kill or a failing write at every step, then started again. */
    static void runMigration() throws Exception {
        PetState old = new PetState();
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            PetRecord p = new PetRecord();
            UUID id = new UUID(0xB0B0L, i + 1);
            ids.add(id);
            p.id = id.toString();
            p.owner = (i % 2 == 0 ? ALICE : BOB).toString();
            p.name = "Pet" + i;
            p.kind = "wolf";
            p.mode = dev.danielstephenson.arbor.pets.petcore.PetMode.WANDER;
            old.pets.add(p);
        }
        String legacy = SaveFormat.write(old);
        Disk fresh = new Disk();
        fresh.file("server").put("save", legacy);
        H dry = new H(fresh.copy(), new World());
        dry.start();
        int total = dry.disk.writes;
        List<String> problems = new ArrayList<>();
        for (int mode = 0; mode < 2; mode++) {
            for (int n = 1; n <= total; n++) {
                Disk d = fresh.copy();
                if (mode == 0) { d.killAt = n; } else { d.failAt = n; }
                H h = new H(d, new World());
                try {
                    h.start();
                } catch (Kill | RuntimeException e) {
                    // the mod did not start (or died): fine, as long as the next start finishes the move
                }
                d.killAt = 0; d.failAt = 0;
                H r = new H(d.copy(), new World());
                r.start();
                Map<UUID, String> disk = onDisk(r.disk);
                if (disk.size() != 5 || r.memory().size() != 5) { problems.add("migration " + (mode == 0 ? "kill" : "failure") + " at write " + n + "/" + total + ": " + disk.size() + " of 5 pets after the next start"); }
                boolean legacyKept = r.disk.file("server").containsKey("save") || r.disk.file("server").containsKey("save.migrated");
                if (!legacyKept) { problems.add("migration at write " + n + ": the old save is gone"); }
            }
        }
        cases += total * 2;
        System.out.println("migration of 5 pets: " + total + " write(s)");
        if (problems.isEmpty()) { System.out.println("ok   migration"); } else { failures += problems.size(); problems.forEach(p -> System.out.println("FAIL " + p)); }
    }
}
