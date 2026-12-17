package dev.danielstephenson.arbor.pets;

import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.api.Text;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Pending confirmations for commands that delete or overwrite player data. The first command only
 * {@link #ask asks}; the same command with {@code confirm} {@link #take takes} the request, once.
 * A request is per player and per target, lasts {@value #TTL_SECONDS} seconds and is kept in memory only.
 */
final class Confirm {
    static final int TTL_SECONDS = 30;

    private final LongSupplier clock;
    private final Map<String, Long> pending = new HashMap<>();

    Confirm() {
        this(System::currentTimeMillis);
    }

    Confirm(LongSupplier clock) {
        this.clock = clock;
    }

    /** Remembers that {@code who} was asked about {@code target} (a command plus what it acts on). */
    synchronized void ask(UUID who, String target) {
        expire();
        pending.put(who + "|" + target, clock.getAsLong() + TTL_SECONDS * 1000L);
    }

    /** True once if {@code who} was asked about {@code target} less than {@value #TTL_SECONDS} seconds ago. */
    synchronized boolean take(UUID who, String target) {
        expire();
        return pending.remove(who + "|" + target) != null;
    }

    private void expire() {
        long now = clock.getAsLong();
        pending.values().removeIf(until -> until <= now);
    }

    /**
     * Tells {@code p} what will happen, with a clickable [Confirm] that runs {@code command}; a game that
     * cannot show clickable chat gets the command to type instead.
     */
    static void prompt(Player p, String what, String command) {
        String tail = "This lasts " + TTL_SECONDS + " seconds.";
        try {
            p.sendMessage(Text.literal(what + " ")
                    .append(Text.literal("[Confirm]").color("red").underline().runCommand("/" + command)
                            .hover("Click to confirm: /" + command))
                    .append(" " + tail));
        } catch (UnsupportedOperationException e) {
            p.sendMessage(what + " To go ahead, type /" + command + " within " + TTL_SECONDS + " seconds.");
        }
    }
}
