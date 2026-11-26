package world.generation;

import art.Terrain;
import building.BuildingLayout;
import building.BuildingLayout.Cell;
import building.Decoration;
import building.PalisadePerimeter;
import java.util.*;

import static world.generation.SettlementInstance.Bounds;
import static world.generation.SettlementInstance.Facing;
import static world.generation.VillageLayout.Role.*;

final class VillagePlanner {
    private static final Comparator<Cell> CELL_ORDER = Comparator.comparingInt(Cell::row).thenComparingInt(Cell::col);
    private static final long LAYOUT_SALT = 0x78b51bca1d9f8ef3L;
    private record Lot(VillageBlueprints.Preset preset, Bounds bounds, Bounds claim, Cell door, Cell apron) {}
    private record Result(VillageLayout plan, BuildingLayout pieces) {}

    static void finish(GeneratedWorld world, List<VillageLayout> pinned) {
        if (pinned != null) {
            var seen = new HashSet<String>();
            for (var plan : pinned) {
                var site = world.settlements().getSettlementById(plan.settlementId());
                if (site == null || !seen.add(site.id())) throw new IllegalArgumentException("Unknown or duplicate village");
                pave(world, site, plan);
            }
            placeScenery(world,pinned);
            world.villages(pinned, new BuildingLayout(), Map.of());
            return;
        }
        if (world.settlements().all().isEmpty()) return;
        var blueprints = VillageBlueprints.load(world.generatorVersion);
        var config = VillageConfig.load(world.generatorVersion);
        var plans = new ArrayList<VillageLayout>();
        var pieces = new BuildingLayout();
        var diagnostics = new LinkedHashMap<String, String>();
        for (var site : world.settlements().all()) {
            var planner = new VillagePlanner(world, site, blueprints, config);
            long start = System.nanoTime();
            Result result;
            if(world.generatorVersion>=EditorVillage.VERSION && EditorVillage.selected()
                    && site.footprint().width()==authoring.TownFiles.SIZE && site.footprint().height()==authoring.TownFiles.SIZE){
                try {
                    var stamp=EditorVillage.load(site,blueprints);
                    result=new Result(stamp.layout(),stamp.buildings());
                } catch(java.io.IOException e){throw new IllegalStateException("Cannot load selected town template",e);}
            } else result=planner.search();
            String missing = planner.missing();
            String summary;
            if (result == null) {
                summary = "Layout unavailable after " + planner.attempts + " attempts. " + planner.failure;
            } else {
                var plan = result.plan;
                pave(world, site, plan);
                result.pieces.floors().forEach(pieces::put);
                result.pieces.structures().forEach(pieces::put);
                result.pieces.decorations().forEach(pieces::addDecoration);
                plans.add(plan);
                summary = "Access passed. " + plan.buildings().stream().map(VillageLayout.Building::blueprintId).toList()
                        + ", reserved " + plan.plots().stream().filter(p -> !p.occupied()).map(VillageLayout.Plot::role).toList()
                        + ", attempts " + planner.attempts;
                var unplaced = plan.plots().stream().filter(p -> !p.occupied() && !blueprints.forRole(p.role()).isEmpty())
                        .map(VillageLayout.Plot::role).toList();
                if (!unplaced.isEmpty()) summary += ". No usable placement selected for " + unplaced;
            }
            if (!missing.isEmpty()) summary += ". Missing presets " + missing;
            summary += String.format(Locale.ROOT, ". %.1f ms", (System.nanoTime() - start) / 1_000_000.0);
            diagnostics.put(site.id(), summary);
            if (result == null || Boolean.getBoolean("astral.dev")) System.out.println("[VILLAGES] " + site.id() + " " + summary);
        }
        placeScenery(world,plans);
        world.villages(plans, pieces, diagnostics);
    }

    private static void placeScenery(GeneratedWorld world, List<VillageLayout> plans) {
        if (plans.stream().allMatch(plan -> plan.scenery().isEmpty())) return;
        var objects = new ArrayList<>(world.objects());
        for (var plan : plans) {
            var site = world.settlements().getSettlementById(plan.settlementId());
            var used = new HashSet<Cell>();
            for (var prop : plan.scenery()) {
                var cell = new Cell(prop.col(),prop.row());
                if ((plan.editorData().isEmpty() && !VillageScenery.supports(prop.type())) || !site.footprint().contains(cell.col(),cell.row())
                        || !world.lowland(cell.col(),cell.row()) || !used.add(cell))
                    throw new IllegalArgumentException("Invalid village scenery in " + site.id());
                objects.add(prop);
            }
        }
        world.objects(objects);
    }

