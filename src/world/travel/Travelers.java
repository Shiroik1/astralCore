package world.travel;

import building.BuildingLayout.Cell;
import crafting.RecipeRegistry;
import entity.Entity;
import entity.Player;
import entity.VillageResident;
import interaction.InteractionTargetResolver;
import interaction.InteractionValidator;
import main.Gamepanel;
import monster.SlimeMotion;
import object.ItemType;
import service.ServiceCatalog.Product;
import world.DayCycle;
import world.ResidentProfiles;
import world.WorldObject;
import world.WorldObjectType;
import world.generation.EnvironmentRegion;
import world.generation.VillageLayout;

import java.awt.*;
import java.util.*;
import java.util.List;

import static world.DayCycle.TICKS_PER_DAY;
import static world.travel.TravelRoutes.distance;

public final class Travelers {
    public enum State { UNAVAILABLE, TRAVELING, ARRIVING, WORKING, LEISURE, RESTING, CAMPING,
        DEPARTING, TALKING_TO_PLAYER, FLEEING_DANGER, SCRIPTED_STORY_ENCOUNTER }

    public static final class Data {
        public String id, name, occupation, appearance, personality;
        public String settlement, previous, destination, story, storyDialogue;
        public int x, y, originCol, originRow, aimCol, aimRow, visits, encounters, firstDay,
                lastDay, lastVisit, nextRareDay, lastOpportunity, hp;
        public long departure, arrival, leaveAt, recoverAt;
        public State state, resume;
        public String lastSeenSettlement;
        public Purchase[] purchases;
        public String[] dialogueSeen;
        public boolean camp, unique;
    }

    public static final class Purchase {
        public String id;
        public int quantity;
    }

    public record Sighting(String travelerId, String name, State state, String settlement,
                           String destination, int worldDay, int lastEncounterDay, String lastEncounterSettlement,
                           Cell position, long expectedArrival, int encounters, boolean present) {}
    private record Destination(String village, Cell cell, int weight, boolean camp) {}
    private record RouteKey(Cell from, Cell to, long topology) {}
    private static final Cell[] SIDES = {new Cell(1,0), new Cell(-1,0), new Cell(0,1), new Cell(0,-1)};
    private static final int INITIAL_HOUR = 7;
    private static final String STOCK_PREFIX = "traveler/";

    private final Gamepanel gp;
    private final Map<String, Traveler> population = new LinkedHashMap<>();
    private final Map<RouteKey, List<Cell>> routes = new LinkedHashMap<>(24,.75f,true);
    private final Set<Cell> opened = new HashSet<>();
    private TravelRoutes navigation;
    private boolean clockSkipped;
    private long simulationPulse, nextRoutePlan, routeNanos, routePeakNanos;
    private int routeChecks;

    private final class Traveler {
        final TravelerProfiles.Profile profile;
        final Data data;
        final Map<String,Integer> purchases = new LinkedHashMap<>();
        final Set<String> seen = new LinkedHashSet<>();
        VillageResident actor;
        List<Cell> route = List.of();
        List<Cell> localRoute = List.of();
        Cell localGoal, workAnchor;
        int shiftMinute = -1;
        long localTopology = Long.MIN_VALUE;
        String rejection = "";
        int waypoint, localWaypoint, stockPeriod = Integer.MIN_VALUE;
        long nextPlan;
        boolean pendingRehydrate;
        List<Product> products = List.of();
        Entity fire, supplies;

        Traveler(TravelerProfiles.Profile profile, Data data) {
            this.profile = profile;
            this.data = data;
            if (data.purchases != null) for (var purchase : data.purchases)
                if (purchase!=null && purchase.id!=null && purchase.quantity>0)
                    purchases.put(purchase.id,purchase.quantity);
            if (data.dialogueSeen != null) seen.addAll(Arrays.asList(data.dialogueSeen));
        }

        Cell current() {
            return new Cell(Math.floorDiv(data.x + gp.tileSize / 2, gp.tileSize),
                    Math.floorDiv(data.y + gp.tileSize / 2, gp.tileSize));
        }

        Cell aim() { return new Cell(data.aimCol,data.aimRow); }
        Cell origin() { return new Cell(data.originCol,data.originRow); }

        VillageResident actor() {
            if (actor == null) {
                var at = current();
                actor = new VillageResident(gp, data.id, null, data.name, "villager", data.personality,
                        data.appearance, new VillageResident.Assignment(data.id, at, "down", null), null, 0);
                actor.HP = Math.clamp(data.hp,1,actor.maxHP);
                actor.worldX = data.x;
                actor.worldY = data.y;
            }
            return actor;
        }

        boolean trading() {
            return (data.state == State.WORKING || data.state == State.CAMPING && hour() >= 8 && hour() < 18
                    && actor != null && reached(actor,aim()))
                    && (!profile.stock().isEmpty() || !profile.recipes().isEmpty());
        }
    }

    public Travelers(Gamepanel gp) { this.gp = gp; }

