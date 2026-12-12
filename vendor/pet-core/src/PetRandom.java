package preponderous.petcore;

/**
 * The one random source every client shares (SPEC section 10): mulberry32 on a 32-bit state, so a
 * seed gives the same numbers in every language. Never use java.util.Random for a rule with vectors.
 */
public final class PetRandom {
    private int state;

    public PetRandom(int seed) {
        state = seed;
    }

    /** The next 32 random bits, as an unsigned value in a long. */
    public long nextUInt() {
        state += 0x6D2B79F5;
        int t = state;
        t = (t ^ (t >>> 15)) * (t | 1);
        t ^= t + (t ^ (t >>> 7)) * (t | 61);
        return (t ^ (t >>> 14)) & 0xFFFFFFFFL;
    }

    /** A number in [0, 1): nextUInt / 2^32. */
    public double nextDouble() {
        return nextUInt() / 4294967296.0;
    }

    /** An integer in [0, n): floor(nextDouble * n). 0 when n is 0 or less. */
    public int nextInt(int n) {
        return n <= 0 ? 0 : (int) (nextDouble() * n);
    }

    /** A stable number in [0, 1) from three integers, with no state, for "one roll per day" decisions. */
    public static double hash3(int a, int b, int c) {
        int h = (int) 2166136261L;
        h = (h ^ a) * 16777619;
        h = (h ^ b) * 16777619;
        h = (h ^ c) * 16777619;
        h ^= h >>> 15;
        h *= (int) 2246822519L;
        h ^= h >>> 13;
        return (h & 0xFFFFFF) / (double) 0x1000000;
    }
}
