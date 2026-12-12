package preponderous.petcore;

import java.util.ArrayList;
import java.util.List;

/** A save's worth of pets plus the shared treat bag and the last day mood was advanced to. */
public final class PetState {
    public static final int CURRENT_VERSION = 1;
    public static final int MAX_TREATS = 999;
    /** A treat count of -1 means the game has no treat bag: feeding never runs out. */
    public static final int UNLIMITED_TREATS = -1;

    public int treats;
    public int lastDay = -1;
    public final List<PetRecord> pets = new ArrayList<>();

    public PetRecord get(String id) {
        for (PetRecord p : pets) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    public List<String> names(String owner) {
        List<String> names = new ArrayList<>();
        for (PetRecord p : pets) {
            if (owner == null || p.owner.equals(owner)) names.add(p.name);
        }
        return names;
    }

    public int countOwnedBy(String owner) {
        int n = 0;
        for (PetRecord p : pets) {
            if (p.owner.equals(owner)) n++;
        }
        return n;
    }

    public boolean isEmpty() {
        return pets.isEmpty() && treats == 0;
    }
}
