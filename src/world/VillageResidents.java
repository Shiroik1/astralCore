package world;

import building.BuildElements;
import building.BuildingLayout;
import building.BuildingLayout.Cell;
import entity.*;
import interaction.InteractionTargetResolver;
import interaction.InteractionValidator;
import main.Gamepanel;
import monster.SlimeMotion;
import world.chunk.ChunkConfig;
import world.generation.SettlementInstance;
import world.generation.SettlementInstance.Bounds;
import world.generation.VillageLayout;
import world.generation.VillageNavigation;
import world.spatial.SpatialIndex;

import java.awt.*;
import java.util.*;
import java.util.List;

import static world.ResidentProfiles.Activity;

/** One authoritative civilian roster, indexed by village and by the chunks its layout intersects. */
public final class VillageResidents {
    public static final class Data {
        public String id, settlement, name, role, personality, appearance;
        public String homeBuilding, homeFacing, workBuilding, workFacing;
        public String homeFurniture, workFurniture;
        public int homeCol, homeRow, workCol, workRow, scheduleOffset;
        public int worldX, worldY, meetings, health;
        public long recoveryDelay;
    }

    private enum Place { PLAZA, INN, ROAD }
    private record Anchor(String building, Cell cell, String facing, Place place, String furniture) {
        Anchor(String building, Cell cell, String facing, Place place) {
            this(building, cell, facing, place, null);
        }

        VillageResident.Assignment assignment() { return new VillageResident.Assignment(building, cell, facing, furniture); }
    }

    private static final Comparator<Cell> CELL_ORDER = Comparator.comparingInt(Cell::row).thenComparingInt(Cell::col);
    private final Gamepanel gp;
    private final ResidentConfig config = ResidentConfig.load();
    private final Map<String, Population> villages = new LinkedHashMap<>();
    private final Map<Long, List<Population>> byChunk = new HashMap<>();
    private final Set<Population> awake = new LinkedHashSet<>();
    private final Set<Population> nextAwake = new LinkedHashSet<>();
    private final List<VillageResident> active = new ArrayList<>();
    private final Set<Cell> openedDoors = new HashSet<>();
    private long nextPopulation;
    private long lastRouteSearch = Long.MIN_VALUE;
    private boolean staffedBlacksmith;

    public VillageResidents(Gamepanel gp) { this.gp = gp; }

    public void clear() {
        var player = gp.localPlayer();
        if (player != null) player.closeVillageDialogue();
        openedDoors.clear();
        villages.clear();
        byChunk.clear();
        awake.clear();
        nextAwake.clear();
        active.clear();
        nextPopulation = 0;
        staffedBlacksmith = false;
        lastRouteSearch = Long.MIN_VALUE;
    }

    /** Install after the actual construction snapshot has been applied. Null adopts an older save. */
    public void install(Data[] saved) {
        clear();
        if (gp.generatedWorld == null || gp.arena.training || gp.isNetworked) return;
        var records = new HashMap<String, List<Data>>();
        if (saved != null && saved.length <= 64 * 24)
            for (var entry : saved)
                if (entry != null && entry.settlement != null)
                    records.computeIfAbsent(entry.settlement, ignored -> new ArrayList<>()).add(entry);
        for (var layout : gp.generatedWorld.villages()) {
            var site = gp.generatedWorld.settlements().getSettlementById(layout.settlementId());
            var pop = new Population(site, layout);
            pop.refresh();
            pop.populate(records.getOrDefault(site.id(),List.of()));
            if (!staffedBlacksmith)
                staffedBlacksmith = pop.roster.stream().anyMatch(npc -> npc.role.equals("blacksmith")
                        && npc.work != null);
            pop.suspendGeometry();
            villages.put(site.id(), pop);
            var b = pop.area;
            for (int y = Math.floorDiv(b.row(), ChunkConfig.SIZE); y <= Math.floorDiv(b.bottom()-1, ChunkConfig.SIZE); y++)
                for (int x = Math.floorDiv(b.col(), ChunkConfig.SIZE); x <= Math.floorDiv(b.right()-1, ChunkConfig.SIZE); x++)
                    byChunk.computeIfAbsent(SpatialIndex.key(x,y), ignored -> new ArrayList<>()).add(pop);
        }
    }

    public boolean hasStaffedBlacksmith() { return staffedBlacksmith; }

    public boolean reserveRouteSearch() {
        if(lastRouteSearch==gp.currentTick)return false;
        lastRouteSearch=gp.currentTick;
        return true;
    }

    public void requestDoor(Cell cell) {
        if(gp.buildings.requestResidentDoor(cell))openedDoors.add(cell);
    }

