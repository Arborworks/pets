package preponderous.petcore;

/** Follow-controller settings (SPEC section 6). Metres, seconds, metres per second. */
public final class FollowRules {
    public static final FollowRules DEFAULT = new FollowRules();

    public double teleportDistance = 45;
    public double brokenPathSeconds = 3;
    public double catchUpDistance = 12;
    public double rejoinDistance = 15;
    public double startSlack = 1.2;
    public double stopSlack = 0.2;
    public double sitAfter = 2.5;
    public double lieAfter = 14;
    public double stillSpeed = 0.3;
    public double runGap = 6;
    public double ownerRunSpeed = 3.2;
    public double walkSpeed = 1.8;
    public double runSpeed = 5.5;
    public double maxSpeed = 9;
    public double runSpeedFactor = 1.15;
    public double minFollowDistance = 0.5;
    public double brokenPathFollowFactor = 2.5;
    public double wanderSpeed = 1.1;
    public double wanderRadius = 5;
    public double roamRadius = 12;
    public double homeTeleportDistance = 30;
    public double stayReturnDistance = 1.5;
    public double stayTeleportDistance = 40;
    public double stayRunDistance = 5;
    public double stayLieAfter = 20;
    public double arrived = 0.8;
    public double idleMin = 4;
    public double idleSpread = 8;
    public double napChanceDay = 0.3;
    public double napChanceNight = 0.7;
    public double napMin = 30;
    public double napSpread = 40;
}
