package preponderous.petcore;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Naming rules (SPEC section 8). */
public final class Naming {
    public enum Result { OK, EMPTY, TOO_LONG, RESERVED, TAKEN }

    public static final class Rules {
        public static final Rules DEFAULT = new Rules();
        public int maxLength = 16;
        /** Characters allowed besides letters and digits. */
        public String extraChars = " '-";
        public String[] reserved = {"cancel"};
        /** {owner} is replaced with the owner's display name. */
        public String defaultTemplate = "{owner}'s pet";
    }

    public static final class Validation {
        public final Result result;
        public final String name;

        Validation(Result result, String name) {
            this.result = result;
            this.name = name;
        }
    }

    private Naming() {
    }

    public static String sanitize(String raw, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c) || r.extraChars.indexOf(c) >= 0) sb.append(c);
        }
        return trimSpaces(sb.toString());
    }

    public static String clean(String raw, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        String s = sanitize(raw, r);
        if (s.length() > r.maxLength) s = trimSpaces(s.substring(0, r.maxLength));
        return s;
    }

    public static String clean(String raw) {
        return clean(raw, null);
    }

    public static Validation validate(String raw, Collection<String> taken, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        String name = sanitize(raw, r);
        if (name.isEmpty()) return new Validation(Result.EMPTY, name);
        if (name.length() > r.maxLength) return new Validation(Result.TOO_LONG, name);
        for (String x : r.reserved) {
            if (sameName(x, name)) return new Validation(Result.RESERVED, name);
        }
        if (taken != null) {
            for (String t : taken) {
                if (sameName(t, name)) return new Validation(Result.TAKEN, name);
            }
        }
        return new Validation(Result.OK, name);
    }

    public static String defaultName(String ownerName, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        return clean(r.defaultTemplate.replace("{owner}", ownerName == null ? "" : ownerName), r);
    }

    public static List<String> suggest(List<String> pool, int count, int seed, Collection<String> taken) {
        List<String> free = new ArrayList<>();
        for (String n : pool) {
            boolean used = false;
            if (taken != null) {
                for (String t : taken) {
                    if (sameName(t, n)) {
                        used = true;
                        break;
                    }
                }
            }
            if (!used) free.add(n);
        }
        if (free.isEmpty()) free.addAll(pool);
        PetRandom rng = new PetRandom(seed);
        for (int i = free.size() - 1; i > 0; i--) {
            Collections.swap(free, i, rng.nextInt(i + 1));
        }
        return new ArrayList<>(free.subList(0, Math.max(0, Math.min(count, free.size()))));
    }

    public static boolean sameName(String a, String b) {
        return (a == null ? "" : a).toLowerCase(Locale.ROOT).equals((b == null ? "" : b).toLowerCase(Locale.ROOT));
    }

    static String trimSpaces(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && s.charAt(a) == ' ') a++;
        while (b > a && s.charAt(b - 1) == ' ') b--;
        return s.substring(a, b);
    }
}
