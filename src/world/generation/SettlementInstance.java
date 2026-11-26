package world.generation;

import java.util.Objects;

/** Immutable world-level reservation in global tile coordinates. */
public record SettlementInstance(
        String id,
        String name,
        Type type,
        Theme theme,
        long seed,
        Bounds footprint,
        Bounds buffer,
        Entrance entrance,
        int elevation,
        boolean starter) {
    public enum Type { HAMLET, VILLAGE, TOWN, CITY }
    public enum Theme { TEMPERATE_GRASSLAND }

    public enum Facing {
        NORTH(0, -1), EAST(1, 0), SOUTH(0, 1), WEST(-1, 0);

        public final int dx, dy;

        Facing(int dx, int dy) {
            this.dx = dx;
            this.dy = dy;
        }
    }

    /** Right and bottom edges are exclusive. Buffer bounds include the village footprint. */
    public record Bounds(int col, int row, int width, int height) {
        public Bounds {
            if (width <= 0 || height <= 0 || width > 10_000 || height > 10_000
                    || Math.abs((long) col) > 1_000_000 || Math.abs((long) row) > 1_000_000)
                throw new IllegalArgumentException("Invalid settlement bounds");
        }

        public int right() { return col + width; }
        public int bottom() { return row + height; }

        public Bounds expand(int tiles) {
            return new Bounds(col - tiles, row - tiles, width + tiles * 2, height + tiles * 2);
        }

        public boolean contains(int x, int y) {
            return x >= col && x < right() && y >= row && y < bottom();
        }

        public boolean contains(Bounds other) {
            return contains(other.col, other.row) && contains(other.right() - 1, other.bottom() - 1);
        }

        public boolean intersects(Bounds other) {
            return col < other.right() && right() > other.col
                    && row < other.bottom() && bottom() > other.row;
        }

        public double separation(Bounds other) {
            int dx = Math.max(0, Math.max(col - other.right(), other.col - right()));
            int dy = Math.max(0, Math.max(row - other.bottom(), other.row - bottom()));
            return Math.hypot(dx, dy);
        }
    }

    public record Entrance(
            int col, int row, Facing facing, int width, Bounds corridor,
            int connectionCol, int connectionRow) {
        public Entrance {
            Objects.requireNonNull(facing);
            Objects.requireNonNull(corridor);
            if (width < 3 || width > 15 || width % 2 == 0
                    || (facing.dx == 0 ? corridor.width : corridor.height) != width
                    || !corridor.contains(col, row) || !corridor.contains(connectionCol, connectionRow))
                throw new IllegalArgumentException("Invalid settlement entrance");
        }
    }

    public SettlementInstance {
        Objects.requireNonNull(footprint);
        Objects.requireNonNull(buffer);
        Objects.requireNonNull(entrance);
        if (id == null || id.isBlank() || name == null || name.isBlank()
                || type != Type.VILLAGE || theme != Theme.TEMPERATE_GRASSLAND || elevation != 0
                || footprint.width < SettlementConfig.COMPACT_SIZE || footprint.width > 256
                || footprint.height < SettlementConfig.COMPACT_SIZE || footprint.height > 256)
            throw new IllegalArgumentException("Invalid settlement record");
        var e = entrance;
        var f = e.facing;
        int margin = footprint.col - buffer.col;
        int edge = f.dx < 0 ? footprint.col : f.dx > 0 ? footprint.right() - 1
                : f.dy < 0 ? footprint.row : footprint.bottom() - 1;
        int axis = f.dx == 0 ? e.row : e.col;
        int length = f.dx == 0 ? e.corridor.height : e.corridor.width;
        if (margin < 1 || margin > 32 || !buffer.equals(footprint.expand(margin)) || axis != edge
                || !footprint.contains(e.col, e.row)
                || !footprint.contains(e.col + (f.dx == 0 ? e.width / 2 : 0),
                        e.row + (f.dy == 0 ? e.width / 2 : 0))
                || !footprint.contains(e.col - (f.dx == 0 ? e.width / 2 : 0),
                        e.row - (f.dy == 0 ? e.width / 2 : 0))
                || e.connectionCol != e.col + f.dx * (length - 1)
                || e.connectionRow != e.row + f.dy * (length - 1)
                || length > margin + 33
                || (f.dx == 0 ? e.corridor.col != e.col - e.width / 2
                              : e.corridor.row != e.row - e.width / 2)
                || buffer.contains(e.connectionCol, e.connectionRow))
            throw new IllegalArgumentException("Settlement corridor must connect the boundary to exterior terrain");
    }
}
