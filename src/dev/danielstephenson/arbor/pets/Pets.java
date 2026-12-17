package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.ArborMod;
import dev.danielstephenson.arbor.api.ArgType;
import dev.danielstephenson.arbor.api.CommandBuilder;
import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.DamageEvent;
import dev.danielstephenson.arbor.api.EntityDeath;
import dev.danielstephenson.arbor.api.EntityHandle;
import dev.danielstephenson.arbor.api.EntityInteractEvent;
import dev.danielstephenson.arbor.api.EntityRef;
import dev.danielstephenson.arbor.api.Hand;
import dev.danielstephenson.arbor.api.Location;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.api.Server;
import dev.danielstephenson.arbor.pets.petcore.Access;
import dev.danielstephenson.arbor.pets.petcore.FollowController;
import dev.danielstephenson.arbor.pets.petcore.FollowRules;
import dev.danielstephenson.arbor.pets.petcore.Naming;
import dev.danielstephenson.arbor.pets.petcore.PetMode;
import dev.danielstephenson.arbor.pets.petcore.PetRecord;
import dev.danielstephenson.arbor.pets.petcore.Taming;
import dev.danielstephenson.arbor.pets.petcore.Vec3;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A port of the Spigot plugin Wild Pets (Dans-Plugins), written from its documented behaviour: tame a mob
 * with {@code /pets tame} and a right-click, then command it (follow, stay, call, locate), lock it against
 * other players and keep it safe from their damage. A tamed mob is kept from despawning and carries its
 * name; its record (owner, mode, lock, last position) lives in {@code arbor-data/pets/}, keyed by the
 * entity's uuid. The rules (who may tame, interact, command or rename; name checks; when a following pet
 * is teleported) are pet-core's; this class only reads the game and acts on its decisions. Nothing is added to the entity beyond vanilla flags (name, persistence, NoAI), so without
 * the mod the world still loads; {@code /pets release-all} clears those flags first.
 */
public final class Pets implements ArborMod {
    private static final List<String> HELP_LINES = List.of(
            "Pets: /pets tame, then right-click a mob (/pets tame cancel stops).",
            "/pets list - your pets; /pets select <name> - pick one (or right-click it)",
            "/pets follow | stay | wander - what the selected pet does; /pets call - bring it to you",
            "/pets info | locate | rename <name> - about the selected pet",
            "/pets lock | unlock - let others interact or not; /pets setfree - give it up for good (asks you to confirm)",
            "/pets release-all [all] - free all your pets (asks you to confirm; all: administrators, everyone's)");


    /** Record key: the mob already had this player as its game owner when the mod took it in. */
    private static final String GAME_OWNER = "gameOwner";

    private ModLogger log;
    private ModContext ctx;
    private PetBook book;
    private int petLimit;
    private double followDistance;
    private final Set<UUID> taming = new HashSet<>();
    private final Map<UUID, FollowController> brains = new HashMap<>();
    private FollowRules followRules;
    private final Set<UUID> noPath = new HashSet<>();
    private final Set<UUID> moveLogged = new HashSet<>();

    @Override
    public String id() {
        return "pets";
    }

    @Override
    public void onLoad(ModContext context) {
        ctx = context;
        log = context.logger();
        petLimit = Math.max(1, context.config().getInt("pet-limit", 10));
        followDistance = Math.max(2, context.config().getInt("follow-distance", 4));
        followRules = new FollowRules();
        followRules.teleportDistance = Math.max(followDistance + 8, context.config().getInt("teleport-distance", 24));
        book = new PetBook(context, log);

        context.events().onBeforeEntityInteract(this::interact);
        context.events().onBeforeEntityDamage(this::damage);
        context.events().onEntityDeath(this::died);
        context.events().onEntityLoad(this::loaded);
        context.events().onEntityUnload(this::unloaded);
        context.events().onEntityRemove(this::removed);
        context.events().onWorldSaved(w -> {
            book.flush();
            try {
                book.worldSaved(w.shutdown());
            } catch (RuntimeException e) {
                log.warn("could not clear the finished tombstones: " + e.getMessage());
            }
        });
        context.events().onServerStopping(s -> book.flush());
        context.scheduler().runEvery(20, this::upkeep);
        registerCommands(context);
        log.info("loaded: /pets (" + book.all().size() + " pets on record, game " + context.gameVersion() + ")");
        if (book.pendingCount() > 0) {
            log.info(book.pendingCount() + " pets are pending release (freed when their chunk next loads)");
        }
    }

    private final Confirm confirm = new Confirm();

    private Server server() {
        return ctx.server();
    }

    /** Replies and writes the same line to the server log (the real-server check reads the log). */
    private void say(CommandSender sender, String message) {
        sender.reply(message);
        log.info("reply to " + sender.name() + ": " + message);
    }

