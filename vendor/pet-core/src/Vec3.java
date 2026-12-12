package preponderous.petcore;

/** A small immutable 3D vector in double precision. Y is up (SPEC section 6.1). */
public final class Vec3 {
    public static final Vec3 ZERO = new Vec3(0, 0, 0);

    public final double x;
    public final double y;
    public final double z;

    public Vec3(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public Vec3 plus(Vec3 o) {
        return new Vec3(x + o.x, y + o.y, z + o.z);
    }

    public Vec3 minus(Vec3 o) {
        return new Vec3(x - o.x, y - o.y, z - o.z);
    }

    public Vec3 times(double k) {
        return new Vec3(x * k, y * k, z * k);
    }

    public double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** Length on the ground plane (ignores Y). */
    public double flatLength() {
        return Math.sqrt(x * x + z * z);
    }

    public static double distance(Vec3 a, Vec3 b) {
        return a.minus(b).length();
    }

    public static double flatDistance(Vec3 a, Vec3 b) {
        return a.minus(b).flatLength();
    }

    /** This vector on the ground plane with unit length, or zero when its ground length is below 1e-5. */
    public Vec3 flatNormalized() {
        double l = flatLength();
        return l < 1e-5 ? ZERO : new Vec3(x / l, 0, z / l);
    }

    public boolean isFinite(double limit) {
        return finite(x, limit) && finite(y, limit) && finite(z, limit);
    }

    static boolean finite(double d, double limit) {
        return !Double.isNaN(d) && !Double.isInfinite(d) && Math.abs(d) < limit;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "(%.2f, %.2f, %.2f)", x, y, z);
    }
}
