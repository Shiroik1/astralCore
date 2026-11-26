package world;

import building.BuildingLayout.Cell;
import entity.Entity;
import entity.Monster;
import entity.Player;
import entity.VillageGuard;
import main.Gamepanel;
import monster.SlimeMotion;
import world.generation.SettlementInstance;
import world.generation.VillageLayout;
import world.spatial.SpatialIndex;

import java.awt.*;
import java.util.*;
import java.util.List;

/** Owns one persistent guard roster. Village geometry stays owned by the world plan. */
public final class VillageDefense {
    public static final class GuardData {
        public String id, settlement, role;
        public int dutyCol, dutyRow, x, y, hp, replacementDay;
        public long recoveryDelay;
        public int[] patrol;
    }

    private final Gamepanel gp;
    private final GuardConfig config = GuardConfig.load();
    private final List<VillageGuard> guards = new ArrayList<>();
    private final List<VillageGuard> active = new ArrayList<>();
    private final SpatialIndex<Monster> threats;
    private long nextIndex;
    private final Map<String, Long> spawnRejections = new HashMap<>();
    private int rejectedCol, rejectedRow;
    private long rejectedUntil;

    public VillageDefense(Gamepanel gp) {
        this.gp = gp;
        threats = new SpatialIndex<>(gp.tileSize * 4);
    }

    public SettlementInstance containing(int col, int row) {
        return gp.generatedWorld == null || gp.arena.training || gp.quests.inDungeon()
                ? null : gp.generatedWorld.villageProtection().containing(col, row);
    }

    public boolean hasGuards(String settlement) {
        return guards.stream().anyMatch(guard -> guard.settlement.id().equals(settlement));
    }

    public SettlementInstance containing(Entity e) {
        return containing(Math.floorDiv(SlimeMotion.centerX(e), gp.tileSize),
                Math.floorDiv(SlimeMotion.centerY(e), gp.tileSize));
    }

    public boolean allowOrdinarySpawn(int col, int row) {
        var site = containing(col, row);
        if (site == null) return true;
        spawnRejections.merge(site.id(), 1L, Long::sum);
        rejectedCol = col;
        rejectedRow = row;
        rejectedUntil = gp.currentTick + 120;
        return false;
    }

    public boolean mayPursue(Monster enemy, Entity target) {
        if (target == null || gp.generatedWorld == null || !gp.generatedWorld.hasVillages()) return target != null;
        if (target instanceof VillageGuard guard) return guard.canRetaliateAgainst(enemy);
        var village = containing(target);
        if (village == null) return true;
        var gate = village.entrance();
        int ts = gp.tileSize;
        return Math.hypot(SlimeMotion.centerX(target) - (gate.col() * ts + ts / 2),
                        SlimeMotion.centerY(target) - (gate.row() * ts + ts / 2)) <= config.dutyTiles() * ts;
    }

    public boolean mayWanderAt(Entity actor, int x, int y) {
        return containing(Math.floorDiv(x + actor.solidArea.x + actor.solidArea.width / 2, gp.tileSize),
                Math.floorDiv(y + actor.solidArea.y + actor.solidArea.height / 2, gp.tileSize)) == null;
    }