    private void tell(Player player, String message) {
        player.sendMessage(message);
        log.info("message to " + player.name() + ": " + message);
    }

    // ---- events ----

    private void interact(EntityInteractEvent e) {
        Player who = e.player();
        Optional<PetRecord> known = book.get(e.target().uuid());
        if (known.isPresent()) {
            PetRecord pet = known.get();
            if (Access.authorize(Access.Command.VIEW, pet, who.uuid().toString(), null) != Access.Result.OK) {
                e.cancel();
                if (e.handType() == Hand.MAIN_HAND) {
                    tell(who, pet.name + " is locked by " + ownerName(pet) + ".");
                }
                log.info("refused " + who.name() + " interacting with pet " + pet.name + " (locked, owner " + ownerName(pet) + ")");
                return;
            }
            if (!Access.isOwner(pet, who.uuid().toString())) {
                return;
            }
            if (e.handType() == Hand.MAIN_HAND) {
                if (taming.remove(who.uuid())) {
                    tell(who, pet.name + " is already your pet.");
                    return;
                }
                if (!book.selectedOf(who.uuid()).map(p -> p.id).equals(Optional.of(pet.id))) {
                    book.select(who.uuid(), UUID.fromString(pet.id));
                    tell(who, "Selected " + pet.name + ".");
                    log.info(who.name() + " selected " + pet.name + " by right-click");
                }
            }
            return;
        }
        if (e.handType() == Hand.MAIN_HAND && taming.remove(who.uuid())) {
            e.cancel();   // taming is the whole click: no saddle, no milking
            tame(who, e.target());
        }
    }

    private void tame(Player who, EntityHandle target) {
        Taming.Request q = new Taming.Request();
        q.tameable = !target.isPlayer();
        q.petCount = book.ownedBy(who.uuid()).size();
        q.petLimit = petLimit;
        String kind = shortType(target.typeId());
        switch (Taming.check(q)) {
            case NOT_TAMEABLE -> tell(who, "You cannot tame a player.");
            case AT_LIMIT -> tell(who, "You already have " + petLimit + " pets (the limit).");
            case OK -> {
                boolean tameable = target.tameable();
                Optional<UUID> gameOwner = tameable ? target.ownerId() : Optional.empty();
                if (gameOwner.isPresent() && !gameOwner.get().equals(who.uuid())) {
                    // the game's own owner is vanilla data of another player: never taken over
                    tell(who, "That " + kind + " already belongs to another player.");
                    return;
                }
                String name = freeName(who, capitalise(kind));
                Location at = target.location();
                PetRecord pet = new PetRecord();
                pet.id = target.uuid().toString();
                pet.owner = who.uuid().toString();
                pet.name = name;
                pet.kind = kind;
                pet.mode = PetMode.WANDER;
                pet.extra.put("ownerName", who.name());
                if (gameOwner.isPresent()) {
                    pet.extra.put(GAME_OWNER, "1");   // it was already this player's in the game: letting it go keeps that
                }
                book.seen(pet, at.dimension(), at.x(), at.y(), at.z());
                // the record first: a stop after it leaves a record whose animal is repaired when it loads; the other
                // order leaves a named, owned animal that no record knows. A failed write changes nothing.
                try {
                    book.put(pet);
                } catch (RuntimeException e) {
                    saveFailed(who, "taming " + kind, e);
                    return;
                }
                if (!target.setPersistent(true)) {
                    book.discard(target.uuid());
                    tell(who, "A " + kind + " cannot be tamed.");
                    return;
                }
                if (target.tameable()) {
                    target.setOwner(who.uuid());   // the game's own owner and tame flag: vanilla data, saved by the game
                }
                target.setCustomName(name);
                target.setCustomNameVisible(true);
                applyMode(target, pet);
                try {
                    book.select(who.uuid(), target.uuid());
                } catch (RuntimeException e) {
                    log.warn("tamed " + name + " but could not remember the selection: " + e.getMessage());
                }
                tell(who, "You tamed the " + kind + ". It is called " + name + " and is selected: /pets follow, stay or wander tells it what to do (/pets help lists more).");
                log.info(who.name() + " tamed " + target.typeId() + " as " + name + " (" + pet.id + "), persistent "
                        + target.persistent());
            }
            default -> tell(who, "You cannot tame that.");
        }
    }

    /** A save failed (disk full, no permission): nothing was changed, and the player is told so. */
    private void saveFailed(Player who, String what, RuntimeException e) {
        tell(who, "That could not be saved (" + what + "): nothing was changed. The server log says why.");
        log.warn("could not save " + what + " for " + who.name() + ": " + e);
    }

