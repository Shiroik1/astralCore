package quest;

import crafting.InventoryTransaction;
import crafting.RecipeRegistry;
import entity.Monster;
import entity.Player;
import entity.VillageResident;
import main.Gamepanel;
import monster.MON_CrownedSlime;
import monster.MON_GreenSlime;
import monster.MON_Skeleton;
import monster.SlimeMotion;
import object.ItemRegistry;
import object.ItemType;
import world.DayCycle;
import world.ResidentProfiles;
import world.WorldObject;

import java.awt.Font;
import java.awt.Graphics2D;
import java.util.*;

import static quest.BountyCatalog.*;

public final class BountyGuild {
    enum State { LOCKED, AVAILABLE, ACTIVE, READY_TO_TURN_IN, COMPLETED, ABANDONED, EXPIRED, BLOCKED }
    enum Page { BOARD, GUILD, ACTIVE, READY, HISTORY, MAIN, STARTER }

    public static final class Data {
        public Board[] boards;
        public Entry[] entries;
        public int unlocked, novice, adventurer, veteran;
    }

    public static final class Board {
        public String settlement;
        public int period;
        public Offer[] offers;
    }

    public static final class Offer {
        public String id, template, settlement, title, description, issuer, target, destination, recipient,
                destinationName, rewardItem, rewardRecipe;
        public Tier tier;
        public Objective objective;
        public int quantity, coins, xp, rewardCount, col, row, radius;
        public boolean repeatable;
    }

    public static final class Entry {
        public Offer offer;
        public int progress, acceptedDay;
        public float acceptedHour;
        public State terminal;
        public boolean tracked;
    }

    private record Target(String key, String name, String village, String npc, int col, int row, int radius) {}
    record Listing(Offer offer, Entry entry, State state) {}

