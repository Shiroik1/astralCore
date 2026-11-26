package world.generation;

import building.BuildingLayout.Cell;
import java.util.ArrayList;
import java.util.List;

import static world.generation.SettlementInstance.Bounds;

/** The reservation stays rectangular. The fence and walking lane follow the usable ground inside it. */
final class VillageGrounds {
    private final Bounds area;
    private final int[] inset;
    final List<Cell> fence;
    final List<Cell> lane;


    VillageGrounds(SettlementInstance site, Cell gate, Cell tail) {
        area = site.footprint();
        var random = new java.util.SplittableRandom(site.seed() ^ 0x52266e251a8cbfb1L);
        inset = new int[] {random.nextInt(3, 7), random.nextInt(1, 6),
                random.nextInt(3, 7), random.nextInt(1, 6)};
        // A corner cut must leave both gate halves and their interior approach on a straight edge.
        boolean horizontal = site.entrance().facing().dx == 0;
        var facing = site.entrance().facing();
        Cell approach = gate.offset(-facing.dx * 2, -facing.dy * 2);
        Cell otherApproach = tail.offset(-facing.dx * 2, -facing.dy * 2);
        for (int i = 0; i < inset.length; i++) {
            int along = horizontal ? gate.col() - area.col() : gate.row() - area.row();
            int span = horizontal ? area.width() : area.height();
            boolean atEnd = horizontal ? i % 2 == 1 : i >= 2;
            if (!fitsCorner(i, gate) || !fitsCorner(i, tail)
                    || !fitsCorner(i, approach) || !fitsCorner(i, otherApproach)
                    || (atEnd ? span - along - 1 : along) <= inset[i] + 2
                    && (horizontal ? (i < 2) == (facing.dy < 0) : (i % 2 == 0) == (facing.dx < 0)))
                inset[i] = 0;
        }
        var walls = new ArrayList<Cell>();
        var walk = new ArrayList<Cell>();
        for (int row = area.row(); row < area.bottom(); row++)
            for (int col = area.col(); col < area.right(); col++) {
                Cell cell = new Cell(col, row);
                if (!contains(col, row)) continue;
                if (!surrounded(col, row, 1)) walls.add(cell);
                else if (!surrounded(col, row, 2)) walk.add(cell);
            }
        fence = List.copyOf(walls);
        lane = List.copyOf(walk);
    }

    boolean walkable(Cell cell) {
        return surrounded(cell.col(), cell.row(), 1);
    }

    boolean fitsLot(Bounds lot) {
        return fitsLot(lot.col(), lot.row()) && fitsLot(lot.right()-1, lot.row())
                && fitsLot(lot.col(), lot.bottom()-1) && fitsLot(lot.right()-1, lot.bottom()-1);
    }

    private boolean fitsLot(int col, int row) {
        return surrounded(col,row,2);
    }

    private boolean fitsCorner(int index, Cell c) {
        int dx = index % 2 == 0 ? c.col() - area.col() : area.right() - 1 - c.col();
        int dy = index < 2 ? c.row() - area.row() : area.bottom() - 1 - c.row();
        return dx + dy >= inset[index];
    }

    private boolean contains(int col, int row) {
        if (!area.contains(col, row)) return false;
        int left = col - area.col(), right = area.right() - col - 1;
        int top = row - area.row(), bottom = area.bottom() - row - 1;
        return left + top >= inset[0] && right + top >= inset[1]
                && left + bottom >= inset[2] && right + bottom >= inset[3];
    }

    private boolean surrounded(int col, int row, int distance) {
        return contains(col-distance,row-distance) && contains(col+distance,row-distance)
                && contains(col-distance,row+distance) && contains(col+distance,row+distance);
    }
}
