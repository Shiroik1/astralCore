package world;

import world.generation.HeightMap;

/** Grid collision stays in logical coordinates; projection never changes collision Y. */
public final class ElevationCollisionHandler {
    /** Prevents instantiation of this utility class. */
    private ElevationCollisionHandler() {}

    /** Evaluates the blocks condition for ElevationCollisionHandler. */
    public static boolean blocks(HeightMap map, int ts, int left, int top, int right, int bottom) {
        int firstX = Math.floorDiv(left, ts),
                lastX = Math.floorDiv(right, ts),
                firstY = Math.floorDiv(top, ts),
                lastY = Math.floorDiv(bottom, ts);
        int inset = Math.max(2, ts / 8);
        for (int y = firstY; y <= lastY; y++)
            for (int x = firstX; x <= lastX; x++) {
                if (!map.playable(x, y)) return true;
                int px = x * ts, py = y * ts;
                if (!map.connects(x, y, x - 1, y) && left < px + inset
                        || !map.connects(x, y, x + 1, y)
                                && right >= px + ts - inset
                        || !map.connects(x, y, x, y - 1)
                                && top < py + inset
                        || !map.connects(x, y, x, y + 1)
                                && bottom >= py + ts - inset) return true;
            }
        return false;
    }
}