    private void saveFailed(CommandSender s, String what, RuntimeException e) {
        say(s, "That could not be saved (" + what + "): nothing was changed. The server log says why.");
        log.warn("could not save " + what + ": " + e);
    }

    private void damage(DamageEvent e) {
        Optional<PetRecord> known = book.get(e.entity().uuid());
        if (known.isEmpty()) {
            return;
        }
        PetRecord pet = known.get();
        Optional<Player> hitter = e.attacker().or(e::directAttacker).flatMap(EntityRef::player);
        if (hitter.isPresent() && !Access.isOwner(pet, hitter.get().uuid().toString())) {
            e.cancel();
            log.info("protected pet " + pet.name + " from " + hitter.get().name() + " (" + e.damageType() + ")");
        }
    }

    /** Forgets a dead or removed pet, keeping a tombstone until the world save that holds the removal has passed. */
    private void goneForGood(PetRecord pet, String kind) {
        try {
            book.gone(pet, kind);
        } catch (RuntimeException e) {
            log.warn("could not write the record of " + pet.name + " out (" + e + "); it stays on disk and is dropped at the next start if its animal is gone");
        }
        brains.remove(UUID.fromString(pet.id));
    }

    private void died(EntityDeath d) {
        Optional<PetRecord> known = book.get(d.entity().uuid());
        if (known.isEmpty()) {
            return;
        }
        PetRecord pet = known.get();
        goneForGood(pet, "died");
        log.info("pet " + pet.name + " (" + pet.id + ") died: record removed");
        server().player(UUID.fromString(pet.owner)).ifPresent(p -> p.sendMessage("Your pet " + pet.name + " has died."));
    }

    /**
     * A pet's entity came into a loaded chunk (a restart or a chunk coming back): its record is found by uuid and the
     * flags the mod keeps on it are applied again (persistence, name, and for a staying pet the game's sit flag or NoAI).
     */
    private void loaded(EntityHandle entity) {
        Optional<PetRecord> known = book.get(entity.uuid());
        if (known.isEmpty()) {
            known = comesBack(entity);
            if (known.isEmpty()) {
                return;
            }
        }
        PetRecord pet = known.get();
        if (PetBook.pending(pet)) {
            clearFlags(entity, pet);
            goneForGood(pet, "freed");
            log.info("pet " + pet.name + " (" + pet.id + ") loaded: released (pending release-all), " + book.pendingCount() + " still pending");
            return;
        }
        entity.setPersistent(true);
        UUID owner = PetBook.parse(pet.owner);
        if (owner != null && entity.tameable() && entity.ownerId().isEmpty()) {
            entity.setOwner(owner);   // the game lost the owner (a copied or recreated mob): the record puts it back
        }
        if (!PetBook.shownName(pet).equals(entity.customName().orElse(null))) {
            entity.setCustomName(PetBook.shownName(pet));   // the record is newer than the world save (or the other way round): the record wins
            log.info("pet " + pet.name + " (" + pet.id + ") loaded with another name: set to the record's");
        }
        entity.setCustomNameVisible(true);
        applyMode(entity, pet);
        Location at = entity.location();
        book.seen(pet, at.dimension(), at.x(), at.y(), at.z());
        log.info("pet " + pet.name + " (" + pet.id + ") loaded: re-attached, mode " + modeName(pet) + ", sitting " + entity.sitting());
    }

    /**
     * An animal loads that has no record, but this mod let one go: a pet that died or was set free after the animal's
     * chunk was last saved. A dead pet's record is put back (the world save is older than its death, so the pet is alive
     * again as it was); a freed pet is cleaned of the flags the mod set. Nothing is deleted.
     */
    private Optional<PetRecord> comesBack(EntityHandle entity) {
        Optional<PetRecord> freed = book.tombstone(entity.uuid(), "freed");
        if (freed.isPresent()) {
            if (book.goneThisRun(entity.uuid())) {
                return Optional.empty();   // cleaned in this run already: what it carries now came later and stays
            }
            clearFlags(entity, freed.get());
            book.cleanedAgain(entity.uuid());
            log.info("animal " + entity.uuid() + " was set free before its chunk was saved: cleared again");
            return Optional.empty();
        }
        Optional<PetRecord> died = book.tombstone(entity.uuid(), "died");
        if (died.isPresent()) {
            try {
                book.put(died.get());
                log.info("pet " + died.get().name + " (" + entity.uuid() + ") is back: the world save is older than its death, record restored");
                return Optional.of(died.get());
            } catch (RuntimeException e) {
                log.warn("could not restore the record of " + died.get().name + ": " + e + " (the tombstone stays)");
            }
        }
        return Optional.empty();
    }