    public void update() {
        if (gp.isNetworked || gp.quests.inDungeon() || gp.arena.training) {
            if (!awake.isEmpty()) suspendAll();
            return;
        }
        long tick = gp.currentTick;
        if (tick % 12 == 0 && !openedDoors.isEmpty()) openedDoors.removeIf(gp.buildings::finishResidentDoor);
        if (villages.isEmpty()) return;
        if (tick >= nextPopulation) {
            nextPopulation = tick + 10;
            updateAwake();
        }
        int minute = (int) (gp.lighting.cycle.hour() * 60);
        for (var npc : active) tick(npc,tick,minute);
    }

    private void updateAwake() {
        nextAwake.clear();
        for (long key : gp.chunks.activeKeys()) {
            var populations = byChunk.get(key);
            if (populations != null) nextAwake.addAll(populations);
        }
        for (var pop : awake) if (!nextAwake.contains(pop)) pop.suspend();
        awake.clear();
        awake.addAll(nextAwake);
        active.clear();
        for (var pop : awake) {
            pop.refresh();
            active.addAll(pop.roster);
        }
    }

    private void suspendAll() {
        for (var pop : awake) pop.suspend();
        active.clear();
        awake.clear();
        nextPopulation = 0;
    }

    private void tick(VillageResident npc, long tick, int minute) {
        var player = gp.localPlayer();
        var station = npc.work == null ? npc.home : npc.work;
        Cell cell = station.cell();
        if (!gp.chunks.activeAt(npc.worldX,npc.worldY)) {
            if (npc.visible && player != null && player.talkingTo(npc)) player.closeVillageDialogue();
            npc.awake = npc.visible = false;
            npc.threat = null;
            return;
        }

        if (tick >= npc.nextThreat) {
            npc.nextThreat = tick + config.threatTicks();
            npc.threat = gp.villageDefense.civilianThreat(npc,config.dangerRadius());
        }
        if (npc.HP <= 0) {
            npc.visible = false;
            if (tick < npc.recoverAt || npc.threat != null) return;
            npc.HP = npc.maxHP;
        }
        if (!npc.awake && npc.work != null && !canStand(cell)) return;
        npc.awake = npc.visible = true;


        if (player != null && player.talkingTo(npc)) {
            if (player.isDead || npc.threat != null || SlimeMotion.distance(npc,player)>gp.tileSize*2.0
                    || !SlimeMotion.sight(gp,npc,player)) player.closeVillageDialogue();
            else {
                npc.activity = Activity.TALKING_TO_PLAYER;
                npc.animate(false);
                return;
            }
        }
        if (npc.invincible && ++npc.invincibleCounter >= 30) npc.invincible = false;
        if (npc.flashing && ++npc.flashCounter >= npc.flashDuration) npc.flashing = false;
        if (npc.HP < npc.maxHP && npc.threat == null && tick >= npc.recoverAt && tick % 60 == 0) npc.HP++;
        var shift = ResidentProfiles.DATA.shift(npc.role,Math.floorMod(minute-npc.scheduleOffset,1440));
        if (npc.work == null) {
            villages.get(npc.settlementId).routine(npc, shift, minute, tick);
            return;
        }
        npc.destination = cell;
        npc.activity = shift.activity() == Activity.WORKING && npc.threat == null
                ? Activity.WORKING : Activity.IDLE;
        npc.direction = station.facing();
        npc.animate(false);
    }

    public boolean occupies(Shape area) {
        for (var npc : active)
            if (npc.visible && area.intersects(SlimeMotion.body(npc,npc.worldX,npc.worldY))) return true;
        return false;
    }

    public void collectTargets(InteractionTargetResolver resolver) {
        var p = resolver.player();
        if (p == null || gp.isNetworked || gp.quests.inDungeon()) return;
        Rectangle front = resolver.validator.frontBounds(p);
        for (var npc : active) {
            if (!npc.visible || npc.HP <= 0) continue;
            var box = InteractionValidator.bounds(npc);
            if (front.intersects(box)) resolver.offer(npc,npc.npcId,box,3,() -> {
                if (gp.quests.bounties.receiveParcel(p, npc) || gp.quests.bounties.openGuild(p, npc)) return;
                if (!gp.villageServices.interact(p, npc, () -> talk(p, npc))) talk(p, npc);
            });
        }
    }

    public boolean ownsBed(String settlement, String furnishing) {
        var population = villages.get(settlement);
        return population != null && population.roster.stream()
                .anyMatch(resident -> furnishing.equals(resident.home.furnitureId()));
    }

