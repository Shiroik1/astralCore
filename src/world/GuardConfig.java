package world;

/** Village defense tuning. Durations are expressed as 60 Hz simulation ticks. */
public record GuardConfig(int entranceGuards, int patrolGuards, int maxHp, int attack, int defense,
                          int moveSpeed, int attackInterval, int detectionTiles, int exteriorTiles, int dutyTiles,
                          int scanTicks, int recoveryDelay, double recoveryPerSecond,
                          int replacementDays, double playerDamageFraction) {
    public static GuardConfig load() {
        return new GuardConfig(value("entranceGuards", 1, 0, 2), value("patrolGuards", 1, 0, 1),
                value("hp", 250, 1, 10000), value("attack", 13, 1, 1000),
                value("defense", 3, 0, 100), value("moveSpeed", 3, 1, 8), value("attackTicks", 54, 24, 600),
                value("detectionTiles", 7, 2, 20), value("exteriorTiles", 5, 0, 15),
                value("dutyTiles", 12, 3, 32), value("scanTicks", 22, 15, 60),
                value("recoveryDelay", 600, 0, 3600), fraction("recoveryPerSecond", .02),
                value("replacementDays", 1, 1, 30), fraction("playerDamageFraction", .25));
    }

    private static int value(String key, int fallback, int min, int max) {
        return Math.clamp(Integer.getInteger("astral.guard." + key, fallback), min, max);
    }

    private static double fraction(String key, double fallback) {
        double value = Double.parseDouble(System.getProperty("astral.guard." + key, Double.toString(fallback)));
        return Double.isFinite(value) ? Math.clamp(value, 0, 1) : fallback;
    }
}
