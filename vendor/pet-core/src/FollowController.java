package preponderous.petcore;

/**
 * The pet's brain (SPEC section 6): from where it and its owner are, decide to hold a pose, move or
 * teleport. One per pet, ticked by the game. Pure: no engine, no clock of its own, a seeded
 * {@link PetRandom} for wandering.
 */
public final class FollowController {
    public enum Pose { STAND, SIT, LIE, WALK, RUN }

    public enum Act {
        /** Stop and show the pose. */
        HOLD,
        /** Walk or run to the target at the speed. */
        MOVE,
        /** Appear at (the walkable point nearest) the target. */
        TELEPORT
    }

    /** What the game knows about the pet and its owner this tick. */
    public static final class Input {
        public PetMode mode = PetMode.FOLLOW;
        public Vec3 pet = Vec3.ZERO;
        public Vec3 owner = Vec3.ZERO;
        /** Where the owner faces, on the ground plane (any length). */
        public Vec3 ownerForward = Vec3.ZERO;
        public double ownerSpeed;
        public boolean ownerInVehicle;
        public boolean hasHome;
        public Vec3 home = Vec3.ZERO;
        public boolean hasStay;
        public Vec3 stay = Vec3.ZERO;
        public double followDistance;
        /** Following pets go home when the owner drives off (needs a home). */
        public boolean homeWhenAway;
        /** The path to the current target is partial or invalid. */
        public boolean pathBroken;
        public boolean night;
    }

    public static final class Decision {
        public final Act act;
        public final Pose pose;
        public final Vec3 target;
        public final double speed;
        /** A stable reason code (SPEC section 6.6). */
        public final String reason;

        Decision(Act act, Pose pose, Vec3 target, double speed, String reason) {
            this.act = act;
            this.pose = pose;
            this.target = target;
            this.speed = speed;
            this.reason = reason;
        }

        @Override
        public String toString() {
            return act + " " + pose + " " + target + " @" + speed + " (" + reason + ")";
        }
    }

    private final FollowRules r;
    private final PetRandom rng;
    private double clock;
    private double ownerStill;
    private double pathBrokenFor;
    private boolean moving;
    private boolean ownerWasDriving;
    private boolean awayAtHome;
    private boolean hasWander;
    private Vec3 wanderTarget = Vec3.ZERO;
    private double idleUntil;
    private double napUntil;
    private double heldFor;
    private Vec3 roamAnchor;

    public FollowController(int seed, FollowRules rules) {
        rng = new PetRandom(seed);
        r = rules == null ? FollowRules.DEFAULT : rules;
    }

    public FollowController(int seed) {
        this(seed, null);
    }

    /** The pet went home because its owner drove off. */
    public boolean awayAtHome() {
        return awayAtHome;
    }

    /** "Follow me": a pet waiting at home comes back; wander and nap plans are dropped. */
    public void recall() {
        awayAtHome = false;
        ownerWasDriving = false;
        hasWander = false;
        napUntil = 0;
    }

    public Decision tick(Input i, double dt) {
        if (dt < 0 || Double.isNaN(dt)) dt = 0;
        clock += dt;
        ownerStill = i.ownerSpeed < r.stillSpeed ? ownerStill + dt : 0;
        pathBrokenFor = i.pathBroken ? pathBrokenFor + dt : 0;

        PetMode mode = PetMode.effective(i.mode, i.hasHome);
        if (mode != PetMode.WANDER) roamAnchor = null;
        if (mode != PetMode.FOLLOW) {
            awayAtHome = false;
            ownerWasDriving = false;
            if (mode == PetMode.HOME) return atHome(i);
            if (mode == PetMode.WANDER) return roaming(i);
            return staying(i, dt);
        }

        if (i.ownerInVehicle) {
            ownerWasDriving = true;
            moving = false;
            if (i.homeWhenAway && i.hasHome) awayAtHome = true;
            else return hold(Pose.SIT, i.pet, "owner_in_vehicle");
        } else if (ownerWasDriving) {
            ownerWasDriving = false;
            if (!awayAtHome && Vec3.flatDistance(i.pet, i.owner) > r.catchUpDistance)
                return teleport(behindOf(i, r), "owner_left_vehicle");
        }

        if (awayAtHome) {
            if (!i.ownerInVehicle && Vec3.flatDistance(i.owner, i.pet) < r.rejoinDistance) awayAtHome = false;
            else return atHome(i);
        }
        return following(i);
    }