    public boolean hasUsableWorkplace(VillageResident resident, VillageLayout.Building room) {
        var population = villages.get(resident.settlementId);
        if (population == null || !population.roster.contains(resident) || resident.work == null) return false;
        population.refresh();
        var door = population.live.structures().get(room.door());
        var work = resident.work.cell();
        return door != null && door.shape() == BuildElements.Shape.DOOR
                && population.live.floors().containsKey(work) && !population.live.structures().containsKey(work)
                && population.navigation.reachesCenter(work) && population.roomReachable(room, work);
    }

    public String roleOf(String settlement, String id) {
        var resident = resident(settlement, id);
        return resident == null ? "" : resident.role;
    }

    public String serviceStatus(String settlement, String id) {
        var resident = resident(settlement, id);
        if (resident == null) return "Unstaffed";
        return resident.name + " · " + (resident.visible ? resident.activity : "inactive");
    }

    public VillageResident residentForRole(String settlement, String role) {
        var population = villages.get(settlement);
        return population == null ? null : population.roster.stream()
                .filter(resident -> resident.role.equals(role)).findFirst().orElse(null);
    }

    public boolean hasRecipient(String settlement, String id) {
        var recipient = resident(settlement, id);
        return recipient != null && recipient.work != null;
    }

    private VillageResident resident(String settlement, String id) {
        var population = villages.get(settlement);
        return population == null ? null : population.roster.stream()
                .filter(resident -> resident.npcId.equals(id)).findFirst().orElse(null);
    }

    public void worldTimeAdvanced(DayCycle.Advance advance) {
        nextPopulation = 0;
        for (var resident : active) {
            resident.recoverAt = Math.max(0, resident.recoverAt - advance.skippedTicks());
        }
    }

    private void talk(Player p, VillageResident npc) {
        if (p.inDialogue || !npc.visible || npc.HP <= 0 || p != gp.localPlayer()) return;
        var pop = villages.get(npc.settlementId);
        var profiles = ResidentProfiles.DATA;
        if (npc.activity == Activity.SLEEPING && npc.arrived()) {
            p.openVillageDialogue(null,npc.name,List.of(profiles.text("sleeping",npc.name,pop.site.name())));
            return;
        }
        if (npc.threat != null) {
            p.openVillageDialogue(null,npc.name,List.of(profiles.text("danger",npc.name,pop.site.name())));
            return;
        }
        var keys = new ArrayList<String>();
        keys.add(npc.meetings == 0 ? "first" : "greeting");
        keys.add("role_"+npc.role);
        int pick = npc.meetings % 4;
        keys.add(switch (pick) {
            case 0 -> "personality_"+npc.personality;
            case 1 -> gp.lighting.cycle.hour()<12 ? "morning" : "evening";
            case 2 -> "background_"+profiles.appearance(npc.appearance).age();
            default -> "village";
        });
        var text = new ArrayList<>(keys.stream().map(k->profiles.text(k,npc.name,pop.site.name()))
                .filter(line->!line.isBlank()).toList());
        if (pick == 3) {
            var sighting = gp.travelers.localSighting(npc.settlementId);
            if (!sighting.isBlank()) text.add(sighting);
        }
        if (text.isEmpty()) return;
        npc.direction = SlimeMotion.facing(p.worldX-npc.worldX,p.worldY-npc.worldY);
        npc.activity = Activity.TALKING_TO_PLAYER;
        npc.meetings++;
        npc.animate(false);
        p.openVillageDialogue(npc,npc.name,text);
    }

    public void addDrawLayers(List<Entity> layers) {
        if (gp.isNetworked || gp.quests.inDungeon()) return;
        var view = gp.chunks.camera(2);
        for (var npc:active)
            if (npc.visible && view.contains(npc.worldX, npc.worldY)) layers.add(npc);
    }

    public Cell visitorInnAnchor(String settlement, java.util.function.Predicate<Cell> available) {
        var population = villages.get(settlement);
        if (population == null) return null;
        for (var anchor : population.anchors.getOrDefault(Place.INN, List.of()))
            if (!reserves(settlement,anchor.cell()) && available.test(anchor.cell())) return anchor.cell();
        return null;
    }

    public boolean reserves(String settlement, Cell cell) {
        var population = villages.get(settlement);
        return population != null && population.fixed.contains(cell);
    }