    /** The chunk is going away: remember exactly where the pet was, so /pets locate is right while it is unloaded. */
    private void unloaded(EntityHandle entity) {
        book.get(entity.uuid()).ifPresent(pet -> {
            Location at = entity.location();
            PetBook.noteShownName(pet, entity.customName());
            book.seen(pet, at.dimension(), at.x(), at.y(), at.z());
            book.flush();
            brains.remove(entity.uuid());
            log.info("pet " + pet.name + " (" + pet.id + ") unloaded at " + where(at.dimension(), at.x(), at.y(), at.z()));
        });
    }

    /** The entity is gone for good (any cause): forget it. Arbor deletes the per-entity record right after. */
    private void removed(EntityHandle entity) {
        book.get(entity.uuid()).ifPresent(pet -> {
            goneForGood(pet, "died");
            log.info("pet " + pet.name + " (" + pet.id + ") removed: record dropped");
        });
    }

    /** What a mode means on the live entity: stay = the game's sit flag for wolves, cats and parrots, else NoAI. */
    private static void applyMode(EntityHandle entity, PetRecord pet) {
        boolean stay = pet.mode == PetMode.STAY;
        if (entity.tameable()) {
            entity.setAiEnabled(true);
            entity.setSitting(stay);
        } else {
            entity.setAiEnabled(!stay);
        }
        if (!stay) {
            entity.stopMoving();
        }
    }

    /**
     * Once a second: note where loaded pets are; pet-core's follow controller decides, and a following pet walks to its
     * owner with its own navigation ({@code moveTo}); only a pet that is too far or has no path is teleported.
     */
    private void upkeep() {
        for (PetRecord pet : book.all()) {
            if (PetBook.pending(pet)) {
                continue;
            }
            UUID id = UUID.fromString(pet.id);
            Optional<EntityHandle> live = server().entity(id).filter(EntityHandle::alive);
            if (live.isEmpty()) {
                continue;
            }
            EntityHandle entity = live.get();
            Location at = entity.location();
            PetBook.noteShownName(pet, entity.customName());
            book.seen(pet, at.dimension(), at.x(), at.y(), at.z());
            if (pet.mode != PetMode.FOLLOW) {
                continue;
            }
            server().player(UUID.fromString(pet.owner)).ifPresent(owner -> {
                Location to = owner.location();
                if (!to.dimension().equals(at.dimension())) {
                    entity.teleport(to);
                    return;
                }
                FollowController.Input in = new FollowController.Input();
                in.mode = pet.mode;
                in.pet = new Vec3(at.x(), at.y(), at.z());
                in.owner = new Vec3(to.x(), to.y(), to.z());
                in.followDistance = followDistance;
                in.pathBroken = noPath.contains(id);
                FollowController.Decision d = brains.computeIfAbsent(id, k -> new FollowController(k.hashCode(), followRules))
                        .tick(in, 1.0);
                switch (d.act) {
                    case TELEPORT -> {
                        entity.teleport(new Location(to.dimension(), d.target.x, d.target.y, d.target.z, to.yaw(), to.pitch()));
                        noPath.remove(id);
                        log.info(pet.name + " follow: teleported to owner (" + d.reason + ")");
                    }
                    case MOVE -> {
                        // pet-core speeds are blocks per second; the game's modifier is 1.0 for a normal walk
                        double modifier = d.speed >= followRules.runSpeed ? 1.4 : 1.0;
                        boolean ok = entity.moveTo(new Location(to.dimension(), d.target.x, d.target.y, d.target.z, 0f, 0f), modifier);
                        if (ok) {
                            noPath.remove(id);
                        } else {
                            noPath.add(id);
                        }
                        if (moveLogged.add(id)) {
                            log.info(pet.name + " follow: walking to owner (" + d.reason + ", path " + ok + ")");
                        }
                    }
                    default -> {
                        if (entity.moving()) {
                            entity.stopMoving();
                        }
                    }
                }
            });
        }
    }

    // ---- commands ----

    /** One command with real subcommands (literals): tab completion lists them and each has its own arguments. */
    private void registerCommands(ModContext context) {
        CommandBuilder root = context.commands().command("pets");
        root.literal("help", c -> c.executes(this::help));
        root.literal("tame", c -> c.optionalArgument("cancel", ArgType.choice("cancel"))
                .executes(s -> run(s, "tame", s.args().has("cancel") ? "cancel" : "")));
        root.literal("select", c -> c.argument("name", ArgType.WORD).executes(s -> run(s, "select", s.args().string("name"))));
        root.literal("rename", c -> c.argument("name", ArgType.WORD).executes(s -> run(s, "rename", s.args().string("name"))));
        root.literal("release-all", c -> c.optionalArgument("first", ArgType.WORD).optionalArgument("second", ArgType.WORD)
                .executes(s -> run(s, "release-all", words(s, "first", "second"))));
        root.literal("setfree", c -> c.optionalArgument("confirm", ArgType.WORD).optionalArgument("pet", ArgType.WORD)
                .executes(s -> run(s, "setfree", words(s, "confirm", "pet"))));
        for (String sub : List.of("list", "info", "follow", "stay", "wander", "call", "locate", "lock", "unlock")) {
            root.literal(sub, c -> c.executes(s -> run(s, sub, "")));
        }
        root.executes(this::help);
    }