    private static void pave(GeneratedWorld world, SettlementInstance site, VillageLayout plan) {
        if(!plan.editorData().isEmpty()){EditorVillage.paint(world,site,plan.editorData());return;}
        if (!site.footprint().contains(plan.plaza())
                || !contains(plan.plaza(), plan.bounty())
                || !site.entrance().corridor().contains(plan.gate().col(), plan.gate().row())
                || plan.buildings().stream().anyMatch(b -> !site.footprint().contains(b.bounds())
                        || !contains(b.bounds(), b.door()))
                || plan.plots().stream().anyMatch(p -> !site.footprint().contains(p.bounds())
                        || !contains(site.footprint(), p.access())))
            throw new IllegalArgumentException("Village geometry outside reservation");
        for (var cell : plan.roads())
            if ((!site.footprint().contains(cell.col(), cell.row())
                    && !site.entrance().corridor().contains(cell.col(), cell.row()))
                    || !world.lowland(cell.col(), cell.row())
                    || !PlacementRules.walkableTerrain(world.terrain(cell.col(), cell.row())))
                throw new IllegalArgumentException("Village road outside walkable reservation");
        boolean pavedLanes = world.generatorVersion >= VillageConfig.LARGE_VILLAGE_VERSION;
        for (var cell : plan.roads())
            world.ground(cell.col(), cell.row(), pavedLanes ? Terrain.MOSS_PATH : Terrain.PATH,
                    world.tone(cell.col(), cell.row()));
        if (!pavedLanes && world.generatorVersion >= VillageConfig.WIDE_PLAZA_VERSION) spreadDirt(world, site, plan);
        for (int y = plan.plaza().row(); y < plan.plaza().bottom(); y++)
            for (int x = plan.plaza().col(); x < plan.plaza().right(); x++)
                world.ground(x, y, Terrain.COBBLE, world.tone(x, y));
    }

    private static void spreadDirt(GeneratedWorld world, SettlementInstance site, VillageLayout plan) {
        var footprint = site.footprint();
        var plaza = plan.plaza();
        var noise = new NoiseGenerator(site.seed());
        var roads = new HashSet<>(plan.roads());
        for (int y = footprint.row() + 1; y < footprint.bottom() - 1; y++)
            for (int x = footprint.col() + 1; x < footprint.right() - 1; x++) {
                if (plaza.contains(x, y) || world.terrain(x, y) != Terrain.GRASS) continue;
                int plazaGap = Math.max(0, Math.max(plaza.col() - x, x - plaza.right() + 1))
                        + Math.max(0, Math.max(plaza.row() - y, y - plaza.bottom() + 1));
                double wear = noise.sample(x * .13, y * .13, 149);
                boolean roadside = roads.contains(new Cell(x - 1, y)) || roads.contains(new Cell(x + 1, y))
                        || roads.contains(new Cell(x, y - 1)) || roads.contains(new Cell(x, y + 1));
                int edge = Math.min(Math.min(x - footprint.col(), footprint.right() - 1 - x),
                        Math.min(y - footprint.row(), footprint.bottom() - 1 - y));
                if (plazaGap == 1 || plazaGap <= 3 && wear > .30
                        || roadside && wear > .32 || edge >= 3 && wear > .36)
                    world.ground(x, y, Terrain.PATH, world.tone(x, y));
            }
    }

    private final GeneratedWorld world;
    private final SettlementInstance site;
    private final VillageBlueprints blueprints;
    private final VillageConfig config;
    private final Bounds area, inner;
    private final Cell gate, gateTail, inside, exterior;
    private final boolean vertical;
    private final VillageGrounds grounds;
    private int attempts;
    private String failure = "No valid arrangement";