    public void install(Data[] saved) {
        population.clear();
        navigation = null;
        routes.clear();
        opened.clear();
        simulationPulse = nextRoutePlan = routeNanos = routePeakNanos = 0;
        routeChecks = 0;
        clockSkipped = false;
        if (gp.generatedWorld == null || gp.generatedWorld.heights() == null || gp.isNetworked || gp.arena.training) return;
        var records = new HashMap<String,Data>();
        if (saved != null) for (Data d : saved)
            if (d != null && d.id != null && d.state != null) records.putIfAbsent(d.id,d);
        var options = TravelerProfiles.DATA;
        int villageCount = gp.generatedWorld.villages().size();
        int generics = Math.min(options.maximum, options.minimum + villageCount + (villageCount > 0 ? 1 : 0));
        int index = 0;
        for (var profile : options.profiles) {
            if (!profile.unique() && index >= generics) continue;
            Data entry = records.get(profile.id());
            if (entry == null || !gp.generatedWorld.heights().inside(entry.originCol,entry.originRow)
                    || !gp.generatedWorld.heights().inside(entry.aimCol,entry.aimRow)) {
                entry = new Data();
                entry.id = profile.id();
                entry.x = gp.generatedWorld.spawnCol * gp.tileSize;
                entry.y = gp.generatedWorld.spawnRow * gp.tileSize;
                entry.originCol = entry.aimCol = gp.generatedWorld.spawnCol;
                entry.originRow = entry.aimRow = gp.generatedWorld.spawnRow;
                entry.hp = 40;
                entry.state = State.UNAVAILABLE;
                entry.nextRareDay = gp.lighting.cycle.day() + (profile.unique() ? profile.minimumGap() : index);
                entry.departure = dayStart(entry.nextRareDay) + INITIAL_HOUR * TICKS_PER_DAY / 24;
            }
            if (entry.name == null) entry.name=profile.name();
            if (entry.occupation == null) entry.occupation=profile.occupation();
            if (entry.appearance == null) entry.appearance=profile.appearance();
            if (entry.personality == null) entry.personality=profile.personality();
            entry.unique=profile.unique();
            var traveler = new Traveler(profile, entry);
            traveler.pendingRehydrate = records.get(profile.id()) == entry && entry.state != State.UNAVAILABLE;
            population.put(profile.id(), traveler);
            if (!profile.unique()) index++;
        }
    }

    public boolean owns(String id) { return population.containsKey(id); }

    public Data[] snapshot() {
        return population.values().stream().map(t -> {
            Data d = t.data;
            d.purchases = t.purchases.entrySet().stream().map(entry -> {
                var purchase = new Purchase();
                purchase.id=entry.getKey();
                purchase.quantity=entry.getValue();
                return purchase;
            }).toArray(Purchase[]::new);
            d.dialogueSeen = t.seen.toArray(String[]::new);
            if (t.actor != null) d.hp = t.actor.HP;
            return d;
        }).toArray(Data[]::new);
    }

    public Sighting sighting(String id) {
        var t = population.get(id);
        if (t == null) return null;
        Data d = t.data;
        return new Sighting(d.id,d.name,d.state,d.settlement,d.destination,gp.lighting.cycle.day(),
                d.lastDay,d.lastSeenSettlement,t.current(),d.arrival,d.encounters,
                t.actor != null && t.actor.visible);
    }

    public List<Sighting> sightings() { return population.keySet().stream().map(this::sighting).toList(); }

    public VillageResident presentActor(String id) {
        var traveler = population.get(id);
        return traveler == null || traveler.actor == null || !traveler.actor.visible ? null : traveler.actor;
    }

    public String localSighting(String settlement) {
        for (var t : population.values()) if (settlement.equals(t.data.settlement)
                && t.data.state!=State.DEPARTING && t.data.state!=State.FLEEING_DANGER)
            return "I saw " + t.data.name + " around the village today.";
        return "";
    }

    private long now() {
        return dayStart(gp.lighting.cycle.day()) + Math.round(gp.lighting.cycle.time() * TICKS_PER_DAY);
    }

    private static long dayStart(int day) { return (day - 1L) * TICKS_PER_DAY; }
    private float hour() { return gp.lighting.cycle.hour(); }
    private TravelRoutes navigation() {
        if (navigation == null) navigation = new TravelRoutes(gp);
        return navigation;
    }

    public void worldTimeAdvanced(DayCycle.Advance advance) {
        if (advance.skippedTicks() > 0) clockSkipped = true;
    }

    public void update() {
        if (population.isEmpty() || gp.localPlayer()==null || gp.isNetworked || gp.quests.inDungeon() || gp.arena.training) return;
        if (!opened.isEmpty() && gp.currentTick % 12 == 0) opened.removeIf(gp.buildings::finishTravelerGate);
        long now = now();
        boolean pulse = gp.currentTick >= simulationPulse || clockSkipped;
        if (pulse) simulationPulse = gp.currentTick + 12;
        for (var t : population.values()) {
            if (pulse) {
                advance(t,now,clockSkipped);
                if (t.data.camp && !journey(t.data.state) && inActive(t.aim())) {
                    if (safeCamp(t.aim())) {
                        if (t.fire == null) createCamp(t);
                    } else t.fire = t.supplies = null;
                }
            }
            if (t.actor != null && t.actor.visible) tick(t);
        }
        clockSkipped = false;
    }

    private void advance(Traveler t, long now, boolean skipped) {
        var d = t.data;
        if (d.story != null) {
            if (t.actor == null || !t.actor.visible) activate(t);
            if (d.state == State.TALKING_TO_PLAYER && !busy(t)) d.state=State.SCRIPTED_STORY_ENCOUNTER;
            return;
        }
        // A large skip folds the overdue visit into one current schedule.
        if (skipped && !busy(t) && d.state != State.FLEEING_DANGER) {
            if (journey(d.state) && now >= d.arrival && now < d.leaveAt && d.state != State.DEPARTING)
                arrive(t, false);
            if (now >= d.leaveAt && d.state != State.UNAVAILABLE) retire(t, now);
        }
        switch (d.state) {
            case UNAVAILABLE -> {
                if (now < d.departure || gp.currentTick < t.nextPlan || gp.currentTick < nextRoutePlan) return;
                int day = gp.lighting.cycle.day();
                if (t.profile.unique()) {
                    if (day < d.nextRareDay || d.lastOpportunity == day) return;
                    d.lastOpportunity = day;
                    int absence = day - d.nextRareDay + t.profile.minimumGap();
                    if (absence < t.profile.maximumAbsence()
                            && random(t,day).nextDouble() >= t.profile.chance()) return;
                }
                nextRoutePlan = gp.currentTick + 12;
                if (!plan(t,now)) {
                    t.nextPlan = gp.currentTick + 240;
                    if (t.profile.unique()) d.departure = dayStart(day+1);
                }
            }
            case TRAVELING, ARRIVING, DEPARTING -> {
                if (t.actor != null && t.actor.visible) return;
                if (now >= d.leaveAt && d.state != State.DEPARTING) { retire(t,now); return; }
                if (now >= d.arrival) {
                    if (d.state == State.DEPARTING) {
                        if (!onScreen(t.aim())) {
                            position(t,t.aim());
                            retire(t, now);
                        } else activateRoute(t,now);
                    } else if (!onScreen(t.aim())) arrive(t,false);
                    else activateRoute(t,now);
                    return;
                }
                activateRoute(t,now);
            }
            case CAMPING, WORKING, LEISURE, RESTING -> {
                if (now >= d.leaveAt && !busy(t)) {
                    if (t.actor == null || !t.actor.visible) retire(t,now);
                    else depart(t,now);
                    return;
                }
                if (t.actor == null || !t.actor.visible) activate(t);
                if (t.actor != null && t.actor.visible && !busy(t) && d.settlement!=null) schedule(t);
            }
            case TALKING_TO_PLAYER -> {
                if (!busy(t)) d.state = d.resume == null ? State.LEISURE : d.resume;
            }
            case FLEEING_DANGER -> {
                if ((t.actor == null || !t.actor.visible) && now >= d.recoverAt) recover(t,now);
            }
            default -> {}
        }
    }