    private static String words(CommandSender s, String a, String b) {
        return ((s.args().has(a) ? s.args().string(a) : "") + " " + (s.args().has(b) ? s.args().string(b) : "")).trim();
    }

    private void help(CommandSender s) {
        for (String line : HELP_LINES) {
            say(s, line);
        }
    }

    private void run(CommandSender s, String sub, String arg) {
        Optional<Player> who = s.player();
        if (sub.equals("release-all")) {
            releaseAll(s, arg);
        } else if (who.isEmpty()) {
            say(s, "Only players have pets (the console can use /pets release-all all).");
        } else {
            playerCommand(s, who.get(), sub, arg);
        }
    }

    private void playerCommand(CommandSender s, Player p, String sub, String arg) {
        switch (sub) {
            case "tame" -> {
                if (arg.equalsIgnoreCase("cancel")) {
                    say(s, taming.remove(p.uuid()) ? "Taming cancelled." : "You were not taming.");
                } else {
                    taming.add(p.uuid());
                    say(s, "Right-click the mob you want to tame (/pets tame cancel to stop).");
                }
            }
            case "list" -> list(s, p);
            case "select" -> select(s, p, arg);
            case "setfree" -> setFree(s, p, arg);
            default -> selectedCommand(s, p, sub, arg);
        }
    }

    private void list(CommandSender s, Player p) {
        List<PetRecord> mine = book.ownedBy(p.uuid());
        if (mine.isEmpty()) {
            say(s, "You have no pets. Use /pets tame, then right-click a mob.");
            return;
        }
        String marked = book.selectedOf(p.uuid()).map(r -> r.name).orElse("");
        say(s, "Your pets (" + mine.size() + "/" + petLimit + "):");
        for (PetRecord pet : mine) {
            say(s, " - " + pet.name + " (" + shortType(pet.kind) + ", " + modeName(pet)
                    + (pet.locked ? ", locked" : "") + (pet.name.equals(marked) ? ", selected" : "") + ")");
        }
    }

    private String petNames(Player p) {
        List<String> names = book.ownedBy(p.uuid()).stream().map(r -> r.name).toList();
        return names.isEmpty() ? "none yet (/pets tame starts taming)" : String.join(", ", names);
    }

    private void select(CommandSender s, Player p, String arg) {
        if (arg.isEmpty()) {
            say(s, "Usage: /pets select <name>, or right-click one of your pets.");
            return;
        }
        Optional<PetRecord> pet = book.named(p.uuid(), firstWord(arg));
        if (pet.isEmpty()) {
            say(s, "You have no pet called '" + firstWord(arg) + "'. Your pets: " + petNames(p) + ".");
            return;
        }
        book.select(p.uuid(), UUID.fromString(pet.get().id));
        say(s, "Selected " + pet.get().name + ".");
    }

    private static Access.Command commandOf(String sub) {
        return switch (sub) {
            case "info" -> Access.Command.VIEW;
            case "follow" -> Access.Command.FOLLOW;
            case "stay" -> Access.Command.STAY;
            case "wander" -> Access.Command.WANDER;
            case "call" -> Access.Command.CALL;
            case "rename" -> Access.Command.RENAME;
            case "lock" -> Access.Command.LOCK;
            case "unlock" -> Access.Command.UNLOCK;
            case "setfree" -> Access.Command.RELEASE;
            default -> Access.Command.VIEW;   // locate: reading where it is
        };
    }

    private void selectedCommand(CommandSender s, Player p, String sub, String arg) {
        Optional<PetRecord> sel = book.selectedOf(p.uuid());
        if (sel.isEmpty()) {
            say(s, "Select a pet first: /pets select <name> or right-click one."
                    + (book.ownedBy(p.uuid()).isEmpty() ? " You have no pets yet: /pets tame starts taming." : " Your pets: " + petNames(p) + "."));
            return;
        }
        PetRecord pet = sel.get();
        if (Access.authorize(commandOf(sub), pet, p.uuid().toString(), null) != Access.Result.OK) {
            say(s, pet.name + " is not yours to command.");
            return;
        }
        Optional<EntityHandle> live = server().entity(UUID.fromString(pet.id)).filter(EntityHandle::alive);
        switch (sub) {
            case "info" -> info(s, pet, live);
            case "rename" -> rename(s, p, pet, firstWord(arg), live);
            case "locate" -> locate(s, pet, live);
            case "lock", "unlock" -> {
                boolean lock = sub.equals("lock");
                PetRecord next = book.copyOf(pet);
                next.locked = lock;
                try {
                    book.commit(next);
                } catch (RuntimeException e) {
                    saveFailed(s, sub, e);
                    return;
                }
                say(s, pet.name + " is now " + (lock ? "locked: only you can interact with it." : "unlocked."));
                log.info(p.name() + (lock ? " locked " : " unlocked ") + pet.name);
            }
            default -> {
                if (live.isEmpty()) {
                    say(s, pet.name + " cannot be found: it is not loaded (last seen " + lastSeen(pet) + ").");
                } else {
                    reach(s, p, pet, live.get(), sub);
                }
            }
        }
    }

