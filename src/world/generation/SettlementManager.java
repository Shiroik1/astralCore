package world.generation;

import world.chunk.ChunkConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static world.generation.SettlementInstance.Bounds;

/** Read-only index shared by streaming, debug rendering and future village layout code. */
public final class SettlementManager {
    static final SettlementManager EMPTY = new SettlementManager(List.of(), "No settlements planned");
    private final List<SettlementInstance> settlements;
    private final Map<String, SettlementInstance> byId;
    private final Map<Long, List<SettlementInstance>> byChunk;
    private final SettlementInstance starter;
    private final String diagnostic;

    SettlementManager(List<SettlementInstance> settlements, String diagnostic) {
        this.settlements = List.copyOf(settlements);
        this.diagnostic = diagnostic;
        var ids = new LinkedHashMap<String, SettlementInstance>();
        var chunks = new LinkedHashMap<Long, List<SettlementInstance>>();
        SettlementInstance startingVillage = null;
        for (var settlement : this.settlements) {
            if (ids.putIfAbsent(settlement.id(), settlement) != null)
                throw new IllegalArgumentException("Duplicate settlement ID " + settlement.id());
            if (settlement.starter()) {
                if (startingVillage != null) throw new IllegalArgumentException("Duplicate starter village");
                startingVillage = settlement;
            }
            index(chunks, settlement, settlement.buffer());
            index(chunks, settlement, settlement.entrance().corridor());
        }
        if (!this.settlements.isEmpty() && startingVillage == null)
            throw new IllegalArgumentException("Missing starter village");
        chunks.replaceAll((key, values) -> List.copyOf(values));
        byId = Map.copyOf(ids);
        byChunk = Map.copyOf(chunks);
        starter = startingVillage;
    }

    private static void index(Map<Long, List<SettlementInstance>> chunks, SettlementInstance village, Bounds b) {
        for (int y = chunk(b.row()); y <= chunk(b.bottom() - 1); y++)
            for (int x = chunk(b.col()); x <= chunk(b.right() - 1); x++) {
                var list = chunks.computeIfAbsent(key(x, y), ignored -> new ArrayList<>());
                if (!list.contains(village)) list.add(village);
            }
    }

    private static int chunk(int tile) { return Math.floorDiv(tile, ChunkConfig.SIZE); }

    private static long key(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

    public List<SettlementInstance> all() { return settlements; }
    public String diagnostic() { return diagnostic; }
    public SettlementInstance getSettlementById(String id) { return byId.get(id); }
    public SettlementInstance getStarterSettlement() { return starter; }

    public List<SettlementInstance> getSettlementsIntersectingChunk(int chunkX, int chunkY) {
        return byChunk.getOrDefault(key(chunkX, chunkY), List.of());
    }

    public List<SettlementInstance> intersecting(Bounds area) {
        var matches = new java.util.LinkedHashSet<SettlementInstance>();
        for (int y = chunk(area.row()); y <= chunk(area.bottom() - 1); y++)
            for (int x = chunk(area.col()); x <= chunk(area.right() - 1); x++)
                for (var site : getSettlementsIntersectingChunk(x, y))
                    if (site.buffer().intersects(area) || site.entrance().corridor().intersects(area))
                        matches.add(site);
        return List.copyOf(matches);
    }

    public boolean isInsideSettlementFootprint(int col, int row) {
        for (var site : getSettlementsIntersectingChunk(chunk(col), chunk(row)))
            if (site.footprint().contains(col, row)) return true;
        return false;
    }

    public boolean isInsideSettlementBuffer(int col, int row) {
        for (var site : getSettlementsIntersectingChunk(chunk(col), chunk(row)))
            if (site.buffer().contains(col, row) && !site.footprint().contains(col, row)) return true;
        return false;
    }

    public boolean isInsideEntranceCorridor(int col, int row) {
        for (var site : getSettlementsIntersectingChunk(chunk(col), chunk(row)))
            if (site.entrance().corridor().contains(col, row)) return true;
        return false;
    }

    boolean allowsBufferFlowers(int col, int row) {
        for (var site : getSettlementsIntersectingChunk(chunk(col), chunk(row)))
            if (site.buffer().contains(col, row) && !site.footprint().contains(col, row)
                    && !site.entrance().corridor().contains(col, row)) return true;
        return false;
    }

    public boolean isReserved(int col, int row) {
        for (var site : getSettlementsIntersectingChunk(chunk(col), chunk(row)))
            if (site.buffer().contains(col, row) || site.entrance().corridor().contains(col, row))
                return true;
        return false;
    }
}