    private final Gamepanel gp;
    private final BountyWindow window;
    private final Map<String, Board> boards = new LinkedHashMap<>();
    private final Map<String, String> templateRejections = new LinkedHashMap<>();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final List<Entry> active = new ArrayList<>();
    private List<Listing> boardListings = List.of();
    private static final Map<String, RecipeRegistry.Recipe> RECIPES = RecipeRegistry.RECIPES.stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(RecipeRegistry.Recipe::id, r -> r));
    private final EnumMap<ItemType, entity.Entity> icons = new EnumMap<>(ItemType.class);
    private Page page;
    private String source;
    private WorldObject notice;
    private VillageResident representative;
    private int unlocked, novice, adventurer, veteran;
    private int refreshPeriod, boardLevel;
    private boolean targetsChanged;
    private long nextVisit, nextRangeCheck;
    private final Map<String, List<RegionSpot>> regionSpots = new HashMap<>();
    private record RegionSpot(int col, int row) {}
    private String feedback = "", lastFailure = "";

    BountyGuild(Gamepanel gp) {
        this.gp = gp;
        window = new BountyWindow(gp, this);
    }

    public boolean enabled() {
        return !gp.isNetworked && !gp.arena.training && gp.generatedWorld != null && gp.generatedWorld.hasVillages();
    }

    private boolean available(Player p) {
        return enabled() && p != null && p == gp.localPlayer() && p.canResolveWorldActions()
                && p.HP > 0 && !p.isDead && !p.inWell && !gp.quests.inDungeon()
                && gp.gameState == gp.playState;
    }

    public boolean open() { return page != null; }
    public boolean blocks(Player p) { return open() && p == gp.localPlayer(); }
    Page page() { return page; }

    public void clear() {
        close();
        boards.clear();
        templateRejections.clear();
        entries.clear();
        active.clear();
        unlocked = novice = adventurer = veteran = refreshPeriod = 0;
        nextVisit = 0;
        targetsChanged = false;
        regionSpots.clear();
        lastFailure = "";
    }

    public void restore(Data data) {
        clear();
        if (!enabled() || data == null) return;
        novice = Math.max(0, data.novice);
        adventurer = Math.max(0, data.adventurer);
        veteran = Math.max(0, data.veteran);
        unlocked = Math.clamp(data.unlocked, 0, Tier.VETERAN.ordinal());
        if (data.boards != null)
            for (Board board : data.boards)
                if (board != null && board.settlement != null && gp.generatedWorld.village(board.settlement) != null
                        && board.period >= 0 && board.offers != null && board.offers.length <= 12) {
                    board.offers = Arrays.stream(board.offers).filter(o -> valid(o) && board.settlement.equals(o.settlement))
                            .toArray(Offer[]::new);
                    boards.putIfAbsent(board.settlement, board);
                }
        if (data.entries != null)
            for (Entry entry : data.entries)
                if (entry != null && valid(entry.offer) && !entries.containsKey(entry.offer.id)) {
                    entry.progress = Math.clamp(entry.progress, 0, entry.offer.quantity);
                    if (entry.terminal != State.COMPLETED && entry.terminal != State.ABANDONED) {
                        entry.terminal = null;
                        active.add(entry);
                    }
                    entries.put(entry.offer.id, entry);
                }
        updateUnlocks(gp.localPlayer());
    }

    private static boolean valid(Offer o) {
        return o != null && o.id != null && o.template != null && o.settlement != null && o.title != null
                && o.description != null && o.issuer != null && o.target != null && o.tier != null
                && o.objective != null && o.quantity > 0 && o.quantity <= 1000 && o.coins >= 0 && o.xp >= 0
                && o.rewardCount >= 0 && o.rewardCount <= 99;
    }

    public Data snapshot() {
        Data data = new Data();
        data.boards = boards.values().toArray(Board[]::new);
        data.entries = entries.values().toArray(Entry[]::new);
        data.novice = novice;
        data.adventurer = adventurer;
        data.veteran = veteran;
        data.unlocked = unlocked;
        return data;
    }

    public void openBoard(Player p, WorldObject board) {
        if (!available(p)) return;
        var site = gp.generatedWorld.settlements().all().stream()
                .filter(s -> s.footprint().contains(board.col, board.row)).findFirst().orElse(null);
        if (site == null) return;
        var layout = gp.generatedWorld.village(site.id());
        if (layout == null || layout.bounty().col() != board.col || layout.bounty().row() != board.row) return;
        show(p, Page.BOARD, site.id());
        notice = board;
        nextRangeCheck = gp.currentTick;
        refreshBoardListings();
    }

    private boolean staffed(String settlement) {
        var npc = gp.villageResidents.residentForRole(settlement, "bounty_guild");
        return npc != null && npc.work != null;
    }

    public boolean openGuild(Player p, VillageResident resident) {
        if (!available(p) || !resident.role.equals("bounty_guild")) return false;
        if (!working(p, resident)) {
            gp.ui.addMessage("The Guild representative is off duty.");
            return false;
        }
        show(p, Page.GUILD, resident.settlementId);
        representative = resident;
        return true;
    }

    public boolean receiveParcel(Player p, VillageResident resident) {
        if (resident == null || active.isEmpty() || !available(p)) return false;
        boolean movingRecipient = gp.travelers.presentActor(resident.npcId) == resident;
        if (movingRecipient) {
            if (resident.threat != null || SlimeMotion.distance(p,resident)>gp.tileSize*2
                    || !SlimeMotion.sight(gp,p,resident)) return false;
        } else if (!working(p,resident)) return false;
        for (Entry entry : active) {
            Offer o = entry.offer;
            if (o.objective != Objective.DELIVERY || entry.progress >= o.quantity
                    || !Objects.equals(o.recipient, resident.npcId)
                    || !movingRecipient && !Objects.equals(o.destination, resident.settlementId))
                continue;
            entry.progress = o.quantity;
            p.openVillageDialogue(resident, resident.name, List.of("I'll take the Guild parcel. Thank you!",
                    "Report back to your Guild representative to claim the reward."));
            gp.ui.addMessage(o.title + " is ready to turn in.");
            return true;
        }
        return false;
    }

    private boolean working(Player p, VillageResident npc) {
        if (npc == null || !npc.visible || npc.HP <= 0 || npc.threat != null || npc.work == null
                || npc.activity != ResidentProfiles.Activity.WORKING || !npc.work.cell().equals(npc.destination) || !npc.arrived()) return false;
        int minute = (int) (gp.lighting.cycle.hour() * 60);
        if (ResidentProfiles.DATA.shift(npc.role, Math.floorMod(minute - npc.scheduleOffset, 1440)).activity()
                != ResidentProfiles.Activity.WORKING) return false;
        return SlimeMotion.distance(p, npc) <= gp.tileSize * 2 && SlimeMotion.sight(gp, p, npc);
    }

    public boolean openJournal(Player p) {
        if (!enabled() || p == null || p.isDead || p.inDialogue || p.merchantOpen || gp.quests.isBossIntro()) return false;
        show(p, Page.ACTIVE, null);
        return true;
    }

    private void show(Player p, Page view, String settlement) {
        p.resetForInteraction();
        p.shopChangedInputTick = gp.currentTick;
        if (gp.ui.game.blocksWorld()) gp.ui.game.close();
        gp.buildings.stop();
        gp.crafting.cancelPlacement();
        gp.mouseH.leftPressed = gp.mouseH.leftClicked = false;
        gp.inventoryOpen = false;
        source = settlement;
        navigate(view);
    }

    void navigate(Page view) {
        page = view;
        feedback = "";
        window.reset();
    }

    public void close() {
        if (page != null && gp.localPlayer() != null) gp.localPlayer().shopChangedInputTick = gp.currentTick;
        if (page != null) gp.mouseH.leftPressed = gp.mouseH.leftClicked = false;
        page = null;
        boardListings = List.of();
        source = null;
        representative = null;
        notice = null;
    }

    public void update(int x, int y, boolean clicked) {
        if (!open()) return;
        if (gp.localPlayer() == null || gp.localPlayer().isDead || !enabled()
                || page == Page.GUILD && !working(gp.localPlayer(), representative)
                || page == Page.BOARD && gp.currentTick >= nextRangeCheck && !boardInReach()) {
            close();
            return;
        }
        if (page == Page.BOARD && gp.currentTick >= nextRangeCheck) nextRangeCheck = gp.currentTick + 12;
        if (page == Page.BOARD && (boards.get(source).period != period()
                || boardLevel != gp.localPlayer().level || targetsChanged)) {
            refreshBoardListings();
            if (clicked) return;
        }
        window.click(x, y, clicked);
    }

    private boolean boardInReach() {
        return notice != null && available(gp.localPlayer())
                && gp.chunks.activeAt(notice.worldX, notice.worldY)
                && gp.interactions.validator.valid(gp.localPlayer(), notice.interactionFootprint(), notice);
    }

    public void key(int code) { if (open()) window.key(code); }
    public void releaseKey(int code) { window.releaseKey(code); }

    public void draw(Graphics2D g, Font font) {
        if (enabled() && open()) window.draw(g, font);
        else if (enabled()) window.drawTracker(g, font, active.stream().filter(e -> e.tracked).toList());
    }

    public void worldTimeAdvanced(DayCycle.Advance advance) {
        if (advance.previousDay() - (advance.previousHour() < HOUR ? 1 : 0) != period())
            targetsChanged = true;
    }

    int period() {
        var time = gp.lighting.cycle;
        return Math.max(0, time.day() - (time.hour() < HOUR ? 1 : 0));
    }

    String refreshClock() {
        int minute = (int) (gp.lighting.cycle.hour() * 60);
        int remaining = Math.floorMod(HOUR * 60 - minute - 1, 1440) + 1;
        return "%dh %02dm until refresh".formatted(remaining / 60, remaining % 60);
    }

    private Board board(String village, Player player) {
        int period = period();
        Board existing = boards.get(village);
        if (existing != null && existing.period == period) return existing;
        updateUnlocks(player);
        var board = new Board();
        board.settlement = village;
        board.period = period;
        board.offers = generate(village, period, player);
        boards.put(village, board);
        refreshPeriod = period;
        return board;
    }

    private Offer[] generate(String village, int period, Player p) {
        long seed = gp.worldConfig.seed() ^ ((long) village.hashCode() << 32) ^ period * 0x9e3779b97f4a7c15L;
        var random = new SplittableRandom(seed);
        var candidates = new EnumMap<Tier, List<Offer>>(Tier.class);
        Map<String, Integer> weights = new HashMap<>();
        for (Template t : TEMPLATES) {
            Offer offer = resolve(t, village, period, p, random);
            if (offer == null) continue;
            templateRejections.remove(t.id());
            weights.put(t.id(), t.weight());
            candidates.computeIfAbsent(t.tier(), k -> new ArrayList<>()).add(offer);
        }
        List<Offer> result = new ArrayList<>();
        var order = switch (unlocked) {
            case 0 -> List.of(Tier.NOVICE, Tier.NOVICE, Tier.NOVICE, Tier.NOVICE, Tier.ADVENTURER);
            case 1 -> List.of(Tier.NOVICE, Tier.NOVICE, Tier.ADVENTURER, Tier.ADVENTURER, Tier.VETERAN);
            default -> List.of(Tier.NOVICE, Tier.ADVENTURER, Tier.VETERAN, Tier.NOVICE, Tier.VETERAN);
        };
        for (Tier tier : order) {
            if (result.size() >= OFFERS) break;
            select(candidates.get(tier), weights, result, random);
        }
        for (Tier tier : Tier.values()) {
            if (tier.ordinal() > unlocked) break;
            List<Offer> pool = candidates.get(tier);
            while (result.size() < OFFERS && pool != null && !pool.isEmpty())
                select(pool, weights, result, random);
        }
        return result.toArray(Offer[]::new);
    }

    private void select(List<Offer> pool, Map<String, Integer> weights, List<Offer> result, SplittableRandom random) {
        if (pool == null || pool.isEmpty()) return;
        int roll = random.nextInt(pool.stream().mapToInt(o -> weights.get(o.template)).sum());
        Offer selected = null;
        for (Offer a : pool) {
            roll -= weights.get(a.template);
            if (roll < 0) { selected = a; break; }
        }
        if (selected == null) return;
        result.add(selected);
        Offer picked = selected;
        pool.removeIf(o -> sameObjective(o, picked));
    }

    private Offer resolve(Template t, String village, int period, Player p, SplittableRandom random) {
        if (t.tier() == Tier.LEGENDARY || t.type() == Objective.KILL_ELITE)
            return reject(t, "reserved tier or unsupported enemy");
        if (!t.repeatable() && entries.values().stream().anyMatch(e -> e.terminal == State.COMPLETED && e.offer.template.equals(t.id())))
            return reject(t, "already completed");
        String issuer = switch (t.issuer()) {
            case "guild" -> "Adventurer Guild";
            case "guard" -> gp.villageDefense.hasGuards(village) ? "Village Guard" : null;
            default -> {
                var resident = gp.villageResidents.residentForRole(village, t.issuer());
                yield resident == null ? null : resident.name;
            }
        };
        if (issuer == null || !staffed(village)
                || t.item() != null && item(t.item()) == null
                || t.recipe() != null && recipe(t.recipe()) == null) return reject(t, "requester, Guild, or reward unavailable");
        Target target = switch (t.type()) {
            case DISCOVER_LOCATION, VISIT_LOCATION, DEFEAT_BOSS -> location(t, village, p);
            case DELIVERY -> neighbor(village, t.target());
            default -> new Target(t.target(), null, null, null, 0, 0, 0);
        };
        if (target == null) return reject(t, "no eligible location or recipient");
        var o = new Offer();
        o.id = village + "/" + period + "/" + t.id();
        o.template = t.id();
        o.settlement = village;
        o.title = t.title();
        o.description = t.description();
        o.issuer = issuer;
        o.tier = t.tier();
        o.target = target.key;
        o.objective = t.type();
        o.destination = target.village;
        o.recipient = target.npc;
        o.destinationName = target.name;
        o.quantity = random.nextInt(t.min(), t.max() + 1);
        o.coins = t.coins();
        o.xp = t.xp();
        o.rewardItem = t.item();
        o.rewardCount = t.itemCount();
        o.rewardRecipe = t.recipe();
        o.col = target.col;
        o.row = target.row;
        o.radius = target.radius;
        o.repeatable = t.repeatable();
        return validTarget(o, p, false) ? o : reject(t, "objective unavailable");
    }

    private Offer reject(Template template, String reason) {
        if (Boolean.getBoolean("astral.dev")) templateRejections.put(template.id(), reason);
        return null;
    }

    private Target location(Template t, String village, Player p) {
        if (t.target().equals("nest")) {
            var nest = gp.generatedWorld.slimeNest();
            if (nest == null || t.type() == Objective.DISCOVER_LOCATION && p.progression.milestones.contains("explore:nest")) return null;
            if (t.type() == Objective.DEFEAT_BOSS && (gp.slimeNest.wasCleared(nest.id()) || !nearestBoard(village,
                    nest.col() + nest.size() / 2, nest.row() + nest.size() / 2))) return null;
            return new Target(nest.id(), "Slime Nest", null, null, nest.col() + nest.size() / 2,
                    nest.row() + nest.size() / 2, nest.size() / 2 + 2);
        }
        if (t.type() != Objective.VISIT_LOCATION) return null;
        if (t.target().equals("village")) return neighbor(village, null);
        var region = switch (t.target()) {
            case "pond" -> world.generation.EnvironmentRegion.POND_SHORE;
            case "grove" -> world.generation.EnvironmentRegion.FOREST_GROVE;
            case "meadow" -> world.generation.EnvironmentRegion.GOLDEN_MEADOW;
            default -> null;
        };
        if (region == null || gp.generatedWorld.regions() == null) return null;
        var origin = gp.generatedWorld.village(village).bounty();
        return regionSpots.computeIfAbsent(t.target(), ignored -> scanRegion(region)).stream()
                .filter(spot -> Math.hypot(spot.col - origin.col(), spot.row - origin.row()) >= 12)
                .min(Comparator.comparingDouble(spot -> Math.hypot(spot.col - origin.col(), spot.row - origin.row())))
                .map(spot -> new Target(t.target() + ":" + spot.col + ":" + spot.row,
                        switch (t.target()) { case "pond" -> "Pond Shore"; case "grove" -> "Forest Grove"; default -> "Golden Meadow"; },
                        null, null, spot.col, spot.row, 2)).orElse(null);
    }

    private List<RegionSpot> scanRegion(world.generation.EnvironmentRegion region) {
        var map = gp.generatedWorld.regions();
        List<RegionSpot> candidates = new ArrayList<>();
        for (int row = 2; row < map.height - 2; row += 2)
            for (int col = 2; col < map.width - 2; col += 2)
                if (map.dominant(col, row) == region && reachable(col, row)
                        && !gp.generatedWorld.reserved(col, row)
                        && !gp.buildings.coversGround(col, row))
                    candidates.add(new RegionSpot(col, row));
        return List.copyOf(candidates);
    }

    private boolean visitTarget(Offer o) {
        if (!reachable(o.col, o.row)) return false;
        if (o.destination != null) return gp.generatedWorld.village(o.destination) != null;
        if (gp.generatedWorld.slimeNest() != null && gp.generatedWorld.slimeNest().id().equals(o.target)) return true;
        var map = gp.generatedWorld.regions();
        if (map == null) return false;
        return switch (map.dominant(o.col, o.row)) {
            case POND_SHORE -> o.target.equals("pond:" + o.col + ":" + o.row);
            case FOREST_GROVE -> o.target.equals("grove:" + o.col + ":" + o.row);
            case GOLDEN_MEADOW -> o.target.equals("meadow:" + o.col + ":" + o.row);
            default -> false;
        };
    }

    private boolean nearestBoard(String village, int x, int y) {
        return gp.generatedWorld.villages().stream().min(Comparator
                .comparingInt((world.generation.VillageLayout l) -> Math.abs(l.bounty().col()-x) + Math.abs(l.bounty().row()-y))
                .thenComparing(world.generation.VillageLayout::settlementId))
                .map(l -> l.settlementId().equals(village)).orElse(false);
    }

    private Target neighbor(String village, String role) {
        var origin = gp.generatedWorld.village(village);
        return gp.generatedWorld.villages().stream().filter(l -> !l.settlementId().equals(village)
                        && reachable(l.bounty().col(), l.bounty().row()))
                .sorted(Comparator.comparingInt((world.generation.VillageLayout l) ->
                        Math.abs(l.bounty().col() - origin.bounty().col()) + Math.abs(l.bounty().row() - origin.bounty().row()))
                        .thenComparing(world.generation.VillageLayout::settlementId))
                .map(l -> {
                    var npc = role == null ? null : gp.villageResidents.residentForRole(l.settlementId(), role);
                    if (role != null && (npc == null || npc.work == null)) return null;
                    String name = settlementName(l.settlementId());
                    return new Target(l.settlementId(), npc == null ? name : npc.name + " in " + name,
                            l.settlementId(), npc == null ? null : npc.npcId, l.bounty().col(), l.bounty().row(), 3);
                }).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private boolean reachable(int col, int row) {
        return gp.generatedWorld.heights() != null && gp.generatedWorld.heights().reachable(col, row);
    }

    private RecipeRegistry.Recipe recipe(String id) {
        return RECIPES.get(id);
    }

    private boolean validTarget(Offer o, Player p, boolean accepted) {
        return switch (o.objective) {
            case KILL_ENEMY -> switch (o.target) {
                case "slime" -> gp.worldConfig.slimeCount() > 0 && world.EncounterSpawnConfig.CHANCE > 0;
                case "skeleton" -> monster.SkeletonConfig.CHANCE > 0 || monster.SkeletonConfig.NIGHT_CHANCE > 0;
                default -> false;
            };
            case GATHER_RESOURCE -> Set.of("LOG", "FIBER", "STONE", "TWIG", "IRON_ORE").contains(o.target)
                    && (accepted || gp.crafting.hasBountyResource(item(o.target), o.quantity));
            case DELIVER_ITEM -> {
                ItemType type = item(o.target);
                yield type != null && (accepted || InventoryTransaction.count(p, type) >= o.quantity
                        || gp.crafting.hasBountyResource(type, o.quantity)
                        || type == ItemType.LOG && gp.crafting.canGatherBountyLogsLater(o.quantity));
            }
            case CRAFT_ITEM -> craftEligible(recipe(o.target), p, accepted, o.quantity);
            case DISCOVER_LOCATION -> gp.generatedWorld.slimeNest() != null
                    && gp.generatedWorld.slimeNest().id().equals(o.target) && reachable(o.col, o.row)
                    && (accepted || !p.progression.milestones.contains("explore:nest"));
            case VISIT_LOCATION -> visitTarget(o);
            case DELIVERY -> gp.travelers.owns(o.recipient) || o.recipient != null && o.destination != null
                    && reachable(o.col, o.row) && gp.villageResidents.hasRecipient(o.destination, o.recipient);
            case DEFEAT_BOSS -> gp.generatedWorld.slimeNest() != null && gp.generatedWorld.slimeNest().id().equals(o.target)
                    && !gp.slimeNest.wasCleared(o.target) && reachable(o.col, o.row);
            case KILL_ELITE -> false;
        };
    }

    private boolean craftEligible(RecipeRegistry.Recipe recipe, Player p, boolean accepted, int count) {
        if (recipe == null) return false;
        if (accepted) return true;
        return p.craftingProgress.level >= recipe.level()
                && (!gp.crafting.requiresRecipeKnowledge(recipe) || p.craftingProgress.knows(recipe.id()))
                && gp.crafting.bountyRecipeAvailable(recipe, p, count);
    }

    private void updateUnlocks(Player p) {
        if (p == null) return;
        int old = unlocked;
        if (p.level >= ADVENTURER_LEVEL || novice >= NOVICE_REQUIRED) unlocked = Math.max(unlocked, 1);
        if (p.level >= VETERAN_LEVEL && total() >= VETERAN_REQUIRED) unlocked = Math.max(unlocked, 2);
        if (unlocked > old && available(p)) gp.ui.addMessage(tierName(Tier.values()[unlocked]) + " bounties unlocked.");
    }

    public void levelChanged(Player p) { if (enabled() && p == gp.localPlayer()) updateUnlocks(p); }

    private long total() { return (long) novice + adventurer + veteran; }
    String ranks() { return tierName(Tier.values()[unlocked]) + " · " + total() + " completed"; }
    String counts() { return novice + " Novice   " + adventurer + " Adventurer   " + veteran + " Veteran"; }
    String activeCount() { return active.size() + " / " + ACTIVE + " active"; }
    String feedback() { return feedback; }
    String title() { return source == null ? "Quest Journal" : settlementName(source) + (page == Page.BOARD ? " Bounty Board" : " Adventurer Guild"); }

    String settlementName(String id) {
        var site = gp.generatedWorld.settlements().getSettlementById(id);
        return site == null ? "Unavailable village" : site.name();
    }

    static String tierName(Tier tier) {
        return tier.name().charAt(0) + tier.name().substring(1).toLowerCase(Locale.ROOT);
    }

    String requirement(Tier tier) {
        return switch (tier) {
            case ADVENTURER -> "Level " + ADVENTURER_LEVEL + " or " + NOVICE_REQUIRED + " Novice completions (" + novice + ")";
            case VETERAN -> "Level " + VETERAN_LEVEL + " and " + VETERAN_REQUIRED + " completions (" + total() + ")";
            case LEGENDARY -> "Reserved for future expeditions";
            default -> "";
        };
    }

    List<Listing> listings() {
        var p = gp.localPlayer();
        return switch (page) {
            case BOARD -> boardListings;
            case ACTIVE -> active.stream().filter(e -> state(e,p) != State.READY_TO_TURN_IN).map(e -> listing(e,p)).toList();
            case READY -> active.stream().filter(e -> state(e,p) == State.READY_TO_TURN_IN).map(e -> listing(e,p)).toList();
            case GUILD -> active.stream().filter(e -> e.offer.settlement.equals(source)).map(e -> listing(e,p)).toList();
            case HISTORY -> entries.values().stream().filter(e -> e.terminal != null).map(e -> listing(e,p)).toList().reversed();
            default -> List.of();
        };
    }

    private void refreshBoardListings() {
        Player p = gp.localPlayer();
        Board board = board(source, p);
        boardLevel = p.level;
        targetsChanged = false;
        updateUnlocks(p);
        boardListings = Arrays.stream(board.offers).map(o -> {
            var entry = entries.get(o.id);
            State state = entry != null ? state(entry, p) : o.tier.ordinal() > unlocked ? State.LOCKED
                    : !validTarget(o, p, false) ? State.BLOCKED : State.AVAILABLE;
            return new Listing(o, entry, state);
        }).toList();
    }

    private Listing listing(Entry entry, Player p) { return new Listing(entry.offer, entry, state(entry, p)); }

    State state(Entry entry, Player p) {
        if (entry.terminal != null) return entry.terminal;
        if (gp.generatedWorld.village(entry.offer.settlement) == null || !staffed(entry.offer.settlement))
            return State.BLOCKED;
        if (progress(entry, p) >= entry.offer.quantity) return State.READY_TO_TURN_IN;
        return validTarget(entry.offer, p, true) ? State.ACTIVE : State.BLOCKED;
    }

    int progress(Entry entry, Player p) {
        if (entry == null) return 0;
        if (entry.terminal == State.COMPLETED) return entry.offer.quantity;
        if (entry.offer.objective != Objective.DELIVER_ITEM) return entry.progress;
        return Math.min(entry.offer.quantity, InventoryTransaction.count(p, item(entry.offer.target)));
    }

    private static boolean sameObjective(Offer a, Offer b) {
        return a.objective == b.objective && a.target.equals(b.target) && Objects.equals(a.recipient, b.recipient);
    }

    void accept(Offer offer) {
        Player p = gp.localPlayer();
        if (page != Page.BOARD || !boardInReach()) return;
        Board board = board(source, p);
        if (Arrays.stream(board.offers).noneMatch(o -> o == offer) || entries.containsKey(offer.id)) {
            fail("This offer has expired or was already taken.");
            return;
        }
        if (!offer.repeatable && entries.values().stream().anyMatch(e -> e.terminal == State.COMPLETED
                && e.offer.template.equals(offer.template))) { fail("You already completed this request."); return; }
        updateUnlocks(p);
        if (offer.tier.ordinal() > unlocked) { fail(requirement(offer.tier)); return; }
        if (active.size() >= ACTIVE) { fail("Your active bounty list is full."); return; }
        if (!staffed(offer.settlement)
                || !validTarget(offer, p, false)) {
            fail("This target or its Guild representative is unavailable.");
            return;
        }
        if (active.stream().anyMatch(e -> sameObjective(e.offer, offer))) {
            fail("You already have a bounty for this objective.");
            return;
        }
        Entry entry = new Entry();
        entry.offer = offer;
        entry.acceptedDay = gp.lighting.cycle.day();
        entry.acceptedHour = gp.lighting.cycle.hour();
        entries.put(offer.id, entry);
        active.add(entry);
        refreshBoardListings();
        success("Accepted " + offer.title + ".");
    }

    void abandon(Entry entry) {
        if (entry == null || !active.remove(entry)) return;
        entry.terminal = State.ABANDONED;
        entry.tracked = false;
        success("Abandoned " + entry.offer.title + ".");
    }

    void track(Entry entry) {
        if (entry == null || !active.contains(entry)) return;
        if (!entry.tracked && active.stream().filter(e -> e.tracked).count() >= TRACK) {
            fail("Track up to " + TRACK + " bounties at once.");
            return;
        }
        entry.tracked = !entry.tracked;
    }

    void guildGreeting() {
        var npc = representative;
        var p = gp.localPlayer();
        if (page != Page.GUILD || !available(p) || !working(p, npc)) return;
        close();
        p.openVillageDialogue(npc, npc.name, List.of(
                "Welcome to the Adventurer Guild. The plaza board posts new requests each morning.",
                "Take a request from the board, then come back here to claim its reward when I'm on duty.",
                requirement(Tier.ADVENTURER) + " unlocks Adventurer bounties.",
                requirement(Tier.VETERAN) + " unlocks Veteran bounties."));
    }

    void claim(Entry entry) {
        Player p = gp.localPlayer();
        if (page != Page.GUILD || !available(p) || !working(p, representative)
                || entry == null || !active.contains(entry) || !entry.offer.settlement.equals(source)) return;
        Offer o = entry.offer;
        if (state(entry,p) != State.READY_TO_TURN_IN) { fail("The objective is incomplete."); return; }
        if ((long) p.coin + o.coins > Integer.MAX_VALUE) { fail("Your coin balance is full."); return; }
        Map<ItemType, Integer> costs = o.objective == Objective.DELIVER_ITEM
                ? Map.of(item(o.target), o.quantity) : Map.of();
        ItemType reward = item(o.rewardItem);
        if (o.rewardItem != null && reward == null || o.rewardRecipe != null && recipe(o.rewardRecipe) == null) {
            fail("The recorded reward is unavailable."); return;
        }
        var plan = InventoryTransaction.plan(gp, p, costs, reward == null ? Map.of() : Map.of(reward, o.rewardCount));
        if (plan == null) { fail("Make room in your bag and bring the required materials."); return; }
        plan.apply(p);
        if (o.rewardRecipe != null) p.craftingProgress.learned.add(o.rewardRecipe);
        p.receiveCoins(o.coins);
        entry.terminal = State.COMPLETED;
        entry.tracked = false;
        active.remove(entry);
        switch (o.tier) {
            case NOVICE -> novice = increment(novice);
            case ADVENTURER -> adventurer = increment(adventurer);
            case VETERAN -> veteran = increment(veteran);
            default -> { }
        }
        p.grantExperience(o.xp);
        updateUnlocks(p);
        success("Completed " + o.title + " · " + reward(o));
    }

    private static int increment(int number) { return number == Integer.MAX_VALUE ? number : number + 1; }
    private void fail(String message) { feedback = lastFailure = message; }
    private void success(String message) { feedback = message; gp.ui.addMessage(message); }

    public void defeated(Player p, Monster monster) {
        if (!available(p) || monster.HP > 0) return;
        if (monster instanceof MON_CrownedSlime boss) {
            targetsChanged = true;
            event(p, Objective.DEFEAT_BOSS, boss.nestId, 1);
        }
        else if (monster instanceof MON_GreenSlime slime && slime.nestId.isEmpty()) event(p, Objective.KILL_ENEMY, "slime", 1);
        else if (monster instanceof MON_Skeleton) event(p, Objective.KILL_ENEMY, "skeleton", 1);
    }

    public void gathered(Player p, ItemType type, int count) {
        if (type != null) event(p, Objective.GATHER_RESOURCE, type.name(), count);
    }

    public void crafted(Player p, String recipe, int count) { event(p, Objective.CRAFT_ITEM, recipe, count); }
    public void discoveredNest(Player p, String id) {
        targetsChanged = true;
        event(p, Objective.DISCOVER_LOCATION, id, 1);
    }

    private void event(Player p, Objective type, String key, int amount) {
        if (active.isEmpty() || amount <= 0 || !available(p)) return;
        for (Entry e : active)
            if (e.offer.objective == type && e.offer.target.equals(key) && e.progress < e.offer.quantity) {
                e.progress = (int) Math.min(e.offer.quantity, (long) e.progress + amount);
                if (e.progress == e.offer.quantity) gp.ui.addMessage(e.offer.title + " is ready to turn in.");
            }
    }

    public void visit(Player p) {
        if (active.isEmpty() || gp.currentTick < nextVisit || !available(p)) return;
        nextVisit = gp.currentTick + 15;
        var feet = gp.interactions.validator.tile(p);
        for (Entry entry : active) {
            Offer o = entry.offer;
            if (o.objective == Objective.VISIT_LOCATION && entry.progress < o.quantity
                    && Math.hypot(feet.x - o.col, feet.y - o.row) <= o.radius
                    && gp.generatedWorld.lowland(feet.x, feet.y) && visitTarget(o)) {
                entry.progress = o.quantity;
                gp.ui.addMessage(o.title + " is ready to turn in.");
            }
        }
    }

    String objective(Offer o) {
        return switch (o.objective) {
            case KILL_ENEMY -> "Defeat " + (o.target.equals("slime") ? "wild Slimes" : "Skeletons");
            case GATHER_RESOURCE -> "Gather " + itemName(o.target);
            case DELIVER_ITEM -> "Deliver " + itemName(o.target);
            case CRAFT_ITEM -> "Craft " + (recipe(o.target) == null ? o.target : itemName(recipe(o.target).output().name()));
            case DEFEAT_BOSS -> "Defeat the Crowned Slime";
            case DISCOVER_LOCATION -> "Discover " + o.destinationName;
            case VISIT_LOCATION -> "Visit " + o.destinationName;
            case DELIVERY -> "Deliver parcel to " + o.destinationName;
            case KILL_ELITE -> "Defeat " + o.target;
        };
    }

    String directions(Offer o) {
        var traveler = o.objective == Objective.DELIVERY ? gp.travelers.sighting(o.recipient) : null;
        if (traveler != null) {
            if (traveler.settlement() != null && traveler.state() != world.travel.Travelers.State.DEPARTING)
                return traveler.name() + " · visiting " + settlementName(traveler.settlement());
            if (traveler.destination() != null)
                return traveler.name() + " · heading toward " + settlementName(traveler.destination());
            if (traveler.present())
                return traveler.name() + " · seen near " + traveler.position().col() + ", " + traveler.position().row();
            if (traveler.lastEncounterSettlement() != null)
                return traveler.name() + " · last met in " + settlementName(traveler.lastEncounterSettlement())
                        + " on day " + traveler.lastEncounterDay();
            return traveler.name() + " · whereabouts unknown";
        }
        if (o.destinationName == null) return "";
        var origin = gp.generatedWorld.village(o.settlement);
        if (origin == null) return o.destinationName;
        int dx = o.col - origin.bounty().col(), dy = o.row - origin.bounty().row();
        String direction = (Math.abs(dy) > Math.abs(dx) / 2 ? dy > 0 ? "south" : "north" : "")
                + (Math.abs(dx) > Math.abs(dy) / 2 ? dx > 0 ? "east" : "west" : "");
        return o.destinationName + (direction.isEmpty() ? "" : " · " + direction + " of " + settlementName(o.settlement));
    }

    String reward(Offer o) {
        return o.coins + " coins · " + o.xp + " XP"
                + (o.rewardItem == null ? "" : " · " + itemName(o.rewardItem) + " ×" + o.rewardCount)
                + (o.rewardRecipe == null ? "" : " · " + o.rewardRecipe.replace('_', ' ') + " recipe");
    }

    entity.Entity icon(ItemType type) {
        return type == null ? null : icons.computeIfAbsent(type, v -> ItemRegistry.create(v, gp));
    }

    private String itemName(String key) {
        var icon = icon(item(key));
        return icon == null ? key : icon.name;
    }

    public String debug(String settlement) {
        Board board = boards.get(settlement);
        return "Guild " + ranks() + " · " + activeCount() + " · Period " + period() + " / last refresh " + refreshPeriod
                + "\nTemplates " + TEMPLATES.size() + " · Offers "
                + (board == null ? "unvisited" : Arrays.stream(board.offers).map(o -> o.id).toList())
                + "\n" + active.stream().map(e -> e.offer.template + " " + state(e, gp.localPlayer())
                        + " " + progress(e, gp.localPlayer()) + "/" + e.offer.quantity).toList()
                + (templateRejections.isEmpty() ? "" : "\nSkipped " + templateRejections.entrySet().stream().limit(3).toList())
                + (lastFailure.isEmpty() ? "" : "\nLast rejection · " + lastFailure);
    }
}
