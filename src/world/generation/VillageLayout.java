package world.generation;

import building.BuildingLayout.Cell;
import java.util.*;

import static world.generation.SettlementInstance.Bounds;
import static world.generation.SettlementInstance.Facing;

/** Immutable initial layout metadata. Live walls, doors and furnishings belong to BuildSystem. */
public record VillageLayout(String settlementId, Bounds plaza, Cell gate, boolean verticalGate, Cell bounty,
                            List<Building> buildings, List<Plot> plots, List<Cell> roads,
                            List<Anchor> anchors, List<GeneratedWorld.Placement> scenery, String editorData) {
    public static final int VERSION = 1;
    public enum Role { INN, HOUSE, BLACKSMITH, GENERAL_SHOP }
    public record Building(Role role, String blueprintId, Bounds bounds, Cell door, Facing facing) {}
    public record Plot(Role role, Bounds bounds, Cell access, Facing facing, boolean occupied) {}
    public record Anchor(String role, Cell cell) {}

    public VillageLayout {
        buildings = List.copyOf(buildings);
        plots = List.copyOf(plots);
        roads = List.copyOf(roads);
        anchors = List.copyOf(anchors);
        scenery = List.copyOf(scenery);
    }

    public VillageLayout(String settlementId, Bounds plaza, Cell gate, boolean verticalGate, Cell bounty,
                         List<Building> buildings, List<Plot> plots, List<Cell> roads, List<Anchor> anchors) {
        this(settlementId, plaza, gate, verticalGate, bounty, buildings, plots, roads, anchors, List.of());
    }

    public VillageLayout(String settlementId, Bounds plaza, Cell gate, boolean verticalGate, Cell bounty,
                         List<Building> buildings,List<Plot> plots,List<Cell> roads,List<Anchor> anchors,
                         List<GeneratedWorld.Placement> scenery){
        this(settlementId,plaza,gate,verticalGate,bounty,buildings,plots,roads,anchors,scenery,"");
    }

    public String plotId(Plot plot) { return settlementId + "_" + plot.role().name().toLowerCase(Locale.ROOT); }

    // Compact deterministic rows inside the existing JSON descriptor.
    String encode(int stride) {
        var fields = new StringJoiner("|").add(Integer.toString(VERSION)).add(settlementId)
                .add(rect(plaza)).add(point(gate)).add(verticalGate ? "1" : "0").add(point(bounty));
        var b = new StringJoiner(";");
        for (var item : buildings)
            b.add(item.role + "," + item.blueprintId + "," + rect(item.bounds) + "," + point(item.door)
                    + "," + item.facing);
        var p = new StringJoiner(";");
        for (var item : plots)
            p.add(item.role + "," + rect(item.bounds) + "," + point(item.access) + "," + item.facing
                    + "," + (item.occupied ? "1" : "0"));
        var route = new StringJoiner(",");
        for (Cell cell : roads) route.add(Integer.toString(cell.row() * stride + cell.col(), 36));
        var a = new StringJoiner(";");
        for (var item : anchors) a.add(item.role + "," + point(item.cell));
        fields.add(b.toString()).add(p.toString()).add(route.toString()).add(a.toString());
        if (!scenery.isEmpty() || !editorData.isEmpty()) {
            var objects = new StringJoiner(";");
            for (var object : scenery) objects.add(object.type().name() + "," + object.col() + "," + object.row()
                    + (object.buildingId()==null?"":","+object.buildingId()));
            fields.add(objects.toString());
        }
        if(!editorData.isEmpty())fields.add(editorData);
        return fields.toString();
    }

    static VillageLayout decode(String text, int width, int height) {
        var f = text.split("\\|", -1);
        if ((f.length < 10 || f.length > 12) || !f[0].equals(Integer.toString(VERSION)))
            throw new IllegalArgumentException("Unsupported village plan");
        var buildings = new ArrayList<Building>();
        for (String row : rows(f[6])) {
            var item = row.split(",");
            buildings.add(new Building(Role.valueOf(item[0]), item[1], bounds(item, 2), cell(item, 6),
                    Facing.valueOf(item[8])));
        }
        var plots = new ArrayList<Plot>();
        for (String row : rows(f[7])) {
            var item = row.split(",");
            plots.add(new Plot(Role.valueOf(item[0]), bounds(item, 1), cell(item, 5),
                    Facing.valueOf(item[7]), item[8].equals("1")));
        }
        var roads = new ArrayList<Cell>();
        if (!f[8].isEmpty())
            for (String token : f[8].split(",")) {
                int index = Integer.parseInt(token, 36);
                if (index < 0 || index >= width * height) throw new IllegalArgumentException("Invalid village road");
                roads.add(new Cell(index % width, index / width));
            }
        var anchors = new ArrayList<Anchor>();
        for (String row : rows(f[9])) {
            var item = row.split(",");
            anchors.add(new Anchor(item[0], cell(item, 1)));
        }
        var scenery = new ArrayList<GeneratedWorld.Placement>();
        if (f.length >= 11) for (String row : rows(f[10])) {
            var item = row.split(",");
            Cell c = cell(item, 1);
            scenery.add(new GeneratedWorld.Placement(world.WorldObjectType.valueOf(item[0]), c.col(), c.row(),item.length>3?item[3]:null));
        }
        return new VillageLayout(f[1], bounds(f[2].split(","), 0), cell(f[3].split(","), 0),
                f[4].equals("1"), cell(f[5].split(","), 0), buildings, plots, roads, anchors, scenery, f.length==12?f[11]:"");
    }

    private static String[] rows(String field) { return field.isEmpty() ? new String[0] : field.split(";"); }
    private static String point(Cell c) { return c.col() + "," + c.row(); }
    private static String rect(Bounds b) {
        return b.col() + "," + b.row() + "," + b.width() + "," + b.height();
    }
    private static int n(String[] fields, int index) { return Integer.parseInt(fields[index]); }
    private static Cell cell(String[] fields, int index) { return new Cell(n(fields, index), n(fields, index + 1)); }
    private static Bounds bounds(String[] fields, int index) {
        return new Bounds(n(fields, index), n(fields, index + 1), n(fields, index + 2), n(fields, index + 3));
    }
}