    private static boolean journey(State state) {
        return state == State.TRAVELING || state == State.ARRIVING || state == State.DEPARTING;
    }

    private boolean plan(Traveler t, long now) {
        var d = t.data;
        t.pendingRehydrate = false;
        var rng = random(t, d.visits + 29L * gp.lighting.cycle.day());
        Cell origin = t.current();
        if (d.visits == 0 && d.arrival == 0) {
            // Each new traveler enters along a walkable approach outside the current view.
            for (int i=0; i<48; i++) {
                var entry = origin.offset(rng.nextInt(-24,25),rng.nextInt(-24,25));
                if (onScreen(entry) || !wild(entry) || !navigation().valid(entry)
                        || !gp.generatedWorld.heights().reachable(entry.col(),entry.row())) continue;
                origin = entry;
                break;
            }
        }
        var candidates = destinations(t,rng);
        while (!candidates.isEmpty()) {
            int total = candidates.stream().mapToInt(Destination::weight).sum();
            int roll = rng.nextInt(total), index = 0;
            while (roll >= candidates.get(index).weight) roll -= candidates.get(index++).weight;
            var chosen = candidates.remove(index);
            if (distance(origin,chosen.cell) < 5) continue;
            var route = arrivalRoute(origin, chosen);
            if (route.isEmpty()) {
                t.rejection = "unreachable " + chosen.cell;
                continue;
            }
            t.rejection = "";
            d.previous = d.settlement == null ? d.previous : d.settlement;
            d.settlement = null;
            d.destination = chosen.village;
            d.camp = chosen.camp;
            t.fire = t.supplies = null;
            position(t,origin);
            startJourney(t,chosen.cell,route,now,State.TRAVELING);
            var durations = TravelerProfiles.DATA;
            int days = (t.profile.unique() ? t.profile.rareVisit()
                    : chosen.camp ? durations.campVisit : durations.villageVisit).pick(rng);
            d.leaveAt = d.arrival + (long)days * TICKS_PER_DAY;
            return true;
        }
        if (t.rejection.isEmpty()) t.rejection = "no eligible destination";
        return false;
    }

    private List<Cell> arrivalRoute(Cell start, Destination destination) {
        if (destination.village == null || inside(start,destination.village))
            return route(start,destination.cell);
        var entrance = gp.generatedWorld.settlements().getSettlementById(destination.village).entrance();
        Cell approach = new Cell(entrance.connectionCol(),entrance.connectionRow());
        var first = route(start,approach);
        var second = route(approach,destination.cell);
        if (first.isEmpty() || second.isEmpty()) return List.of();
        var joined = new ArrayList<>(first);
        joined.addAll(second.subList(1,second.size()));
        return List.copyOf(joined);
    }

    private List<Destination> destinations(Traveler t, SplittableRandom rng) {
        var candidates = new ArrayList<Destination>();
        var w = gp.generatedWorld;
        var profile = t.profile;
        for (var site : w.settlements().all()) {
            var layout = w.village(site.id());
            if (layout == null || profile.villageWeight() == 0
                    || site.id().equals(t.data.settlement) || visitors(site.id(),t) >= TravelerProfiles.DATA.visitors) continue;
            Cell focus = visitorAnchor(t, layout, false, null);
            if (focus == null) continue;
            int weight = Math.max(1, profile.villageWeight() * 10 / (1 + distance(t.current(),focus)/65));
            if (site.id().equals(t.data.previous)) weight = Math.max(1,weight / 3);
            candidates.add(new Destination(site.id(),focus,weight,false));
        }
        int width = w.config.width(), height = w.config.height();
        for (int i=0; i<88 && candidates.size() < w.villages().size()+4; i++) {
            Cell at = new Cell(rng.nextInt(3,width-3),rng.nextInt(3,height-3));
            int range = distance(t.current(),at);
            if (range < 10 || range > 100 || onScreen(at) || !wild(at) || !navigation().valid(at)
                    || campOccupant(t, at)) continue;
            var region = w.regions().dominant(at.col(),at.row());
            int weight = region == EnvironmentRegion.POND_SHORE ? profile.pondWeight()
                    : region == EnvironmentRegion.FOREST_GROVE ? profile.forestWeight() : 2;
            boolean camp = t.profile.unique() || rng.nextInt(4) != 0;
            if (weight > 0 && (!camp || safeCamp(at)))
                candidates.add(new Destination(null,at,weight,camp));
        }
        return candidates;
    }