    public void hostileHit(Monster source, Rectangle box, int attack) {
        gp.travelers.hostileHit(source, box, attack);
        if (active.isEmpty() || gp.isNetworked || gp.quests.inDungeon()) return;
        for (var npc : active) {
            if (!npc.visible || npc.HP <= 0 || npc.invincible
                    || !box.intersects(SlimeMotion.body(npc,npc.worldX,npc.worldY))
                    || !SlimeMotion.sight(gp,source,npc)) continue;
            int floor = config.essentialProtection() && !npc.role.equals("villager") ? 1 : 0;
            npc.HP = Math.max(floor,npc.HP-Math.max(1,attack));
            npc.invincible = npc.flashing = true;
            npc.invincibleCounter = npc.flashCounter = 0;
            npc.threat = source;
            npc.recoverAt=gp.currentTick+config.recoveryTicks();
            if (npc.HP==0) npc.visible=npc.awake=false;
            if (gp.localPlayer()!=null && gp.localPlayer().talkingTo(npc)) gp.localPlayer().closeVillageDialogue();
        }
    }

    private boolean canStand(Cell c) { return SlimeMotion.clear(gp,pixelBody(c)); }
    private Rectangle pixelBody(Cell c) {
        return new Rectangle(c.col()*gp.tileSize+12,c.row()*gp.tileSize+12,24,24);
    }
    private Cell tileOf(int worldX,int worldY) {
        return new Cell(Math.floorDiv(worldX+gp.tileSize/2,gp.tileSize), Math.floorDiv(worldY+gp.tileSize/2,gp.tileSize));
    }
    private static int distance(Cell a, Cell b) { return Math.abs(a.col()-b.col())+Math.abs(a.row()-b.row()); }
    private static boolean contains(Bounds b, Cell c) { return b.contains(c.col(),c.row()); }

    private final class Population {
        final SettlementInstance site;
        final VillageLayout layout;
        final Bounds area;
        final List<VillageLayout.Building> rooms;
        final List<VillageResident> roster = new ArrayList<>();
        final Map<Place,List<Anchor>> anchors = new EnumMap<>(Place.class);
        final Map<Cell,Anchor> anchorByCell = new HashMap<>();
        final Set<Cell> fixed = new HashSet<>();
        final List<Anchor> homes = new ArrayList<>();
        final Map<VillageLayout.Building, Set<Cell>> reachableFloors = new HashMap<>();
        Set<Cell> operableDoors = Set.of();
        VillageNavigation navigation;
        BuildingLayout live;
        int[] zones;
        long version = -1;


        Population(SettlementInstance site, VillageLayout layout) {
            this.site = site;
            this.layout = layout;
            this.area = site.footprint();
            this.rooms = layout.buildings();
        }

        void refresh() {
            long revision = gp.buildings.residentTopologyVersion();
            if (navigation != null && version == revision) return;
            boolean changed = version != revision;
            version = revision;
            live = gp.buildings.residentLayout(area);
            zones = new int[area.width()*area.height()];
            Arrays.fill(zones,-1);
            for (int i=0;i<rooms.size();i++) {
                var b=rooms.get(i).bounds();
                for (int y=b.row();y<b.bottom();y++)
                    for (int x=b.col();x<b.right();x++) zones[index(x,y)]=i;
            }
            for (Cell c:live.floors().keySet())
                if (contains(area,c)&&room(c)<0) zones[index(c.col(),c.row())]=-2;
            for (int y=area.row();y<area.bottom();y++)
                for (int x=area.col();x<area.right();x++)
                    if (x==area.col()||x==area.right()-1||y==area.row()||y==area.bottom()-1) zones[index(x,y)]=-2;
            var doors = new HashSet<Cell>();
            live.structures().forEach((c,t)-> {
                if (room(c)>=0 && t.shape()==BuildElements.Shape.DOOR && !art.PalisadeArt.gate(t.element())) doors.add(c);
            });
            operableDoors = Set.copyOf(doors);
            Cell center = new Cell(layout.plaza().col()+layout.plaza().width()/2,layout.plaza().row()+layout.plaza().height()/2);
            if (!canStand(center))
                center = layout.roads().stream().filter(c->room(c)==-1 && canStand(c)).findFirst().orElse(center);
            navigation=VillageNavigation.forResidents(gp.generatedWorld,area,live,center,operableDoors::contains);
            if (changed) {
                anchors.clear();
                anchorByCell.clear();
                reachableFloors.clear();
                createPublicAnchors(center);
                homes();
            }
        }

