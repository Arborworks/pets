package preponderous.petcore;

import java.util.Collection;
import java.util.Locale;

/** Pet and player ids (SPEC section 2.1). */
public final class Ids {
    public static final int MAX_LENGTH = 64;

    private Ids() {
    }

    /** Letters, digits, '_' and '-', at most 64 characters. */
    public static String safe(String s) {
        StringBuilder sb = new StringBuilder();
        if (s == null) return "";
        for (int i = 0; i < s.length() && sb.length() < MAX_LENGTH; i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-') sb.append(c);
        }
        return sb.toString();
    }

    /** "p" + 6 lower-case hex digits of rng.nextInt(0xFFFFFF), drawn again while taken. */
    public static String newId(PetRandom rng, Collection<String> taken) {
        while (true) {
            String id = "p" + String.format(Locale.ROOT, "%06x", rng.nextInt(0xFFFFFF));
            if (taken == null || !taken.contains(id)) return id;
        }
    }

    /** A free-text field (kind, look key): letters, digits, '.', '-', '_' only. */
    public static String field(String s) {
        StringBuilder sb = new StringBuilder();
        if (s == null) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_') sb.append(c);
        }
        return sb.toString();
    }
}
