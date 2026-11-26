package entity;

import main.Gamepanel;

import java.awt.*;
import java.awt.geom.Arc2D;

public class Monster extends Entity {

    protected int monsterAttackFrameDelay = 8;
    protected int attackDamageStartFrame = 5;
    protected int attackDamageEndFrame = 7;
    protected int monsterAttackCooldown = 40; // ticks of rest between attack cycles
    protected int deathAnimFrameDelay = 6;
    protected int deathDuration = 65;
    private static final java.util.concurrent.atomic.AtomicLong COMBAT_IDS =
            new java.util.concurrent.atomic.AtomicLong();
    public final long combatId = COMBAT_IDS.incrementAndGet();
    public String questId = "";
    public int hitSequence, criticalHitRgb;
    private boolean rangerPinnedReplica, assassinBleedReplica;
    private final java.util.Set<Player> assassinPairs =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final Color PIN_RING = new Color(0xD8E9A6);
    public String hitDirection;
    private final ai.Pathfinder pathfinder;
    public int aggroRange = 0; // tiles; 0 = chase disabled, subclasses override

    private int attackCooldownCounter = 0;
    private int deathAnimFrameCounter = 0;
    private boolean attackDamageAppliedThisCycle = false;
    private long nextBasicImpactTick = Long.MIN_VALUE;

    /** Creates a Monster instance and initializes the state required by its collaborators. */
    public Monster(Gamepanel gp) {
        super(gp);
        type = type_monster;
        pathfinder = new ai.Pathfinder(gp);
    }

    private final java.util.Map<Player, long[]> masteryDamage = new java.util.WeakHashMap<>();
    private boolean masteryClaimed;
    private java.util.Map<Player, Integer> playerContribution;
    private VillageGuard retaliation;
    private long retaliationUntil, exitAt;
    private long escapeSince = -1, lastEscapeAttempt;
    private int escapeX, escapeY;
    private building.BuildingLayout.Cell lastExit;
    private String exitVillage;
    private boolean suppressDefeatRewards;

    public boolean supportsVillageDefense() { return false; }

    public boolean retaliatingAgainst(VillageGuard guard) {
        return retaliation == guard && gp.currentTick <= retaliationUntil && guard.canRetaliateAgainst(this);
    }

    protected VillageGuard retaliationGuard() {
        if (retaliation != null && !retaliatingAgainst(retaliation)) retaliation = null;
        return retaliation;
    }

    protected Entity defenseTarget() {
        var guard = retaliationGuard();
        return guard != null ? guard : findNearestPlayer();
    }

    protected building.BuildingLayout.Cell protectedExit() {
        var site = gp.villageDefense.containing(this);
        if (site == null) {
            lastExit = null;
            escapeSince = -1;
            return null;
        }
        long tick = gp.currentTick;
        if (escapeSince < 0 || tick - lastEscapeAttempt > 90
                || Math.abs(worldX - escapeX) + Math.abs(worldY - escapeY) >= gp.tileSize) {
            escapeSince = tick;
            escapeX = worldX;
            escapeY = worldY;
        }
        lastEscapeAttempt = tick;
        if (lastExit == null || !site.id().equals(exitVillage) || gp.currentTick >= exitAt) {
            lastExit = gp.villageDefense.exit(site, this);
            exitVillage = site.id();
            exitAt = gp.currentTick + 60;
        }
        return lastExit;
    }

    public boolean stalledVillageExit() {
        return escapeSince >= 0 && gp.currentTick - lastEscapeAttempt <= 90
                && gp.currentTick - escapeSince >= 720;
    }

    void recordPlayerContribution(Player player, int damage) {
        if (damage <= 0 || !supportsVillageDefense() || gp.generatedWorld == null
                || !gp.generatedWorld.hasVillages()) return;
        if (playerContribution == null) playerContribution = new java.util.WeakHashMap<>();
        playerContribution.merge(player, damage, (a, b) -> (int) Math.min(maxHP, (long) a + b));
    }

    public boolean suppressDefeatRewards() { return suppressDefeatRewards; }

