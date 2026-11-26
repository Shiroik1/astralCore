package world.generation;

import art.Terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;

import static world.generation.SettlementInstance.*;

/** Runs once per finite world, before cliff formations and object placement. */
final class SettlementPlanner {
    private static final long SETTLEMENT_SALT = 0x8D4817C649215DB3L;
    private record Candidate(
            Bounds footprint, Bounds buffer, Entrance entrance, Entrance starterEntrance,
            double score, double starterScore, boolean preferred) {}

    private final GeneratedWorld world;
    private final HeightMap heights;
    private final SettlementConfig config;
    private final Bounds nest, nestApproachExclusion;
    private final int[] parent, distance;
    private final int[][] blocked, grass, forest;
    private int evaluated, terrainRejected, landmarkRejected, entranceRejected, spacingRejected;

    static void prepare(GeneratedWorld world, WorldPalette palette, int tileSize,
                        SettlementConfig config, List<SettlementInstance> saved) {
        if (saved != null && saved.isEmpty()) {
            world.settlements(new SettlementManager(saved, "Saved world has no villages"));
            return;
        }
        if (saved == null && !config.enabled()) {
            world.settlements(new SettlementManager(List.of(), "Village generation disabled"));
            return;
        }
        long start = System.nanoTime();
        if (saved == null && tooSmall(world, config)) {
            world.settlements(report(world, List.of(), "World is too small for a starter village"));
            return;
        }
        var planner = new SettlementPlanner(world, palette, tileSize, config);
        List<SettlementInstance> plans = saved == null ? planner.select() : List.copyOf(saved);
        if (plans.size() > SettlementConfig.MAX_VILLAGES)
            throw new IllegalArgumentException("Too many saved villages");
        planner.reserve(plans);
        String diagnostic = String.format(Locale.ROOT,
                "%s, villages=%d, candidates=%d, rejected[terrain=%d landmark=%d entrance=%d spacing=%d], %.1f ms",
                saved != null ? "Restored saved villages" : plans.isEmpty()
                        ? "No valid starter village site within the search budget"
                        : "Planned villages", plans.size(), planner.evaluated, planner.terrainRejected,
                planner.landmarkRejected, planner.entranceRejected, planner.spacingRejected,
                (System.nanoTime() - start) / 1_000_000.0);
        world.settlements(report(world, plans, diagnostic));
    }

    private static boolean tooSmall(GeneratedWorld world, SettlementConfig config) {
        int margin = 2 * config.buffer() + 2;
        int width = config.compactFallback() ? SettlementConfig.COMPACT_SIZE : config.width();
        int height = config.compactFallback() ? SettlementConfig.COMPACT_SIZE : config.height();
        return world.config.width() < width + margin || world.config.height() < height + margin;
    }

    private static SettlementManager report(GeneratedWorld world, List<SettlementInstance> plans, String diagnostic) {
        if (plans.isEmpty() || Boolean.getBoolean("astral.dev"))
            System.out.println("SETTLEMENTS seed=" + world.config.seed() + " " + diagnostic);
        return new SettlementManager(plans, diagnostic);
    }

    private SettlementPlanner(GeneratedWorld world, WorldPalette palette, int tileSize, SettlementConfig config) {
        this.world = world;
        this.config = config;
        heights = world.heights();
        var landmark = world.slimeNest();
        nest = landmark == null ? null : new Bounds(landmark.col(), landmark.row(), landmark.size(), landmark.size());
        nestApproachExclusion = nest == null ? null : nest.expand(2);
        int width = heights.width, height = heights.height;
        parent = new int[width * height];
        distance = new int[parent.length];
        Arrays.fill(parent, -1);

        // Use the existing collision footprint rules for the guaranteed starter props as well.
        var rules = new PlacementRules(world, palette, tileSize);
        for (var prop : world.starterProps())
            if (!rules.tryPlace(prop.type(), prop.col(), prop.row(), true))
                throw new IllegalStateException("Reserved starter resource could not be placed");
        findApproaches(rules);

        // Summed-area tables keep rejection and scoring independent of footprint area.
        blocked = new int[width + 1][height + 1];
        grass = new int[width + 1][height + 1];
        forest = new int[width + 1][height + 1];
        for (int x = 0; x < width; x++)
            for (int y = 0; y < height; y++) {
                boolean eligible = parent[y * width + x] >= 0 && !world.decorationReserved(x, y);
                add(blocked, x, y, eligible ? 0 : 1);
                add(grass, x, y, world.terrain(x, y) == Terrain.GRASS ? 1 : 0);
                add(forest, x, y, Math.round(world.regions().forest(x, y) * 1024));
            }
    }

