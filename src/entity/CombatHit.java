package entity;

import java.awt.Rectangle;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One authored hit event. Multi-hit abilities create a separate event for each configured pulse.
 */
public final class CombatHit {
    private static final AtomicLong IDS = new AtomicLong();
    public final long id = IDS.incrementAndGet();
    public final String kind;
    public int masteryType =
            -1; // Authored projectiles retain their source mastery across weapon swaps.

    /** Resolves the mastery result used by CombatHit. */
    public CombatHit mastery(int weaponType) {
        masteryType = weaponType;
        return this;
    }

    private final Set<Monster> targets = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean impactFeedback;

    static Rectangle meleeBounds(Entity actor, String facing) {
        int x = actor.worldX + actor.solidArea.x,
                y = actor.worldY + actor.solidArea.y,
                width = actor.attackArea.width,
                reach = actor.attackArea.height;
        return switch (facing) {
            case "up" ->
                    new Rectangle(x + actor.solidArea.width / 2 - width / 2, y - reach + 2, width, reach);
            case "down" ->
                    new Rectangle(
                            x + actor.solidArea.width / 2 - width / 2,
                            y + actor.solidArea.height - 2,
                            width,
                            reach);
            case "left" ->
                    new Rectangle(
                            x - reach + 2, y + actor.solidArea.height / 2 - width / 2, reach, width);
            default ->
                    new Rectangle(
                            x + actor.solidArea.width - 2,
                            y + actor.solidArea.height / 2 - width / 2,
                            reach,
                            width);
        };
    }

    static int effectiveArmor(Entity target) {
        return Math.max(0, (int) Math.ceil(target.defense
                * (1 - target.getStatusEffectValue("exposed") / 100.0))
                - Math.max(target.getStatusEffectValue("armorBreak"),
                        target.getStatusEffectValue(BerserkerCombat.SUNDERED)));
    }

    /** A cleave can damage several enemies without repeatedly pausing the same swing. */
    public boolean claimImpactFeedback() {
        if (impactFeedback) return false;
        impactFeedback = true;
        return true;
    }

    /** Creates a CombatHit instance and initializes the state required by its collaborators. */
    public CombatHit(String kind) {
        this.kind = kind;
    }

    /** Evaluates the contains condition for CombatHit. */
    public boolean contains(Monster target) {
        return targets.contains(target);
    }

    /** Performs the record operation for CombatHit. */
    public void record(Monster target) {
        targets.add(target);
    }

    /** Performs the log operation for CombatHit. */
    public void log(Player attacker, Monster target, int damage, String result) {
        if (!Boolean.getBoolean("astral.dev") || !Boolean.getBoolean("astral.combat.hitLog"))
            return;
        System.out.println(
                "[HIT] event="
                        + id
                        + " kind="
                        + kind
                        + " attacker="
                        + attacker.playerId
                        + " target="
                        + target.combatId
                        + " damage="
                        + damage
                        + " tick="
                        + attacker.gp.currentTick
                        + " result="
                        + result);
    }
}
