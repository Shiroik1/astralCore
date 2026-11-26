package world.generation;

import com.esotericsoftware.jsonbeans.Json;
import com.esotericsoftware.jsonbeans.JsonValue;
import com.esotericsoftware.jsonbeans.OutputType;

import main.Gamepanel;

import java.util.Arrays;
import java.util.List;

/** Plain JSON DTO: records are reconstructed explicitly, never reflectively deserialized. */
public final class WorldSettings {
    public int generatorVersion, width, height, slimeCount, slimeRespawnSeconds;
    public boolean procedural;
    public long seed;
    public String biome;
    public double[] terrain, regions, elevation, cliffs;
    public int[] regionSizes, nestLayout;
    public SettlementData[] settlementPlans;
    public String[] villageLayouts;

    public List<VillageLayout> villages() {
        if (villageLayouts == null) return null;
        if (!procedural || generatorVersion < VillageConfig.FIRST_VERSION
                || villageLayouts.length > SettlementConfig.MAX_VILLAGES)
            throw new IllegalArgumentException("Invalid saved village layouts");
        return Arrays.stream(villageLayouts).map(layout -> VillageLayout.decode(layout, width, height)).toList();
    }

    /** Missing on legacy worlds and on settings for a world that has yet to be generated. */
    public List<SettlementInstance> settlements() {
        if (settlementPlans == null) return null;
        if (!procedural || generatorVersion < SettlementConfig.FIRST_GENERATOR_VERSION
                || settlementPlans.length > SettlementConfig.MAX_VILLAGES)
            throw new IllegalArgumentException("Invalid saved settlement plans");
        return Arrays.stream(settlementPlans).map(SettlementData::plan).toList();
    }

    public static final class SettlementData {
        public String id, name, type, theme, facing;
        public long seed;
        public int elevation;
        public boolean starter;
        public int[] footprint, buffer, corridor, entrance;

        static SettlementData of(SettlementInstance plan) {
            var data = new SettlementData();
            data.id = plan.id();
            data.name = plan.name();
            data.type = plan.type().name();
            data.theme = plan.theme().name();
            data.seed = plan.seed();
            data.elevation = plan.elevation();
            data.starter = plan.starter();
            data.footprint = coordinates(plan.footprint());
            data.buffer = coordinates(plan.buffer());
            var gate = plan.entrance();
            data.facing = gate.facing().name();
            data.corridor = coordinates(gate.corridor());
            data.entrance = new int[] {gate.col(), gate.row(), gate.width(), gate.connectionCol(), gate.connectionRow()};
            return data;
        }

        SettlementInstance plan() {
            if (entrance == null || entrance.length != 5 || facing == null || type == null || theme == null)
                throw new IllegalArgumentException("Incomplete saved village");
            var gate = new SettlementInstance.Entrance(entrance[0], entrance[1],
                    SettlementInstance.Facing.valueOf(facing), entrance[2], bounds(corridor),
                    entrance[3], entrance[4]);
            return new SettlementInstance(id, name, SettlementInstance.Type.valueOf(type),
                    SettlementInstance.Theme.valueOf(theme), seed, bounds(footprint), bounds(buffer),
                    gate, elevation, starter);
        }

        private static int[] coordinates(SettlementInstance.Bounds bounds) {
            return new int[] {bounds.col(), bounds.row(), bounds.width(), bounds.height()};
        }

        private static SettlementInstance.Bounds bounds(int[] coordinates) {
            if (coordinates == null || coordinates.length != 4)
                throw new IllegalArgumentException("Incomplete saved village bounds");
            return new SettlementInstance.Bounds(coordinates[0], coordinates[1], coordinates[2], coordinates[3]);
        }
    }

    /** Creates a WorldSettings instance and initializes the state required by its collaborators. */
    public WorldSettings() {}

    /** Resolves the of result used by WorldSettings. */
    public static WorldSettings of(WorldConfig c, int version, GenerationConfig g) {
        return of(
                c,
                version,
                g,
                version >= 8 ? NestConfig.developmentDefaults() : NestConfig.defaults());
    }

    /** Resolves the of result used by WorldSettings. */
    public static WorldSettings of(
            WorldConfig c, int version, GenerationConfig g, NestConfig nest) {
        return of(
                c,
                version,
                g,
                nest,
                version >= 9 ? ElevationConfig.developmentDefaults() : ElevationConfig.defaults());
    }

    /** Resolves the of result used by WorldSettings. */
    public static WorldSettings of(
            WorldConfig c,
            int version,
            GenerationConfig g,
            NestConfig nest,
            ElevationConfig elevation) {
        return of(
                c,
                version,
                g,
                nest,
                elevation,
                version >= 10
                        ? CliffFormationConfig.developmentDefaults()
                        : CliffFormationConfig.defaults());
    }

