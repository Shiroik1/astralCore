package ai;

import entity.Entity;
import entity.AuthoredNpc;
import main.Gamepanel;
import world.WorldObject;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Bounded local routing for monsters, with waypoints at half-tile intervals. */
public final class Pathfinder {
    private static final int REPLAN_TICKS = 18;
    private static final int SEARCH_BUDGET = 3072;
    private static final int[] DX = {1, 0, -1, 0}, DY = {0, 1, 0, -1};
    private final Gamepanel gp;
    private final ArrayDeque<Point> route = new ArrayDeque<>();
    private int scene = -1, goalX, goalY;
    private int waypointX, waypointY;
    private long nextPlan, topology = -1;
    private boolean direct;

    public Pathfinder(Gamepanel gp) {
        this.gp = gp;
    }

    public Point waypoint() {
        return new Point(waypointX, waypointY);
    }

    public void chase(Entity m, Entity target) {
        int tx = target.worldX + target.solidArea.x + target.solidArea.width / 2
                - m.solidArea.x - m.solidArea.width / 2;
        int ty = target.worldY + target.solidArea.y + target.solidArea.height / 2
                - m.solidArea.y - m.solidArea.height / 2;
        toward(m, tx, ty);
    }

    public void toward(Entity m, int tx, int ty) {
        int step = gp.tileSize / 2;
        long version = gp.buildings.residentTopologyVersion();
        int area = gp.quests.areaVersion();
        if (scene != area || topology != version) {
            scene = area;
            topology = version;
            route.clear();
            direct = false;
            nextPlan = gp.currentTick;
        }

        while (!route.isEmpty() && route.peek().x == m.worldX && route.peek().y == m.worldY)
            route.remove();
        boolean movedTarget = Math.abs(tx - goalX) >= step || Math.abs(ty - goalY) >= step;
        boolean resident=m instanceof AuthoredNpc;
        boolean needsPlan=movedTarget || (direct ? !resident : route.isEmpty());
        if (gp.currentTick >= nextPlan && needsPlan
                && (!resident || gp.villageResidents.reserveRouteSearch())) {
            direct = clearLine(m, m.worldX, m.worldY, tx, ty, null);
            route.clear();
            if (!direct) route.addAll(search(m, tx, ty));
            goalX = tx;
            goalY = ty;
            nextPlan = gp.currentTick + REPLAN_TICKS;
        }

        if (direct) {
            int span = gp.tileSize;
            double length = Math.hypot(tx - m.worldX, ty - m.worldY);
            int endX = length <= span ? tx : m.worldX + (int) Math.round((tx - m.worldX) * span / length);
            int endY = length <= span ? ty : m.worldY + (int) Math.round((ty - m.worldY) * span / length);
            if (clearLine(m, m.worldX, m.worldY, endX, endY, null)) {
                steer(m, endX, endY);
                return;
            }
            direct = false;
            nextPlan = Math.min(nextPlan, gp.currentTick + 1);
        }
        var next = route.peek();
        if (next != null && clearLine(m, m.worldX, m.worldY, next.x, next.y, null)) {
            steer(m, next.x, next.y);
        } else {
            if (next != null) {
                route.clear();
                nextPlan = Math.min(nextPlan, gp.currentTick + 1);
            }
            steer(m, m.worldX, m.worldY);
        }
    }

    private void steer(Entity m, int x, int y) {
        waypointX = x;
        waypointY = y;
        int dx = x - m.worldX, dy = y - m.worldY;
        m.stepX = dx;
        m.stepY = dy;
        m.speed = Math.min(m.speed, Math.max(Math.abs(dx), Math.abs(dy)));
        if (dx != 0 || dy != 0)
            m.direction = Math.abs(dx) > Math.abs(dy)
                    ? (dx > 0 ? "right" : "left") : (dy > 0 ? "down" : "up");
    }

    private boolean clearLine(Entity m, int x, int y, int tx, int ty, List<WorldObject> nearby) {
        int length = Math.max(Math.abs(tx - x), Math.abs(ty - y));
        int stride = Math.max(1, gp.tileSize / 6);
        int samples = Math.max(1, (length + stride - 1) / stride);
        for (int i = 1; i <= samples; i++)
            if (!walkable(m, x + (tx - x) * i / samples, y + (ty - y) * i / samples, nearby))
                return false;
        return true;
    }