    private boolean wild(Cell at) {
        var w = gp.generatedWorld;
        if (!w.heights().inside(at.col(),at.row())) return false;
        var nest = w.slimeNest();
        if (w.reserved(at.col(),at.row()) || w.encounterProtected(at.col(),at.row())) return false;
        if (nest != null && at.col() >= nest.col()-4 && at.col() < nest.col()+nest.size()+4
                && at.row() >= nest.row()-4 && at.row() < nest.row()+nest.size()+4) return false;
        return w.settlements().getSettlementsIntersectingChunk(
                Math.floorDiv(at.col(),world.chunk.ChunkConfig.SIZE), Math.floorDiv(at.row(),world.chunk.ChunkConfig.SIZE))
                .stream().noneMatch(s -> s.buffer().contains(at.col(),at.row()));
    }

    private boolean campOccupant(Traveler self, Cell at) {
        return population.values().stream().anyMatch(t -> t != self && t.data.camp && distance(t.aim(),at) < 4);
    }

    private boolean safeCamp(Cell c) {
        return navigation().valid(c.offset(-1,0)) && navigation().valid(c.offset(0,1))
                && !gp.buildings.coversGround(c.col(),c.row())
                && !gp.buildings.coversGround(c.col()-1,c.row())
                && !gp.buildings.coversGround(c.col(),c.row()+1);
    }

    private int visitors(String settlement, Traveler self) {
        return (int) population.values().stream().filter(t -> t != self
                && (settlement.equals(t.data.settlement) || settlement.equals(t.data.destination))).count();
    }

    private Cell visitorAnchor(Traveler t, VillageLayout village, boolean rest, Cell alternate) {
        var plaza = village.plaza();
        var options = new ArrayList<Cell>();
        if (rest) {
            for (var room : village.buildings()) if (room.role() == VillageLayout.Role.INN) {
                Cell door = room.door().offset(room.facing().dx,room.facing().dy);
                while (room.bounds().contains(door.col(),door.row())) door = door.offset(room.facing().dx,room.facing().dy);
                options.add(door.offset(room.facing().dy * 2,room.facing().dx * 2));
                options.add(door.offset(-room.facing().dy * 2,-room.facing().dx * 2));
            }
        }
        var rng = random(t, t.data.visits + 101L * gp.lighting.cycle.day());
        int edge = 2 + rng.nextInt(Math.max(1,plaza.width()-4));
        int firstPlaza = options.size();
        options.add(new Cell(plaza.col()+edge,plaza.bottom()-2));
        options.add(new Cell(plaza.col()+edge,plaza.row()+2));
        options.add(new Cell(plaza.col()+1,plaza.row()+plaza.height()/2));
        options.add(new Cell(plaza.right()-2,plaza.row()+plaza.height()/2));
        Collections.rotate(options.subList(firstPlaza,options.size()),rng.nextInt(4));
        if (alternate != null) options.add(alternate);
        for (Cell c : options)
            if ((alternate != null || !onScreen(c)) && !village.bounty().equals(c) && navigation().valid(c)
                    && village.plaza().contains(c.col(),c.row()) == !rest
                    && !gp.villageResidents.reserves(village.settlementId(),c)
                    && !reservesActivity(village.settlementId(),c,t.data.id))
                return c;
        return null;
    }

    private List<Cell> route(Cell from, Cell to) {
        var key = new RouteKey(from,to,gp.buildings.residentTopologyVersion());
        var found = routes.get(key);
        if (found == null) {
            found = findPath(from,to,5500,cell -> true);
            routes.put(key,found);
            if (routes.size() > 32) routes.remove(routes.keySet().iterator().next());
        }
        return found;
    }

    private List<Cell> findPath(Cell from,Cell to,int budget,java.util.function.Predicate<Cell> clear) {
        long start = System.nanoTime();
        try {
            return navigation().path(from,to,budget,clear);
        } finally {
            long elapsed = System.nanoTime()-start;
            routeNanos += elapsed;
            routePeakNanos = Math.max(routePeakNanos,elapsed);
            routeChecks++;
        }
    }

    public record RouteTiming(int searches,double meanMillis,double peakMillis) {}

    public RouteTiming routeTiming() {
        return new RouteTiming(routeChecks,routeNanos/(Math.max(1,routeChecks)*1e6),routePeakNanos/1e6);
    }

    private void startJourney(Traveler t, Cell goal, List<Cell> route, long now, State state) {
        var d = t.data;
        Cell from = route.getFirst();
        d.originCol=from.col(); d.originRow=from.row(); d.aimCol=goal.col(); d.aimRow=goal.row();
        d.departure=now;
        d.arrival=now+Math.max(1,(route.size()-1L)*gp.tileSize/TravelerProfiles.DATA.speed);
        d.state=state;
        t.route=route;
        t.waypoint=0;
        t.localRoute=List.of();
        t.localGoal=null;
    }

    private List<Cell> journeyRoute(Traveler t) {
        if (t.route.isEmpty()) {
            t.route = t.data.destination != null
                    ? arrivalRoute(t.origin(), new Destination(t.data.destination,t.aim(),1,false))
                    : route(t.origin(),t.aim());
        }
        return t.route;
    }

    private void activateRoute(Traveler t, long now) {
        var route = journeyRoute(t);
        if (route.isEmpty()) {
            if (now >= t.data.arrival) retire(t,now);
            return;
        }
        double fraction = Math.clamp((now-t.data.departure)/(double)Math.max(1,t.data.arrival-t.data.departure),0,1);
        int i = (int)(fraction*(route.size()-1));
        Cell at = route.get(i);
        boolean restoring = false;
        if (t.pendingRehydrate) {
            var saved=t.current();
            int recorded = route.indexOf(saved);
            if (recorded>=0 && inActive(saved) && standable(t,saved)) {
                at=saved;
                i=recorded;
                restoring=true;
            }
        }
        if (!restoring && onScreen(at)) {
            while (i > 0 && onScreen(route.get(i))) i--;
            at=route.get(i);
            if (onScreen(at)) return;
        }
        if (!inActive(at) || !standable(t,at)) return;
        position(t,at);
        t.waypoint=i;
        t.actor().visible=true;
        t.pendingRehydrate=false;
    }

