package preponderous.petcore;

/**
 * Befriending by repeated feeding: each accepted treat (spaced at least minGapSeconds) may count;
 * feedsNeeded counted treats make it yours. Times are seconds on any steady clock (SPEC 5.2).
 */
public final class Bond {
    public enum Result { ATE, TOO_SOON, REFUSED, BEFRIENDED }

    private final BondRules r;
    private boolean started;
    private double last;
    private int feeds;

    public Bond(BondRules rules) {
        r = rules == null ? BondRules.DEFAULT : rules;
    }

    public Bond() {
        this(null);
    }

    public int feeds() {
        return feeds;
    }

    public Result feed(double now, double roll) {
        if (started && now - last > r.forgetSeconds) {
            feeds = 0;
            started = false;
        }
        if (started && now - last < r.minGapSeconds) return Result.TOO_SOON;
        started = true;
        last = now;
        if (!Taming.succeeds(r.chancePerFeed, roll)) return Result.REFUSED;
        feeds++;
        return feeds >= r.feedsNeeded ? Result.BEFRIENDED : Result.ATE;
    }

    public Result feed(double now) {
        return feed(now, 0);
    }

    public boolean remembers(double now) {
        return feeds > 0 && now - last <= r.forgetSeconds;
    }

    /** 0 (wary) to 1 (yours). */
    public double trust(double now) {
        return remembers(now) ? Math.min(1.0, feeds / (double) Math.max(1, r.feedsNeeded)) : 0;
    }

    /** farKeep at trust 0, nearKeep at trust 1, straight line between. */
    public double keepAway(double now) {
        return r.farKeep - (r.farKeep - r.nearKeep) * trust(now);
    }
}