        void routine(VillageResident npc, ResidentProfiles.Shift shift, int minute, long tick) {
            Activity activity = npc.threat == null ? shift.activity() : Activity.FLEEING_DANGER;
            Place place = switch (activity) {
                case DINING -> Place.INN;
                case SOCIALIZING -> Place.PLAZA;
                case STROLLING -> Place.ROAD;
                default -> null;
            };
            int localMinute = Math.floorMod(minute - npc.scheduleOffset, 1440);
            int stop = activity == Activity.STROLLING ? localMinute / 60 : shift.minute();
            long slot = (((long)gp.lighting.cycle.day()*1440 + stop) << 8) | activity.ordinal();
            if (slot != npc.routineSlot || npc.routeRevision != version) {
                npc.routineSlot = slot;
                npc.routeRevision = version;
                npc.route.clear();
                npc.nextRoute = tick;
                npc.destination = npc.home.cell();
                if (place != null) {
                    var options = anchors.getOrDefault(place,List.of());
                    int start = Math.floorMod(Objects.hash(npc.npcId,slot),Math.max(1,options.size()));
                    for (int i=0; i<options.size(); i++) {
                        Cell target = options.get((start+i)%options.size()).cell();
                        if (fixed.contains(target) || roster.stream().anyMatch(n -> n!=npc && target.equals(n.destination))
                                || gp.travelers.reservesActivity(site.id(),target,npc.npcId)) continue;
                        npc.destination = target;
                        break;
                    }
                }
            }
            npc.activity = activity;
            if (npc.arrived()) {
                if (npc.destination.equals(npc.home.cell())) npc.direction = npc.home.facing();
                npc.animate(false);
                return;
            }
            if (npc.route.isEmpty() && tick >= npc.nextRoute && reserveRouteSearch()) {
                int from = room(tileOf(npc.worldX,npc.worldY)), to = room(npc.destination);
                var obstacles = new ArrayList<Rectangle>();
                for (var other : roster) if (other != npc && other.visible)
                    obstacles.add(SlimeMotion.body(other,other.worldX,other.worldY));
                if (gp.localPlayer()!=null) obstacles.add(InteractionValidator.bounds(gp.localPlayer()));
                npc.route.addAll(navigation.residentRoute(npc.worldX,npc.worldY,npc.destination,
                        i -> zones[i]!=-2 && (zones[i]==-1 || zones[i]==from || zones[i]==to),
                        (x,y) -> {
                            for (var body : obstacles) if (body.intersects(x-12,y-12,24,24)) return 24;
                            return 0;
                        }));
                npc.nextRoute = tick + 90 + Math.floorMod(npc.npcId.hashCode(),30);
            }
            while (!npc.route.isEmpty() && npc.route.peek().equals(new Point(npc.worldX,npc.worldY))) npc.route.remove();
            boolean moved = false;
            if (!npc.route.isEmpty()) {
                var next = npc.route.peek();
                int dx = Integer.signum(next.x-npc.worldX), dy = Integer.signum(next.y-npc.worldY);
                int x = npc.worldX+dx, y = npc.worldY+dy;
                var body = SlimeMotion.body(npc,x,y);
                var door = tileOf(x+dx*16,y+dy*16);
                if (operableDoors.contains(door)) requestDoor(door);
                boolean occupied = roster.stream().anyMatch(other -> other!=npc && other.visible
                        && body.intersects(SlimeMotion.body(other,other.worldX,other.worldY)))
                        || gp.villageDefense.guardOccupies(body) || gp.travelers.occupies(body)
                        || gp.localPlayer()!=null && body.intersects(InteractionValidator.bounds(gp.localPlayer()));
                moved = !occupied && SlimeMotion.move(gp,npc,x,y,false);
                if (moved) {
                    npc.direction = SlimeMotion.facing(dx,dy);
                    npc.blockedSteps = 0;
                    npc.activity = Activity.WALKING;
                } else if (++npc.blockedSteps >= 35) {
                    npc.route.clear();
                    npc.blockedSteps = 0;
                }
            }
            npc.animate(moved);
        }