    /**
     * {@code /pets setfree} asks about the selected pet and names it in the [Confirm] command; {@code /pets setfree confirm <pet>}
     * acts only on that pet, and only if the question was about it (a pet that has since been renamed, freed or lost is refused).
     */
    private void setFree(CommandSender s, Player p, String arg) {
        String[] w = arg.isEmpty() ? new String[0] : arg.split(" ");
        if (w.length == 0) {
            Optional<PetRecord> sel = book.selectedOf(p.uuid());
            if (sel.isEmpty()) {
                say(s, "Select a pet first: /pets select <name> or right-click one."
                        + (book.ownedBy(p.uuid()).isEmpty() ? " You have no pets yet: /pets tame starts taming." : " Your pets: " + petNames(p) + "."));
                return;
            }
            PetRecord pet = sel.get();
            if (Access.authorize(Access.Command.RELEASE, pet, p.uuid().toString(), null) != Access.Result.OK) {
                say(s, pet.name + " is not yours to command.");
                return;
            }
            confirm.ask(p.uuid(), "setfree " + pet.id);
            Confirm.prompt(p, "Set " + pet.name + " free? It becomes a normal mob again and is no longer yours or protected. "
                    + "This cannot be undone.", "pets setfree confirm " + pet.name);
            log.info(p.name() + " was asked to confirm setting " + pet.name + " free");
            return;
        }
        Optional<PetRecord> asked = w.length == 2 && w[0].equalsIgnoreCase("confirm") ? book.named(p.uuid(), w[1]) : Optional.empty();
        if (asked.isEmpty() || !confirm.take(p.uuid(), "setfree " + asked.get().id)) {
            say(s, "Nothing to confirm: run /pets setfree first (a request lasts " + Confirm.TTL_SECONDS
                    + " seconds, and it is for the pet it named).");
            return;
        }
        PetRecord pet = asked.get();
        if (Access.authorize(Access.Command.RELEASE, pet, p.uuid().toString(), null) != Access.Result.OK) {
            say(s, pet.name + " is not yours to command.");
            return;
        }
        Optional<EntityHandle> live = server().entity(UUID.fromString(pet.id)).filter(EntityHandle::alive);
        if (live.isEmpty()) {
            say(s, pet.name + " cannot be found: it is not loaded (last seen " + lastSeen(pet) + ").");
        } else {
            reach(s, p, pet, live.get(), "setfree");
        }
    }

    /** Commands that need the pet's live entity. */
    private void reach(CommandSender s, Player p, PetRecord pet, EntityHandle entity, String sub) {
        switch (sub) {
            case "follow", "wander", "stay" -> {
                PetRecord next = book.copyOf(pet);
                switch (sub) {
                    case "follow" -> Access.setMode(next, PetMode.FOLLOW, null);
                    case "wander" -> Access.setMode(next, PetMode.WANDER, null);
                    default -> {
                        Location at = entity.location();
                        Access.setMode(next, PetMode.STAY, new Vec3(at.x(), at.y(), at.z()));
                    }
                }
                try {
                    book.commit(next);   // the record first, then the animal: load applies the record's mode again
                } catch (RuntimeException e) {
                    saveFailed(s, sub, e);
                    return;
                }
                applyMode(entity, next);
                say(s, switch (sub) {
                    case "follow" -> pet.name + " will follow you.";
                    case "wander" -> pet.name + " will wander freely.";
                    default -> pet.name + " will stay here.";
                });
                log.info(pet.name + " mode " + sub + ": ai enabled " + entity.aiEnabled() + ", sitting " + entity.sitting());
            }
            case "call" -> {
                boolean ok = entity.teleport(p.location());
                say(s, ok ? pet.name + " came to you." : pet.name + " could not be teleported.");
                log.info(pet.name + " called: teleported " + ok);
            }
            case "setfree" -> {
                try {
                    book.gone(pet, "freed");
                } catch (RuntimeException e) {
                    saveFailed(s, "setfree", e);
                    return;
                }
                clearFlags(entity, pet);
                brains.remove(UUID.fromString(pet.id));
                say(s, pet.name + " is free: a normal mob again, no longer yours or protected.");
                log.info(p.name() + " set " + pet.name + " free");
            }
            default -> say(s, "Unknown /pets subcommand: '" + sub + "'.");
        }
    }

