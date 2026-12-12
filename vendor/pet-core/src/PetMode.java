package preponderous.petcore;

import java.util.Locale;

/** What a pet does when nobody is giving it orders (SPEC section 3). */
public enum PetMode {
    /** Walks after its owner. */
    FOLLOW,
    /** Holds a spot (sits, then lies down). */
    STAY,
    /** Roams freely near where it was let loose. */
    WANDER,
    /** Lives at its home: potters about and naps there. */
    HOME;

    /** Canonical lower-case name: follow, stay, wander, home. */
    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** One-letter wire form: f, s, w, h. */
    public char wireChar() {
        return wireName().charAt(0);
    }

    /**
     * Reads a mode name, case-insensitive and trimmed: the canonical names, the "-ing" forms and the
     * one-letter wire characters. Anything else gives the fallback.
     */
    public static PetMode parse(String text, PetMode fallback) {
        String s = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        switch (s) {
            case "follow": case "following": case "f": return FOLLOW;
            case "stay": case "staying": case "s": return STAY;
            case "wander": case "wandering": case "w": return WANDER;
            case "home": case "h": return HOME;
            default: return fallback;
        }
    }

    /** The hold-command cycle: Follow, Stay, Home (only with a home), Follow. Wander comes back to Follow. */
    public static PetMode nextHold(PetMode mode, boolean hasHome) {
        switch (mode) {
            case FOLLOW: return STAY;
            case STAY: return hasHome ? HOME : FOLLOW;
            default: return FOLLOW;
        }
    }

    /** The mode the follow controller acts on: Home without a home behaves as Stay. */
    public static PetMode effective(PetMode mode, boolean hasHome) {
        return mode == HOME && !hasHome ? STAY : mode;
    }
}
