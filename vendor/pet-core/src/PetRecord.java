package preponderous.petcore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One pet (SPEC section 2). Plain data; the rules live in the other classes. */
public final class PetRecord {
    public String id = "";
    /** The owning player's id, or empty when the game keeps one roster per player. */
    public String owner = "";
    public String name = "";
    /** Game-defined species / look key (e.g. "dog.mutt.tan", "wolf"). */
    public String kind = "";
    public PetMode mode = PetMode.FOLLOW;
    public double happiness = MoodRules.DEFAULT.start;
    /** Game-defined home id, or empty. */
    public String home = "";
    /** The stay spot, or null. */
    public Vec3 stay;
    public int fedDay = -1;
    public int treatsDay = -1;
    public int treatsToday;
    public int petDay = -1;
    public int petsToday;
    public int adoptedDay;
    public boolean locked;
    /** Players other than the owner who may use the pet when it is locked. */
    public List<String> trusted = new ArrayList<>();
    /** Game-specific fields pet-core carries but never reads. */
    public Map<String, String> extra = new LinkedHashMap<>();

    public boolean hasHome() {
        return home != null && !home.isEmpty();
    }

    public PetRecord copy() {
        PetRecord c = new PetRecord();
        c.id = id; c.owner = owner; c.name = name; c.kind = kind; c.mode = mode; c.happiness = happiness;
        c.home = home; c.stay = stay; c.fedDay = fedDay; c.treatsDay = treatsDay; c.treatsToday = treatsToday;
        c.petDay = petDay; c.petsToday = petsToday; c.adoptedDay = adoptedDay; c.locked = locked;
        c.trusted = new ArrayList<>(trusted);
        c.extra = new LinkedHashMap<>(extra);
        return c;
    }
}