    private void info(CommandSender s, PetRecord pet, Optional<EntityHandle> live) {
        say(s, pet.name + ": " + shortType(pet.kind) + ", owner " + ownerName(pet) + ", "
                + modeName(pet) + (pet.locked ? ", locked" : ", unlocked")
                + (live.isPresent() ? ", loaded" : ", not loaded"));
    }

    private void locate(CommandSender s, PetRecord pet, Optional<EntityHandle> live) {
        if (live.isPresent()) {
            Location at = live.get().location();
            say(s, pet.name + " is at " + where(at.dimension(), at.x(), at.y(), at.z()) + ".");
        } else {
            say(s, pet.name + " is not loaded; last seen at " + lastSeen(pet) + ".");
        }
    }

    private void rename(CommandSender s, Player p, PetRecord pet, String raw, Optional<EntityHandle> live) {
        Naming.Validation v = Naming.validate(raw, book.namesOf(p.uuid(), pet), Naming.Rules.DEFAULT);
        switch (v.result) {
            case EMPTY -> say(s, "Usage: /pets rename <name>");
            case TOO_LONG -> say(s, "That name is too long (at most " + Naming.Rules.DEFAULT.maxLength + " characters).");
            case RESERVED -> say(s, "That name is reserved.");
            case TAKEN -> say(s, "You already have a pet called " + v.name + ".");
            default -> {
                if (live.isEmpty()) {
                    say(s, pet.name + " is not loaded and cannot be renamed now.");
                    return;
                }
                String old = pet.name;
                PetRecord next = book.copyOf(pet);
                next.name = v.name;
                PetBook.noteShownName(next, Optional.empty());   // the new name replaces a name tag's
                try {
                    book.commit(next);
                } catch (RuntimeException e) {
                    saveFailed(s, "rename", e);
                    return;
                }
                live.get().setCustomName(v.name);
                say(s, old + " is now called " + v.name + ".");
                log.info(p.name() + " renamed " + old + " to " + v.name + ": custom name " + live.get().customName().orElse("(none)"));
            }
        }
    }