    private boolean walkable(Entity m, int x, int y, List<WorldObject> nearby) {
        int left = x + m.solidArea.x, top = y + m.solidArea.y;
        int width = m.solidArea.width, height = m.solidArea.height;
        var body = new Rectangle(left, top, width, height);
        if(m instanceof AuthoredNpc){
            if(gp.tileM.blocksTerrainMovement(left,top,left+width-1,top+height-1)
                    || gp.buildings.blocksResidentRoute(body))return false;
            for(var npc:gp.npc)
                if(npc!=null && npc!=m && touches(body,npc))return false;
            if(gp.localPlayer()!=null && touches(body,gp.localPlayer()))return false;
        }else if(gp.tileM.blocksMovement(left,top,left+width-1,top+height-1))return false;
        if (!gp.quests.inDungeon() && gp.crafting.blocks(body)) return false;
        for (var object : nearby != null ? nearby : gp.worldObjects.query(body))
            if (object.blocksArea(left, top, width, height)) return false;
        for (var tile : gp.interactable)
            if (tile != null && tile.collision
                    && body.intersects(tile.worldX + tile.solidArea.x, tile.worldY + tile.solidArea.y,
                            tile.solidArea.width, tile.solidArea.height)) return false;
        return true;
    }

    private static boolean touches(Rectangle body,Entity other){
        var shape=other.solidArea;
        return body.intersects(other.worldX+shape.x,other.worldY+shape.y,shape.width,shape.height);
    }

    private record Node(int id, int cost, int remaining) {}
    private static final Comparator<Node> NODE_ORDER =
            Comparator.<Node>comparingInt(n -> n.cost + n.remaining)
                    .thenComparingInt(Node::remaining).thenComparingInt(Node::id);

    private List<Point> search(Entity m, int tx, int ty) {
        int step = gp.tileSize / 2;
        int sx = Math.round(m.worldX / (float) step), sy = Math.round(m.worldY / (float) step);
        int gx = Math.round(tx / (float) step), gy = Math.round(ty / (float) step);
        // Large walls need a detour. Very distant targets are approached one local sector at a time.
        int margin = 16;
        gx = Math.clamp(gx, sx - 24, sx + 24);
        gy = Math.clamp(gy, sy - 24, sy + 24);
        int minX = Math.max(0, Math.min(sx, gx) - margin), minY = Math.max(0, Math.min(sy, gy) - margin);
        int maxX = Math.min(gp.maxWorldCol * 2 - 1, Math.max(sx, gx) + margin);
        int maxY = Math.min(gp.maxWorldRow * 2 - 1, Math.max(sy, gy) + margin);
        int width = maxX - minX + 1, height = maxY - minY + 1;
        if (width <= 0 || height <= 0) return List.of();
        int pad = gp.tileSize * 2;
        var bounds = new Rectangle(minX * step - pad, minY * step - pad,
                width * step + 2 * pad, height * step + 2 * pad);
        var nearby = gp.worldObjects.query(bounds).stream()
                .filter(o -> o.blocksArea(bounds.x, bounds.y, bounds.width, bounds.height)).toList();
        int[] distance = new int[width * height], parent = new int[distance.length];
        Arrays.fill(distance, Integer.MAX_VALUE);
        Arrays.fill(parent, -1);
        var open = new PriorityQueue<>(NODE_ORDER);
        byte[] access = new byte[distance.length];
        // Seed the search only with points the monster can actually reach from its pixel position.
        for (int y = Math.max(minY, sy - 1); y <= Math.min(maxY, sy + 1); y++)
            for (int x = Math.max(minX, sx - 1); x <= Math.min(maxX, sx + 1); x++) {
                if (!clearLine(m, m.worldX, m.worldY, x * step, y * step, nearby)) continue;
                int id = (y - minY) * width + x - minX;
                distance[id] = Math.abs(x * step - m.worldX) + Math.abs(y * step - m.worldY);
                access[id] = 1;
                open.add(new Node(id, distance[id], (Math.abs(x - gx) + Math.abs(y - gy)) * step));
            }
        Node best = null;
        for (int visits = 0; !open.isEmpty() && visits < SEARCH_BUDGET; ) {
            Node node = open.remove();
            if (node.cost != distance[node.id]) continue;
            visits++;
            if (best == null || node.remaining < best.remaining) best = node;
            if (node.remaining == 0) break;
            int x = node.id % width + minX, y = node.id / width + minY;
            for (int d = 0; d < DX.length; d++) {
                int nx = x + DX[d], ny = y + DY[d];
                if (nx < minX || nx > maxX || ny < minY || ny > maxY) continue;
                int next = (ny - minY) * width + nx - minX;
                int cost = node.cost + step;
                if (cost >= distance[next] || access[next] < 0) continue;
                if (access[next] == 0)
                    access[next] = (byte) (walkable(m, nx * step, ny * step, nearby) ? 1 : -1);
                if (access[next] < 0 || !clearLine(m, x * step, y * step, nx * step, ny * step, nearby))
                    continue;
                distance[next] = cost;
                parent[next] = node.id;
                open.add(new Node(next, cost, (Math.abs(nx - gx) + Math.abs(ny - gy)) * step));
            }
        }
        var points = new ArrayDeque<Point>();
        for (int id = best == null ? -1 : best.id; id >= 0; id = parent[id])
            points.addFirst(new Point((id % width + minX) * step, (id / width + minY) * step));
        return List.copyOf(points);
    }
}