    public void receiveGuardHit(VillageGuard guard, int power, double contributionFraction) {
        if (!guard.living() || !alive || dying || HP <= 0 || invincible || !supportsVillageDefense()
                || !monster.SlimeMotion.sight(gp, guard, this)) return;
        retaliation = guard;
        retaliationUntil = gp.currentTick + 240;
        int damage = Math.max(1, power - CombatHit.effectiveArmor(this));
        HP = Math.max(0, HP - damage);
        invincible = flashing = hpBarOn = true;
        invincibleCounter = flashCounter = hpBarCounter = 0;
        invincibilityDuration = 14;
        hitSequence++;
        hitDirection = guard.direction;
        criticalHitRgb = 0;
        reactToHit(guard.direction, CombatTuning.SWORD);
        Particle.impact(this, guard.direction, null);
        gp.spawnFloatingText(worldX + gp.tileSize / 2, worldY, Integer.toString(damage), Color.WHITE);
        if (HP > 0) return;
        Player eligible = null;
        int required = Math.max(1, (int) Math.ceil(maxHP * contributionFraction));
        int best = required - 1;
        if (playerContribution != null)
            for (Player player : gp.players) {
                if (!monster.SlimeMotion.activePlayer(gp, player)) continue;
                int dealt = playerContribution.getOrDefault(player, 0);
                if (dealt > best) {
                    eligible = player;
                    best = dealt;
                }
            }
        if (eligible != null) eligible.finishMonster(this);
        else {
            suppressDefeatRewards = true;
            dying = true;
        }
    }

    /** Records only accepted damage, never XP; projectile events retain their original weapon. */
    public void recordMasteryDamage(Player player, int weapon, int damage) {
        if (masteryClaimed || damage <= 0) return;
        int slot =
                weapon == type_sword ? 0 : weapon == type_bow ? 1 : weapon == type_staff ? 2 : -1;
        if (slot < 0) return;
        long[] totals = masteryDamage.computeIfAbsent(player, key -> new long[3]);
        totals[slot] += damage;
    }

    /** Consumes the encounter's credit once, choosing the most damaging eligible weapon. */
    public int consumeMasteryCredit(Player killer) {
        if (masteryClaimed || HP > 0) return -1;
        masteryClaimed = true;
        long[] totals = masteryDamage.get(killer);
        masteryDamage.clear();
        if (totals == null) return -1;
        int best = 0;
        for (int i = 1; i < 3; i++) if (totals[i] > totals[best]) best = i;
        return totals[best] <= 0 ? -1 : best == 0 ? type_sword : best == 1 ? type_bow : type_staff;
    }

    /** Healing/resetting an encounter discards its previous training contributions. */
    public void clearMasteryCredit() {
        masteryDamage.clear();
        masteryClaimed = false;
        if (playerContribution != null) playerContribution.clear();
    }

    private static final String[] STAFF_MARKS = {
        "immolated", MageEffect.FROST_SLOW, "frozen", "shocked", "frogMorph"
    };

    /** Encodes the small set of visible elemental states for guest rendering. */
    public int staffMarks() {
        int flags = 0;
        for (int i = 0; i < STAFF_MARKS.length; i++)
            if (hasStatusEffect(STAFF_MARKS[i])) flags |= 1 << i;
        return flags;
    }

    /** On replicas the host decides when each debuff appears and disappears. */
    public void syncStaffMarks(int flags) {
        for (int i = 0; i < STAFF_MARKS.length; i++) {
            String name = STAFF_MARKS[i];
            boolean present = (flags & (1 << i)) != 0;
            if (present && !hasStatusEffect(name)) addStatusEffect(new StatusEffect(name, 1, 1, 0));
            if (!present && hasStatusEffect(name)) statusEffects.removeIf(e -> e.type.equals(name));
        }
    }

    /** Keeps status and immunity timers running while hard crowd control suspends AI. */
    public boolean tickStaffControl() {
        if (dying || !(hasStatusEffect("frogMorph") || hasStatusEffect("frozen"))) return false;
        moving = false;
        tickCombatEffects();
        return true;
    }

    /** Performs the stagger operation for Monster. */
    void stagger(int ticks) {
        if (isBoss() || dying) return;
        onStagger(ticks);
        if (attackState) {
            animState = "idle";
            spriteNum = 1;
        }
        attackState = false;
        attacking = false;
        attackCooldownCounter = Math.max(attackCooldownCounter, ticks);
    }