    private VillagePlanner(GeneratedWorld world, SettlementInstance site, VillageBlueprints blueprints, VillageConfig config) {
        this.world = world;
        this.site = site;
        this.blueprints = blueprints;
        this.config = config;
        area = site.footprint();
        inner = new Bounds(area.col() + 1, area.row() + 1, area.width() - 2, area.height() - 2);
        var entry = site.entrance();
        var facing = entry.facing();
        vertical = facing.dx != 0;
        var center = new Cell(entry.col(), entry.row());
        Cell after = center.offset(vertical ? 0 : 1, vertical ? 1 : 0);
        boolean corner = vertical ? after.row() == area.bottom() - 1 : after.col() == area.right() - 1;
        gate = corner ? center.offset(vertical ? 0 : -1, vertical ? -1 : 0) : center;
        gateTail = gate.offset(vertical ? 0 : 1, vertical ? 1 : 0);
        inside = center.offset(-facing.dx, -facing.dy);
        exterior = new Cell(entry.connectionCol(), entry.connectionRow());
        grounds = world.generatorVersion >= VillageConfig.DECORATED_VILLAGE_VERSION
                ? new VillageGrounds(site,gate,gateTail) : null;
    }

    private String missing() {
        return Arrays.stream(VillageLayout.Role.values()).filter(r -> blueprints.forRole(r).isEmpty())
                .map(Enum::name).reduce((a, b) -> a + ", " + b).orElse("");
    }

    private Result search() {
        if (blueprints.forRole(INN).isEmpty() || blueprints.forRole(HOUSE).isEmpty()) {
            failure = "A valid inn and house preset are required";
            return null;
        }
        boolean widePlaza = world.generatorVersion >= VillageConfig.WIDE_PLAZA_VERSION;
        Result result = search(widePlaza, config.plaza());
        if (result != null || !widePlaza) return result;
        // Keep a village viable on small reservations that cannot fit a centered plaza.
        return search(false, Math.min(config.plaza(), 7));
    }

    private Result search(boolean widePlaza, int initialPlazaWidth) {
        var random = new SplittableRandom(site.seed() ^ LAYOUT_SALT);
        int wanted = random.nextInt(config.minHouses(), config.maxHouses() + 1);
        boolean smithAvailable = hasFittingService(BLACKSMITH);
        boolean shopAvailable = hasFittingService(GENERAL_SHOP);
        Result fallback = null;
        int bestServiceCount = -1;
        for (int i = 0; i < config.attempts(); i++) {
            double progress = i / (double) config.attempts();
            int houses = Math.max(config.minHouses(), wanted - (int) (progress * 4));
            int shrink = progress < .55 ? 0 : progress < .8 ? 2 : 4;
            int plazaSize = Math.max(5, initialPlazaWidth - shrink);
            int plazaDepth = widePlaza ? Math.max(5, config.plazaDepth() - Math.min(shrink, 2)) : plazaSize;
            int plazaOffset = !widePlaza ? -1 : progress < .35 ? 0 : progress < .65 ? 2 : 5;
            if (widePlaza && world.generatorVersion >= VillageConfig.LARGE_VILLAGE_VERSION) {
                // Keep the square central while leaving enough space for the Inn and its frontage.
                plazaSize = Math.min(plazaSize, Math.max(13, area.width() - 15));
                plazaDepth = Math.min(plazaDepth, Math.max(9, area.height() - 34));
                if (area.height() >= 48 && (i % 2 == 1 || grounds != null))
                    plazaOffset = Math.max(plazaOffset, 3);
            }
            if (widePlaza && area.height() < 40 && progress >= .65) {
                plazaOffset = 9;
                if (area.height() <= SettlementConfig.COMPACT_SIZE && progress >= .78) {
                    // The largest Inn leaves only a shallow residential band in a compact site.
                    plazaSize = Math.min(plazaSize, progress < .94 ? 11 : 9);
                    plazaDepth = Math.min(plazaDepth, 7);
                    plazaOffset = -1;
                }
            }
            boolean smith = smithAvailable && progress < .82;
            boolean shop = shopAvailable && progress < .82;
            if (smith && shop && progress >= .62) {
                // Give each service a chance when both together prevent a valid village.
                smith = i % 2 == 0;
                shop = !smith;
            }
            int requestedServices = (smith ? 1 : 0) + (shop ? 1 : 0);
            if (bestServiceCount >= requestedServices) return fallback;
            attempts++;
            var result = new Attempt(random.split()).plan(houses, plazaSize, plazaDepth, plazaOffset,
                    progress >= .55, smith, shop);
            if (result == null) continue;
            int builtServices = (int) result.plan.plots().stream().filter(VillageLayout.Plot::occupied).count();
            if (builtServices == requestedServices) return result;
            if (builtServices > bestServiceCount) {
                fallback = result;
                bestServiceCount = builtServices;
            }
        }
        return fallback;
    }

