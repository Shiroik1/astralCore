package world.generation;

import building.BuildingLayout.Cell;
import java.awt.Rectangle;
import java.util.*;
import world.WorldObjectType;

import static world.WorldObjectType.*;
import static world.generation.SettlementInstance.Bounds;

/** Places clusters of existing outdoor assets in verges and yards between the walkable spaces. */
public final class VillageScenery {
    private static final int TILE = 48;
    private static final Set<WorldObjectType> TYPES = EnumSet.of(
            OAK_1,OAK_2,PINE_1,PINE_2,BUSH,FLOWER_BUSH,LANTERN,LANTERN_HANGING,
            CRATE,CRATE_STACK,BARREL,BARREL_STACK,FENCE_SHORT,FENCE_TALL,LOGS_COVERED,
            LOGS_STACKED,ROCK_SMALL_MOSS,FLOWERS_WHITE,FLOWERS_MIXED,FLOWERS_PURPLE);

    private final VillageGrounds grounds;
    private final Set<Cell> free = new HashSet<>();
    private final List<GeneratedWorld.Placement> placed = new ArrayList<>();
    private final List<Rectangle> solids = new ArrayList<>();

    private VillageScenery(Bounds area, Bounds plaza, List<Bounds> lots, List<Bounds> plots,
                           Set<Cell> roads, Set<Cell> aprons, VillageGrounds grounds) {
        this.grounds = grounds;
        for (int y = area.row() + 2; y < area.bottom() - 2; y++)
            for (int x = area.col() + 2; x < area.right() - 2; x++) {
                var cell = new Cell(x,y);
                if (grounds.walkable(cell) && !plaza.contains(x,y) && !roads.contains(cell)
                        && !aprons.contains(cell) && lots.stream().noneMatch(b -> b.contains(cell.col(),cell.row()))
                        && plots.stream().noneMatch(b -> b.contains(cell.col(),cell.row()))) free.add(cell);
            }
    }

    static boolean supports(WorldObjectType type) { return TYPES.contains(type); }

    public static List<Rectangle> collisionBoxes(List<GeneratedWorld.Placement> objects,int size){
        Set<Cell> fences=new HashSet<>();
        for(var prop:objects)if(prop.type().isFence())fences.add(new Cell(prop.col(),prop.row()));
        List<Rectangle> result=new ArrayList<>();
        for(var prop:objects){
            int mask=prop.type().isFence()?art.FenceArt.mask(prop.col(),prop.row(),(x,y)->fences.contains(new Cell(x,y))):0;
            Rectangle[] boxes=mask==0?new Rectangle[]{new Rectangle(prop.sprite(size).collision)}
                    :art.FenceArt.collision(size,mask);
            for(var box:boxes)if(!box.isEmpty()){
                box.translate(prop.col()*size+size/2,(prop.row()+1)*size-4);
                result.add(box);
            }
        }
        return result;
    }

    static Rectangle solid(GeneratedWorld.Placement prop) {
        var body = new Rectangle(prop.sprite(TILE).collision);
        body.translate(prop.col() * TILE + TILE / 2, (prop.row() + 1) * TILE - 4);
        return body;
    }

