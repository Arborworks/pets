package preponderous.petcore;

/**
 * Tap or hold on the interact key while looking at a pet (SPEC section 7.1). Started by the pet's
 * interact event, then ticked with the clock, whether the key is down and whether the player still
 * looks at that pet. A short look-away is forgiven; a longer one swallows the press.
 */
public final class HoldPress {
    public enum Result { NONE, PENDING, TAP, HOLD }

    public static final class Rules {
        public static final Rules DEFAULT = new Rules();
        public double holdSeconds = 0.5;
        /** The fill ring shows only after this long, so a quick tap never flashes it. */
        public double fillDelay = 0.12;
        /** Looking away from the pet this long while holding cancels the press. */
        public double lookAwaySeconds = 0.25;
    }

    private final Rules r;
    private String id;
    private double since;
    private double last;
    private double away;
    private boolean used;

    public HoldPress(Rules rules) {
        r = rules == null ? Rules.DEFAULT : rules;
    }

    public HoldPress() {
        this(null);
    }

    public String id() {
        return id;
    }

    public boolean active() {
        return id != null;
    }

    public void start(String petId, double now) {
        id = petId;
        since = now;
        last = now;
        away = 0;
        used = false;
    }

    public void cancel() {
        id = null;
    }

    public Result tick(double now, boolean keyDown, boolean onPet) {
        if (id == null) return Result.NONE;
        double dt = Math.max(0, now - last);
        last = now;
        if (used) {
            if (!keyDown) id = null;
            return Result.NONE;
        }
        away = onPet ? 0 : away + dt;
        if (away > r.lookAwaySeconds) {
            used = true;
            if (!keyDown) id = null;
            return Result.NONE;
        }
        double held = now - since;
        if (!keyDown) {
            id = null;
            return held < r.holdSeconds ? Result.TAP : Result.NONE;
        }
        if (held >= r.holdSeconds) {
            used = true;
            return Result.HOLD;
        }
        return Result.PENDING;
    }

    /** 0..1 for a radial fill while a hold builds, else 0. */
    public double fill(double now) {
        if (id == null || used) return 0;
        double t = (now - since - r.fillDelay) / (r.holdSeconds - r.fillDelay);
        return t <= 0 ? 0 : t >= 1 ? 1 : t;
    }
}
