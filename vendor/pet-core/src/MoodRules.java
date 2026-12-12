package preponderous.petcore;

/** Mood and hunger settings (SPEC section 4). The defaults are the reference values. */
public final class MoodRules {
    public static final MoodRules DEFAULT = new MoodRules();

    public double start = 70;
    public double max = 100;
    public double petGain = 3;
    public int maxPetsPerDay = 5;
    public double mealGain = 15;
    public double snackGain = 4;
    public int maxTreatsPerDay = 3;
    public double hungryDayLoss = 12;
    public int maxCatchUpDays = 7;
    public double sadBelow = 30;
}