    /** Custom combat keeps the shared effects, immunity and existing death animation. */
    protected final void tickCombatEffects() {
        updateAnimation();
        updateStatusEffects();
        updateAura();
        if (invincible && ++invincibleCounter > invincibilityDuration) {
            invincible = false;
            invincibleCounter = 0;
        }
    }

    /** Performs the on stagger operation for Monster. */
    protected void onStagger(int ticks) {}

    /** Damage always applies; ordinary hit reactions cannot endlessly reset an enemy's action. */
    public final void reactToHit(String direction, double knockbackTiles) {
        onDamagingHit();
        if (isBoss()) {
            damageReaction();
            return;
        }
        if (resistsBasicImpact() || gp.currentTick < nextBasicImpactTick) return;
        nextBasicImpactTick = gp.currentTick + 60;
        CombatTuning.push(this, direction, knockbackTiles);
        damageReaction();
    }

    /** Performs the on damaging hit operation for Monster. */
    protected void onDamagingHit() {}

    /** Returns the current attack state value. */
    protected boolean resistsBasicImpact() {
        return attackState;
    }

    /** Evaluates the show boss health condition for Monster. */
    public boolean showBossHealth() {
        return isBoss() && alive && !dying;
    }

    /** Reports whether boss for Monster. */
    public boolean isBoss() {
        return false;
    }

    /** Reports whether this component can deal contact damage for Monster. */
    public boolean canDealContactDamage() {
        return true;
    }

    /** Reports whether this component can be knocked back for Monster. */
    @Override
    public boolean canBeKnockedBack() {
        return !isBoss();
    }

    /** Advances this component for one simulation tick. */
    @Override
    public void update() {
        if (dying) {
            if (dyingCounter == 0) {
                animState = "death";
                spriteNum = 1;
                attackState = false;
                attacking = false;
                flashing = false;
            }
            updateDeathAnimation();
            if (dyingCounter > deathDuration) {
                alive = false;
            }
            return;
        }

        if (!attackState) {
            if (attackCooldownCounter > 0) {
                attackCooldownCounter--;
            } else {
                Player nearbyPlayer = gp.collisionChecker.checkPlayer(this);
                if (nearbyPlayer != null) {
                    startMonsterAttack();
                }
            }
        }

        if (attackState) {
            if (knockbackActive) {
                updateKnockback();
            }
            Player nearbyPlayer = gp.collisionChecker.checkPlayer(this);
            updateMonsterAttack(nearbyPlayer);
            updateAnimation();

            if (invincible) {
                invincibleCounter++;
                if (invincibleCounter > invincibilityDuration) {
                    invincible = false;
                    invincibleCounter = 0;
                }
            }

            updateStatusEffects();
            updateAura();
            return;
        }

        super.update(); // shared path: setAction, knockback, collision, movement, animation,
        // status effects
    }

    /** Evaluates the complete assassin pair condition for Monster. */
    boolean completeAssassinPair(Player player) {
        boolean critical = assassinPairs.remove(player);
        if (!critical) assassinPairs.add(player);
        comboStacks = assassinPairs.isEmpty() ? 0 : 1;
        return critical;
    }

    /** Resolves the visible combo stacks result used by Monster. */
    int visibleComboStacks() {
        Player local = gp.localPlayer();
        return local != null && local.isAssassin() && local.canResolveWorldActions()
                ? (assassinPairs.contains(local) ? 1 : 0)
                : comboStacks;
    }

    /** Resolves the assassin pair mask result used by Monster. */
    public int assassinPairMask() {
        int mask = 0;
        for (Player player : assassinPairs) {
            if (player.playerId >= 0
                    && player.playerId < gp.players.length
                    && gp.players[player.playerId] == player) mask |= 1 << player.playerId;
        }
        return mask;
    }

    /** Restores the assassin pair for Monster. */
    public void restoreAssassinPair(Player player) {
        if (player != null && player.isAssassin()) {
            assassinPairs.add(player);
            comboStacks = 1;
        }
    }

    /** Clears the assassin pairs for Monster. */
    public void clearAssassinPairs() {
        assassinPairs.clear();
        comboStacks = 0;
    }

    /** Reports whether this component has assassin bleed for Monster. */
    public boolean hasAssassinBleed() {
        return hasStatusEffect(AssassinCombat.BLEED);
    }