    private void activate(Traveler t) {
        Cell at = t.current();
        if (!inActive(at) || onScreen(at) && !t.pendingRehydrate || !standable(t,at)) return;
        t.actor().visible=true;
        t.pendingRehydrate=false;
    }

    private boolean standable(Traveler t,Cell at) {
        var actor = t.actor();
        var bounds = SlimeMotion.body(actor, at.col()*gp.tileSize, at.row()*gp.tileSize);
        return SlimeMotion.clear(gp,bounds) && !gp.villageResidents.occupies(bounds)
                && !gp.villageDefense.guardOccupies(bounds) && !occupies(bounds,actor)
                && !bounds.intersects(InteractionValidator.bounds(gp.localPlayer()));
    }

    private void position(Traveler t,Cell c) {
        t.data.x=c.col()*gp.tileSize;
        t.data.y=c.row()*gp.tileSize;
        if(t.actor!=null) t.actor.place(c);
    }

    private void arrive(Traveler t, boolean visible) {
        position(t,t.aim());
        t.pendingRehydrate = false;
        t.data.settlement=t.data.destination;
        t.data.destination=null;
        if (t.data.visits < Integer.MAX_VALUE) t.data.visits++;
        t.workAnchor=t.current();
        t.shiftMinute=-1;
        t.data.state=t.data.camp ? State.CAMPING : State.LEISURE;
        if (t.actor!=null) t.actor.visible=visible;
        if (visible && t.data.settlement!=null) schedule(t);
    }

    private void depart(Traveler t,long now) {
        var d=t.data;
        Cell exit=null;
        if (d.settlement != null) {
            var site=gp.generatedWorld.settlements().getSettlementById(d.settlement);
            if (site!=null) exit=new Cell(site.entrance().connectionCol(),site.entrance().connectionRow());
        }
        if (exit==null) {
            var c=t.current();
            for (var side:SIDES) {
                Cell candidate=c.offset(side.col()*12,side.row()*12);
                if (navigation().valid(candidate)) { exit=candidate; break; }
            }
        }
        var path = exit==null ? List.<Cell>of() : route(t.current(),exit);
        if (!path.isEmpty()) {
            t.fire=t.supplies=null;
            d.camp=false;
            t.workAnchor=null;
            startJourney(t,exit,path,now,State.DEPARTING);
        } else d.leaveAt=now+TICKS_PER_DAY/12;
    }

    private void retire(Traveler t,long now) {
        var d=t.data;
        if (d.settlement!=null) d.previous=d.settlement;
        d.settlement=null; d.destination=null; d.camp=false;
        t.workAnchor=null; t.localGoal=null; t.shiftMinute=-1;
        t.route=List.of(); t.localRoute=List.of(); t.fire=t.supplies=null;
        if(t.actor!=null)t.actor.visible=false;
        d.state=State.UNAVAILABLE;
        if(t.profile.unique()) {
            d.nextRareDay=gp.lighting.cycle.day()+t.profile.minimumGap();
            d.departure=dayStart(d.nextRareDay);
        } else d.departure=now;
    }

    private ResidentProfiles.Shift shift(Traveler t) {
        return ResidentProfiles.DATA.shiftForSchedule(t.profile.schedule(),(int)(hour()*60));
    }

    private static boolean resting(ResidentProfiles.Activity activity) {
        return activity==ResidentProfiles.Activity.SLEEPING || activity==ResidentProfiles.Activity.RESTING;
    }

    private void schedule(Traveler t) {
        if (t.data.settlement==null) return;
        var layout = gp.generatedWorld.village(t.data.settlement);
        if(layout==null)return;
        int minute=(int)(hour()*60);
        var shift=shift(t);
        boolean trade=shift.activity()==ResidentProfiles.Activity.WORKING;
        boolean rest=resting(shift.activity());
        long topology = gp.buildings.residentTopologyVersion();
        if (t.localGoal==null || shift.minute()!=t.shiftMinute || topology!=t.localTopology) {
            t.shiftMinute=shift.minute();
            t.localTopology=topology;
            if (t.workAnchor==null) t.workAnchor=t.aim();
            Cell anchor = null;
            if (shift.activity()==ResidentProfiles.Activity.DINING || shift.activity()==ResidentProfiles.Activity.SOCIALIZING)
                anchor = gp.villageResidents.visitorInnAnchor(layout.settlementId(),
                        cell -> navigation().valid(cell) && !reservesActivity(layout.settlementId(),cell,t.data.id));
            if (anchor==null) anchor = trade ? t.workAnchor
                    : visitorAnchor(t,layout,rest || minute>=18*60,t.workAnchor);
            var path = route(t.current(),anchor==null?t.workAnchor:anchor);
            t.localGoal=path.isEmpty()?t.current():path.getLast();
            t.localRoute=path;
            t.localWaypoint=0;
        }
        boolean there=reached(t.actor,t.localGoal);
        t.data.state=there && trade && t.localGoal.equals(t.workAnchor) ? State.WORKING
                : there && rest ? State.RESTING : State.LEISURE;
    }

    public boolean reservesActivity(String settlement,Cell cell,String except) {
        for (var t : population.values()) if (!t.data.id.equals(except)) {
            if (settlement.equals(t.data.settlement) && t.data.state!=State.DEPARTING
                    && (cell.equals(t.workAnchor==null?t.aim():t.workAnchor) || cell.equals(t.localGoal))) return true;
            if (settlement.equals(t.data.destination) && cell.equals(t.aim())) return true;
        }
        return false;
    }