    private boolean hasFittingService(VillageLayout.Role role) {
        return blueprints.forRole(role).stream().anyMatch(preset ->
                preset.blueprint().width() <= config.plotWidth() && preset.blueprint().height() <= config.plotHeight());
    }

    private final class Attempt {
        private final SplittableRandom random;
        private final List<Bounds> occupied = new ArrayList<>();
        private final Set<Cell> aprons = new HashSet<>();
        private final List<Lot> lots = new ArrayList<>();
        private final List<VillageLayout.Plot> plots = new ArrayList<>();
        private final LinkedHashSet<Cell> roads = new LinkedHashSet<>();

        Attempt(SplittableRandom random) {
            this.random = random;
            var facing = site.entrance().facing();
            aprons.add(gate.offset(-facing.dx, -facing.dy));
            aprons.add(gateTail.offset(-facing.dx, -facing.dy));
        }

        Result plan(int houses, int plazaWidth, int plazaDepth, int plazaOffset, boolean compact,
                    boolean smith, boolean shop) {
            Cell center = new Cell(area.col() + area.width() / 2, area.row() + area.height() / 2);
            Bounds plaza = null;
            if (plazaOffset >= 0) {
                // Reserve the main public square before competing with the Inn and house lots.
                int lateral = plazaOffset / 2;
                Cell target = plazaOffset == 0 ? center : center.offset(random.nextInt(-lateral, lateral + 1),
                        random.nextInt(-plazaOffset, plazaOffset + 1));
                plaza = new Bounds(target.col() - plazaWidth / 2, target.row() - plazaDepth / 2,
                        plazaWidth, plazaDepth);
                if (!inner.contains(plaza) || !clearRect(plaza)) return rejected("Central plaza did not fit");
                occupied.add(plaza);
            }
            int innSide = random.nextBoolean() ? -1 : 1;
            int neighborhood = grounds == null ? 0 : Math.floorMod(site.seed(), 3);
            int innColumn = neighborhood == 1 ? 0 : innSide * area.width() / 4;
            boolean plazaFrontage = world.generatorVersion >= VillageConfig.PLAZA_FRONTAGE_VERSION;
            if (plazaFrontage) innColumn = plaza == null ? 0 : center(plaza).col()-center.col();
            Lot inn = chooseLot(INN, center.offset(innColumn, -area.height() / 3), compact);
            if (inn == null) return rejected("Inn footprint or entrance did not fit");
            if (plaza == null) {
                Cell plazaTarget = center.offset(random.nextInt(-8, 9), random.nextInt(-5, 9));
                plaza = chooseBounds(plazaWidth, plazaDepth, plazaTarget, .65);
                if (plaza == null) return rejected("Plaza did not fit");
                occupied.add(plaza);
            }
            Cell plazaCenter = center(plaza);
            boolean servicesFirst = plazaFrontage || random.nextBoolean();
            if (servicesFirst && !servicePlots(inn, plazaCenter, compact, smith, shop))
                return rejected("Future service plots did not fit");
            for (int i = 0; i < houses; i++) {
                int side = i % 2 == 0 ? -1 : 1;
                int x = side * (area.width() / 3 + random.nextInt(-3, 4));
                int y = area.height() / 3 + random.nextInt(-3, 4);
                if (neighborhood == 1) x = innSide * (area.width() / 3 + side * 4);
                if (neighborhood == 2 && i % 3 == 0) y = side * (area.height() / 5);
                if (plazaFrontage) {
                    x = side * (area.width()/3 + random.nextInt(-2,3));
                    y = (i < 2 ? 1 : -1) * (area.height()/3 + random.nextInt(-2,3));
                }
                Cell target = center.offset(x,y);
                if (chooseLot(HOUSE, target, compact) == null) return rejected("Residential lots did not fit");
            }
            if (!servicesFirst && !servicePlots(inn, plazaCenter, compact, smith, shop))
                return rejected("Future service plots did not fit");

            return connect(plaza, plazaCenter);
        }

