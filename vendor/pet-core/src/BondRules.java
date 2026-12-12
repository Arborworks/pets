package preponderous.petcore;

/** Befriending settings (SPEC section 5.2). */
public final class BondRules {
    public static final BondRules DEFAULT = new BondRules();

    public int feedsNeeded = 3;
    /** A treat sooner than this after the last one is refused ("still eating"). */
    public double minGapSeconds = 6;
    /** This long without a treat and the creature forgets you. */
    public double forgetSeconds = 600;
    /** Chance that an accepted treat counts toward the bond. */
    public double chancePerFeed = 1;
    public double farKeep = 4;
    public double nearKeep = 1.5;
}