    private void findApproaches(PlacementRules rules) {
        int width = heights.width, spawn = world.spawnRow * width + world.spawnCol;
        int[] queue = new int[parent.length];
        parent[spawn] = spawn;
        queue[0] = spawn;
        int end = 1;
        var directions = Facing.values();
        for (int head = 0; head < end; head++) {
            int id = queue[head], x = id % width, y = id / width;
            for (Facing facing : directions) {
                int col = x + facing.dx, row = y + facing.dy;
                if (!world.lowland(col, row) || nestApproachExclusion != null
                        && nestApproachExclusion.contains(col, row)) continue;
                int next = row * width + col;
                if (parent[next] >= 0 || !rules.clearTile(col, row)) continue;
                parent[next] = id;
                distance[next] = distance[id] + 1;
                queue[end++] = next;
            }
        }
    }

    private List<SettlementInstance> select() {
        // A GeneratedWorld currently contains one biome. Environment regions within it share a village.
        boolean large = world.generatorVersion >= VillageConfig.LARGE_VILLAGE_VERSION;
        int target = large ? 1 : Math.min(SettlementConfig.MAX_VILLAGES, Math.max(1,
                (int) Math.round((double) parent.length / config.tilesPerVillage())));
        boolean compact = config.compactFallback()
                && (config.width() != SettlementConfig.COMPACT_SIZE || config.height() != SettlementConfig.COMPACT_SIZE);
        var random = new SplittableRandom(world.config.seed() ^ SETTLEMENT_SALT);
        int primaryBudget = compact ? (config.candidateLimit() + 1) / 2 : config.candidateLimit();
        var candidates = scan(config.width(), config.height(), primaryBudget, random);
        if (large && compact && candidates.isEmpty()) {
            // Try narrower layouts before giving up the deep residential bands around the plaza.
            int[][] fallbackSizes = {{42, 50}, {40, 48}, {36, 46}, {36, 44}};
            for (int[] size : fallbackSizes) {
                if (size[0] > config.width() || size[1] > config.height()
                        || size[0] == config.width() && size[1] == config.height()) continue;
                int budget = Math.min(config.candidateLimit() - evaluated, Math.max(1, primaryBudget / 3));
                candidates = scan(size[0], size[1], budget, random);
                if (!candidates.isEmpty()) break;
            }
        }
        boolean compactUsed = candidates.isEmpty() && compact && evaluated < config.candidateLimit();
        if (compactUsed)
            candidates = scan(SettlementConfig.COMPACT_SIZE, SettlementConfig.COMPACT_SIZE,
                    config.candidateLimit() - evaluated, random);
        if (candidates.isEmpty()) return List.of();

        Comparator<Candidate> coordinates = Comparator.comparingInt((Candidate c) -> c.footprint.row())
                .thenComparingInt(c -> c.footprint.col());
        var starter = candidates.stream().min(
                Comparator.comparing(Candidate::preferred).reversed()
                        .thenComparing(Comparator.comparingDouble(Candidate::starterScore).reversed())
                        .thenComparing(coordinates)).orElseThrow();
        var selected = new ArrayList<SettlementInstance>();
        selected.add(instance(starter, true));
        if (Boolean.getBoolean("astral.dev"))
            System.out.printf(Locale.ROOT, "Starter village %s score=%.3f compact=%s distanceFallback=%s%n",
                    selected.getFirst().id(), starter.starterScore, compactUsed, !starter.preferred);
        if (target == 1) return selected;
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed().thenComparing(coordinates));
        for (var candidate : candidates) {
            if (selected.size() >= target) break;
            if (candidate == starter) continue;
            var proposed = instance(candidate, false);
            if (!farEnough(proposed, selected)) {
                spacingRejected++;
                continue;
            }
            selected.add(proposed);
            if (Boolean.getBoolean("astral.dev"))
                System.out.printf(Locale.ROOT, "Village %s score=%.3f%n", proposed.id(), candidate.score);
        }
        return selected;
    }

    private ArrayList<Candidate> scan(int width, int height, int budget, SplittableRandom random) {
        var options = new ArrayList<Candidate>();
        int margin = 1 + config.buffer();
        int cols = heights.width - width - margin * 2 + 1, rows = heights.height - height - margin * 2 + 1;
        if (cols <= 0 || rows <= 0 || budget <= 0) return options;
        int count = cols * rows, offset = random.nextInt(count);
        int step = 1 + random.nextInt(count);
        while (gcd(step, count) != 1) step--;
        for (int i = 0; i < Math.min(budget, count); i++, offset = (offset + step) % count) {
            evaluated++;
            var footprint = new Bounds(margin + offset % cols, margin + offset / cols, width, height);
            var buffer = footprint.expand(config.buffer());
            double clearance = nest == null ? Double.POSITIVE_INFINITY : footprint.separation(nest);
            if (nest != null && (clearance < config.landmarkClearance() || buffer.intersects(nest))) {
                landmarkRejected++;
                continue;
            }
            if (!available(buffer)) {
                terrainRejected++;
                continue;
            }
            Candidate candidate = evaluate(footprint, buffer, clearance);
            if (candidate == null) entranceRejected++;
            else options.add(candidate);
        }
        return options;
    }

    private Candidate evaluate(Bounds footprint, Bounds buffer, double clearance) {
        int area = footprint.width() * footprint.height();
        double open = 1 - sum(forest, footprint) / (1024.0 * area);
        double flatness = .75 + .25 * sum(grass, footprint) / area;
        double separation = unit(clearance / Math.max(1, 2.0 * config.landmarkClearance()));
        Bounds extra = buffer.expand(3);
        int left = Math.max(0, extra.col()), top = Math.max(0, extra.row());
        Bounds withinWorld = new Bounds(left, top, Math.min(heights.width, extra.right()) - left,
                Math.min(heights.height, extra.bottom()) - top);
        double space = ((double) withinWorld.width() * withinWorld.height() - sum(blocked, withinWorld))
                / (extra.width() * extra.height());

        Entrance best = null, bestStarter = null;
        double bestScore = -1, bestStarterScore = -1;
        boolean bestPreferred = false;
        int half = config.entranceWidth() / 2;
        int length = 1 + config.buffer() + config.approachBeyondBuffer();
        for (Facing facing : Facing.values()) {
            boolean vertical = facing.dx == 0;
            int span = vertical ? footprint.width() : footprint.height();
            for (int offset = half; offset < span - half; offset++) {
                int x = vertical ? footprint.col() + offset
                        : facing == Facing.WEST ? footprint.col() : footprint.right() - 1;
                int y = !vertical ? footprint.row() + offset
                        : facing == Facing.NORTH ? footprint.row() : footprint.bottom() - 1;
                int endX = x + facing.dx * (length - 1), endY = y + facing.dy * (length - 1);
                var corridor = new Bounds(vertical ? x - half : Math.min(x, endX),
                        vertical ? Math.min(y, endY) : y - half,
                        vertical ? config.entranceWidth() : length,
                        vertical ? length : config.entranceWidth());
                if (!available(corridor)) continue;
                // The full corridor is clear. Use the end's actual route length for the starter.
                int approachLength = distance[endY * heights.width + endX] + length - 1;
                double balance = 1 - Math.abs(offset - (span - 1) / 2.0) / (span / 2.0);
                double avenue = 1 - sum(forest, corridor) /
                        (1024.0 * corridor.width() * corridor.height());
                double access = .50 * avenue + .30 * balance + .20 / (1 + approachLength / 120.0);
                double score = config.weights().score(flatness, access, space, separation, open);
                if (world.generatorVersion >= VillageConfig.PLAZA_FRONTAGE_VERSION && facing == Facing.SOUTH)
                    score += .15 * balance;
                int difference = Math.max(config.starterMinDistance() - approachLength,
                        Math.max(0, approachLength - config.starterMaxDistance()));
                boolean preferred = difference == 0;
                double starterScore = score / (1 + difference / 30.0);
                if (score > bestScore) {
                    best = new Entrance(x, y, facing, config.entranceWidth(), corridor, endX, endY);
                    bestScore = score;
                }
                if (bestStarter == null || preferred && !bestPreferred
                        || preferred == bestPreferred && starterScore > bestStarterScore) {
                    bestStarter = new Entrance(x, y, facing, config.entranceWidth(), corridor, endX, endY);
                    bestStarterScore = starterScore;
                    bestPreferred = preferred;
                }
            }
        }
        return best == null ? null : new Candidate(
                footprint, buffer, best, bestStarter, bestScore, bestStarterScore, bestPreferred);
    }

    private SettlementInstance instance(Candidate site, boolean starter) {
        int col = site.footprint.col(), row = site.footprint.row();
        String id = "village_" + col + "_" + row;
        long coordinate = ((long) col << 32) | (row & 0xffffffffL);
        long seed = new SplittableRandom(world.config.seed() ^ SETTLEMENT_SALT ^ coordinate).nextLong();
        // Keep the authored Astravale map's name distinct.
        return new SettlementInstance(id, starter ? "Alderbrook" : "Village " + col + ", " + row,
                Type.VILLAGE, Theme.TEMPERATE_GRASSLAND, seed, site.footprint, site.buffer,
                starter ? site.starterEntrance : site.entrance, 0, starter);
    }

    private boolean farEnough(SettlementInstance proposed, List<SettlementInstance> selected) {
        for (var other : selected) {
            var a = proposed.footprint();
            var b = other.footprint();
            if (overlap(proposed, other)
                    || Math.hypot(a.col() + a.width() / 2.0 - b.col() - b.width() / 2.0,
                                  a.row() + a.height() / 2.0 - b.row() - b.height() / 2.0)
                            < config.centerSpacing()) return false;
        }
        return true;
    }

    private static boolean overlap(SettlementInstance a, SettlementInstance b) {
        Bounds gateA = a.entrance().corridor(), gateB = b.entrance().corridor();
        return a.buffer().intersects(b.buffer()) || a.buffer().intersects(gateB)
                || gateA.intersects(b.buffer()) || gateA.intersects(gateB);
    }

    private void reserve(List<SettlementInstance> plans) {
        for (int i = 0; i < plans.size(); i++) {
            var village = plans.get(i);
            var entrance = village.entrance();
            if (!available(village.buffer()) || !available(entrance.corridor()))
                throw new IllegalArgumentException("Unavailable saved village terrain for " + village.id());
            for (int j = 0; j < i; j++)
                if (overlap(village, plans.get(j)))
                    throw new IllegalArgumentException("Overlapping saved villages");
            world.reserveSettlement(village.buffer());
            world.reserveSettlement(entrance.corridor());
            // Turn any incidental dirt or paving within the construction area into ordinary
            // grass while retaining the terrain's tone and baked grass variation.
            var grassland = village.footprint().expand(1);
            for (int y = grassland.row(); y < grassland.bottom(); y++)
                for (int x = grassland.col(); x < grassland.right(); x++)
                    if (world.terrain(x, y) != Terrain.GRASS)
                        world.ground(x, y, Terrain.GRASS, world.tone(x, y));
            int width = heights.width;
            for (int id = entrance.connectionRow() * width + entrance.connectionCol();
                    parent[id] != id; id = parent[id]) {
                int x = id % width, y = id / width;
                if (!world.starterReserved(x, y)) world.reserveAccess(x, y);
            }
        }
    }

    static void validate(GeneratedWorld world) {
        for (var village : world.settlements().all()) {
            var entry = village.entrance();
            var interior = village.footprint();
            var h = world.heights();
            requireReachable(world, village, interior.col() + interior.width() / 2,
                    interior.row() + interior.height() / 2);
            var corridor = entry.corridor();
            for (int y = corridor.row(); y < corridor.bottom(); y++)
                for (int x = corridor.col(); x < corridor.right(); x++)
                    requireReachable(world, village, x, y);
            var buffer = village.buffer();
            for (int y = buffer.row(); y < buffer.bottom(); y++)
                for (int x = buffer.col(); x < buffer.right(); x++)
                    if (!h.playable(x, y) || h.at(x, y) != village.elevation()
                            || !PlacementRules.walkableTerrain(world.terrain(x, y)))
                        throw new IllegalStateException("Incompatible terrain in village " + village.id());
        }
    }

    private static void requireReachable(GeneratedWorld world, SettlementInstance village, int x, int y) {
        if (!world.heights().reachable(x, y) || world.heights().at(x, y) != village.elevation())
            throw new IllegalStateException("Inaccessible village " + village.id() + " at " + x + "," + y);
    }

    private boolean available(Bounds b) {
        return b.col() >= 0 && b.row() >= 0 && b.right() <= heights.width
                && b.bottom() <= heights.height && sum(blocked, b) == 0;
    }

    private static void add(int[][] sums, int x, int y, int value) {
        sums[x + 1][y + 1] = value + sums[x][y + 1] + sums[x + 1][y] - sums[x][y];
    }

    private static int sum(int[][] sums, Bounds r) {
        return sums[r.right()][r.bottom()] - sums[r.col()][r.bottom()]
                - sums[r.right()][r.row()] + sums[r.col()][r.row()];
    }

    private static double unit(double value) { return Math.max(0, Math.min(1, value)); }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int remainder = a % b;
            a = b;
            b = remainder;
        }
        return a;
    }
}