        private boolean servicePlots(Lot inn, Cell plazaCenter, boolean compact, boolean smith, boolean shop) {
            for (var role : List.of(BLACKSMITH, GENERAL_SHOP)) {
                Cell target = inn.apron.offset(role == BLACKSMITH ? -9 : 9, random.nextInt(-5, 6));
                if (world.generatorVersion >= VillageConfig.PLAZA_FRONTAGE_VERSION)
                    target = plazaCenter.offset((role == BLACKSMITH ? 1 : -1) * (area.width()/2-4),
                            random.nextInt(-2,3));
                boolean build = role == BLACKSMITH ? smith : shop;
                Lot built = build ? chooseLot(role, target, compact) : null;
                if (built != null) {
                    plots.add(new VillageLayout.Plot(role, built.claim, built.apron, built.preset.facing(), true));
                    continue;
                }
                Bounds plot = chooseBounds(config.plotWidth(), config.plotHeight(), target, 1.0, plazaCenter);
                if (plot == null) return false;
                Cell access = plotAccess(plot, plazaCenter);
                occupied.add(plot);
                aprons.add(access);
                plots.add(new VillageLayout.Plot(role, plot, access, plotFacing(plot, access), false));
            }
            return true;
        }

        private Result connect(Bounds plaza, Cell plazaCenter) {
            // Route to all frontages with the same blocked grid. Plaza is open for routing.
            occupied.remove(plaza);
            List<Cell> main = route(inside, plazaCenter);
            if (main.isEmpty()) return rejected("Gate and plaza could not connect");
            roads.addAll(main);
            widen(main);
            for (Lot lot : lots) {
                List<Cell> connection = route(lot.apron, plazaCenter);
                if (connection.isEmpty()) return rejected("No road to " + lot.preset.blueprint().id());
                roads.addAll(connection);
                var facing = lot.preset.facing();
                for (Cell c = lot.door.offset(facing.dx, facing.dy); !c.equals(lot.apron);
                        c = c.offset(facing.dx, facing.dy)) roads.add(c);
            }
            for (var plot : plots) {
                List<Cell> connection = route(plot.access(), plazaCenter);
                if (connection.isEmpty()) return rejected("No road to " + plot.role());
                roads.addAll(connection);
            }
            var facing = site.entrance().facing();
            for (Cell half : List.of(gate, gateTail)) {
                Cell c = half.offset(-facing.dx, -facing.dy);
                if (freeRoad(c)) roads.add(c);
                for (int i = 0; i <= corridorLength(); i++) {
                    c = half.offset(facing.dx * i, facing.dy * i);
                    if (site.entrance().corridor().contains(c.col(), c.row())) roads.add(c);
                }
            }
            if (grounds != null) roads.addAll(grounds.lane);
            var scenery = grounds == null ? List.<GeneratedWorld.Placement>of()
                    : VillageScenery.plan(site.seed(), area, plaza, lots.stream().map(Lot::bounds).toList(),
                            lots.getFirst().apron, plots.stream().map(VillageLayout.Plot::bounds).toList(),
                            roads, aprons, grounds, world.generatorVersion >= VillageConfig.PLANTED_VILLAGE_VERSION);
            var pieces = buildPieces();
            decorate(pieces, plaza);
            String conflict = pieces.decorationConflict();
            if (conflict != null) return rejected(conflict);
            var corridor = site.entrance().corridor();
            int left = Math.min(area.col(), corridor.col()), top = Math.min(area.row(), corridor.row());
            var navArea = new Bounds(left, top, Math.max(area.right(), corridor.right()) - left,
                    Math.max(area.bottom(), corridor.bottom()) - top).expand(1);
            var nav = new VillageNavigation(world, navArea, pieces, exterior,
                    VillageScenery.collisionBoxes(scenery,48));
            if (!nav.reaches(inside) || !nav.reachesCenter(plazaCenter))
                return rejected("Gate or plaza failed collision validation");
            for (Cell c : roads)
                if (!nav.reaches(c)) return rejected("A road is blocked by collision");
            var anchors = new ArrayList<VillageLayout.Anchor>();
            anchors.add(new VillageLayout.Anchor("plaza_gathering", plazaCenter));
            if (nav.reachesCenter(inside)) anchors.add(new VillageLayout.Anchor("gate_arrival", inside));
            Cell bounty = new Cell(plazaCenter.col(), plaza.row() + 1);
            if (!nav.reachesCenter(bounty)) return rejected("Bounty location is blocked");
            anchors.add(new VillageLayout.Anchor("bounty_board", bounty));
            for (var plot : plots)
                if (!nav.reachesCenter(plot.access())) return rejected("Service frontage is blocked");
                else if (!plot.occupied()) anchors.add(new VillageLayout.Anchor(plot.role().name().toLowerCase(Locale.ROOT), plot.access()));
            for (var lot : lots) {
                var direction = lot.preset.facing();
                if (!nav.reaches(lot.door) || !nav.reaches(lot.door.offset(-direction.dx, -direction.dy)))
                    return rejected("Blocked building door");
                Cell interior = interiorAnchor(lot, nav);
                if (interior == null) return rejected("Furnished interior is inaccessible");
                var role = lot.preset.role();
                anchors.add(new VillageLayout.Anchor(role == INN ? "inn_customer"
                        : role == HOUSE ? "house_resident" : role.name().toLowerCase(Locale.ROOT), interior));
                for (var anchor : lot.preset.anchors()) {
                    var position = absolute(lot.bounds, anchor.cell());
                    if (nav.reachesCenter(position)) anchors.add(new VillageLayout.Anchor(anchor.role(), position));
                }
                Cell workstation = furnitureAnchor(lot, nav, role == INN ? "bar_counter" : "bed_");
                if (workstation != null && (role == INN || role == HOUSE))
                    anchors.add(new VillageLayout.Anchor(role == INN ? "innkeeper_counter" : "house_bedside", workstation));
            }
            var buildings = lots.stream().map(l -> new VillageLayout.Building(l.preset.role(),
                    l.preset.blueprint().id(), l.bounds, l.door, l.preset.facing())).toList();
            var plan = new VillageLayout(site.id(), plaza, gate, vertical, bounty, buildings, plots,
                    roads.stream().sorted(CELL_ORDER).toList(), anchors, scenery);
            return new Result(plan, pieces);
        }