    /** Prefer the gate and use a nearby breach if the player has removed a palisade. */
    public Cell exit(SettlementInstance site, Monster m) {
        var entrance = site.entrance();
        var f = entrance.facing();
        Cell gate = new Cell(entrance.col(), entrance.row());
        if (usableOpening(m, gate, f)) return gate.offset(f.dx, f.dy);
        var plan = gp.generatedWorld.village(site.id());
        if (plan != null) {
            Cell head = plan.gate();
            Cell tail = head.offset(plan.verticalGate() ? 0 : 1, plan.verticalGate() ? 1 : 0);
            for (Cell half : List.of(head, tail))
                if (usableOpening(m, half, f)) return half.offset(f.dx, f.dy);
        }
        // Look for a physically clear crossing near the enemy rather than targeting distant walls.
        var b = site.footprint();
        Cell best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var facing : SettlementInstance.Facing.values()) {
            boolean vertical = facing.dx != 0;
            int span = vertical ? b.height() : b.width();
            for (int offset = 1; offset < span - 1; offset++) {
                int x = vertical ? (facing.dx < 0 ? b.col() : b.right() - 1) : b.col() + offset;
                int y = vertical ? b.row() + offset : (facing.dy < 0 ? b.row() : b.bottom() - 1);
                double d = Math.hypot(x * gp.tileSize - m.worldX, y * gp.tileSize - m.worldY);
                if (d >= distance || d > gp.tileSize * 16) continue;
                Cell candidate = new Cell(x, y);
                if (usableOpening(m, candidate, facing)) {
                    distance = d;
                    best = candidate.offset(facing.dx, facing.dy);
                }
            }
        }
        return best != null ? best : new Cell(entrance.connectionCol(), entrance.connectionRow());
    }

    private boolean usableOpening(Monster m, Cell cell, SettlementInstance.Facing facing) {
        int ts = gp.tileSize;
        int x = cell.col() * ts + ts / 2 - m.solidArea.x - m.solidArea.width / 2;
        int y = cell.row() * ts + ts / 2 - m.solidArea.y - m.solidArea.height / 2;
        return SlimeMotion.clear(gp, SlimeMotion.body(m, x, y))
                && SlimeMotion.clear(gp, SlimeMotion.body(m, x + facing.dx * ts, y + facing.dy * ts));
    }

    public void install() {
        guards.clear();
        active.clear();
        threats.clear();
        nextIndex = 0;
        spawnRejections.clear();
        rejectedUntil = -1;
        if (gp.generatedWorld == null || gp.arena.training) return;
        for (var village : gp.generatedWorld.villages()) {
            var site = gp.generatedWorld.settlements().getSettlementById(village.settlementId());
            var gate = site.entrance();
            var f = gate.facing();
            var apron = new Cell(gate.col() - f.dx, gate.row() - f.dy);
            var used = new HashSet<Cell>();
            village.anchors().forEach(anchor -> used.add(anchor.cell()));
            for (int i = 0; i < config.entranceGuards(); i++) {
                var options = new ArrayList<Cell>();
                int side = i % 2 == 0 ? -1 : 1;
                for (int along = 1; along <= 3; along++)
                    for (int offset : new int[] {side * 2, side * 3, -side * 2, -side * 3, side, -side})
                        options.add(apron.offset(-f.dx * along + f.dy * offset, -f.dy * along + f.dx * offset));
                assign(site, used, options, VillageGuard.Role.ENTRANCE, i, List.of(), village);
            }
            if (config.patrolGuards() > 0) {
                var plaza = village.plaza();
                var center = new Cell(plaza.col() + plaza.width() / 2, plaza.row() + plaza.height() / 2);
                var road = village.roads().stream().filter(c -> inInterior(site, c.col(), c.row())).toList();
                var points = new ArrayList<Cell>();
                optionsAt(center, points);
                var route = new ArrayList<Cell>();
                for (Cell near : List.of(center.offset(-2, 0), center.offset(0, 2), apron.offset(-f.dx * 4, -f.dy * 4))) {
                    road.stream().filter(c -> !used.contains(c) && clearDuty(site, c))
                            .min(Comparator.comparingInt(c -> distance(c, near))).ifPresent(c -> {
                                if (!route.contains(c)) route.add(c);
                            });
                }
                points.addAll(route);
                assign(site, used, points, VillageGuard.Role.PATROL, 0, route, village);
            }
        }
        if (!guards.isEmpty() && !gp.isNetworked) VillageGuard.prepareSprites();
    }

    private static void optionsAt(Cell center, List<Cell> options) {
        options.add(center.offset(2, 0));
        options.add(center.offset(-2, 0));
        options.add(center.offset(0, 2));
        options.add(center.offset(0, -2));
    }

    private static int distance(Cell a, Cell b) {
        return Math.abs(a.col() - b.col()) + Math.abs(a.row() - b.row());
    }

    private void assign(SettlementInstance site, Set<Cell> used, List<Cell> options, VillageGuard.Role role,
                        int index, List<Cell> patrol, VillageLayout village) {
        var roads = new HashSet<>(village.roads());
        for (Cell cell : options) {
            if (used.contains(cell) || !clearDuty(site, cell)
                    || role == VillageGuard.Role.ENTRANCE && !linkedToRoad(cell, roads, village)) continue;
            var localPatrol = patrol.stream().filter(point -> distance(point, cell) <= config.dutyTiles()).toList();
            var guard = new VillageGuard(gp, id(site.id(), role, index), site, role, cell, localPatrol, config);
            guards.add(guard);
            used.add(cell);
            return;
        }
        if (Boolean.getBoolean("astral.dev"))
            main.Log.warn("[VILLAGES] No clear " + role + " guard duty position at " + site.id());
    }

    private boolean linkedToRoad(Cell cell, Set<Cell> roads, VillageLayout village) {
        if (roads.contains(cell) || village.plaza().contains(cell.col(), cell.row())) return true;
        int ts = gp.tileSize;
        for (int d = 0; d < 4; d++) {
            Cell near = cell.offset(building.BuildingLayout.DC[d], building.BuildingLayout.DR[d]);
            if (!roads.contains(near)) continue;
            if (SlimeMotion.sight(gp, cell.col() * ts + ts / 2, cell.row() * ts + ts / 2,
                    near.col() * ts + ts / 2, near.row() * ts + ts / 2)) return true;
        }
        return false;
    }

    private static String id(String site, VillageGuard.Role role, int index) {
        return site + "_guard_" + role.name().toLowerCase(Locale.ROOT) + "_" + index;
    }

    private static boolean inInterior(SettlementInstance site, int x, int y) {
        var b = site.footprint();
        return x > b.col() && y > b.row() && x < b.right() - 1 && y < b.bottom() - 1;
    }

    private boolean clearDuty(SettlementInstance site, Cell cell) {
        if (!inInterior(site, cell.col(), cell.row()) || !gp.generatedWorld.lowland(cell.col(), cell.row())
                || gp.buildings.coversGround(cell.col(), cell.row())) return false;
        int ts = gp.tileSize;
        return SlimeMotion.clear(gp, new Rectangle(cell.col() * ts + 9, cell.row() * ts + 9, 30, 30));
    }

    public boolean validGuardPosition(VillageGuard guard, int x, int y) {
        int ts = gp.tileSize;
        var b = guard.settlement.footprint().expand(config.exteriorTiles());
        return b.contains(Math.floorDiv(x + ts / 2, ts), Math.floorDiv(y + ts / 2, ts))
                && SlimeMotion.clear(gp, SlimeMotion.body(guard, x, y));
    }

    public boolean dutyIsFree(VillageGuard guard) {
        int x = guard.duty.col() * gp.tileSize, y = guard.duty.row() * gp.tileSize;
        var body = SlimeMotion.body(guard, x, y);
        if (!validGuardPosition(guard, x, y) || blocksGuardMovement(guard, body)) return false;
        for (var enemy : gp.monster)
            if (enemy != null && enemy.alive && !enemy.dying
                    && body.intersects(SlimeMotion.body(enemy, enemy.worldX, enemy.worldY))) return false;
        return true;
    }

    public boolean blocksGuardMovement(Entity mover, Rectangle body) {
        if (!(mover instanceof VillageGuard)) return false;
        for (var p : gp.players)
            if (SlimeMotion.activePlayer(gp, p) && body.intersects(SlimeMotion.body(p, p.worldX, p.worldY))) return true;
        for (var other : active)
            if (other != mover && other.living()
                    && body.intersects(SlimeMotion.body(other, other.worldX, other.worldY))) return true;
        return false;
    }

    public boolean guardOccupies(Shape area) {
        for (var guard : active)
            if (guard.living()
                    && area.intersects(SlimeMotion.body(guard, guard.worldX, guard.worldY))) return true;
        return false;
    }

    public boolean active(VillageGuard guard) {
        return !gp.isNetworked && !gp.quests.inDungeon() && gp.chunks.activeAt(guard.worldX, guard.worldY);
    }

    public void update() {
        active.clear();
        if (gp.isNetworked || gp.quests.inDungeon() || gp.arena.training || guards.isEmpty()) return;
        for (VillageGuard guard : guards)
            if (active(guard) || gp.chunks.activeAt(guard.duty.col() * gp.tileSize, guard.duty.row() * gp.tileSize))
                active.add(guard);
        if (active.isEmpty()) return;
        refreshThreats();
        for (VillageGuard guard : active) guard.tickDuty();
    }

    private void refreshThreats() {
        if (gp.currentTick < nextIndex) return;
        nextIndex = gp.currentTick + 12;
        threats.clear();
        for (Monster m : gp.monster)
            if (m != null && m.alive && !m.dying && m.HP > 0
                    && gp.chunks.activeAt(m.worldX, m.worldY))
                threats.add(m, SlimeMotion.body(m, m.worldX, m.worldY));
    }

    public Monster civilianThreat(entity.VillageResident resident, int tiles) {
        return nearbyThreat(resident, tiles);
    }

    public void worldTimeAdvanced(DayCycle.Advance advance) {
        for (var guard : guards) guard.worldTimeAdvanced(advance.skippedTicks());
    }

    public Monster nearbyThreat(Entity resident, int tiles) {
        if (gp.isNetworked || gp.quests.inDungeon()) return null;
        refreshThreats();
        int radius = tiles * gp.tileSize;
        Monster closest = null;
        double distance = radius;
        for (var enemy : threats.query(new Rectangle(resident.worldX - radius, resident.worldY - radius,
                radius * 2 + gp.tileSize, radius * 2 + gp.tileSize))) {
            if (!enemy.alive || enemy.dying || enemy.HP <= 0) continue;
            double d = SlimeMotion.distance(resident, enemy);
            if (d < distance && SlimeMotion.sight(gp, resident, enemy)) {
                closest = enemy;
                distance = d;
            }
        }
        return closest;
    }

    public Monster selectThreat(VillageGuard guard, Monster current) {
        int ts = gp.tileSize, radius = config.detectionTiles() * ts;
        Monster chosen = current;
        int priority = current == null ? 0 : priority(guard, current);
        double best = current == null ? Double.POSITIVE_INFINITY : SlimeMotion.distance(guard, current);
        for (Monster enemy : threats.query(new Rectangle(guard.worldX - radius, guard.worldY - radius,
                radius * 2 + ts, radius * 2 + ts))) {
            if (!enemy.alive || enemy.dying || enemy.HP <= 0 || !enemy.supportsVillageDefense()
                    || !guard.inLeash(enemy)) continue;
            double d = SlimeMotion.distance(guard, enemy);
            if (d > radius) continue;
            int score = priority(guard, enemy);
            if (score >= priority && (score > priority || d + ts < best)
                    && (containing(enemy) == guard.settlement || SlimeMotion.sight(gp, guard, enemy))) {
                chosen = enemy;
                priority = score;
                best = d;
            }
        }
        return chosen;
    }

    private int priority(VillageGuard guard, Monster enemy) {
        if (enemy.retaliatingAgainst(guard)) return 5;
        if (containing(enemy) == guard.settlement) return 4;
        var entrance = guard.settlement.entrance();
        int ts = gp.tileSize;
        if (Math.hypot(entrance.col() * ts - enemy.worldX, entrance.row() * ts - enemy.worldY) <= ts * 4) {
            for (Player p : gp.players)
                if (SlimeMotion.activePlayer(gp, p) && SlimeMotion.distance(enemy, p) <= ts * 2)
                    return 3;
            return 2;
        }
        return 1;
    }

    public void addDrawLayers(List<Entity> layers) {
        if (gp.isNetworked || gp.quests.inDungeon()) return;
        var view = gp.chunks.camera(2);
        for (var guard : active)
            if (guard.living() && view.contains(guard.worldX, guard.worldY)) layers.add(guard);
    }

    public GuardData[] snapshot() {
        return guards.stream().map(g -> {
            var d = new GuardData();
            d.id = g.id; d.settlement = g.settlement.id(); d.role = g.role.name();
            d.dutyCol = g.duty.col(); d.dutyRow = g.duty.row();
            d.x = g.worldX; d.y = g.worldY; d.hp = g.HP; d.replacementDay = g.replacementDay;
            d.recoveryDelay = g.recoveryDelay();
            d.patrol = g.patrol.stream().flatMapToInt(c -> java.util.stream.IntStream.of(c.col(), c.row())).toArray();
            return d;
        }).toArray(GuardData[]::new);
    }

    public void restore(GuardData[] data, Boolean protection) {
        if (gp.generatedWorld == null) return;
        if (protection != null) gp.generatedWorld.villageProtection().enabled(protection);
        if (data == null) return; // A Phase 2 character adopts its same layout and new default roster.
        if (data.length > 192) return;
        var restored = new LinkedHashMap<String, VillageGuard>();
        for (var d : data) {
            if (d == null || d.id == null || d.role == null || d.settlement == null
                    || gp.generatedWorld.village(d.settlement) == null) continue;
            var site = gp.generatedWorld.settlements().getSettlementById(d.settlement);
            var duty = new Cell(d.dutyCol, d.dutyRow);
            if (!inInterior(site, duty.col(), duty.row())) continue;
            VillageGuard.Role role;
            try { role = VillageGuard.Role.valueOf(d.role); }
            catch (IllegalArgumentException invalid) { continue; }
            if (!d.id.equals(id(site.id(), role, 0))
                    && !(role == VillageGuard.Role.ENTRANCE && d.id.equals(id(site.id(), role, 1)))) continue;
            var route = new ArrayList<Cell>();
            if (d.patrol != null && d.patrol.length <= 12 && d.patrol.length % 2 == 0)
                for (int i = 0; i < d.patrol.length; i += 2)
                    if (inInterior(site, d.patrol[i], d.patrol[i + 1]))
                        route.add(new Cell(d.patrol[i], d.patrol[i + 1]));
            var guard = new VillageGuard(gp, d.id, site, role, duty, route, config);
            if (!validGuardPosition(guard, d.x, d.y) && !clearDuty(site, duty))
                guards.stream().filter(candidate -> candidate.id.equals(d.id)).findFirst().ifPresent(
                        replacement -> {
                            replacement.restore(replacement.worldX, replacement.worldY,
                                    d.hp, d.replacementDay, d.recoveryDelay);
                            restored.putIfAbsent(d.id, replacement);
                        });
            else {
                guard.restore(d.x, d.y, d.hp, d.replacementDay, d.recoveryDelay);
                restored.putIfAbsent(d.id, guard);
            }
        }
        guards.clear();
        guards.addAll(restored.values());
    }

    public void drawDebug(Graphics2D g, int cameraX, int cameraY, java.util.List<SettlementInstance> visible) {
        int ts = gp.tileSize;
        for (var site : visible) {
            var b = site.footprint();
            if (containing(b.col() + 1, b.row() + 1) == site) {
                g.setColor(new Color(84, 221, 131, 160));
                g.drawRect((b.col() + 1) * ts - cameraX, (b.row() + 1) * ts - cameraY,
                        (b.width() - 2) * ts, (b.height() - 2) * ts);
            }
        }
        for (var guard : guards) {
            if (!visible.contains(guard.settlement)) continue;
            int x = guard.duty.col() * ts + ts / 2 - cameraX, y = guard.duty.row() * ts + ts / 2 - cameraY;
            g.setColor(new Color(112, 172, 255));
            g.fillOval(x - 5, y - 5, 10, 10);
            int lastX = x, lastY = y;
            for (var p : guard.patrol) {
                int px = p.col() * ts + ts / 2 - cameraX, py = p.row() * ts + ts / 2 - cameraY;
                g.drawLine(lastX, lastY, px, py);
                lastX = px; lastY = py;
            }
            int gx = SlimeMotion.centerX(guard) - cameraX, gy = SlimeMotion.centerY(guard) - cameraY;
            int radius = config.detectionTiles() * ts;
            g.setColor(new Color(245, 216, 78, 110));
            g.drawOval(gx - radius, gy - radius, radius * 2, radius * 2);
            g.setColor(new Color(255, 160, 68, 125));
            int leash = config.dutyTiles() * ts;
            g.drawOval(x - leash, y - leash, leash * 2, leash * 2);
            g.setColor(Color.WHITE);
            g.drawString(guard.id + " " + guard.state + " " + guard.HP + "/" + guard.maxHP, gx + 10, gy);
            if (guard.target != null) {
                g.setColor(Color.RED);
                g.drawLine(gx, gy, SlimeMotion.centerX(guard.target) - cameraX,
                        SlimeMotion.centerY(guard.target) - cameraY);
            }
        }
        if (rejectedUntil >= gp.currentTick) {
            g.setColor(Color.RED);
            g.drawRect(rejectedCol * ts - cameraX, rejectedRow * ts - cameraY, ts, ts);
        }
    }

    public String diagnostic(SettlementInstance site) {
        int count = 0, awake = 0, defeated = 0, hostile = 0;
        for (var guard : guards) if (guard.settlement == site) {
            count++;
            if (!guard.living()) defeated++;
            else if (active.contains(guard)) awake++;
        }
        for (var m : gp.monster) if (m != null && m.alive && !m.dying && containing(m) == site) hostile++;
        var b = site.footprint();
        boolean protectedVillage = containing(b.col() + 1, b.row() + 1) == site;
        return (protectedVillage ? "Protection active" : "Protection inactive") + " · Guards "
                + count + " (" + awake + " active, " + defeated + " defeated), " + hostile + " hostile inside, "
                + spawnRejections.getOrDefault(site.id(), 0L) + " village spawn rejects";
    }
}
