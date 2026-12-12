package preponderous.petcore;

/** Taming by chance: a gate, then one roll against the kind's chance (SPEC section 5.1). */
public final class Taming {
    public enum Check { OK, NOT_TAMEABLE, ALREADY_PET, DISABLED, AT_LIMIT, MISSING_ITEMS }

    /** What the game knows when a player tries to tame a creature. */
    public static final class Request {
        /** False for players and things that are not creatures. */
        public boolean tameable = true;
        public boolean alreadyPet;
        public boolean enabled = true;
        public int petCount;
        public int petLimit;
        public int itemsHeld;
        public int itemsRequired;
    }

    public static final class Outcome {
        public final boolean tamed;
        /** The taming items are used up whether or not it worked. */
        public final boolean itemsConsumed;
        /** The player's taming session ends. */
        public final boolean endSession;

        Outcome(boolean tamed, boolean itemsConsumed, boolean endSession) {
            this.tamed = tamed;
            this.itemsConsumed = itemsConsumed;
            this.endSession = endSession;
        }
    }

    private Taming() {
    }

    /** The first failing check in the order NOT_TAMEABLE, ALREADY_PET, DISABLED, AT_LIMIT, MISSING_ITEMS. */
    public static Check check(Request q) {
        if (!q.tameable) return Check.NOT_TAMEABLE;
        if (q.alreadyPet) return Check.ALREADY_PET;
        if (!q.enabled) return Check.DISABLED;
        if (q.petCount >= q.petLimit) return Check.AT_LIMIT;
        if (q.itemsHeld < q.itemsRequired) return Check.MISSING_ITEMS;
        return Check.OK;
    }

    /** A refusal ends the session, except DISABLED (the player may try another creature). */
    public static boolean endsSession(Check c) {
        return c != Check.OK && c != Check.DISABLED;
    }

    /** One roll: tamed when roll &lt; chance. Items are used either way. */
    public static Outcome attempt(double chance, double roll, boolean cancelAfterFail) {
        boolean ok = succeeds(chance, roll);
        return new Outcome(ok, true, ok || cancelAfterFail);
    }

    /** True when roll (in [0,1)) is below chance. Chance 1 always succeeds, 0 (or NaN) never. */
    public static boolean succeeds(double chance, double roll) {
        return !Double.isNaN(chance) && !Double.isNaN(roll) && roll < chance;
    }
}