    /**
     * Gives mobs back to vanilla: clears the name, persistence, NoAI and Invulnerable that this mod set, then
     * forgets the record. By default only the sender's pets; {@code all} (operators, level 3) is every pet.
     * A pet in an unloaded chunk cannot be reached: it is marked pending release (written before the reply) and is
     * released by the entity load event when its chunk next loads, while the mod is still installed.
     */
    private void releaseAll(CommandSender s, String arg) {
        String[] w = arg.isEmpty() ? new String[0] : arg.split(" ");
        boolean everyone = w.length > 0 && w[0].equalsIgnoreCase("all");
        boolean confirmed = w.length > 0 && w[w.length - 1].equalsIgnoreCase("confirm");
        if (w.length > (everyone ? 1 : 0) + (confirmed ? 1 : 0) || (w.length > 0 && !everyone && !confirmed)) {
            say(s, "Usage: /pets release-all" + (s.hasPermission(3) ? " [all]" : "") + " (it asks first, then /pets release-all confirm).");
            return;
        }
        if (everyone && !s.hasPermission(3)) {
            say(s, "Only an administrator (level 3) can release everyone's pets.");
            return;
        }
        Optional<Player> who = s.player();
        if (!everyone && who.isEmpty()) {
            say(s, "From the console use /pets release-all all.");
            return;
        }
        // The question names how many pets and which; the confirmation only works for that same set.
        List<PetRecord> affected = book.all().stream()
                .filter(pet -> everyone || Access.authorize(Access.Command.RELEASE, pet, who.get().uuid().toString(), null) == Access.Result.OK)
                .sorted(java.util.Comparator.comparing(pet -> pet.id)).toList();
        String key = "release-all " + (everyone ? "all " : "") + String.join(",", affected.stream().map(pet -> pet.id).toList());
        UUID asker = who.map(Player::uuid).orElse(new UUID(0, 0));
        String command = "pets release-all " + (everyone ? "all " : "") + "confirm";
        if (!confirmed) {
            if (affected.isEmpty()) {
                say(s, everyone ? "There are no pets to free." : "You have no pets to free.");
                return;
            }
            confirm.ask(asker, key);
            String names = String.join(", ", affected.stream().limit(10).map(pet -> pet.name).toList()) + (affected.size() > 10 ? ", ..." : "");
            String what = "Set " + (everyone ? "ALL " : "all ") + affected.size() + " " + (everyone ? "players' " : "your ") + "pets free (" + names
                    + ")? They become normal mobs again and are no longer protected. This cannot be undone.";
            if (who.isPresent()) {
                Confirm.prompt(who.get(), what, command);
            } else {
                say(s, what + " To go ahead, type /" + command + " within " + Confirm.TTL_SECONDS + " seconds.");
            }
            log.info(s.name() + " was asked to confirm release-all" + (everyone ? " (all)" : "") + " of " + affected.size() + " pets");
            return;
        }
        if (!confirm.take(asker, key)) {
            say(s, "Nothing to confirm: run /pets release-all" + (everyone ? " all" : "") + " first (a request lasts " + Confirm.TTL_SECONDS
                    + " seconds, and it is for the pets it listed; your pets have changed since if you see this after asking).");
            return;
        }
        int released = 0;
        int unreachable = 0;
        int failed = 0;
        for (PetRecord pet : book.all()) {
            if (!everyone && Access.authorize(Access.Command.RELEASE, pet, who.get().uuid().toString(), null) != Access.Result.OK) {
                continue;
            }
            if (PetBook.pending(pet)) {
                unreachable++;
                continue;
            }
            Optional<EntityHandle> live = server().entity(UUID.fromString(pet.id)).filter(EntityHandle::alive);
            try {
                if (live.isPresent()) {
                    book.gone(pet, "freed");
                    clearFlags(live.get(), pet);
                    brains.remove(UUID.fromString(pet.id));
                    released++;
                } else {
                    book.markPending(pet);
                    unreachable++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("release-all: could not save the release of " + pet.name + ": " + e);
            }
        }
        say(s, "Released " + released + " pets (name, persistence, NoAI and Invulnerable cleared)"
                + (unreachable > 0 ? "; " + unreachable + " pending until their chunk next loads (keep the mod installed until then)" : "")
                + (failed > 0 ? "; " + failed + " could not be saved and were left as they were" : "") + ".");
        log.info("release-all by " + s.name() + (everyone ? " (all)" : "") + ": released " + released + ", unreachable " + unreachable + ", pending " + unreachable);
    }

    private static void clearFlags(EntityHandle e, PetRecord pet) {
        if (e.tameable() && e.ownerId().map(o -> o.toString().equals(pet.owner)).orElse(false)) {
            e.setSitting(false);
            if (!pet.extra.containsKey(GAME_OWNER)) {
                e.setOwner(null);   // a wolf or cat the pet's owner tamed through the mod goes back to wild
            }                       // (one they had tamed in the game before stays theirs: that is the game's data)
        }
        e.stopMoving();
        e.clearCustomName();
        e.setCustomNameVisible(false);
        e.setPersistent(false);
        e.setAiEnabled(true);
        e.setInvulnerable(false);
    }

    // ---- small helpers ----

    private String freeName(Player owner, String base) {
        List<String> taken = book.namesOf(owner.uuid(), null);
        String name = base;
        for (int n = 2; Naming.validate(name, taken, Naming.Rules.DEFAULT).result == Naming.Result.TAKEN; n++) {
            name = base + n;
        }
        Naming.Validation v = Naming.validate(name, taken, Naming.Rules.DEFAULT);
        return v.result == Naming.Result.OK ? v.name : Naming.defaultName(owner.name(), Naming.Rules.DEFAULT);
    }

    private static String ownerName(PetRecord pet) {
        return pet.extra.getOrDefault("ownerName", "its owner");
    }

    private static String modeName(PetRecord pet) {
        return pet.mode.name().toLowerCase(Locale.ROOT);
    }

    private static String lastSeen(PetRecord pet) {
        String[] xyz = pet.extra.getOrDefault("pos", "0,0,0").split(",");
        try {
            return where(pet.extra.getOrDefault("dim", "?"), Double.parseDouble(xyz[0]), Double.parseDouble(xyz[1]), Double.parseDouble(xyz[2]));
        } catch (RuntimeException e) {
            return "an unknown place";
        }
    }

    private static String shortType(String typeId) {
        return typeId.substring(typeId.indexOf(':') + 1);
    }

    private static String capitalise(String s) {
        String word = s.replace("_", "");
        return word.isEmpty() ? "Pet" : Character.toUpperCase(word.charAt(0)) + word.substring(1);
    }

    private static String firstWord(String s) {
        int i = s.indexOf(' ');
        return i < 0 ? s : s.substring(0, i);
    }

    private static String where(String dim, double x, double y, double z) {
        return String.format(Locale.ROOT, "%.0f, %.0f, %.0f in %s", x, y, z, dim);
    }
}