    private void tick(Traveler t) {
        var a=t.actor;
        var d=t.data;
        if (!inActive(t.current())) { a.visible=false; return; }
        if (gp.currentTick>=a.nextThreat) {
            a.nextThreat=gp.currentTick+22;
            a.threat=gp.villageDefense.nearbyThreat(a,5);
            if (a.threat!=null && d.state!=State.FLEEING_DANGER) {
                if (gp.villageServices.serves(a)) gp.villageServices.close();
                if (gp.localPlayer().talkingTo(a)) gp.localPlayer().closeVillageDialogue();
                if (d.state != State.TALKING_TO_PLAYER) d.resume=d.state;
                d.state=State.FLEEING_DANGER;
                d.recoverAt=now()+TICKS_PER_DAY/96;
                flee(t);
            } else if (a.threat==null && d.state==State.FLEEING_DANGER && now()>=d.recoverAt) {
                recover(t,now());
            }
        }
        if (busy(t)) {
            if (gp.localPlayer().talkingTo(a)) {
                if (SlimeMotion.distance(a,gp.localPlayer())>gp.tileSize*2) gp.localPlayer().closeVillageDialogue();
                else { a.animate(false);return; }
            } else { a.animate(false);return; }
        }
        boolean moving=false;
        if(journey(d.state)&&!t.route.isEmpty()) {
            if(d.state==State.TRAVELING && d.destination!=null && inside(t.current(),d.destination))
                d.state=State.ARRIVING;
            if(t.waypoint<t.route.size()) {
                Cell at=t.route.get(t.waypoint);
                moving=walk(t,at);
                if(reached(a,at))t.waypoint++;
            }
            if (t.waypoint>=t.route.size()) {
                if (d.state==State.DEPARTING) {
                    if (!onScreen(t.current())) retire(t,now());
                    else continueDeparture(t,now());
                } else arrive(t,true);
            }
        } else if (t.localWaypoint<t.localRoute.size() && d.state!=State.TALKING_TO_PLAYER) {
            Cell point=t.localRoute.get(t.localWaypoint);
            moving=walk(t,point);
            if(reached(a,point))t.localWaypoint++;
        }
        a.activity = d.state==State.RESTING ? ResidentProfiles.Activity.SLEEPING
                : moving ? ResidentProfiles.Activity.WALKING : ResidentProfiles.Activity.IDLE;
        a.animate(moving);
        a.prepareSprites();
    }

    private void continueDeparture(Traveler t,long now) {
        if (gp.currentTick < t.nextPlan) return;
        t.nextPlan = gp.currentTick + 120;
        var current = t.current();
        for (var side : SIDES) {
            var target = current.offset(side.col()*17,side.row()*17);
            if (onScreen(target) || !wild(target)) continue;
            var path = route(current,target);
            if (!path.isEmpty()) {
                startJourney(t,target,path,now,State.DEPARTING);
                return;
            }
        }
    }

    private boolean inside(Cell at,String site) {
        var s=gp.generatedWorld.settlements().getSettlementById(site);
        return s!=null && s.footprint().contains(at.col(),at.row());
    }

    private boolean walk(Traveler t,Cell at) {
        var a=t.actor;
        int speed=TravelerProfiles.DATA.speed, dx=at.col()*gp.tileSize-a.worldX,dy=at.row()*gp.tileSize-a.worldY;
        if(dx==0&&dy==0)return false;
        if(gp.buildings.requestTravelerGate(at)) opened.add(at);
        int nx=a.worldX+Math.clamp(dx,-speed,speed), ny=a.worldY+Math.clamp(dy,-speed,speed);
        var body=SlimeMotion.body(a,nx,ny);
        boolean occupied = gp.villageResidents.occupies(body) || gp.villageDefense.guardOccupies(body)
                || body.intersects(InteractionValidator.bounds(gp.localPlayer())) || occupies(body,a);
        int x=a.worldX,y=a.worldY;
        a.direction=SlimeMotion.facing(dx,dy);
        if (!occupied) SlimeMotion.move(gp,a,nx,ny,false);
        t.data.x=a.worldX; t.data.y=a.worldY;
        boolean moved=x!=a.worldX || y!=a.worldY;
        if(moved)a.blockedSteps=0;
        else if(++a.blockedSteps>36+Math.floorMod(t.data.id.hashCode(),12)) {
            a.blockedSteps=0;
            boolean movingBetweenVisits = journey(t.data.state);
            Cell goal = movingBetweenVisits ? t.aim() : t.localGoal;
            if (goal==null) return false;
            var currentPath = movingBetweenVisits ? t.route : t.localRoute;
            int waypoint = movingBetweenVisits ? t.waypoint : t.localWaypoint;
            Cell lastReached = waypoint>0 && !currentPath.isEmpty() ? currentPath.get(waypoint-1) : t.current();
            var path=findPath(lastReached,goal,550,cell -> {
                if (cell.equals(goal)) return true;
                int size=gp.tileSize;
                var candidate=SlimeMotion.body(a,cell.col()*size,cell.row()*size);
                return !candidate.intersects(InteractionValidator.bounds(gp.localPlayer()))
                        && !gp.villageResidents.occupies(candidate) && !gp.villageDefense.guardOccupies(candidate)
                        && !occupies(candidate,a);
            });
            if (!path.isEmpty()) {
                if(movingBetweenVisits) {
                    t.route=path;
                    t.waypoint=0;
                } else {
                    t.localRoute=path;
                    t.localWaypoint=0;
                }
            }
        }
        return moved;
    }

    private void recover(Traveler t,long now) {
        var d=t.data;
        d.state=d.resume==null?State.LEISURE:d.resume;
        d.hp=40;
        if (t.actor!=null) {
            t.actor.HP=t.actor.maxHP;
            t.actor.threat=null;
        }
        t.localGoal=null;
        t.localRoute=List.of();
        t.localWaypoint=0;
        if (journey(d.state)) {
            var path=route(t.current(),t.aim());
            if (!path.isEmpty()) startJourney(t,t.aim(),path,now,d.state);
            else if (!onScreen(t.current())) retire(t,now);
        } else if (d.camp) {
            if (t.actor!=null && t.actor.visible) t.localRoute=route(t.current(),t.aim());
            else position(t,t.aim());
        }
    }