        private void createPublicAnchors(Cell center) {
            var plaza = layout.plaza();
            for (int y=plaza.row();y<plaza.bottom();y++)
                for (int x=plaza.col();x<plaza.right();x++) {
                    var cell=new Cell(x,y);
                    if ((x==plaza.col() || x==plaza.right()-1 || y==plaza.row() || y==plaza.bottom()-1)
                            && distance(cell,center)>=2 && !cell.equals(layout.bounty())) addAnchor(cell, Place.PLAZA, "");
                }
            for (Cell c:layout.roads())
                if (room(c)==-1 && distance(c,layout.gate())>=4 && (c.row()+c.col())%3==0) addAnchor(c,Place.ROAD,"");
            for (int i=0;i<rooms.size();i++) if (rooms.get(i).role()==VillageLayout.Role.INN) {
                var room=rooms.get(i);
                var dining=layout.anchors().stream().filter(a->a.role().equals("inn_customer")&&contains(room.bounds(),a.cell()))
                        .map(VillageLayout.Anchor::cell).findFirst().orElse(room.door());
                var tables=live.decorations().stream().filter(d->d.element().startsWith("table"))
                        .map(d->new Cell((int)(d.x()/48),(int)(d.y()/48)))
                        .filter(c->contains(room.bounds(),c)).toList();
                for (Cell tile : floors(room).stream().sorted(Comparator.comparingInt(c->
                        tables.stream().mapToInt(table->distance(c,table)).min().orElse(distance(c,dining))))
                        .limit(18).toList())
                    if (distance(tile,room.door())>=2 && roomReachable(room,tile)) addAnchor(tile,Place.INN,buildingId(room));
            }
        }

        private void addAnchor(Cell c, Place kind, String building) {
            if (room(c)<-1 || anchorByCell.containsKey(c)||!navigation.reachesCenter(c)) return;
            var a=new Anchor(building,c,"down",kind);
            anchorByCell.put(c,a);
            anchors.computeIfAbsent(kind,ignored->new ArrayList<>()).add(a);
        }

        private List<Cell> floors(VillageLayout.Building room) {
            return live.floors().keySet().stream().filter(c->contains(room.bounds(),c)&&!live.structures().containsKey(c)
                    && navigation.reachesCenter(c)).sorted(CELL_ORDER).toList();
        }

        private boolean roomReachable(VillageLayout.Building room, Cell point) {
            return reachableFloors.computeIfAbsent(room, b -> {
                int r = room(b.door());
                Cell exterior=b.door().offset(b.facing().dx,b.facing().dy);
                while (contains(b.bounds(),exterior)) exterior=exterior.offset(b.facing().dx,b.facing().dy);
                return navigation.residentAnchors(exterior.col()*gp.tileSize,exterior.row()*gp.tileSize,
                        floors(b), index -> zones[index]==-1||zones[index]==r);
            }).contains(point);
        }

        private void homes() {
            homes.clear();
            var used = new HashSet<Cell>();
            for (var room : rooms) {
                if (room.role()!=VillageLayout.Role.HOUSE) continue;
                var usable = floors(room);
                var beds = live.decorations().stream().filter(d -> d.element().startsWith("bed_"))
                        .sorted(Comparator.comparing(building.Decoration::id)).toList();
                for (var furnishing : beds) {
                    var bed = new Cell((int)(furnishing.x()/48),(int)(furnishing.y()/48));
                    if (!contains(room.bounds(),bed)) continue;
                    var point = usable.stream().filter(c -> !used.contains(c) && distance(c,bed)<=2)
                            .sorted(Comparator.comparingInt((Cell c) -> distance(c,bed)).thenComparing(CELL_ORDER))
                            .filter(c -> roomReachable(room,c)).findFirst().orElse(null);
                    if (point==null) continue;
                    used.add(point);
                    homes.add(new Anchor(buildingId(room),point,
                            SlimeMotion.facing(bed.col()-point.col(),bed.row()-point.row()),null,furnishing.id()));
                }
            }
        }

        void populate(List<Data> saved) {
            var profile = ResidentProfiles.DATA;
            var rng = new SplittableRandom(site.seed()^0x34dcc2388e9fb211L);
            var usedNames = new HashSet<String>();
            var known = saved.stream().filter(d -> d.id!=null && d.id.startsWith(site.id()+"_")
                    && d.name!=null && d.appearance!=null && d.personality!=null && d.role!=null).toList();
            var usedIds = new HashSet<String>();
            for (var role : profile.roles()) {
                if (role.workplace().equals("NONE")) continue;
                Anchor work = workplace(role);
                if (work==null) continue;
                // Workstations are the permanent service locations. Staff do not consume beds.
                var record = known.stream().filter(d -> role.id().equals(d.role))
                        .filter(d -> !usedIds.contains(d.id)).findFirst().orElse(null);
                var station = new Anchor(work.building(),work.cell(),work.facing(),null);
                addIdentity(role,role.id(),station,work,record,rng,usedNames,usedIds);
            }

            for (var home : homes) {
                if (fixed.contains(home.cell())) continue;
                var record = known.stream().filter(d -> "villager".equals(d.role) && !usedIds.contains(d.id))
                        .filter(d -> home.furniture().equals(d.homeFurniture)).findFirst().orElse(null);
                if (record!=null) addIdentity(profile.role("villager"),"",home,null,record,rng,usedNames,usedIds);
            }
            for (var home : homes) {
                if (fixed.contains(home.cell())) continue;
                var record = known.stream().filter(d -> "villager".equals(d.role) && !usedIds.contains(d.id))
                        .findFirst().orElse(null);
                int suffix=0;
                while (usedIds.contains(site.id()+"_villager_"+suffix)) suffix++;
                addIdentity(profile.role("villager"),"villager_"+suffix,home,null,record,rng,usedNames,usedIds);
            }
        }

