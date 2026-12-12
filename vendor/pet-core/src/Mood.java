package preponderous.petcore;

/**
 * Happiness 0..max. Pats and treats raise it; a day that ends without a treat lowers it. Days are
 * whole in-game days (any integer clock the game keeps); -1 means "never" (SPEC section 4).
 */
public final class Mood {
    public enum FeedResult { FED, FULL, NO_TREATS }

    private Mood() {
    }

    public static double clamp(double h, MoodRules r) {
        return Double.isNaN(h) ? r.start : h < 0 ? 0 : h > r.max ? r.max : h;
    }

    public static double clamp(double h) {
        return clamp(h, MoodRules.DEFAULT);
    }

    public static boolean hungry(PetRecord p, int today) {
        return p.fedDay != today;
    }

    public static boolean sad(double happiness, MoodRules r) {
        return happiness < r.sadBelow;
    }

    /** Applies the days between state.lastDay and today (at most maxCatchUpDays). Returns days applied. */
    public static int advanceTo(PetState state, int today, MoodRules r) {
        if (today < 0) return 0;
        if (state.lastDay < 0 || state.lastDay > today) {
            state.lastDay = today;
            return 0;
        }
        int days = Math.min(today - state.lastDay, r.maxCatchUpDays);
        for (int d = 0; d < days; d++) {
            int ended = today - days + d;
            for (PetRecord p : state.pets) {
                if (p.fedDay != ended && p.adoptedDay <= ended) p.happiness = clamp(p.happiness - r.hungryDayLoss, r);
            }
        }
        state.lastDay = today;
        return days;
    }

    /** A pat. Returns the happiness gained, or 0 once the day's maxPetsPerDay are used. */
    public static double pat(PetRecord p, int today, MoodRules r) {
        if (p.petDay != today) {
            p.petDay = today;
            p.petsToday = 0;
        }
        p.petsToday++;
        if (p.petsToday > r.maxPetsPerDay) return 0;
        double before = p.happiness;
        p.happiness = clamp(p.happiness + r.petGain, r);
        return p.happiness - before;
    }

    /** One treat from the bag: first of the day a meal, later ones snacks, maxTreatsPerDay at most. */
    public static FeedResult feed(PetState state, PetRecord p, int today, MoodRules r) {
        if (p.treatsDay != today) {
            p.treatsDay = today;
            p.treatsToday = 0;
        }
        if (p.treatsToday >= r.maxTreatsPerDay) return FeedResult.FULL;
        if (state.treats != PetState.UNLIMITED_TREATS) {
            if (state.treats <= 0) return FeedResult.NO_TREATS;
            state.treats--;
        }
        p.treatsToday++;
        boolean meal = p.fedDay != today;
        p.fedDay = today;
        p.happiness = clamp(p.happiness + (meal ? r.mealGain : r.snackGain), r);
        return FeedResult.FED;
    }

    public static boolean wantsTreat(PetRecord p, int today, MoodRules r) {
        return p.treatsDay != today || p.treatsToday < r.maxTreatsPerDay;
    }
}