    /** Resolves the of result used by WorldSettings. */
    public static WorldSettings of(
            WorldConfig c,
            int version,
            GenerationConfig g,
            NestConfig nest,
            ElevationConfig elevation,
            CliffFormationConfig cliffs) {
        var s = new WorldSettings();
        s.cliffs =
                new double[] {
                    cliffs.targetCoverage(),
                    cliffs.maximumCoverage(),
                    cliffs.minimumTiles(),
                    cliffs.formationAreaFraction(),
                    cliffs.minimumLowlandAccess()
                };
        s.elevation =
                new double[] {
                    elevation.maxHeight(),
                    elevation.frequency(),
                    elevation.raisedThreshold(),
                    elevation.boundaryIrregularity(),
                    elevation.boundaryRadius()
                };
        s.nestLayout =
                new int[] {
                    nest.arenaSize(),
                    nest.smallArenaSize(),
                    nest.minDistance(),
                    nest.preferredMaxDistance(),
                    nest.spawnSafety()
                };
        s.generatorVersion = version;
        s.procedural = c.procedural();
        s.width = c.width();
        s.height = c.height();
        s.seed = c.seed();
        s.biome = c.biome().name();
        s.slimeCount = c.slimeCount();
        s.slimeRespawnSeconds = c.slimeRespawnSeconds();
        s.terrain =
                new double[] {
                    c.vegetationDensity(),
                    c.treeDensity(),
                    c.flowerDensity(),
                    c.rockDensity(),
                    c.vegetationScale(),
                    c.terrainScale(),
                    c.dirtThreshold(),
                    c.toneContrast(),
                    c.fieldDensity(),
                    c.pondDensity(),
                    c.detailDensity(),
                    c.mossPathDensity(),
                    c.cobblePatchDensity()
                };
        s.regions =
                new double[] {
                    g.regionScale(),
                    g.warpTiles(),
                    g.forestDensity(),
                    g.flowerDensity(),
                    g.grassDensity(),
                    g.shoreDensity(),
                    g.goldenCoverage(),
                    g.treeSpacing(),
                    g.rockSpacing()
                };
        s.regionSizes =
                new int[] {
                    g.shoreNear(),
                    g.shoreMiddle(),
                    g.shoreFar(),
                    g.goldenMinSize(),
                    g.goldenMaxSize(),
                    g.goldenPatchLimit()
                };
        return s;
    }

    /** Resolves the capture result used by WorldSettings. */
    public static WorldSettings capture(Gamepanel gp) {
        var settings = of(
                gp.worldConfig,
                gp.generatedWorld == null
                        ? WorldConfig.GENERATOR_VERSION
                        : gp.generatedWorld.generatorVersion,
                gp.generatedWorld == null
                        ? GenerationConfig.defaults()
                        : gp.generatedWorld.generation,
                gp.generatedWorld == null ? NestConfig.defaults() : gp.generatedWorld.nestConfig,
                gp.generatedWorld == null
                        ? ElevationConfig.defaults()
                        : gp.generatedWorld.elevationConfig,
                gp.generatedWorld == null
                        ? CliffFormationConfig.defaults()
                        : gp.generatedWorld.cliffConfig);
        if (gp.generatedWorld != null && settings.generatorVersion >= SettlementConfig.FIRST_GENERATOR_VERSION)
            settings.settlementPlans = gp.generatedWorld.settlements().all().stream()
                    .map(SettlementData::of).toArray(SettlementData[]::new);
        if (gp.generatedWorld != null && settings.generatorVersion >= VillageConfig.FIRST_VERSION)
            settings.villageLayouts = gp.generatedWorld.villages().stream()
                    .map(plan -> plan.encode(settings.width)).toArray(String[]::new);
        return settings;
    }

    /** Resolves the config result used by WorldSettings. */
    public WorldConfig config() {
        if (generatorVersion < 4
                || generatorVersion > WorldConfig.GENERATOR_VERSION
                || terrain == null
                || terrain.length != 13)
            throw new IllegalArgumentException(
                    "Unsupported or incomplete world generation settings");
        return new WorldConfig(
                procedural,
                width,
                height,
                seed,
                WorldConfig.Biome.valueOf(biome),
                terrain[0],
                terrain[1],
                terrain[2],
                terrain[3],
                terrain[4],
                terrain[5],
                terrain[6],
                terrain[7],
                terrain[8],
                terrain[9],
                terrain[10],
                terrain[11],
                slimeCount,
                slimeRespawnSeconds,
                terrain[12]);
    }

    /** Resolves the generation result used by WorldSettings. */
    public GenerationConfig generation() {
        if (regions == null
                || regions.length != 9
                || regionSizes == null
                || regionSizes.length != 6)
            throw new IllegalArgumentException("Incomplete regional settings");
        return new GenerationConfig(
                regions[0],
                regions[1],
                regions[2],
                regions[3],
                regions[4],
                regions[5],
                regions[6],
                regions[7],
                regions[8],
                regionSizes[0],
                regionSizes[1],
                regionSizes[2],
                regionSizes[3],
                regionSizes[4],
                regionSizes[5]);
    }

