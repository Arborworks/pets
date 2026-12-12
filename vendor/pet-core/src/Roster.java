package preponderous.petcore;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The one-line roster a player sends so other players can show their pets (SPEC section 11):
 * HEADER|owner|pet;pet;... with each pet id,kind,mode,name,home,happiness,stay.
 */
public final class Roster {
    public static final String DEFAULT_HEADER = "PC1";
    public static final int MAX_LENGTH = 1024;
    public static final int DEFAULT_MAX_PETS = 4;

    private static final Pattern PLAIN_NUMBER = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final Pattern WHOLE = Pattern.compile("[+-]?[0-9]+");

    public static final class Decoded {
        public final String owner;
        public final List<PetRecord> pets;

        Decoded(String owner, List<PetRecord> pets) {
            this.owner = owner;
            this.pets = pets;
        }
    }

    private Roster() {
    }

    public static String encode(String header, String owner, List<PetRecord> pets, int maxPets) {
        StringBuilder sb = new StringBuilder();
        sb.append(header).append('|').append(Ids.safe(owner)).append('|');
        int n = 0;
        for (PetRecord p : pets) {
            if (n >= maxPets) break;
            if (n++ > 0) sb.append(';');
            sb.append(Ids.safe(p.id)).append(',')
              .append(Ids.field(p.kind)).append(',')
              .append(p.mode.wireChar()).append(',')
              .append(Naming.clean(p.name)).append(',')
              .append(Ids.safe(p.home)).append(',')
              .append(roundHalfEven(p.happiness)).append(',');
            if (p.stay != null) sb.append(f1(p.stay.x)).append(':').append(f1(p.stay.y)).append(':').append(f1(p.stay.z));
            else sb.append('-');
        }
        return sb.toString();
    }

    /** The roster, or null when the line is not one with this header. */
    public static Decoded decode(String header, String line, int maxPets) {
        if (line == null || line.isEmpty() || line.length() > MAX_LENGTH) return null;
        String[] parts = line.split("\\|", -1);
        if (parts.length != 3 || !parts[0].equals(header)) return null;
        String owner = Ids.safe(parts[1]);
        if (owner.isEmpty()) return null;
        List<PetRecord> pets = new ArrayList<>();
        if (parts[2].isEmpty()) return new Decoded(owner, pets);
        for (String item : parts[2].split(";", -1)) {
            if (pets.size() >= maxPets) break;
            String[] f = item.split(",", -1);
            if (f.length < 7) continue;
            PetRecord p = new PetRecord();
            p.id = Ids.safe(f[0]);
            p.owner = owner;
            p.kind = Ids.field(f[1]);
            p.mode = PetMode.parse(f[2], PetMode.FOLLOW);
            p.name = Naming.clean(f[3]);
            p.home = Ids.safe(f[4]);
            if (p.id.isEmpty() || p.name.isEmpty()) continue;
            if (WHOLE.matcher(f[5]).matches()) {
                try {
                    p.happiness = Mood.clamp(Integer.parseInt(f[5]));
                } catch (NumberFormatException ignored) {
                    // does not fit 32 bits: keep the start value
                }
            }
            if (!f[6].equals("-")) {
                String[] xyz = f[6].split(":", -1);
                if (xyz.length == 3) {
                    Double x = coord(xyz[0]);
                    Double y = coord(xyz[1]);
                    Double z = coord(xyz[2]);
                    if (x != null && y != null && z != null) p.stay = new Vec3(x, y, z);
                }
            }
            pets.add(p);
        }
        return new Decoded(owner, pets);
    }

    /** Round half to even (72.5 to 72, 73.5 to 74). NaN gives 0. */
    public static int roundHalfEven(double v) {
        return Double.isNaN(v) ? 0 : (int) Math.rint(v);
    }

    /** One decimal place, halves away from zero, as k = floor(|v| * 10 + 0.5) in doubles. */
    public static String f1(double v) {
        long k = (long) Math.floor(Math.abs(v) * 10.0 + 0.5);
        String sign = v < 0 && k != 0 ? "-" : "";
        return sign + (k / 10) + "." + (k % 10);
    }

    private static Double coord(String s) {
        if (!PLAIN_NUMBER.matcher(s).matches()) return null;
        double v = Double.parseDouble(s);
        return Vec3.finite(v, 100000) ? v : null;
    }
}
