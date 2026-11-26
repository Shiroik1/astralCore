package world.generation;

/** Options for newly planned villages. Saved villages carry their accepted geometry. */
public record SettlementConfig(
        boolean enabled,
        int width,
        int height,
        int buffer,
        int entranceWidth,
        int approachBeyondBuffer,
        int centerSpacing,
        int landmarkClearance,
        int starterMinDistance,
        int starterMaxDistance,
        int tilesPerVillage,
        int candidateLimit,
        boolean compactFallback,
        Weights weights) {
    // The current inn and minimum supporting village layout need this much room.
    public static final int COMPACT_SIZE = 32;
    public static final int MAX_VILLAGES = 64;
    public static final int FIRST_GENERATOR_VERSION = 12;

    public record Weights(
            double flatness, double accessibility, double space, double landmark, double surroundings) {
        public Weights {
            if (!Double.isFinite(flatness + accessibility + space + landmark + surroundings)
                    || flatness < 0 || accessibility < 0 || space < 0 || landmark < 0
                    || surroundings < 0 || flatness + accessibility + space + landmark + surroundings <= 0)
                throw new IllegalArgumentException("Invalid settlement scoring weights");
        }

        double score(double flat, double access, double room, double separation, double setting) {
            return (flatness * flat + accessibility * access + space * room
                    + landmark * separation + surroundings * setting)
                    / (flatness + accessibility + space + landmark + surroundings);
        }
    }

    public SettlementConfig {
        if (width < COMPACT_SIZE || height < COMPACT_SIZE || width > 256 || height > 256
                || buffer < 1 || buffer > 32
                || entranceWidth < 3 || entranceWidth > 15 || entranceWidth % 2 == 0
                || approachBeyondBuffer < 1 || approachBeyondBuffer > 32
                || centerSpacing < 1 || centerSpacing > 10_000
                || landmarkClearance < 0 || landmarkClearance > 1_000
                || starterMinDistance < 1 || starterMaxDistance < starterMinDistance
                || starterMaxDistance > 4_000
                || tilesPerVillage < 1 || candidateLimit < 1 || candidateLimit > 100_000
                || weights == null)
            throw new IllegalArgumentException("Invalid settlement generation settings");
    }

    public static SettlementConfig developmentDefaults() {
        return developmentDefaults(WorldConfig.GENERATOR_VERSION);
    }

    static SettlementConfig developmentDefaults(int version) {
        boolean wideVillage = version >= VillageConfig.WIDE_PLAZA_VERSION;
        boolean large = version >= VillageConfig.LARGE_VILLAGE_VERSION;
        boolean editor = version >= EditorVillage.VERSION && EditorVillage.selected();
        return new SettlementConfig(
                flag("enabled", true),
                editor ? authoring.TownFiles.SIZE : integer("width", large ? 46 : 36), editor ? authoring.TownFiles.SIZE : integer("height", large ? 56 : wideVillage ? 44 : 34),
                integer("buffer", 3), integer("entranceWidth", 3), integer("approach", 2),
                integer("spacing", 80), integer("landmarkClearance", 15),
                integer("starterMinDistance", 15), integer("starterMaxDistance", 30),
                integer("tilesPerVillage", 10_000), integer("candidateLimit", 12_000),
                !editor && flag("compactFallback", true),
                new Weights(number("flatnessWeight", .30), number("accessibilityWeight", .25),
                        number("spaceWeight", .20), number("landmarkWeight", .15),
                        number("surroundingsWeight", .10)));
    }

    private static boolean flag(String key, boolean fallback) {
        return Boolean.parseBoolean(System.getProperty("astral.settlement." + key, Boolean.toString(fallback)));
    }

    private static int integer(String key, int fallback) {
        return Integer.parseInt(System.getProperty("astral.settlement." + key, Integer.toString(fallback)));
    }

    private static double number(String key, double fallback) {
        return Double.parseDouble(System.getProperty("astral.settlement." + key, Double.toString(fallback)));
    }
}