    static List<GeneratedWorld.Placement> plan(long seed, Bounds area, Bounds plaza, List<Bounds> lots,
                                               Cell innFront, List<Bounds> plots, Set<Cell> roads,
                                               Set<Cell> aprons, VillageGrounds grounds, boolean planted) {
        var yard = new VillageScenery(area, plaza, lots, plots, roads, aprons, grounds);
        var random = new SplittableRandom(seed ^ 0x436cb3dcaa8217d1L);
        yard.cluster(innFront.offset(3,0), 9, BARREL_STACK, CRATE_STACK, CRATE, LANTERN_HANGING);
        for (Cell corner : List.of(new Cell(plaza.col()-2,plaza.row()-1), new Cell(plaza.right()+1,plaza.row()-1),
                new Cell(plaza.col()-2,plaza.bottom()),new Cell(plaza.right()+1,plaza.bottom()))) {
            yard.cluster(corner, 4, LANTERN, FLOWER_BUSH, random.nextBoolean() ? FLOWERS_MIXED : FLOWERS_PURPLE);
        }

        for (int i=1; i<lots.size(); i++) {
            var house = lots.get(i);
            int side = random.nextBoolean() ? 1 : -1;
            var sideYard = new Cell(side > 0 ? house.right()+1 : house.col()-2, house.row()+house.height()/2);
            yard.cluster(sideYard, 4, i%2==0 ? LOGS_COVERED : LOGS_STACKED, BUSH,
                    i%2==0 ? BARREL : FLOWERS_WHITE);
        }
        // Vary the use of two open corners. Canopies and short fences mark a garden without closing its entrance.
        int direction = random.nextBoolean() ? 1 : -1;
        int col = direction > 0 ? area.col()+7 : area.right()-8;
        int opposite = direction > 0 ? area.right()-8 : area.col()+7;
        yard.cluster(new Cell(col,area.bottom()-7), 8, OAK_1, FENCE_SHORT, OAK_2, FLOWER_BUSH, BUSH, FLOWERS_MIXED);
        yard.cluster(new Cell(opposite,area.row()+8), 8, PINE_1, FENCE_TALL, PINE_2, ROCK_SMALL_MOSS, FLOWERS_WHITE);
        if (planted) {
            // Plant the largest remaining gaps first, with a different focal point in each yard.
            var candidates = new ArrayList<>(yard.free);
            candidates.sort(Comparator.comparingInt(Cell::row).thenComparingInt(Cell::col));
            for (int i = 0; i < 22 && !candidates.isEmpty(); i++) {
                Cell center = null;
                int best = 0;
                for (int sample = 0; sample < 32; sample++) {
                    Cell c = candidates.get(random.nextInt(candidates.size()));
                    if (!yard.free.contains(c)) continue;
                    int gap = Integer.MAX_VALUE;
                    for (var prop : yard.placed)
                        gap = Math.min(gap, Math.abs(c.col()-prop.col()) + Math.abs(c.row()-prop.row()));
                    if (gap > best) { best = gap; center = c; }
                }
                if (best < 4) continue;
                switch (random.nextInt(4)) {
                    case 0 -> yard.cluster(center, 2, OAK_2, BUSH, FLOWERS_WHITE);
                    case 1 -> yard.cluster(center, 2, FLOWER_BUSH, FLOWERS_PURPLE, FLOWERS_MIXED);
                    case 2 -> yard.cluster(center, 2, ROCK_SMALL_MOSS, FLOWERS_WHITE, BUSH);
                    default -> yard.cluster(center, 2, FENCE_SHORT, FLOWER_BUSH, FLOWERS_MIXED);
                }
            }
            // Frame the square with paired lanterns and planters, leaving its central gathering space open.
            for (int x : new int[]{plaza.col()+2, plaza.right()-3})
                for (int y : new int[]{plaza.row()+3, plaza.bottom()-4}) {
                    var corner = new Cell(x,y);
                    for (int dx=-1; dx<=1; dx++) for (int dy=-1; dy<=1; dy++) {
                        var tile = corner.offset(dx,dy);
                        if (!roads.contains(tile) && !aprons.contains(tile)) yard.free.add(tile);
                    }
                    yard.cluster(corner, 1, LANTERN, FLOWER_BUSH);
                }
        }
        return List.copyOf(yard.placed);
    }

    private void cluster(Cell center, int reach, WorldObjectType... props) {
        for (var type : props) {
            Cell winner = null;
            int best = Integer.MAX_VALUE;
            for (int y=center.row()-reach; y<=center.row()+reach; y++)
                for (int x=center.col()-reach; x<=center.col()+reach; x++) {
                    int distance = Math.abs(x-center.col())+Math.abs(y-center.row());
                    if (distance > reach || distance >= best) continue;
                    var cell = new Cell(x,y);
                    if (!free.contains(cell) || !fits(type,cell)) continue;
                    winner = cell;
                    best = distance;
                }
            if (winner == null) continue;
            var prop = new GeneratedWorld.Placement(type,winner.col(),winner.row());
            placed.add(prop);
            var body = solid(prop);
            if (!body.isEmpty()) solids.add(body);
            free.remove(winner);
        }
    }

    private boolean fits(WorldObjectType type, Cell cell) {
        for (var object : placed) {
            int gap = Math.abs(object.col()-cell.col())+Math.abs(object.row()-cell.row());
            if (type.swaysInWind() && object.type().swaysInWind() && gap < 4) return false;
        }
        var body = solid(new GeneratedWorld.Placement(type, cell.col(), cell.row()));
        if (body.isEmpty()) return true;
        body.grow(4, 4);
        for (var existing : solids) if (body.intersects(existing)) return false;
        for (int y = Math.floorDiv(body.y,TILE); y <= Math.floorDiv(body.y+body.height-1,TILE); y++)
            for (int x = Math.floorDiv(body.x,TILE); x <= Math.floorDiv(body.x+body.width-1,TILE); x++) {
                var tile = new Cell(x,y);
                if (!free.contains(tile) || !grounds.walkable(tile)) return false;
            }
        return true;
    }
}