        private Result rejected(String reason) {
            failure = reason;
            return null;
        }

        private int corridorLength() {
            var bounds = site.entrance().corridor();
            return vertical ? bounds.width() : bounds.height();
        }

        private Lot chooseLot(VillageLayout.Role role, Cell target, boolean compact) {
            var presets = new ArrayList<>(blueprints.forRole(role));
            var ranks = new HashMap<VillageBlueprints.Preset, Double>();
            for (var preset : presets) {
                double size = preset.blueprint().width() * preset.blueprint().height();
                ranks.put(preset, -Math.log(1 - random.nextDouble()) / preset.weight()
                        + (compact ? size / 10 : role == HOUSE && size < 90 ? 2 : 0));
            }
            presets.sort(Comparator.comparingDouble(ranks::get));
            for (var preset : presets) {
                int w = preset.blueprint().width(), h = preset.blueprint().height();
                Bounds best = null, building = null;
                double bestScore = Double.POSITIVE_INFINITY;
                boolean service = role == BLACKSMITH || role == GENERAL_SHOP;
                if (service && (w > config.plotWidth() || h > config.plotHeight())) continue;
                int claimWidth = service ? config.plotWidth() : w;
                int claimHeight = service ? config.plotHeight() : h;
                for (int y = inner.row(); y + claimHeight <= inner.bottom(); y++)
                    for (int x = inner.col(); x + claimWidth <= inner.right(); x++) {
                        var claim = new Bounds(x, y, claimWidth, claimHeight);
                        var facing = preset.facing();
                        var rect = new Bounds(x + (facing == Facing.EAST ? claimWidth - w : 0),
                                y + (facing == Facing.SOUTH ? claimHeight - h : 0), w, h);
                        Cell apron = absolute(rect, preset.outside());
                        if (!clearRect(claim) || !freeRoad(apron) || contains(claim, apron)) continue;
                        double score = positionScore(claim, target, role == INN ? .55 : 1.0);
                        if (score < bestScore) {
                            bestScore = score;
                            best = claim;
                            building = rect;
                        }
                    }
                if (best != null) {
                    var rect = building;
                    var lot = new Lot(preset, rect, best, absolute(rect, preset.door()), absolute(rect, preset.outside()));
                    occupied.add(best);
                    aprons.add(lot.apron);
                    lots.add(lot);
                    return lot;
                }
            }
            return null;
        }

