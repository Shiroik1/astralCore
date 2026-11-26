package world.generation;

/** Layout options read only when a new village is planned. */
record VillageConfig(int minHouses, int maxHouses, int plaza, int plazaDepth, int mainRoad, int clearance,
                     int plotWidth, int plotHeight, int attempts) {
    static final int FIRST_VERSION = 13;
    static final int WIDE_PLAZA_VERSION = 14;
    static final int LARGE_VILLAGE_VERSION = 15;
    static final int PLAZA_FRONTAGE_VERSION = 18;
    static final int PLANTED_VILLAGE_VERSION = 17;
    static final int DECORATED_VILLAGE_VERSION = 16;

    static VillageConfig load(int version) {
        boolean widePlaza = version >= WIDE_PLAZA_VERSION;
        boolean large = version >= LARGE_VILLAGE_VERSION;
        int plaza = setting("plaza", large ? 25 : widePlaza ? 17 : 7, 5, widePlaza ? 31 : 9);
        return new VillageConfig(setting("minHouses", 2, 2, 4), setting("maxHouses", 4, 2, 4),
                plaza, widePlaza ? setting("plazaDepth", large ? 19 : 11, 5, 25) : plaza,
                setting("mainRoad", large ? 3 : 2, 1, 3), setting("clearance", 1, 1, 3),
                setting("plotWidth", 6, 4, 24), setting("plotHeight", 5, 4, 24),
                setting("attempts", 320, 20, 1000));
    }

    VillageConfig {
        if (maxHouses < minHouses) throw new IllegalArgumentException("Village maxHouses must be at least minHouses");
    }

    private static int setting(String name, int fallback, int min, int max) {
        int value = Integer.getInteger("astral.village." + name, fallback);
        if (value < min || value > max) throw new IllegalArgumentException("Invalid village setting " + name);
        return value;
    }
}