        private void addIdentity(ResidentProfiles.Role role,String suffix,Anchor home,Anchor work,Data saved,
                                 SplittableRandom rng,Set<String> usedNames,Set<String> usedIds) {
            if (saved==null) add(role,suffix,home,work,rng,usedNames);
            else {
                var npc=new VillageResident(gp,saved.id,site.id(),saved.name,role.id(),saved.personality,
                        saved.appearance,home.assignment(),work==null?null:work.assignment(),
                        Math.clamp(saved.scheduleOffset,-30,30));
                if (work == null && contains(area,tileOf(saved.worldX,saved.worldY))
                        && navigation.reachesCenter(tileOf(saved.worldX,saved.worldY))
                        && SlimeMotion.clear(gp,SlimeMotion.body(npc,saved.worldX,saved.worldY))) {
                    npc.worldX=saved.worldX;
                    npc.worldY=saved.worldY;
                }
                npc.meetings=Math.max(0,saved.meetings);
                npc.HP=Math.clamp(saved.health,0,npc.maxHP);
                npc.recoverAt=gp.currentTick+Math.clamp(saved.recoveryDelay,0,config.recoveryTicks());
                usedNames.add(npc.name);
                addResident(npc);
            }
            usedIds.add(roster.getLast().npcId);
        }

        private Cell guildWorkCell() {
            Cell board = layout.bounty();
            for (Cell cell : List.of(board.offset(1, 0), board.offset(-1, 0), board.offset(0, 1)))
                if (contains(layout.plaza(), cell) && navigation.reachesCenter(cell) && !fixed.contains(cell))
                    return cell;
            return null;
        }

        private Anchor workplace(ResidentProfiles.Role role) {
            if (role.workplace().equals("BOUNTY_BOARD")) {
                Cell c = guildWorkCell();
                return c == null ? null : new Anchor(site.id()+"_bounty", c, "up", null);
            }
            for (var building:rooms) {
                if (!building.role().name().equals(role.workplace())) continue;
                var known = layout.anchors().stream().filter(a->contains(building.bounds(),a.cell()))
                        .sorted(Comparator.comparingInt((VillageLayout.Anchor a)->
                                a.role().contains("counter")||a.role().contains("work")?0:1)).toList();
                for (var a:known) if (validWork(building,a.cell()))
                    return workAnchor(building,a.cell());
                for (Cell c:floors(building)) if (distance(c,building.door())>1 && validWork(building,c))
                    return workAnchor(building,c);
            }
            return null;
        }

        private Anchor workAnchor(VillageLayout.Building building, Cell position) {
            for (var prop : live.decorations()) {
                Cell target = new Cell((int)(prop.x()/48),(int)(prop.y()/48));
                if ((prop.element().contains("counter") || prop.element().contains("anvil"))
                        && contains(building.bounds(),target) && distance(position,target)<=3)
                    return new Anchor(buildingId(building),position,
                            SlimeMotion.facing(target.col()-position.col(),target.row()-position.row()),null,prop.id());
            }
            return new Anchor(buildingId(building),position,"up",null);
        }

        private boolean validWork(VillageLayout.Building building,Cell point) {
            return live.floors().containsKey(point)&&!live.structures().containsKey(point)&&!fixed.contains(point)
                    && navigation.reachesCenter(point)&&roomReachable(building,point);
        }

        private void add(ResidentProfiles.Role role, String suffix, Anchor home, Anchor work,
                         SplittableRandom random,Set<String> usedNames) {
            var profiles=ResidentProfiles.DATA;
            var looks=List.copyOf(profiles.appearances());
            var look=role.appearance()==null?looks.get(random.nextInt(looks.size())):profiles.appearance(role.appearance());
            var traits=List.copyOf(profiles.personalities());
            var personality=traits.get(random.nextInt(traits.size())).id();
            var names=profiles.names(look.gender());
            String name=site.name()+" Resident";
            if (!names.isEmpty()) {
                int start=random.nextInt(names.size());
                name=names.get(start);
                for (int i=0;i<names.size();i++) {
                    String candidate=names.get((start+i)%names.size());
                    if (usedNames.add(candidate)) { name=candidate; break; }
                }
            }
            int offset=random.nextInt(-config.scheduleOffset(),config.scheduleOffset()+1);
            var npc=new VillageResident(gp,site.id()+"_"+suffix,site.id(),name,role.id(),personality,
                    look.id(),home.assignment(),work==null?null:work.assignment(),offset);
            addResident(npc);
        }

