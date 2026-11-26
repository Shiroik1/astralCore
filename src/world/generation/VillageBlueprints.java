package world.generation;

import building.BuildElements;
import building.BuildingBlueprint;
import building.BuildingLayout.Cell;
import main.AppPaths;
import main.MiniJson;

import java.io.IOException;
import java.net.JarURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static world.generation.SettlementInstance.Facing;

final class VillageBlueprints {
    private static final String ROOT = "maps/blueprints/";
    private static final String METADATA = "settlement-metadata.json";

    record Preset(BuildingBlueprint blueprint, VillageLayout.Role role, Cell door, Facing facing,
                  Cell outside, double weight, List<VillageLayout.Anchor> anchors) {}

    private final Map<VillageLayout.Role, List<Preset>> roles = new EnumMap<>(VillageLayout.Role.class);

    List<Preset> forRole(VillageLayout.Role role) { return roles.getOrDefault(role, List.of()); }

    static VillageBlueprints load(int version) {
        var result = new VillageBlueprints();
        var bundled = new TreeSet<String>();
        var files = new TreeMap<String, Path>();
        try {
            var directory = VillageBlueprints.class.getResource("/" + ROOT);
            if (directory != null && directory.getProtocol().equals("file"))
                discoverDirectory(Path.of(directory.toURI()), files);
            if (directory != null && directory.openConnection() instanceof JarURLConnection jar) {
                jar.setUseCaches(false);
                try (var archive = jar.getJarFile()) {
                    archive.stream().map(e -> e.getName()).filter(name -> name.startsWith(ROOT))
                            .map(name -> name.substring(ROOT.length())).filter(VillageBlueprints::isBlueprint)
                            .forEach(bundled::add);
                }
            }
            discoverDirectory(AppPaths.mapFile(ROOT).toPath(), files);
        } catch (IOException | java.net.URISyntaxException e) {
            main.Log.warn("[VILLAGES] Blueprint discovery failed. " + e.getMessage());
        }
        var metadata = metadata();
        bundled.addAll(files.keySet());
        var seen = new HashSet<String>();
        for (String name : bundled) {
            try {
                BuildingBlueprint blueprint = files.containsKey(name) ? BuildingBlueprint.read(files.get(name))
                        : BuildingBlueprint.readResource("/" + ROOT + name);
                if (seen.contains(blueprint.id())) continue;
                Map<?, ?> options = metadata.get(blueprint.id()) instanceof Map<?, ?> entry ? entry : Map.of();
                if (options.get("minGeneratorVersion") instanceof Number min && version < min.intValue()) continue;
                if (options.containsKey("theme")
                        && !"TEMPERATE_GRASSLAND".equals(options.get("theme"))) continue;
                String category = options.containsKey("role") ? options.get("role").toString() : blueprint.category();
                VillageLayout.Role role;
                try {
                    role = VillageLayout.Role.valueOf(category.trim().replace(' ', '_')
                            .replace('-', '_').toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException unsupported) {
                    continue;
                }
                var preset = preset(blueprint, role, options);
                if ((role == VillageLayout.Role.BLACKSMITH || role == VillageLayout.Role.GENERAL_SHOP)
                        && !hasReachableInterior(preset))
                    throw new IllegalArgumentException("Service blueprint needs reachable floor beyond its doorway");
                result.roles.computeIfAbsent(role, ignored -> new ArrayList<>()).add(preset);
                seen.add(blueprint.id());
            } catch (IOException | RuntimeException e) {
                main.Log.warn("[VILLAGES] Skipped " + name + ". " + e.getMessage());
            }
        }
        result.roles.values().forEach(list -> list.sort(Comparator.comparing(p -> p.blueprint().id())));
        return result;
    }

    private static boolean hasReachableInterior(Preset preset) {
        var blueprint = preset.blueprint();
        var layout = blueprint.layout();
        var navigation = VillageNavigation.forBlueprint(blueprint.width(), blueprint.height(), layout, preset.outside());
        Cell door = preset.door();
        var facing = preset.facing();
        return navigation.reaches(door) && navigation.reaches(door.offset(-facing.dx, -facing.dy))
                && layout.floors().keySet().stream().anyMatch(cell ->
                        !layout.structures().containsKey(cell)
                        && Math.abs(cell.col() - door.col()) + Math.abs(cell.row() - door.row()) >= 2
                        && navigation.reachesCenter(cell));
    }

    private static void discoverDirectory(Path directory, Map<String, Path> paths) throws IOException {
        if (!Files.isDirectory(directory)) return;
        try (var entries = Files.list(directory)) {
            entries.filter(Files::isRegularFile).filter(p -> isBlueprint(p.getFileName().toString()))
                    .forEach(p -> paths.put(p.getFileName().toString(), p));
        }
    }

    private static boolean isBlueprint(String name) {
        return !name.contains("/") && name.endsWith(".json") && !name.equals(METADATA);
    }

    private static Map<Object, Object> metadata() {
        var merged = new HashMap<Object, Object>();
        try (var input = VillageBlueprints.class.getResourceAsStream("/" + ROOT + METADATA)) {
            if (input != null && MiniJson.parse(new String(input.readAllBytes(), StandardCharsets.UTF_8))
                    instanceof Map<?, ?> bundled) merged.putAll(bundled);
        } catch (IOException | RuntimeException e) {
            main.Log.warn("[VILLAGES] Could not read bundled village metadata. " + e.getMessage());
        }
        var external = AppPaths.mapFile(ROOT + METADATA).toPath();
        try {
            if (Files.isRegularFile(external) && MiniJson.parse(Files.readString(external))
                    instanceof Map<?, ?> entries) merged.putAll(entries);
        } catch (IOException | RuntimeException e) {
            main.Log.warn("[VILLAGES] Could not read village metadata. " + e.getMessage());
        }
        return merged;
    }

    private static Preset preset(BuildingBlueprint blueprint, VillageLayout.Role role, Map<?, ?> options) {
        double weight = options.get("placementWeight") instanceof Number n ? n.doubleValue() : 1;
        if (!Double.isFinite(weight) || weight <= 0) throw new IllegalArgumentException("Invalid placement weight");
        var layout = blueprint.layout();
        var anchors = new ArrayList<VillageLayout.Anchor>();
        if (options.get("npcAnchors") instanceof Map<?, ?> named)
            for (var entry : named.entrySet()) {
                String name = entry.getKey().toString();
                if (!name.matches("[a-z][a-z0-9_]*") || !(entry.getValue() instanceof Map<?, ?> position))
                    throw new IllegalArgumentException("Invalid NPC anchor");
                var cell = coordinate(position);
                if (!layout.floors().containsKey(cell) || layout.structures().containsKey(cell))
                    throw new IllegalArgumentException("NPC anchor must be on a clear floor tile");
                anchors.add(new VillageLayout.Anchor(name, cell));
            }
        anchors.sort(Comparator.comparing(VillageLayout.Anchor::role));
        var doors = layout.structures().keySet().stream()
                .filter(c -> layout.structures().get(c).shape() == BuildElements.Shape.DOOR
                        && !art.PalisadeArt.gate(layout.structures().get(c).element()))
                .sorted(Comparator.comparingInt(Cell::row).reversed().thenComparingInt(Cell::col)).toList();
        if (options.get("entrance") instanceof Map<?, ?> gate) {
            var door = coordinate(gate);
            var facing = Facing.valueOf(gate.get("facing").toString().toUpperCase(Locale.ROOT));
            if (!doors.contains(door)) throw new IllegalArgumentException("Entrance must refer to a door");
            var outside = exterior(blueprint, layout, door, facing);
            if (outside == null) throw new IllegalArgumentException("Entrance needs a clear exterior side");
            return new Preset(blueprint, role, door, facing, outside, weight, List.copyOf(anchors));
        }
        for (var door : doors)
            for (var facing : List.of(Facing.SOUTH, Facing.EAST, Facing.WEST, Facing.NORTH)) {
                var outside = exterior(blueprint, layout, door, facing);
                if (outside != null) return new Preset(blueprint, role, door, facing, outside, weight, List.copyOf(anchors));
            }
        throw new IllegalArgumentException("No exterior door found");
    }

    private static Cell coordinate(Map<?, ?> position) {
        if (!(position.get("col") instanceof Number col) || !(position.get("row") instanceof Number row)
                || col.doubleValue() != col.intValue() || row.doubleValue() != row.intValue())
            throw new IllegalArgumentException("Expected integer blueprint coordinates");
        return new Cell(col.intValue(), row.intValue());
    }

    private static Cell exterior(BuildingBlueprint blueprint, building.BuildingLayout layout, Cell door, Facing facing) {
        Cell inside = door.offset(-facing.dx, -facing.dy);
        var tile = layout.structures().get(door);
        boolean vertical = art.BuildGeometry.vertical(layout.structureMask(door), tile.vertical());
        if (vertical != (facing.dx != 0) || !layout.floors().containsKey(inside)
                || layout.structures().containsKey(inside)) return null;
        Cell next = door.offset(facing.dx, facing.dy);
        while (BuildingBlueprint.inside(next, blueprint.width(), blueprint.height())) {
            if (layout.structures().containsKey(next) || layout.floors().containsKey(next)) return null;
            next = next.offset(facing.dx, facing.dy);
        }
        return next;
    }
}