    /** Synchronizes the assassin bleed for Monster. */
    public void syncAssassinBleed(boolean bleeding) {
        if (bleeding && !assassinBleedReplica && !dying) AssassinCombat.bleedCue(this, false);
        assassinBleedReplica = bleeding;
    }

    /** Synchronizes the ranger pin for Monster. */
    public void syncRangerPin(boolean pinned) {
        if (pinned && !rangerPinnedReplica && !dying) RangerCombat.pinParticles(this);
        rangerPinnedReplica = pinned;
    }

    private Player challenger;
    private long challengeUntil;
    private boolean challengeReplica;

    /** Performs the challenge operation for Monster. */
    void challenge(Player source, long until) {
        challenger = source;
        challengeUntil = until;
    }

    /** Reports whether challenged for Monster. */
    public boolean isChallenged() {
        return PaladinCombat.living(challenger)
                && challenger.inWell == gp.quests.inDungeon()
                && challenger.playerId >= 0
                && challenger.playerId < gp.players.length
                && gp.players[challenger.playerId] == challenger
                && gp.currentTick < challengeUntil;
    }

    /** Synchronizes the challenge mark for Monster. */
    public void syncChallengeMark(boolean active) {
        challengeReplica = active;
    }

    private boolean berserkerSunderReplica;

    /** Reports whether this component has berserker sunder for Monster. */
    public boolean hasBerserkerSunder() {
        return hasStatusEffect(BerserkerCombat.SUNDERED);
    }

    /** Synchronizes the berserker sunder for Monster. */
    public void syncBerserkerSunder(boolean active) {
        berserkerSunderReplica = active;
    }

    /** Renders this component into the supplied Java2D graphics context. */
    @Override
    public void draw(Graphics2D g) {
        if (!dying && (rangerPinnedReplica || hasStatusEffect("rangerSlow"))) {
            Player camera = gp.localPlayer();
            int x = worldX - camera.worldX + camera.screenX + solidArea.x;
            int y = sortY() - camera.worldY + camera.screenY - 10;
            Color color = g.getColor();
            Stroke stroke = g.getStroke();
            var ring = new Arc2D.Float(x - 5, y, solidArea.width + 10, 17, 195, 150, Arc2D.OPEN);
            g.setColor(new Color(37, 56, 37, 225));
            g.setStroke(new BasicStroke(5));
            g.draw(ring);
            g.setColor(PIN_RING);
            g.setStroke(new BasicStroke(2.7f));
            g.draw(ring);
            g.setColor(color);
            g.setStroke(stroke);
        }
        super.draw(g);
        int stacks = getStatusEffectValue("warriorRhythm");
        if (stacks > 0) {
            Player camera = gp.localPlayer();
            if (monster.SlimeMotion.distance(camera, this) < gp.tileSize * 7) {
                int x = worldX - camera.worldX + camera.screenX,
                        y = worldY - camera.worldY + camera.screenY - 10;
                for (int i = 0; i < 5; i++) {
                    g.setColor(i < stacks ? new Color(232, 193, 129) : new Color(95, 81, 88));
                    g.fillOval(x + i * 7, y, 5, 5);
                }
            }
        }
        if (!dying && (challengeReplica || isChallenged())) {
            var marker = (Graphics2D) g.create();
            Player camera = gp.localPlayer();
            int x = worldX + (int) solidArea.getCenterX() - camera.worldX + camera.screenX;
            int y = worldY - 29 - camera.worldY + camera.screenY;
            var tip = new java.awt.geom.Path2D.Float();
            for (int i = 0; i < 2; i++) {
                tip.moveTo(x - 7, y + i * 6 - 5);
                tip.lineTo(x, y + i * 6);
                tip.lineTo(x + 7, y + i * 6 - 5);
            }
            marker.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            marker.setColor(new Color(0x4B4658));
            marker.draw(tip);
            marker.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            marker.setColor(new Color(0xF5CB87));
            marker.draw(tip);
            marker.dispose();
        }
        if (!dying && (berserkerSunderReplica || hasBerserkerSunder())) {
            var mark = (Graphics2D) g.create();
            Player camera = gp.localPlayer();
            int x = worldX + (int) solidArea.getCenterX() - camera.worldX + camera.screenX - 12;
            int y = worldY - 29 - camera.worldY + camera.screenY;
            Shape diamond = MageEffect.diamond(x, y, 7, 7);
            mark.setColor(new Color(0x533735));
            mark.setStroke(new BasicStroke(4));
            mark.draw(diamond);
            mark.fill(diamond);
            mark.setColor(new Color(0xEAA787));
            mark.setStroke(new BasicStroke(2));
            mark.draw(diamond);
            mark.drawPolyline(
                    new int[] {x + 2, x - 1, x + 1, x - 2}, new int[] {y - 5, y, y + 1, y + 5}, 4);
            mark.dispose();
        }
        if (!dying && (assassinBleedReplica || hasAssassinBleed())) {
            Player camera = gp.localPlayer();
            int x = worldX + (int) solidArea.getCenterX() - camera.worldX + camera.screenX;
            int y = worldY - 29 - camera.worldY + camera.screenY;
            var marker =
                    new Polygon(new int[] {x, x + 7, x, x - 7}, new int[] {y - 7, y, y + 7, y}, 4);
            Stroke old = g.getStroke();
            g.setStroke(new BasicStroke(4));
            g.setColor(new Color(0x533542));
            g.draw(marker);
            g.fill(marker);
            g.setStroke(new BasicStroke(2));
            g.setColor(AssassinCombat.CORAL);
            g.draw(marker);
            g.setStroke(old);
        }
    }

