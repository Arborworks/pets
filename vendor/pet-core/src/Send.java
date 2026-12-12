package preponderous.petcore;

import java.util.ArrayList;
import java.util.List;

/** "Send to spot" and "look at a pet" (SPEC section 7.2). */
public final class Send {
    public enum Check { OK, NO_SPOT, TOO_FAR, NOT_GROUND, NO_PATH }

    public static final class Rules {
        public static final Rules DEFAULT = new Rules();
        public double range = 30;
        public double groundNormalY = 0.6;
        public double navSlack = 1.2;
        public double navSlackY = 1.5;
        public double lookRadius = 0.6;
        public double lookWiden = 0.01;
        public double lookTie = 0.15;
        public double spreadRadius = 0.9;
    }

    public static final class Candidate {
        public final String id;
        public final PetMode mode;
        /** Metres from the player. */
        public final double distance;

        public Candidate(String id, PetMode mode, double distance) {
            this.id = id;
            this.mode = mode;
            this.distance = distance;
        }
    }

    public static final class Validation {
        public final Check result;
        public final Vec3 target;

        Validation(Check result, Vec3 target) {
            this.result = result;
            this.target = target;
        }
    }

    private Send() {
    }

    public static Validation validate(Vec3 from, boolean hit, Vec3 hitPoint, double normalY, boolean sampled, Vec3 navPoint, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        if (!hit || Double.isNaN(hitPoint.x) || Double.isNaN(hitPoint.y) || Double.isNaN(hitPoint.z))
            return new Validation(Check.NO_SPOT, hitPoint);
        if (Vec3.distance(from, hitPoint) > r.range) return new Validation(Check.TOO_FAR, hitPoint);
        if (!(normalY >= r.groundNormalY)) return new Validation(Check.NOT_GROUND, hitPoint);
        if (!sampled || Vec3.flatDistance(hitPoint, navPoint) > r.navSlack || Math.abs(hitPoint.y - navPoint.y) > r.navSlackY)
            return new Validation(Check.NO_PATH, hitPoint);
        return new Validation(Check.OK, navPoint);
    }

    /** The nearest following pet, or with all every following pet, nearest first (stable). */
    public static List<String> pick(List<Candidate> pets, boolean all) {
        List<Candidate> following = new ArrayList<>();
        for (Candidate c : pets) {
            if (c.mode == PetMode.FOLLOW && c.id != null && !c.id.isEmpty() && !Double.isNaN(c.distance)) following.add(c);
        }
        following.sort((a, b) -> Double.compare(a.distance, b.distance)); // List.sort is stable
        List<String> ids = new ArrayList<>();
        for (Candidate c : following) {
            ids.add(c.id);
            if (!all) break;
        }
        return ids;
    }

    public static Vec3 spread(Vec3 spot, int index, int count, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        if (count <= 1 || index < 0) return spot;
        double a = Math.PI * 2.0 * index / count;
        return spot.plus(new Vec3(Math.cos(a) * r.spreadRadius, 0, Math.sin(a) * r.spreadRadius));
    }

    public static int lookedAt(Vec3 eye, Vec3 forward, List<Vec3> points, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        double fl = forward.length();
        if (fl < 1e-5) return -1;
        Vec3 f = forward.times(1.0 / fl);
        int best = -1;
        double bestOff = Double.MAX_VALUE;
        double bestAlong = Double.MAX_VALUE;
        for (int i = 0; i < points.size(); i++) {
            Vec3 to = points.get(i).minus(eye);
            double along = to.x * f.x + to.y * f.y + to.z * f.z;
            if (along <= 0 || along > r.range) continue;
            double off = to.minus(f.times(along)).length();
            if (off > r.lookRadius + along * r.lookWiden) continue;
            if (off < bestOff - r.lookTie || (Math.abs(off - bestOff) <= r.lookTie && along < bestAlong)) {
                best = i;
                bestOff = off;
                bestAlong = along;
            }
        }
        return best;
    }
}