    private Decision following(Input i) {
        double follow = Math.max(r.minFollowDistance, i.followDistance);
        double flat = Vec3.flatDistance(i.pet, i.owner);
        double full = Vec3.distance(i.pet, i.owner);
        if (full > r.teleportDistance) return teleport(behindOf(i, r), "too_far");
        if (pathBrokenFor > r.brokenPathSeconds && flat > follow * r.brokenPathFollowFactor)
            return teleport(behindOf(i, r), "no_path");

        if (!moving && flat > follow + r.startSlack) moving = true;
        if (moving && flat <= follow + r.stopSlack) moving = false;
        if (moving) {
            boolean run = flat > follow + r.runGap || i.ownerSpeed > r.ownerRunSpeed;
            double speed = run ? Math.min(r.maxSpeed, Math.max(r.runSpeed, i.ownerSpeed * r.runSpeedFactor))
                               : Math.max(r.walkSpeed, Math.min(i.ownerSpeed, r.ownerRunSpeed));
            Vec3 side = i.pet.minus(i.owner).flatNormalized();
            if (side.flatLength() < 0.5) side = back(i);
            return new Decision(Act.MOVE, run ? Pose.RUN : Pose.WALK, i.owner.plus(side.times(follow)), speed,
                    run ? "catching_up" : "following");
        }
        Pose pose = ownerStill > r.lieAfter ? Pose.LIE : ownerStill > r.sitAfter ? Pose.SIT : Pose.STAND;
        return hold(pose, i.pet, "by_owner");
    }

    private Decision staying(Input i, double dt) {
        Vec3 spot = i.hasStay ? i.stay : i.pet;
        double d = Vec3.flatDistance(i.pet, spot);
        if (d > r.stayTeleportDistance || (pathBrokenFor > r.brokenPathSeconds && d > r.stayReturnDistance * 2)) {
            heldFor = 0;
            return teleport(spot, "stay_teleport");
        }
        if (d > r.stayReturnDistance) {
            heldFor = 0;
            boolean run = d > r.stayRunDistance;
            return new Decision(Act.MOVE, run ? Pose.RUN : Pose.WALK, spot, run ? r.runSpeed : r.walkSpeed,
                    run ? "stay_run" : "stay_walk");
        }
        heldFor += dt;
        return hold(heldFor > r.stayLieAfter ? Pose.LIE : Pose.SIT, i.pet, "staying");
    }

    private Decision atHome(Input i) {
        double fromHome = Vec3.flatDistance(i.pet, i.home);
        if (fromHome > r.homeTeleportDistance || (pathBrokenFor > r.brokenPathSeconds && fromHome > r.wanderRadius * 2)) {
            hasWander = false;
            napUntil = 0;
            return teleport(i.home, "home_teleport");
        }
        return potter(i, i.home, r.wanderRadius);
    }

    private Decision roaming(Input i) {
        if (roamAnchor == null) {
            roamAnchor = i.pet;
            hasWander = false;
        }
        return potter(i, roamAnchor, r.roamRadius);
    }

    private Decision potter(Input i, Vec3 centre, double radius) {
        if (clock < napUntil) return hold(Pose.LIE, i.pet, "napping");
        if (hasWander) {
            if (Vec3.flatDistance(i.pet, wanderTarget) > r.arrived && pathBrokenFor < r.brokenPathSeconds)
                return wander(wanderTarget);
            hasWander = false;
            idleUntil = clock + r.idleMin + rng.nextDouble() * r.idleSpread;
            if (rng.nextDouble() < (i.night ? r.napChanceNight : r.napChanceDay))
                napUntil = clock + r.napMin + rng.nextDouble() * r.napSpread;
        }
        if (clock < idleUntil) return hold(Pose.SIT, i.pet, "resting");
        double a = rng.nextDouble() * Math.PI * 2.0;
        double rr = 1 + rng.nextDouble() * (radius - 1);
        wanderTarget = centre.plus(new Vec3(Math.cos(a) * rr, 0, Math.sin(a) * rr));
        hasWander = true;
        return wander(wanderTarget);
    }

    private Decision wander(Vec3 to) {
        return new Decision(Act.MOVE, Pose.WALK, to, r.wanderSpeed, "wandering");
    }

    private static Vec3 back(Input i) {
        Vec3 fwd = i.ownerForward.flatNormalized();
        return fwd.flatLength() < 0.5 ? new Vec3(0, 0, -1) : fwd.times(-1);
    }

    /** A spot just behind the owner (follow distance + 0.5 m), where a pet can appear unseen. */
    public static Vec3 behindOf(Input i, FollowRules rules) {
        FollowRules r = rules == null ? FollowRules.DEFAULT : rules;
        return i.owner.plus(back(i).times(Math.max(r.minFollowDistance, i.followDistance) + 0.5));
    }

    private static Decision hold(Pose pose, Vec3 at, String why) {
        return new Decision(Act.HOLD, pose, at, 0, why);
    }

    private Decision teleport(Vec3 to, String why) {
        moving = false;
        pathBrokenFor = 0;
        return new Decision(Act.TELEPORT, Pose.STAND, to, 0, why);
    }
}
