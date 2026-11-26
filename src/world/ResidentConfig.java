package world;

/** Stationary civilian service and recovery settings. World-clock schedules live in resident profiles. */
record ResidentConfig(int scheduleOffset, int threatTicks, int dangerRadius, int recoveryTicks,
                      boolean essentialProtection) {
    static ResidentConfig load() {
        return new ResidentConfig(value("scheduleOffset",15,0,30),value("threatTicks",30,12,90),
                value("dangerRadius",5,2,12),value("recoveryTicks",300,60,1200),
                Boolean.parseBoolean(System.getProperty("astral.resident.essentialProtection","true")));
    }

    private static int value(String key, int fallback, int min, int max) {
        return Math.clamp(Integer.getInteger("astral.resident." + key, fallback), min, max);
    }
}
