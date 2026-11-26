package world.travel;

import art.Terrain;
import building.BuildingLayout.Cell;
import main.Gamepanel;
import java.util.*;

final class TravelRoutes {
    private record Step(Cell cell, int cost, int rank) {}
    private static final int[] DX = {0, 1, 0, -1}, DY = {-1, 0, 1, 0};
    private final Gamepanel gp;
    private final byte[] walkability;
    private final int width;
    private long topology = Long.MIN_VALUE;
    private final Set<Cell> scenery = new HashSet<>();

    TravelRoutes(Gamepanel gp) {
        this.gp = gp;
        width = gp.generatedWorld.config.width();
        walkability = new byte[width * gp.generatedWorld.config.height()];
        for (var prop : gp.generatedWorld.objects())
            if (prop.type().swaysInWind() || prop.type().name().contains("ROCK_LARGE")
                    || prop.type().name().startsWith("FENCE"))
                scenery.add(new Cell(prop.col(), prop.row()));
        for (var village : gp.generatedWorld.villages())
            for (var body : world.generation.VillageScenery.collisionBoxes(village.scenery(),gp.tileSize)) {
                int size = gp.tileSize;
                for (int y = Math.floorDiv(body.y,size); y <= Math.floorDiv(body.y+body.height-1,size); y++)
                    for (int x = Math.floorDiv(body.x,size); x <= Math.floorDiv(body.x+body.width-1,size); x++)
                        if (body.intersects(x*size+12,y*size+12,24,24)) scenery.add(new Cell(x,y));
            }
    }

    boolean valid(Cell cell) {
        var w = gp.generatedWorld;
        int x = cell.col(), y = cell.row();
        if (!w.heights().inside(x,y)) return false;
        long version = gp.buildings.residentTopologyVersion();
        if (topology != version) {
            Arrays.fill(walkability, (byte)0);
            topology = version;
        }
        int index = y * width + x;
        if (walkability[index] == 0)
            walkability[index] = (byte)(w.lowland(x,y) && w.heights().reachable(x,y)
                    && w.terrain(x,y) != Terrain.WATER && w.terrain(x,y) != Terrain.DEEP && !scenery.contains(cell)
                    && gp.buildings.travelerRouteClear(cell) ? 1 : -1);
        return walkability[index] > 0;
    }

    List<Cell> path(Cell from, Cell to, int budget, java.util.function.Predicate<Cell> clear) {
        if (from.equals(to)) return List.of(from);
        if (!valid(to)) return List.of();
        var open = new PriorityQueue<Step>(Comparator.comparingInt(Step::rank)
                .thenComparing(Comparator.comparingInt(Step::cost).reversed())
                .thenComparingInt(s -> s.cell.row()).thenComparingInt(s -> s.cell.col()));
        Map<Cell, Cell> parent = new HashMap<>();
        Map<Cell, Integer> costs = new HashMap<>();
        Set<Cell> blocked = new HashSet<>();
        open.add(new Step(from,0,distance(from,to)));
        costs.put(from,0);
        while (!open.isEmpty() && budget-- > 0) {
            Step step = open.remove();
            Cell cell = step.cell;
            if (step.cost != costs.get(cell)) continue;
            if (cell.equals(to)) {
                var route = new ArrayDeque<Cell>();
                for (Cell c = to; c != null; c = parent.get(c)) route.addFirst(c);
                return List.copyOf(route);
            }
            for (int i = 0; i < DX.length; i++) {
                Cell next = cell.offset(DX[i], DY[i]);
                int cost = step.cost + 1;
                if (cost >= costs.getOrDefault(next, Integer.MAX_VALUE) || blocked.contains(next)) continue;
                if (!valid(next) || !clear.test(next)) { blocked.add(next); continue; }
                costs.put(next, cost);
                parent.put(next, cell);
                open.add(new Step(next, cost, cost + distance(next,to)));
            }
        }
        return List.of();
    }

    static int distance(Cell a, Cell b) {
        return Math.abs(a.col()-b.col())+Math.abs(a.row()-b.row());
    }
}
