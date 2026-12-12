package preponderous.petcore;

import java.util.ArrayList;
import java.util.List;

/** Ownership, locking, trusted players and the command catalogue (SPEC sections 7.3 and 9). */
public final class Access {
    /** Grouped by who may use them: interact, then order, then manage. */
    public enum Command {
        VIEW, PAT, FEED, MOUNT,
        FOLLOW, STAY, WANDER, HOME, CALL, GATHER, SEND, RECALL,
        RENAME, LOCK, UNLOCK, TRUST, UNTRUST, TRANSFER, RELEASE
    }

    public enum Group { INTERACT, ORDER, MANAGE }

    public enum Result { OK, NO_ACCESS, NOT_OWNER }

    public enum TransferResult { OK, NOT_OWNER, SAME_OWNER, RECIPIENT_AT_LIMIT }

    public static final class Rules {
        public static final Rules DEFAULT = new Rules();
        /** Trusted players may give orders, not only interact. */
        public boolean trustedCanOrder;
    }

    private Access() {
    }

    public static Group groupOf(Command c) {
        if (c.ordinal() <= Command.MOUNT.ordinal()) return Group.INTERACT;
        if (c.ordinal() <= Command.RECALL.ordinal()) return Group.ORDER;
        return Group.MANAGE;
    }

    public static boolean isOwner(PetRecord p, String player) {
        return player != null && !player.isEmpty() && p.owner.equals(player);
    }

    public static boolean isTrusted(PetRecord p, String player) {
        return player != null && !player.isEmpty() && p.trusted.contains(player);
    }

    public static boolean canInteract(PetRecord p, String player) {
        return !p.locked || isOwner(p, player) || isTrusted(p, player);
    }

    public static Result authorize(Command c, PetRecord p, String player, Rules rules) {
        Rules r = rules == null ? Rules.DEFAULT : rules;
        switch (groupOf(c)) {
            case INTERACT:
                return canInteract(p, player) ? Result.OK : Result.NO_ACCESS;
            case ORDER:
                if (isOwner(p, player)) return Result.OK;
                return r.trustedCanOrder && isTrusted(p, player) ? Result.OK : Result.NOT_OWNER;
            default:
                return isOwner(p, player) ? Result.OK : Result.NOT_OWNER;
        }
    }

    /** Adds a trusted player. False (no change) for the owner, an empty id or one already trusted. */
    public static boolean grant(PetRecord p, String player) {
        String id = Ids.safe(player);
        if (id.isEmpty() || id.equals(p.owner) || p.trusted.contains(id)) return false;
        p.trusted.add(id);
        return true;
    }

    public static boolean revoke(PetRecord p, String player) {
        return p.trusted.remove(player == null ? "" : player);
    }

    /** Gives the pet to another player; on OK the recipient leaves the trusted list. */
    public static TransferResult transfer(PetRecord p, String from, String to, int recipientCount, int recipientLimit) {
        if (!isOwner(p, from)) return TransferResult.NOT_OWNER;
        String id = Ids.safe(to);
        if (id.isEmpty() || id.equals(from)) return TransferResult.SAME_OWNER;
        if (recipientCount >= recipientLimit) return TransferResult.RECIPIENT_AT_LIMIT;
        p.owner = id;
        p.trusted.remove(id);
        return TransferResult.OK;
    }

    // ------------------------------------------------------------------ orders (SPEC 3.3)

    /** Sets the mode. Stay records the spot; other modes clear it. Home without a home is refused. */
    public static boolean setMode(PetRecord p, PetMode mode, Vec3 spot) {
        if (mode == PetMode.HOME && !p.hasHome()) return false;
        p.mode = mode;
        p.stay = mode == PetMode.STAY ? spot : null;
        return true;
    }

    /** A send: Stay at the spot (no new field). */
    public static void sendTo(PetRecord p, Vec3 spot) {
        setMode(p, PetMode.STAY, spot);
    }

    /** Every pet the owner has, in roster order (Gather, "all follow"). */
    public static List<String> ownedBy(List<PetRecord> pets, String owner) {
        List<String> ids = new ArrayList<>();
        for (PetRecord p : pets) {
            if (p.owner.equals(owner)) ids.add(p.id);
        }
        return ids;
    }
}
