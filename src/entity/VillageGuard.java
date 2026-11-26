package entity;

import ai.Pathfinder;
import building.BuildingLayout.Cell;
import main.Gamepanel;
import monster.SlimeMotion;
import world.GuardConfig;
import world.generation.SettlementInstance;

import java.awt.Graphics2D;
import java.awt.Point;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class VillageGuard extends Entity {
    public enum Role { ENTRANCE, PATROL }
    public enum State { ON_DUTY, PATROLLING, PURSUING, ATTACKING, RETURNING, RECOVERING, DEFEATED }

    public final String id;
    public final SettlementInstance settlement;
    public final Role role;
    public final Cell duty;
    public final List<Cell> patrol;
    private final GuardConfig config;
    private final Pathfinder route;
    public Monster target;
    public State state = State.ON_DUTY;
    public int replacementDay;
    private long scanAt, readyAt, strikeAt, healAt, lastActive;
    private int patrolIndex, immobile, retryReturn;
    private long planAt;
    private Point waypoint;
    private double healing;
    private boolean returning;
    private static Map<String, SpriteAnimation> frames = Map.of();
    private static boolean spritePixelMode;

    public VillageGuard(Gamepanel gp, String id, SettlementInstance settlement, Role role, Cell duty,
                        List<Cell> patrol, GuardConfig config) {
        super(gp);
        this.id = id;
        this.settlement = settlement;
        this.role = role;
        this.duty = duty;
        this.patrol = List.copyOf(patrol);
        this.config = config;
        route = new Pathfinder(gp);
        type = type_npc;
        npcId = id;
        name = "Village Guard";
        solidArea.setBounds(9, 9, 30, 30);
        attackArea.setSize(50, gp.tileSize);
        maxHP = HP = config.maxHp();
        attack = config.attack();
        defense = config.defense();
        placeAt(duty);
        scanAt = gp.currentTick + Math.floorMod(id.hashCode(), config.scanTicks());
    }

    public boolean living() { return state != State.DEFEATED && HP > 0; }
    public long recoveryDelay() { return Math.max(0, healAt - gp.currentTick); }

    public void restore(int x, int y, int health, int day, long recoveryDelay) {
        HP = Math.clamp(health, 0, maxHP);
        state = HP == 0 ? State.DEFEATED : State.ON_DUTY;
        replacementDay = day;
        healAt = gp.currentTick + Math.clamp(recoveryDelay, 0, config.recoveryDelay());
        if (gp.villageDefense.validGuardPosition(this, x, y)) {
            worldX = x;
            worldY = y;
        }
    }

    private void placeAt(Cell cell) {
        worldX = cell.col() * gp.tileSize;
        worldY = cell.row() * gp.tileSize;
    }

    public boolean canRetaliateAgainst(Monster enemy) {
        return living() && gp.villageDefense.active(this) && inLeash(enemy);
    }

    public boolean inLeash(Entity entity) {
        int ts = gp.tileSize;
        var b = settlement.footprint();
        int col = Math.floorDiv(SlimeMotion.centerX(entity), ts), row = Math.floorDiv(SlimeMotion.centerY(entity), ts);
        int dx = Math.max(0, Math.max(b.col() - col, col - (b.right() - 1)));
        int dy = Math.max(0, Math.max(b.row() - row, row - (b.bottom() - 1)));
        return dx * dx + dy * dy <= config.exteriorTiles() * config.exteriorTiles()
                && Math.hypot(entity.worldX - duty.col() * ts, entity.worldY - duty.row() * ts)
                <= config.dutyTiles() * ts;
    }

    public void receiveHostileHit(Monster source, int raw) {
        if (!living() || invincible || !source.alive || source.dying || source.HP <= 0
                || !SlimeMotion.sight(gp, source, this)) return;
        int amount = Math.max(1, raw - defense);
        HP = Math.max(0, HP - amount);
        invincible = flashing = true;
        invincibleCounter = flashCounter = 0;
        healAt = gp.currentTick + config.recoveryDelay();
        Particle.impact(this, source.direction, null);
        if (HP == 0) {
            target = null;
            state = State.DEFEATED;
            moving = attacking = false;
            replacementDay = gp.lighting.cycle.day() + config.replacementDays();
        } else if (source.supportsVillageDefense() && inLeash(source)) {
            target = source;
            returning = false;
        }
    }

    public void worldTimeAdvanced(long elapsed) {
        if (!living() || target != null || returning || HP >= maxHP) return;
        long remaining = recoveryDelay();
        healAt -= Math.min(elapsed, remaining);
        long recovery = Math.max(0, elapsed - remaining);
        healing += maxHP * config.recoveryPerSecond() * recovery / 60.0;
        int amount = (int) healing;
        HP = Math.min(maxHP, HP + amount);
        healing = HP == maxHP ? 0 : healing - amount;
    }

    public void tickDuty() {
        long tick = gp.currentTick;
        if (!living()) {
            if (gp.lighting.cycle.day() >= replacementDay && gp.villageDefense.dutyIsFree(this)) {
                placeAt(duty);
                HP = maxHP;
                replacementDay = 0;
                invincible = flashing = false;
                state = State.ON_DUTY;
            } else return;
        }
        if (lastActive != 0 && tick - lastActive > 2) {
            target = null;
            returning = true;
            if (!gp.villageDefense.validGuardPosition(this, worldX, worldY)
                    && gp.villageDefense.dutyIsFree(this)) placeAt(duty);
        }
        long elapsed = lastActive == 0 ? 1 : Math.max(1, tick - lastActive);
        lastActive = tick;
        if (invincible && ++invincibleCounter >= 20) invincible = false;
        if (flashing && ++flashCounter >= flashDuration) flashing = false;
        moving = false;
        var old = target;
        if (!validTarget(target) || !inLeash(this)) target = null;
        if (old != null && target == null) returning = true;
        if (tick >= scanAt && tick >= readyAt && !returning) {
            scanAt = tick + config.scanTicks();
            target = gp.villageDefense.selectThreat(this, target);
        }

        if (state == State.ATTACKING && tick < readyAt) {
            if (tick == strikeAt && validTarget(target) && inAttackRange(target, direction))
                target.receiveGuardHit(this, attack, config.playerDamageFraction());
            return;
        }
        attacking = false;
        if (target != null) {
            healAt = tick + config.recoveryDelay();
            String bearing = SlimeMotion.facing(SlimeMotion.centerX(target) - SlimeMotion.centerX(this),
                    SlimeMotion.centerY(target) - SlimeMotion.centerY(this));
            if (tick >= readyAt && inAttackRange(target, bearing)) {
                state = State.ATTACKING;
                attacking = true;
                animState = "basic_sword";
                direction = bearing;
                strikeAt = tick + 17;
                readyAt = tick + config.attackInterval();
                swingStart = tick;
            } else {
                state = State.PURSUING;
                if (!walkTo(target.worldX, target.worldY) && ++immobile >= 90) {
                    target = null;
                    returning = true;
                    immobile = 0;
                    scanAt = tick + config.scanTicks() * 2L;
                }
            }
        } else {
            Cell goal = role == Role.PATROL && !returning && !patrol.isEmpty() ? patrol.get(patrolIndex) : duty;
            boolean arrived = Math.abs(worldX - goal.col() * gp.tileSize) <= 2
                    && Math.abs(worldY - goal.row() * gp.tileSize) <= 2;
            state = returning ? State.RETURNING : role == Role.PATROL ? State.PATROLLING : State.ON_DUTY;
            if (arrived) {
                returning = false;
                if (role == Role.PATROL && !patrol.isEmpty() && tick >= pauseUntil) {
                    patrolIndex = (patrolIndex + 1) % patrol.size();
                    pauseUntil = tick + 36;
                }
            } else if (tick >= pauseUntil) {
                if (!walkTo(goal.col() * gp.tileSize, goal.row() * gp.tileSize) && ++retryReturn >= 90) {
                    retryReturn = 0;
                    pauseUntil = tick + config.scanTicks();
                    if (role == Role.PATROL && !returning && !patrol.isEmpty())
                        patrolIndex = (patrolIndex + 1) % patrol.size();
                }
            }
            if (tick >= healAt && HP < maxHP && !returning) {
                state = State.RECOVERING;
                healing += maxHP * config.recoveryPerSecond() * Math.min(elapsed, tick - healAt + 1) / 60.0;
                int recover = (int) healing;
                if (recover > 0) {
                    HP = Math.min(maxHP, HP + recover);
                    healing -= recover;
                }
            }
        }
        if (!attacking) {
            animState = moving ? "run" : "idle";
            updateAnimation();
        }
    }

    private long pauseUntil, swingStart;

    private boolean validTarget(Monster m) {
        return m != null && m.alive && !m.dying && m.HP > 0 && m.supportsVillageDefense()
                && inLeash(m) && gp.chunks.activeAt(m.worldX, m.worldY);
    }

    private boolean inAttackRange(Monster m, String facing) {
        return SlimeMotion.distance(this, m) <= gp.tileSize * 1.15
                && CombatHit.meleeBounds(this, facing).intersects(SlimeMotion.body(m, m.worldX, m.worldY))
                && SlimeMotion.sight(gp, this, m);
    }

    private boolean walkTo(int x, int y) {
        int stride = config.moveSpeed();
        if (gp.currentTick >= planAt || waypoint == null
                || waypoint.x == worldX && waypoint.y == worldY) {
            speed = stride;
            route.toward(this, x, y);
            waypoint = speed > 0 ? route.waypoint() : null;
            planAt = gp.currentTick + 5;
        }
        if (waypoint == null) return false;
        int oldX = worldX, oldY = worldY;
        int dx = waypoint.x - worldX, dy = waypoint.y - worldY;
        direction = SlimeMotion.facing(dx, dy);
        int max = Math.max(stride, Math.max(Math.abs(dx), Math.abs(dy)));
        SlimeMotion.move(gp, this, worldX + Math.round(dx * (float) stride / max),
                worldY + Math.round(dy * (float) stride / max), true);
        moving = oldX != worldX || oldY != worldY;
        if (moving) immobile = retryReturn = 0;
        return moving;
    }

    public static void prepareSprites() {
        if (frames.isEmpty() || spritePixelMode != CharacterSprites.pixelMode) {
            var look = new art.CharacterArt.Look();
            look.weapon = art.WeaponArt.Kind.SWORD;
            look.outfit = art.CharacterOutfit.themed(art.CharacterOutfit.Theme.ARMOR, false);
            var shared = new HashMap<String, SpriteAnimation>();
            CharacterSprites.buildVillageGuard(shared, look);
            frames = shared;
            spritePixelMode = CharacterSprites.pixelMode;
        }
    }

    @Override public void draw(Graphics2D g) {
        prepareSprites();
        sprites = frames;
        if (attacking) spriteNum = Math.clamp((int) ((gp.currentTick - swingStart) * 40 / 30) + 1, 1, 41);
        else if (getCurrentAnimation() != null) spriteNum = Math.clamp(spriteNum, 1, getCurrentAnimation().frames.length);
        super.draw(g);
    }

    @Override protected float spriteFootFraction() { return CharacterSprites.FOOT_FRAC; }
}
