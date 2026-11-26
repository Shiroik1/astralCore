package world.generation;

import world.chunk.ChunkConfig;

/** World-level spawn protection derived from finalized village footprints. */
public final class VillageProtection {
    private final GeneratedWorld world;
    private final boolean defaultEnabled;
    private boolean enabled;

    VillageProtection(GeneratedWorld world) {
        this.world = world;
        enabled = defaultEnabled = Boolean.parseBoolean(System.getProperty("astral.village.protection", "true"));
    }

    public boolean enabled() { return enabled; }
    public void enabled(boolean value) { enabled = value; }
    public void reset() { enabled = defaultEnabled; }

    public SettlementInstance containing(int col, int row) {
        if (!enabled || !world.hasVillages()) return null;
        var local = world.settlements().getSettlementsIntersectingChunk(
                Math.floorDiv(col, ChunkConfig.SIZE), Math.floorDiv(row, ChunkConfig.SIZE));
        for (int i = 0; i < local.size(); i++) {
            var site = local.get(i);
            var b = site.footprint();
            if (col > b.col() && row > b.row() && col < b.right() - 1 && row < b.bottom() - 1
                    && world.village(site.id()) != null) return site;
        }
        return null;
    }

    public boolean isProtected(int col, int row) { return containing(col, row) != null; }
}