    /** Resolves the nest result used by WorldSettings. */
    public NestConfig nest() {
        if (nestLayout == null) {
            if (generatorVersion >= 8)
                throw new IllegalArgumentException("Missing saved nest layout settings");
            return NestConfig.defaults();
        }
        if (nestLayout.length != 5)
            throw new IllegalArgumentException("Invalid saved nest layout settings");
        return new NestConfig(
                nestLayout[0], nestLayout[1], nestLayout[2], nestLayout[3], nestLayout[4]);
    }

    /** Resolves the elevation result used by WorldSettings. */
    public ElevationConfig elevation() {
        if (elevation == null) {
            if (generatorVersion >= 9)
                throw new IllegalArgumentException("Missing saved elevation settings");
            return ElevationConfig.defaults();
        }
        if (elevation.length != 5 || elevation[0] != (int) elevation[0])
            throw new IllegalArgumentException("Invalid saved elevation settings");
        return new ElevationConfig(
                (int) elevation[0], elevation[1], elevation[2], elevation[3], elevation[4]);
    }

    /** Resolves the cliffs result used by WorldSettings. */
    public CliffFormationConfig cliffs() {
        if (cliffs == null) {
            if (generatorVersion >= 10)
                throw new IllegalArgumentException("Missing cliff formation settings");
            return CliffFormationConfig.defaults();
        }
        if (cliffs.length != 5 || cliffs[2] != (int) cliffs[2])
            throw new IllegalArgumentException("Invalid cliff formation settings");
        return new CliffFormationConfig(
                cliffs[0], cliffs[1], (int) cliffs[2], cliffs[3], cliffs[4]);
    }

    /** Resolves the json result used by WorldSettings. */
    private static Json json() {
        var j =
                new Json(OutputType.json) {
                    // jsonbeans' reflection field map has unstable iteration order between Json
                    // instances.
                    // The descriptor is also a generation identity key: a harmless reorder must not
                    // force regeneration.
                    /** Writes the fields for . */
                    @Override
                    public void writeFields(Object object) {
                        if (object instanceof WorldSettings) {
                            for (String name :
                                    new String[] {
                                        "generatorVersion",
                                        "width",
                                        "height",
                                        "slimeCount",
                                        "slimeRespawnSeconds",
                                        "procedural",
                                        "seed",
                                        "biome",
                                        "terrain",
                                        "regions",
                                        "regionSizes",
                                        "nestLayout",
                                        "elevation",
                                        "cliffs"
                                    }) writeField(object, name);
                            if (((WorldSettings) object).settlementPlans != null)
                                writeField(object, "settlementPlans");
                            if (((WorldSettings) object).villageLayouts != null)
                                writeField(object, "villageLayouts");
                        } else if (object instanceof SettlementData) {
                            for (String name : new String[] { "id", "name", "type", "theme", "seed",
                                    "elevation", "starter", "footprint", "buffer", "corridor", "facing", "entrance" })
                                writeField(object, name);
                        } else super.writeFields(object);
                    }

                    // jsonbeans 0.5 reads Double/primitive double through asFloat(). World
                    // descriptors must
                    // retain their written precision: 0.10 and 0.95 are strict validated layout
                    // boundaries.
                    /** Reads the value for . */
                    @Override
                    @SuppressWarnings({"unchecked", "rawtypes"})
                    public <T> T readValue(Class<T> type, Class elementType, JsonValue value) {
                        if ((type == double.class || type == Double.class)
                                && value != null
                                && value.isNumber()) return (T) Double.valueOf(value.asDouble());
                        return super.readValue(type, elementType, value);
                    }
                };
        j.setTypeName(null);
        j.setUsePrototypes(false);
        j.setIgnoreUnknownFields(true);
        return j;
    }

    /** Resolves the encode result used by WorldSettings. */
    public String encode() {
        return json().toJson(this, WorldSettings.class);
    }

    /** Resolves the decode result used by WorldSettings. */
    public static WorldSettings decode(String text) {
        if (text == null || text.length() > 1_048_576)
            throw new IllegalArgumentException("Missing or oversized world settings");
        WorldSettings s = json().fromJson(WorldSettings.class, text);
        if (s == null) throw new IllegalArgumentException("Missing world settings");
        s.config();
        s.generation();
        s.nest();
        s.elevation();
        s.cliffs();
        if (s.procedural && s.generatorVersion >= SettlementConfig.FIRST_GENERATOR_VERSION
                && s.settlementPlans == null)
            throw new IllegalArgumentException("Missing saved settlement plans");
        s.settlements();
        if (s.procedural && s.generatorVersion >= VillageConfig.FIRST_VERSION && s.villageLayouts == null)
            throw new IllegalArgumentException("Missing saved village layouts");
        s.villages();
        return s;
    }
}
