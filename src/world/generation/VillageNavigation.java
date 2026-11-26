package world.generation;

import building.BuildElements;
import building.BuildingLayout;
import building.BuildingLayout.Cell;
import building.PropCatalog;

import java.awt.geom.Rectangle2D;
import java.util.Arrays;

import static world.generation.SettlementInstance.Bounds;

/** Samples the 32-pixel player body against the same wall and prop shapes used by construction. */
public final class VillageNavigation {
    private static final int TILE = 48;
    private final int step, halfBody;
    private final Bounds area;
    private final int width, height;
    private final boolean[] blocked, reached;
    private int[] parents, queue, visited, costs;

    private record RouteNode(int id, int cost, int remaining) {}
    private static final java.util.Comparator<RouteNode> ROUTE_ORDER =
            java.util.Comparator.<RouteNode>comparingInt(n -> n.cost + n.remaining)
                    .thenComparingInt(RouteNode::remaining).thenComparingInt(RouteNode::id);
    private int searchId;

    VillageNavigation(GeneratedWorld world, Bounds area, BuildingLayout layout, Cell start) {
        this(world, area, layout, start, java.util.List.of());
    }

    VillageNavigation(GeneratedWorld world, Bounds area, BuildingLayout layout, Cell start,
                      java.util.List<java.awt.Rectangle> scenery) {
        this(world, area, layout, start, 4, 16, c -> true, scenery);
    }

    static VillageNavigation forBlueprint(int width, int height, BuildingLayout layout, Cell entrance) {
        return new VillageNavigation(null, new Bounds(0, 0, width, height).expand(1), layout, entrance);
    }

    public static VillageNavigation forResidents(GeneratedWorld world, Bounds area, BuildingLayout layout, Cell start,
                                                  java.util.function.Predicate<Cell> opens) {
        return new VillageNavigation(world, area, layout, start, 8, 12, opens, VillageScenery.collisionBoxes(world.villages().stream()
                .flatMap(v -> v.scenery().stream()).filter(p -> area.contains(p.col(), p.row()))
                .toList(),TILE));
    }

    public static VillageNavigation forGuests(GeneratedWorld world, Bounds area, BuildingLayout layout, Cell start) {
        return new VillageNavigation(world, area, layout, start, 4, 16, cell -> {
            var door = layout.structures().get(cell);
            return door != null && !art.PalisadeArt.gate(door.element());
        }, java.util.List.of());
    }

    private VillageNavigation(GeneratedWorld world, Bounds area, BuildingLayout layout, Cell start,
                              int step, int halfBody, java.util.function.Predicate<Cell> opens,
                              java.util.List<java.awt.Rectangle> scenery) {
        this.area = area;
        this.step = step;
        this.halfBody = halfBody;
        width = area.width() * TILE / step;
        height = area.height() * TILE / step;
        blocked = new boolean[width * height];
        reached = new boolean[blocked.length];
        // A closed door is traversable when operated. Keep its authored state in the real layout.
        var open = new BuildingLayout(layout);
        layout.structures().forEach((cell, tile) -> {
            if (tile.shape() == BuildElements.Shape.DOOR && opens.test(cell)) open.setDoorOpen(cell, true);
        });
        if (world != null)
            for (int y = area.row(); y < area.bottom(); y++)
                for (int x = area.col(); x < area.right(); x++)
                    if (!world.lowland(x, y) || !PlacementRules.walkableTerrain(world.terrain(x, y)))
                        block(new Rectangle2D.Double(x * TILE, y * TILE, TILE, TILE));
        open.structures().forEach((cell, tile) -> {
            for (var r : BuildingLayout.footprint(cell, tile, open.structures()::get)) {
                r.translate(cell.col() * TILE, cell.row() * TILE);
                block(r);
            }
        });
        for (var prop : layout.decorations()) {
            var def = PropCatalog.get(prop.element());
            if (def.collisionWidth() > 0) block(def.bounds(prop.x(), prop.y(), prop.flipped(), prop.rotation()));
        }
        for (var body : scenery) if (!body.isEmpty()) block(body);
        flood(sampleX(start), sampleY(start));
    }