    private void flee(Traveler t) {
        var actor=t.actor;
        var point=t.current();
        int dx=Integer.compare(actor.worldX,actor.threat.worldX),dy=Integer.compare(actor.worldY,actor.threat.worldY);
        for (Cell choice:List.of(point.offset(dx*5,dy*5),point.offset(dx*6,0),point.offset(0,dy*6))) {
            if(choice.equals(point))continue;
            var path=route(point,choice);
            if(!path.isEmpty()){t.localRoute=path;t.localWaypoint=0;return;}
        }
        t.localRoute=List.of();
    }

    private boolean inActive(Cell c) { return gp.chunks.activeAt(c.col()*gp.tileSize,c.row()*gp.tileSize); }
    private boolean onScreen(Cell c) { return gp.chunks.camera(1).contains(c.col()*gp.tileSize,c.row()*gp.tileSize); }
    private boolean reached(VillageResident a,Cell c) { return a.worldX==c.col()*gp.tileSize && a.worldY==c.row()*gp.tileSize; }
    private SplittableRandom random(Traveler t,long salt) {
        return new SplittableRandom(gp.worldConfig.seed() ^ t.data.id.hashCode() ^ salt * 0x9e3779b97f4a7c15L);
    }

    private boolean busy(Traveler t) {
        return t.actor != null && gp.localPlayer()!=null
                && (gp.localPlayer().talkingTo(t.actor) || gp.villageServices.serves(t.actor));
    }

    public boolean occupies(Shape area) { return occupies(area,null); }
    private boolean occupies(Shape area,VillageResident except) {
        for(var t:population.values())if(t.actor!=null&&t.actor!=except&&t.actor.visible
                && area.intersects(InteractionValidator.bounds(t.actor)))return true;
        return false;
    }

    public void hostileHit(entity.Monster source, Rectangle area, int damage) {
        for (var t : population.values()) {
            var a=t.actor;
            if (a==null || !a.visible || !area.intersects(InteractionValidator.bounds(a))
                    || !SlimeMotion.sight(gp,source,a)) continue;
            a.HP=Math.max(1,a.HP-Math.max(1,damage));
            t.data.hp=a.HP;
            a.threat=source;
            if (gp.villageServices.serves(a)) gp.villageServices.close();
            if (gp.localPlayer().talkingTo(a)) gp.localPlayer().closeVillageDialogue();
            if (t.data.state!=State.FLEEING_DANGER) {
                if(t.data.state!=State.TALKING_TO_PLAYER)t.data.resume=t.data.state;
                t.data.state=State.FLEEING_DANGER;
                flee(t);
            }
            t.data.recoverAt=now()+TICKS_PER_DAY/24;
        }
    }

    public void collectTargets(InteractionTargetResolver resolver) {
        if (population.isEmpty() || gp.isNetworked || gp.quests.inDungeon()) return;
        var p=resolver.player();
        if(p==null)return;
        Rectangle front=resolver.validator.frontBounds(p);
        for(var t:population.values())if(t.actor!=null&&t.actor.visible) {
            Rectangle bounds=InteractionValidator.bounds(t.actor);
            if(front.intersects(bounds)) resolver.offer(t.actor,t.data.id,bounds,3,()->interact(t,p));
        }
    }

    private void interact(Traveler t,Player p) {
        if (p!=gp.localPlayer() || t.data.state==State.FLEEING_DANGER || t.actor.threat!=null) return;
        recordEncounter(t);
        if (gp.quests.bounties.receiveParcel(p,t.actor)) {
            t.data.resume=t.data.state;
            t.data.state=State.TALKING_TO_PLAYER;
            return;
        }
        if (t.trading() && gp.villageServices.openTraveler(p,t.actor,()->talk(t,p)))return;
        talk(t,p);
    }

    private void recordEncounter(Traveler t) {
        var d=t.data;
        if(d.story!=null) return;
        if(d.encounters==0 || d.lastVisit!=d.visits) {
            if(d.encounters==0)d.firstDay=gp.lighting.cycle.day();
            if(d.encounters<Integer.MAX_VALUE)d.encounters++;
            d.lastVisit=d.visits;
        }
        d.lastDay=gp.lighting.cycle.day();
        d.lastSeenSettlement=d.settlement;
    }

    private void talk(Traveler t,Player p) {
        var d=t.data;
        String key=t.profile.dialogue();
        if ("unique_zawgyi".equals(d.id)) {
            key=switch(d.encounters) {
                case 0, 1 -> key;
                case 2 -> "zawgyi_return";
                case 3 -> "zawgyi_joke";
                default -> d.visits%3==0?"zawgyi_reflect":"zawgyi_return";
            };
        }
        if (d.storyDialogue != null) key=d.storyDialogue;
        var lines=new ArrayList<String>();
        lines.add(TravelerProfiles.DATA.text(key));
        if (!"unique_zawgyi".equals(d.id)&&d.encounters>1) lines.add(TravelerProfiles.DATA.text("return"));
        if (d.state==State.RESTING) lines.add(TravelerProfiles.DATA.text("rest"));
        if (d.settlement!=null) {
            var site=gp.generatedWorld.settlements().getSettlementById(d.settlement);
            lines.add("I’m staying in "+site.name()+" for a little while.");
        }
        t.seen.add(key);
        d.resume=d.state;
        d.state=State.TALKING_TO_PLAYER;
        t.actor.direction=SlimeMotion.facing(p.worldX-t.actor.worldX,p.worldY-t.actor.worldY);
        p.openVillageDialogue(t.actor,d.name,lines);
    }

    public boolean canTrade(Player p,VillageResident npc) {
        var t=population.get(npc.npcId);
        return t!=null && t.actor==npc && npc.visible && t.trading() && p==gp.localPlayer()
                && p.canResolveWorldActions() && !p.isDead && p.HP>0 && gp.gameState==gp.playState
                && !gp.isNetworked && !gp.quests.inDungeon() && npc.threat==null
                && SlimeMotion.distance(p,npc)<=gp.tileSize*2 && SlimeMotion.sight(gp,p,npc)
                && gp.villageDefense.nearbyThreat(npc,3)==null;
    }