        private void addResident(VillageResident npc) {
            roster.add(npc);
            fixed.add(npc.home.cell());
            if (npc.work!=null) fixed.add(npc.work.cell());
        }

        String buildingId(VillageLayout.Building b) {
            return service.VillageServices.buildingId(site.id(), b.bounds());
        }

        int index(int x,int y) { return (y-area.row())*area.width()+x-area.col(); }
        int room(Cell c) { return contains(area,c)?zones[index(c.col(),c.row())]:-2; }

        void sleep(VillageResident npc) {
            if (gp.localPlayer()!=null && gp.localPlayer().talkingTo(npc)) gp.localPlayer().closeVillageDialogue();
            npc.awake=npc.visible=false;
            npc.threat=null;
        }

        void suspend() {
            for (var npc:roster) sleep(npc);
            suspendGeometry();
        }

        void suspendGeometry() {
            navigation=null;
            live=null;
        }
    }

    public Data[] snapshot() {
        return villages.values().stream().flatMap(pop->pop.roster.stream()).map(npc->{
            var d=new Data();
            d.id=npc.npcId;d.settlement=npc.settlementId;d.name=npc.name;d.role=npc.role;
            d.personality=npc.personality;d.appearance=npc.appearance;d.scheduleOffset=npc.scheduleOffset;
            d.homeBuilding=npc.home.buildingId();d.homeFacing=npc.home.facing();
            d.homeFurniture=npc.home.furnitureId();
            d.homeCol=npc.home.cell().col();d.homeRow=npc.home.cell().row();
            if (npc.work!=null) {
                d.workBuilding=npc.work.buildingId();d.workFacing=npc.work.facing();
                d.workFurniture=npc.work.furnitureId();
                d.workCol=npc.work.cell().col();d.workRow=npc.work.cell().row();
            }
            d.worldX=npc.worldX;d.worldY=npc.worldY;d.meetings=npc.meetings;d.health=npc.HP;
            d.recoveryDelay=Math.max(0,npc.recoverAt-gp.currentTick);
            return d;
        }).toArray(Data[]::new);
    }

    public String diagnostic(String settlement) {
        var pop=villages.get(settlement);
        if (pop==null) return "No civilian roster";
        long visible=pop.roster.stream().filter(r->r.visible).count();
        long occupied=pop.roster.stream().filter(r->r.home.furnitureId()!=null && r.work==null).count();
        var missing=ResidentProfiles.DATA.roles().stream().filter(r->!r.workplace().equals("NONE")
                &&pop.roster.stream().noneMatch(npc->npc.role.equals(r.id()))).map(ResidentProfiles.Role::id).toList();
        return "Residents "+pop.roster.size()+" · "+visible+" active / "+(pop.roster.size()-visible)
                +" inactive · "+occupied+" occupied / "+pop.homes.size()+" house beds"
                +(missing.isEmpty()?"":" · unstaffed "+missing);
    }

    public void drawDebug(Graphics2D g,int cx,int cy,List<SettlementInstance> visible) {
        int ts=gp.tileSize;
        for (var site:visible) {
            var pop=villages.get(site.id());
            if (pop==null) continue;
            for (var point:pop.anchorByCell.keySet()) {
                int px=point.col()*ts+ts/2-cx, py=point.row()*ts+ts/2-cy;
                g.setColor(pop.fixed.contains(point)?Color.ORANGE:new Color(200,148,255));
                g.drawOval(px-4,py-4,8,8);
            }
            for (var npc:pop.roster) {
                if (!npc.visible) continue;
                int x=npc.worldX+ts/2-cx,y=npc.worldY+ts/2-cy;
                g.setColor(new Color(163,239,197));
                g.drawString(npc.name+" · "+npc.npcId+" · "+npc.activity,x+9,y-20);
                g.drawString("Home "+npc.home.buildingId()+(npc.work==null?"":" · Work "+npc.work.buildingId()),x+9,y-6);
                if (npc.destination!=null)
                    g.drawString("Goal "+npc.destination.col()+","+npc.destination.row()+" · "+npc.personality,x+9,y+8);
            }
        }
    }
}