    private void block(Rectangle2D r) {
        int originX = area.col() * TILE, originY = area.row() * TILE;
        int x0 = Math.max(0, (int) Math.floor((r.getMinX() - halfBody - originX) / step) + 1);
        int y0 = Math.max(0, (int) Math.floor((r.getMinY() - halfBody - originY) / step) + 1);
        int x1 = Math.min(width, (int) Math.ceil((r.getMaxX() + halfBody - originX) / step));
        int y1 = Math.min(height, (int) Math.ceil((r.getMaxY() + halfBody - originY) / step));
        if (x0 >= x1) return;
        for (int y = y0; y < y1; y++) Arrays.fill(blocked, y * width + x0, y * width + x1, true);
    }

    private int sampleX(Cell c) { return ((c.col() - area.col()) * TILE + TILE / 2) / step; }
    private int sampleY(Cell c) { return ((c.row() - area.row()) * TILE + TILE / 2) / step; }

    boolean reaches(Cell c) {
        int x = sampleX(c), y = sampleY(c);
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++)
                if (x + dx >= 0 && y + dy >= 0 && x + dx < width && y + dy < height
                        && reached[(y + dy) * width + x + dx]) return true;
        return false;
    }

    public boolean reachesCenter(Cell c) {
        int x = sampleX(c), y = sampleY(c);
        return x >= 0 && y >= 0 && x < width && y < height && reached[y * width + x];
    }

    /** Pixel top-left route for a body centered in its 48-pixel tile. The policy uses local tile indices. */
    public java.util.List<java.awt.Point> residentRoute(int worldX, int worldY, Cell goal,
                                                        java.util.function.IntPredicate allowed,
                                                        java.util.function.IntBinaryOperator obstruction) {
        int endX = sampleX(goal), endY = sampleY(goal);
        if (!inside(endX, endY) || blocked[endY * width + endX]) return java.util.List.of();
        int end = endY * width + endX;
        int start = traverse(worldX, worldY, end, allowed, obstruction);
        if (start < 0 || visited[end] != searchId) return java.util.List.of();
        var path = new java.util.ArrayDeque<java.awt.Point>();
        int dx = 0, dy = 0;
        for (int pos = end; pos != start; pos = parents[pos]) {
            int prev = parents[pos];
            int sx = (pos % width) - (prev % width), sy = (pos / width) - (prev / width);
            if (sx != dx || sy != dy) path.addFirst(worldPoint(pos));
            dx = sx;
            dy = sy;
        }
        path.addFirst(worldPoint(start));
        return java.util.List.copyOf(path);
    }

    /** Filters authored anchor candidates in one search from a building's public entrance. */
    public java.util.Set<Cell> residentAnchors(int worldX, int worldY, java.util.List<Cell> candidates,
                                               java.util.function.IntPredicate allowed) {
        if (traverse(worldX, worldY, -1, allowed, null) < 0) return java.util.Set.of();
        var usable = new java.util.HashSet<Cell>();
        for (Cell c : candidates) {
            int x = sampleX(c), y = sampleY(c);
            if (inside(x,y) && visited[y * width + x] == searchId) usable.add(c);
        }
        return usable;
    }

    private int traverse(int worldX, int worldY, int end, java.util.function.IntPredicate allowed,
                         java.util.function.IntBinaryOperator obstruction) {
        int startX = Math.round((worldX + TILE / 2 - area.col() * TILE) / (float) step);
        int startY = Math.round((worldY + TILE / 2 - area.row() * TILE) / (float) step);
        if (parents == null) {
            parents = new int[blocked.length];
            queue = new int[blocked.length];
            visited = new int[blocked.length];
        }
        if (++searchId == Integer.MAX_VALUE) {
            Arrays.fill(visited, 0);
            searchId = 1;
        }
        int start = -1, distance = Integer.MAX_VALUE;
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++) {
                int x = startX + dx, y = startY + dy, d = dx * dx + dy * dy;
                if (d < distance && inside(x, y) && !blocked[y * width + x] && allowed.test(tileIndex(x, y))) {
                    start = y * width + x;
                    distance = d;
                }
            }
        if (start < 0) return -1;
        if (end >= 0) {
            routeTo(start, end, allowed, obstruction);
            return start;
        }
        int tail = 1;
        queue[0] = start;
        visited[start] = searchId;
        for (int head = 0; head < tail; head++) {
            int id = queue[head], x = id % width, y = id / width;
            for (int d = 0; d < 4; d++) {
                int xx = x + BuildingLayout.DC[d], yy = y + BuildingLayout.DR[d];
                if (!inside(xx, yy)) continue;
                int next = yy * width + xx;
                if (blocked[next] || visited[next] == searchId || !allowed.test(tileIndex(xx, yy))) continue;
                visited[next] = searchId;
                parents[next] = id;
                queue[tail++] = next;
            }
        }
        return start;
    }

    private void routeTo(int start, int end, java.util.function.IntPredicate allowed,
                         java.util.function.IntBinaryOperator obstruction) {
        if (costs == null) costs = new int[blocked.length];
        int endX = end % width, endY = end / width;
        var frontier = new java.util.PriorityQueue<>(ROUTE_ORDER);
        visited[start] = searchId;
        costs[start] = 0;
        frontier.add(new RouteNode(start, 0, Math.abs(start % width - endX) + Math.abs(start / width - endY)));
        while (!frontier.isEmpty()) {
            var node = frontier.remove();
            if (node.cost != costs[node.id]) continue;
            if (node.id == end) return;
            int x = node.id % width, y = node.id / width;
            for (int d = 0; d < 4; d++) {
                int nx = x + BuildingLayout.DC[d], ny = y + BuildingLayout.DR[d];
                if (!inside(nx, ny)) continue;
                int next = ny * width + nx;
                if (blocked[next] || !allowed.test(tileIndex(nx, ny))) continue;
                int extra = obstruction == null ? 0 : obstruction.applyAsInt(
                        area.col() * TILE + nx * step, area.row() * TILE + ny * step);
                int cost = node.cost + 1 + extra;
                if (visited[next] == searchId && costs[next] <= cost) continue;
                visited[next] = searchId;
                costs[next] = cost;
                parents[next] = node.id;
                frontier.add(new RouteNode(next, cost, Math.abs(nx - endX) + Math.abs(ny - endY)));
            }
        }
    }

    private boolean inside(int x, int y) { return x >= 0 && y >= 0 && x < width && y < height; }
    private int tileIndex(int x, int y) { return (y * step / TILE) * area.width() + x * step / TILE; }
    private java.awt.Point worldPoint(int id) {
        return new java.awt.Point(area.col() * TILE + id % width * step - TILE / 2,
                area.row() * TILE + id / width * step - TILE / 2);
    }

    private void flood(int sx, int sy) {
        int start = sy * width + sx;
        if (!inside(sx, sy) || blocked[start]) return;
        int[] queue = new int[blocked.length];
        int tail = 1;
        reached[start] = true;
        queue[0] = start;
        for (int head = 0; head < tail; head++) {
            int id = queue[head], x = id % width, y = id / width;
            for (int d = 0; d < 4; d++) {
                int xx = x + BuildingLayout.DC[d], yy = y + BuildingLayout.DR[d];
                if (xx < 0 || yy < 0 || xx >= width || yy >= height) continue;
                int next = yy * width + xx;
                if (blocked[next] || reached[next]) continue;
                reached[next] = true;
                queue[tail++] = next;
            }
        }
    }
}