        private Bounds chooseBounds(int width, int height, Cell target, double jitter, Cell... frontageTarget) {
            Bounds best = null;
            double bestScore = Double.POSITIVE_INFINITY;
            for (int y = inner.row(); y + height <= inner.bottom(); y++)
                for (int x = inner.col(); x + width <= inner.right(); x++) {
                    var candidate = new Bounds(x, y, width, height);
                    if (!clearRect(candidate) || frontageTarget.length > 0 && plotAccess(candidate, frontageTarget[0]) == null)
                        continue;
                    double score = positionScore(candidate, target, jitter);
                    if (score < bestScore) {
                        bestScore = score;
                        best = candidate;
                    }
                }
            return best;
        }

        private double positionScore(Bounds rect, Cell target, double jitter) {
            var center = center(rect);
            return Math.abs(center.col() - target.col()) + Math.abs(center.row() - target.row())
                    + random.nextDouble(0, 12 * jitter);
        }

        private boolean clearRect(Bounds rect) {
            if (grounds != null && !grounds.fitsLot(rect)) return false;
            for (Bounds b : occupied) if (b.expand(config.clearance()).intersects(rect)) return false;
            for (Cell c : aprons) if (contains(rect, c)) return false;
            return true;
        }

        private Cell plotAccess(Bounds b, Cell target) {
            var center = center(b);
            return List.of(new Cell(center.col(), b.bottom()), new Cell(b.right(), center.row()),
                    new Cell(b.col() - 1, center.row()), new Cell(center.col(), b.row() - 1))
                    .stream().filter(this::freeRoad)
                    .min(Comparator.comparingInt(c -> Math.abs(c.col() - target.col()) + Math.abs(c.row() - target.row())))
                    .orElse(null);
        }

        private boolean freeRoad(Cell c) {
            if (!contains(inner, c) || grounds != null && !grounds.walkable(c)) return false;
            for (Bounds b : occupied) if (contains(b, c)) return false;
            return true;
        }

        private List<Cell> route(Cell start, Cell end) {
            int width = area.width(), size = width * area.height();
            int[] parent = new int[size], queue = new int[size];
            Arrays.fill(parent, -1);
            int begin = index(start), finish = index(end);
            queue[0] = begin;
            parent[begin] = begin;
            int tail = 1, offset = random.nextInt(4);
            for (int head = 0; head < tail && parent[finish] < 0; head++) {
                int id = queue[head];
                Cell c = decode(id);
                for (int i = 0; i < 4; i++) {
                    int d = (i + offset) % 4;
                    Cell n = c.offset(BuildingLayout.DC[d], BuildingLayout.DR[d]);
                    if (!freeRoad(n)) continue;
                    int next = index(n);
                    if (parent[next] >= 0) continue;
                    parent[next] = id;
                    queue[tail++] = next;
                }
            }
            if (parent[finish] < 0) return List.of();
            var path = new ArrayList<Cell>();
            for (int id = finish; id != begin; id = parent[id]) path.add(decode(id));
            path.add(start);
            return path;
        }

        private int index(Cell c) { return (c.row() - area.row()) * area.width() + c.col() - area.col(); }
        private Cell decode(int i) { return new Cell(area.col() + i % area.width(), area.row() + i / area.width()); }

        private void widen(List<Cell> main) {
            for (int i = 0; i + 1 < main.size(); i++) {
                Cell a = main.get(i), b = main.get(i + 1);
                int dx = b.row() - a.row(), dy = a.col() - b.col();
                for (int side : config.mainRoad() == 3 ? new int[] {1, -1}
                        : config.mainRoad() == 2 ? new int[] {1} : new int[0]) {
                    Cell adjacent = a.offset(dx * side, dy * side);
                    Cell besideNext = b.offset(dx * side, dy * side);
                    if (freeRoad(adjacent) && freeRoad(besideNext)) {
                        roads.add(adjacent);
                        roads.add(besideNext);
                    }
                }
            }
        }