    /** Starts the monster attack for Monster. */
    private void startMonsterAttack() {
        attackState = true;
        attacking = true;
        animState = "attack";
        spriteNum = 1;
        spriteCounter = 0;
        attackDamageAppliedThisCycle = false;
    }

    /** Updates the monster attack for Monster. */
    private void updateMonsterAttack(Player contactedPlayer) {
        SpriteAnimation anim = getCurrentAnimation();
        int totalFrames = (anim != null) ? anim.frames.length : attackDamageEndFrame;

        spriteCounter++;
        if (spriteCounter >= monsterAttackFrameDelay) {
            spriteCounter = 0;
            spriteNum++;
            if (spriteNum > totalFrames) {
                attackState = false;
                attacking = false;
                spriteNum = 1;
                spriteCounter = 0;
                attackCooldownCounter = monsterAttackCooldown;
                animState = moving ? "walk" : "idle";
                return;
            }
        }

        if (spriteNum >= attackDamageStartFrame
                && spriteNum <= attackDamageEndFrame
                && !attackDamageAppliedThisCycle) {
            if (contactedPlayer != null && !contactedPlayer.isDead) {
                damagePlayer(contactedPlayer, attack);
            }
            attackDamageAppliedThisCycle = true;
        }
    }

    /** Updates the death animation for Monster. */
    private void updateDeathAnimation() {
        dyingCounter++;

        SpriteAnimation anim = sprites.get("death_" + direction);
        if (anim != null) {
            deathAnimFrameCounter++;
            if (deathAnimFrameCounter >= deathAnimFrameDelay) {
                deathAnimFrameCounter = 0;
                if (spriteNum < anim.frames.length) {
                    spriteNum++;
                }
            }
        }
    }

    /** Finds the nearest player for Monster. */
    protected Player findNearestPlayer() {
        if (isChallenged()) {
            Player target = challenger;
            if (isBoss()) challenger = null;
            return target;
        }
        challenger = null;
        Player nearest = null;
        int nearestDist = Integer.MAX_VALUE;
        for (Player p : gp.players) {
            if (p == null || p.isDead || p.inWell != gp.quests.inDungeon()) continue;
            int dist = Math.abs(worldX - p.worldX) + Math.abs(worldY - p.worldY);
            if (dist < nearestDist) {
                nearestDist = dist;
                nearest = p;
            }
        }
        return nearest;
    }

    /** Reports whether player in aggro range for Monster. */
    protected boolean isPlayerInAggroRange() {
        if (aggroRange <= 0) return false;
        Player target = findNearestPlayer();
        if (target == null) return false;

        int xDistance = Math.abs(worldX - target.worldX);
        int yDistance = Math.abs(worldY - target.worldY);
        int tileDistance = Math.max(xDistance, yDistance) / gp.tileSize;
        return tileDistance < aggroRange;
    }

    /** Performs the chase player operation for Monster. */
    protected void chasePlayer() {
        Player target = findNearestPlayer();
        if (target == null) return;

        pathfinder.chase(this, target);
    }
}
