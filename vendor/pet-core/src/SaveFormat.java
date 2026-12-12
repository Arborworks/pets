package preponderous.petcore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The versioned save file (SPEC section 12). Readers reject files that are not pet-core saves or
 * come from a newer version, clamp out-of-range values and skip bad pets. Writers always write the
 * current version.
 */
public final class SaveFormat {
    public static final String FORMAT_NAME = "pet-core";

    /** A save pet-core will not load; code is one of SPEC 12.4's error codes. */
    public static final class FormatException extends RuntimeException {
        public final String code;

        public FormatException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    public static final class Options {
        public static final Options DEFAULT = new Options();
        public int maxPets = 64;
        public PetMode modeFallback = PetMode.FOLLOW;
        public MoodRules mood = MoodRules.DEFAULT;
        public Naming.Rules names = Naming.Rules.DEFAULT;
    }

    private SaveFormat() {
    }

    public static String write(PetState s) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT_NAME);
        root.put("version", PetState.CURRENT_VERSION);
        root.put("treats", s.treats);
        root.put("lastDay", s.lastDay);
        List<Object> pets = new ArrayList<>();
        for (PetRecord p : s.pets) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", p.id);
            d.put("owner", p.owner == null ? "" : p.owner);
            d.put("name", p.name);
            d.put("kind", p.kind == null ? "" : p.kind);
            d.put("mode", p.mode.wireName());
            d.put("happiness", p.happiness);
            d.put("home", p.home == null ? "" : p.home);
            if (p.stay != null) {
                List<Object> v = new ArrayList<>();
                v.add(p.stay.x);
                v.add(p.stay.y);
                v.add(p.stay.z);
                d.put("stay", v);
            }
            d.put("fedDay", p.fedDay);
            d.put("treatsDay", p.treatsDay);
            d.put("treatsToday", p.treatsToday);
            d.put("petDay", p.petDay);
            d.put("petsToday", p.petsToday);
            d.put("adoptedDay", p.adoptedDay);
            d.put("locked", p.locked);
            d.put("trusted", new ArrayList<Object>(p.trusted));
            d.put("extra", new LinkedHashMap<String, Object>(p.extra));
            pets.add(d);
        }
        root.put("pets", pets);
        return PetJson.write(root);
    }

    public static PetState read(String json) {
        return read(json, null);
    }

    @SuppressWarnings("unchecked")
    public static PetState read(String json, Options options) {
        Options o = options == null ? Options.DEFAULT : options;
        Object parsed;
        try {
            parsed = PetJson.parse(json);
        } catch (PetJson.ParseException e) {
            throw new FormatException("not_json", e.getMessage());
        }
        if (!(parsed instanceof Map)) throw new FormatException("not_object", "save is not a JSON object");
        Map<String, Object> root = (Map<String, Object>) parsed;
        Object format = root.get("format");
        if (format != null && !FORMAT_NAME.equals(format)) throw new FormatException("wrong_format", "save is not a pet-core save");
        int version = PetJson.integer(root, "version", -1);
        if (version < 1) throw new FormatException("no_version", "save has no version");
        if (version > PetState.CURRENT_VERSION)
            throw new FormatException("too_new", "save is version " + version + ", newer than this library (" + PetState.CURRENT_VERSION + ")");

        PetState s = new PetState();
        s.treats = clamp(PetJson.integer(root, "treats", 0), PetState.UNLIMITED_TREATS, PetState.MAX_TREATS);
        s.lastDay = Math.max(-1, PetJson.integer(root, "lastDay", -1));
        Object petsObj = root.get("pets");
        if (!(petsObj instanceof List)) return s;
        for (Object item : (List<Object>) petsObj) {
            if (s.pets.size() >= o.maxPets) break;
            if (!(item instanceof Map)) continue;
            Map<String, Object> d = (Map<String, Object>) item;
            PetRecord p = new PetRecord();
            p.id = Ids.safe(PetJson.str(d, "id"));
            p.owner = Ids.safe(PetJson.str(d, "owner"));
            p.name = Naming.clean(PetJson.str(d, "name"), o.names);
            p.kind = Ids.field(PetJson.str(d, "kind"));
            p.mode = PetMode.parse(PetJson.str(d, "mode"), o.modeFallback);
            p.happiness = Mood.clamp(PetJson.num(d, "happiness", o.mood.start), o.mood);
            p.home = Ids.safe(PetJson.str(d, "home"));
            p.fedDay = Math.max(-1, PetJson.integer(d, "fedDay", -1));
            p.treatsDay = Math.max(-1, PetJson.integer(d, "treatsDay", -1));
            p.treatsToday = clamp(PetJson.integer(d, "treatsToday", 0), 0, o.mood.maxTreatsPerDay);
            p.petDay = Math.max(-1, PetJson.integer(d, "petDay", -1));
            p.petsToday = clamp(PetJson.integer(d, "petsToday", 0), 0, 1000);
            p.adoptedDay = Math.max(0, PetJson.integer(d, "adoptedDay", 0));
            p.locked = PetJson.bool(d, "locked");
            if (p.id.isEmpty() || p.name.isEmpty() || s.get(p.id) != null) continue;
            Object stay = d.get("stay");
            if (stay instanceof List && ((List<Object>) stay).size() == 3) {
                List<Object> a = (List<Object>) stay;
                if (a.get(0) instanceof Double && a.get(1) instanceof Double && a.get(2) instanceof Double) {
                    Vec3 v = new Vec3((Double) a.get(0), (Double) a.get(1), (Double) a.get(2));
                    if (v.isFinite(100000)) p.stay = v;
                }
            }
            Object trusted = d.get("trusted");
            if (trusted instanceof List) {
                for (Object t : (List<Object>) trusted) {
                    if (!(t instanceof String)) continue;
                    String id = Ids.safe((String) t);
                    if (!id.isEmpty() && !id.equals(p.owner) && !p.trusted.contains(id)) p.trusted.add(id);
                }
            }
            Object extra = d.get("extra");
            if (extra instanceof Map) {
                for (Map.Entry<String, Object> e : ((Map<String, Object>) extra).entrySet()) {
                    if (e.getValue() instanceof String) p.extra.put(e.getKey(), (String) e.getValue());
                }
            }
            s.pets.add(p);
        }
        return s;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }
}