        private BuildingLayout buildPieces() {
            var boundary = new ArrayList<Cell>();
            if (grounds != null) boundary.addAll(grounds.fence);
            else for (int y = area.row(); y < area.bottom(); y++)
                for (int x = area.col(); x < area.right(); x++)
                    if (!inner.contains(x, y)) boundary.add(new Cell(x, y));
            var pieces = PalisadePerimeter.plan(boundary, List.of(new PalisadePerimeter.Entrance(gate, vertical, true)));
            int count = 0;
            for (var lot : lots) {
                var blueprint = lot.preset.blueprint();
                var layout = blueprint.layout();
                layout.floors().forEach((c, t) -> pieces.put(absolute(lot.bounds, c), t));
                layout.structures().forEach((c, t) -> pieces.put(absolute(lot.bounds, c), t));
                int prop = 0;
                for (var d : layout.decorations())
                    pieces.addDecoration(new Decoration(site.id() + "_building_" + count + "_" + prop++,
                            d.element(), d.x() + lot.bounds.col() * 48.0, d.y() + lot.bounds.row() * 48.0,
                            d.flipped(), d.rotation()));
                count++;
            }
            return pieces;
        }

        private void decorate(BuildingLayout pieces, Bounds plaza) {
            occupied.add(plaza);
            int placed = 0;
            for (Cell c : List.of(new Cell(plaza.col() - 1, plaza.row()),
                    new Cell(plaza.right(), plaza.bottom() - 1),
                    new Cell(plaza.col(), plaza.bottom()),
                    lots.getFirst().apron.offset(2, 0), inside.offset(0, 2),
                    new Cell(plaza.col(), plaza.row()), new Cell(plaza.right() - 1, plaza.row()),
                    new Cell(plaza.right() - 1, plaza.bottom() - 1))) {
                if ((!freeRoad(c) && !contains(plaza, c)) || roads.contains(c) || aprons.contains(c)
                        || placed > 0 && random.nextDouble() < .25) continue;
                var decor = new Decoration(site.id() + "_garden_" + placed, "potted_plant",
                        c.col() * 48.0 + 24, c.row() * 48.0 + 32, false);
                if (pieces.decorations().stream().anyMatch(d -> d.id().equals(decor.id())
                        || d.x() == decor.x() && d.y() == decor.y())) continue;
                pieces.addDecoration(decor);
                placed++;
            }
        }

        private Cell interiorAnchor(Lot lot, VillageNavigation nav) {
            var blueprint = lot.preset.blueprint();
            var layout = blueprint.layout();
            return layout.floors().keySet().stream().filter(c -> !layout.structures().containsKey(c))
                    .sorted(CELL_ORDER).map(c -> absolute(lot.bounds, c))
                    .filter(c -> Math.abs(c.col() - lot.door.col()) + Math.abs(c.row() - lot.door.row()) >= 2)
                    .filter(nav::reachesCenter).findFirst().orElse(null);
        }

        private Cell furnitureAnchor(Lot lot, VillageNavigation nav, String elementPrefix) {
            var layout = lot.preset.blueprint().layout();
            var prop = layout.decorations().stream().filter(d -> d.element().startsWith(elementPrefix))
                    .findFirst().orElse(null);
            if (prop == null) return null;
            return layout.floors().keySet().stream().filter(c -> !layout.structures().containsKey(c))
                    .sorted(Comparator.comparingDouble((Cell c) -> Math.hypot(
                            c.col() + .5 - prop.x() / 48, c.row() + .5 - prop.y() / 48))
                            .thenComparing(CELL_ORDER))
                    .filter(c -> Math.hypot(c.col() + .5 - prop.x() / 48, c.row() + .5 - prop.y() / 48) <= 2)
                    .map(c -> absolute(lot.bounds, c)).filter(nav::reachesCenter).findFirst().orElse(null);
        }
    }

    private static Facing plotFacing(Bounds b, Cell c) {
        return c.row() == b.bottom() ? Facing.SOUTH : c.col() == b.right() ? Facing.EAST
                : c.col() < b.col() ? Facing.WEST : Facing.NORTH;
    }

    private static boolean contains(Bounds b, Cell c) { return b.contains(c.col(), c.row()); }
    private static Cell center(Bounds b) { return new Cell(b.col() + b.width() / 2, b.row() + b.height() / 2); }
    private static Cell absolute(Bounds b, Cell c) { return c.offset(b.col(), b.row()); }
}