    public String stockId(String id) { return STOCK_PREFIX+id; }
    public boolean isStockId(String id,String resident) { return owns(resident)&&stockId(resident).equals(id); }
    public String occupation(String id) { return population.get(id).data.occupation; }
    public boolean buys(String id) { return population.get(id).profile.sells(); }
    public int recipePrice(String id,String recipe) { return population.get(id).profile.recipes().getOrDefault(recipe,0); }
    public boolean hasRecipes(String id) { return !population.get(id).profile.recipes().isEmpty(); }
    public int periodStart(String id,int day) {
        int interval=population.get(id).profile.restock();
        return interval==0 ? 1 : day-Math.floorMod(day-1,interval);
    }
    public List<Product> products(String id,int day) {
        var t=population.get(id);
        int start=periodStart(id,day);
        if(t.stockPeriod!=start){
            t.stockPeriod=start;
            t.products=t.profile.products(gp.worldConfig.seed(),start);
        }
        return t.products;
    }

    public void purchased(String id, String product, int quantity) {
        var t=population.get(id);
        if(t!=null)t.purchases.merge(product,quantity,(a,b)->(int)Math.min((long)a+b,Integer.MAX_VALUE));
    }

    /** Use the existing persistent identity when a future story event needs a fixed encounter. */
    public boolean beginStoryEncounter(String id, String event, Cell anchor) {
        return beginStoryEncounter(id,event,anchor,null);
    }

    public boolean beginStoryEncounter(String id, String event, Cell anchor, String dialogue) {
        var t = population.get(id);
        if (t==null || anchor==null || event==null || event.isBlank() || t.data.story!=null || busy(t)
                || dialogue!=null && !TravelerProfiles.DATA.hasDialogue(dialogue)
                || t.actor!=null && t.actor.visible && onScreen(t.current()) || onScreen(anchor)
                || !navigation().valid(anchor)) return false;
        retire(t,now());
        position(t,anchor);
        t.data.aimCol=t.data.originCol=anchor.col();
        t.data.aimRow=t.data.originRow=anchor.row();
        t.data.story=event;
        t.data.storyDialogue=dialogue;
        t.data.state=State.SCRIPTED_STORY_ENCOUNTER;
        t.pendingRehydrate=true;
        return true;
    }

    public boolean endStoryEncounter(String id,String event) {
        var t=population.get(id);
        if(t==null || t.data.story==null || !t.data.story.equals(event) || busy(t)) return false;
        t.data.story=null;
        t.data.storyDialogue=null;
        if(t.actor!=null && t.actor.visible) {
            t.data.state=State.LEISURE;
            t.data.leaveAt=now();
        } else retire(t,now());
        return true;
    }

    public void addDrawLayers(List<Entity> layers) {
        if (population.isEmpty() || gp.isNetworked || gp.quests.inDungeon()) return;
        var view=gp.chunks.camera(2);
        for(var t:population.values()) {
            if(t.actor!=null&&t.actor.visible&&view.contains(t.actor.worldX,t.actor.worldY)) layers.add(t.actor);
            if(t.fire!=null && view.contains(t.data.aimCol*gp.tileSize,t.data.aimRow*gp.tileSize)) {
                layers.add(t.fire);
                layers.add(t.supplies);
            }
        }
    }

    private void createCamp(Traveler t) {
        var c=t.aim();
        var crate=new WorldObject(gp,WorldObjectType.CRATE,c.col(),c.row()+1,null);
        t.supplies=crate;
        var icon=crafting.CraftingArt.icon(RecipeRegistry.item(ItemType.CAMPFIRE));
        t.fire=new Entity(gp) {
            @Override public void draw(Graphics2D g) {
                var p=gp.localPlayer();
                g.drawImage(icon,worldX-p.worldX+p.screenX+5,worldY-p.worldY+p.screenY+10,38,38,null);
            }
        };
        t.fire.worldX=(c.col()-1)*gp.tileSize;
        t.fire.worldY=c.row()*gp.tileSize;
    }

    public void drawDebug(Graphics2D g,int cameraX,int cameraY) {
        g.setColor(new Color(237,184,119));
        for(var t:population.values())if(t.actor!=null&&t.actor.visible) {
            int x=t.actor.worldX-cameraX,y=t.actor.worldY-cameraY;
            g.drawString(t.data.id+" · "+t.data.state+" · "+t.data.encounters+" encounters",x,y-15);
            var path=journey(t.data.state)?t.route:t.localRoute;
            var previous=t.current();
            for(Cell c:path){
                g.drawLine(previous.col()*gp.tileSize-cameraX+24,previous.row()*gp.tileSize-cameraY+24,
                        c.col()*gp.tileSize-cameraX+24,c.row()*gp.tileSize-cameraY+24);
                previous=c;
            }
        }
    }

    private static String timestamp(long tick) {
        if (tick<=0) return "unscheduled";
        long minutes = tick % TICKS_PER_DAY * 1440 / TICKS_PER_DAY;
        return "day %d %02d:%02d".formatted(tick / TICKS_PER_DAY+1,minutes / 60,minutes % 60);
    }

    public String debug() {
        var timing=routeTiming();
        String summary = String.format(Locale.ROOT,"Travel routes %d · mean %.2f ms · peak %.2f ms",
                timing.searches(),timing.meanMillis(),timing.peakMillis());
        return population.values().stream().map(t->t.data.name+" ("+t.data.id+")"+" "+t.data.occupation+" "+t.data.state
                +" "+t.data.settlement+" → "+t.data.destination+" "+t.current()+" arrival "+timestamp(t.data.arrival)
                +" departure "+timestamp(t.data.leaveAt)+" visits "+t.data.visits+" met "+t.data.encounters
                +" active "+(t.actor!=null&&t.actor.visible)+" path "+t.waypoint+"/"+t.route.size()
                +" camp "+(t.data.camp?t.aim():"none")+" stock "+gp.villageServices.travelerStock(t.data.id)
                +(t.rejection.isEmpty()?"":" rejected "+t.rejection))
                .reduce(summary,(a,b)->a+"\n"+b);
    }
}
