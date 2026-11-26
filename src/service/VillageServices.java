package service;

import building.BuildElements;
import building.BuildingLayout.Cell;
import building.Decoration;
import building.PropCatalog;
import crafting.InventoryTransaction;
import crafting.RecipeRegistry;
import entity.Entity;
import entity.AuthoredNpc;
import authoring.CharacterService;
import entity.Player;
import entity.VillageResident;
import interaction.InteractionTargetResolver;
import interaction.InteractionValidator;
import main.Gamepanel;
import monster.SlimeMotion;
import object.EquipmentDatabase;
import object.ItemRegistry;
import object.ItemType;
import world.ResidentProfiles;
import world.generation.SettlementInstance.Bounds;
import world.generation.VillageLayout;
import world.generation.VillageNavigation;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.*;
import java.util.function.Consumer;

import static service.ServiceCatalog.*;

public final class VillageServices {
    enum Menu { SERVICES, BUY, SELL, ROOM, UPGRADE, COMMISSION, RECIPES }
    record Row(String label, Entity item, int price, int limit, List<String> details,
               Consumer<Integer> action) {}

    public static final class Data {
        public MerchantSave[] merchants;
        public BookingSave booking;
    }

    public static final class MerchantSave {
        public String id, settlement, building, resident;
        public StockSave[] stock;
        public int lastRumorDay;
        public String dailyRumor;
    }

    public static final class StockSave {
        public ItemType type;
        public int quantity, lastRestockDay;
    }

    public static final class BookingSave {
        public String settlement, building, furnishing;
        public int col, row;
    }

    private record DailyRumor(int day, String line) {}
    private record Batch(int quantity, int lastRestockDay) {}
    private record MerchantData(String id, String settlement, String building, String resident,
                                Map<ItemType, Batch> stock) {}
    private record Booking(String settlement, String building, String furnishing, Cell bedside) {}

    private record Workplace(String id, String settlement, String building, String resident,
                             VillageLayout.Building room) {}
    private record Bed(Decoration furnishing, Cell bedside) {}

    private static final int MAX_QUANTITY = 999;
    static final int FADE_TICKS = 24;
    private static final Map<String, VillageLayout.Role> ROLES = Map.of(
            "innkeeper", VillageLayout.Role.INN, "blacksmith", VillageLayout.Role.BLACKSMITH,
            "shopkeeper", VillageLayout.Role.GENERAL_SHOP);

    private final Gamepanel gp;
    private final Map<String, MerchantData> merchants = new LinkedHashMap<>();
    private final Map<String, DailyRumor> dailyRumors = new HashMap<>();
    private final EnumMap<ItemType, Entity> icons = new EnumMap<>(ItemType.class);
    private final ServiceWindow window;
    private Player player;
    private Entity merchant;
    private Workplace work;
    private Runnable talk;
    private Booking booking;
    private Menu menu;
    private List<Row> rows = List.of();
    private int displayedDay;
    private long actionTick = Long.MIN_VALUE;
    private int fade;
    private String message = "", debugFailure = "";

    public VillageServices(Gamepanel gp) {
        this.gp = gp;
        window = new ServiceWindow(gp, this);
    }

    public void install(Data data) {
        close();
        merchants.clear();
        dailyRumors.clear();
        booking = null;
        debugFailure = "";
        actionTick = Long.MIN_VALUE;
        if (data == null || gp.isNetworked) return;
        if (data.merchants != null)
            for (MerchantSave saved : data.merchants) {
                if (saved == null || saved.id == null || saved.resident == null || saved.stock == null) continue;
                boolean traveler = gp.travelers.isStockId(saved.id, saved.resident);
                boolean authored = Arrays.stream(gp.npc).anyMatch(npc -> npc instanceof AuthoredNpc custom
                        && custom.service.role()!=CharacterService.Role.RESIDENT && stockId(custom).equals(saved.id));
                if (!traveler && !authored && (saved.settlement == null || saved.building == null
                        || !saved.id.equals(saved.building + "/" + saved.resident)
                        || building(saved.settlement, saved.building) == null)) continue;
                Map<ItemType, Batch> stock = new EnumMap<>(ItemType.class);
                for (StockSave item : saved.stock)
                    if (item != null && item.type != null && item.quantity >= 0 && item.lastRestockDay > 0)
                        stock.putIfAbsent(item.type, new Batch(item.quantity, item.lastRestockDay));
                if (authored && saved.lastRumorDay > 0 && saved.dailyRumor != null && !saved.dailyRumor.isBlank())
                    dailyRumors.putIfAbsent(saved.id, new DailyRumor(saved.lastRumorDay, saved.dailyRumor));
                merchants.putIfAbsent(saved.id, new MerchantData(saved.id, saved.settlement,
                        saved.building, saved.resident, stock));
            }
        var saved = data.booking;
        if (saved != null && saved.furnishing != null) {
            var room = building(saved.settlement, saved.building);
            if (room != null && room.role() == VillageLayout.Role.INN
                    && room.bounds().contains(saved.col, saved.row))
                booking = new Booking(saved.settlement, saved.building, saved.furnishing, new Cell(saved.col, saved.row));
        }
    }

    public Data snapshot() {
        var result = new Data();
        result.merchants = merchants.values().stream().map(state -> {
            var saved = new MerchantSave();
            saved.id = state.id;
            saved.settlement = state.settlement;
            saved.building = state.building;
            saved.resident = state.resident;
            var rumor = dailyRumors.get(state.id);
            if (rumor != null) {
                saved.lastRumorDay = rumor.day();
                saved.dailyRumor = rumor.line();
            }
            saved.stock = state.stock.entrySet().stream().map(entry -> {
                var item = new StockSave();
                item.type = entry.getKey();
                item.quantity = entry.getValue().quantity;
                item.lastRestockDay = entry.getValue().lastRestockDay;
                return item;
            }).toArray(StockSave[]::new);
            return saved;
        }).toArray(MerchantSave[]::new);
        if (booking != null) {
            var saved = new BookingSave();
            saved.settlement = booking.settlement;
            saved.building = booking.building;
            saved.furnishing = booking.furnishing;
            saved.col = booking.bedside.col();
            saved.row = booking.bedside.row();
            result.booking = saved;
        }
        return result;
    }

    public boolean open() { return player != null; }
    public boolean serves(VillageResident npc) { return player != null && merchant == npc; }
    private boolean travelingMerchant() { return merchant instanceof VillageResident && work != null && work.room == null; }

    private String role(){
        return merchant instanceof AuthoredNpc custom ? custom.service.role().catalogKey
                : ((VillageResident)merchant).role;
    }

    private boolean buys(){
        if(merchant instanceof AuthoredNpc custom)
            return custom.service.role()==CharacterService.Role.STORE_OWNER && custom.service.buys();
        return travelingMerchant()?gp.travelers.buys(merchant.npcId):role().equals("shopkeeper");
    }

    private static String stockId(AuthoredNpc npc){
        return "authored/"+npc.npcId+"/"+npc.worldX+"/"+npc.worldY;
    }

    private List<Product> sessionProducts() {
        if(merchant instanceof AuthoredNpc custom && custom.service.customStock())return custom.serviceProducts;
        return travelingMerchant() ? gp.travelers.products(merchant.npcId, gp.lighting.cycle.day()) : products(role());
    }

    private int currentRecipePrice(String recipe) {
        return travelingMerchant() ? gp.travelers.recipePrice(merchant.npcId, recipe) : recipePrice(recipe);
    }

    public String travelerStock(String id) {
        var data = merchants.get(gp.travelers.stockId(id));
        if (data == null) return "unopened";
        return data.stock.entrySet().stream()
                .map(entry -> entry.getKey() + ":" + entry.getValue().quantity + "@" + entry.getValue().lastRestockDay)
                .collect(java.util.stream.Collectors.joining(","));
    }
    public boolean sleeping() { return fade > 0; }

    private VillageLayout.Building building(String settlement, String id) {
        if (gp.generatedWorld == null || settlement == null || id == null) return null;
        var layout = gp.generatedWorld.village(settlement);
        if (layout == null) return null;
        for (var room : layout.buildings())
            if (buildingId(settlement, room.bounds()).equals(id)) return room;
        return null;
    }

    public static String buildingId(String settlement, Bounds bounds) {
        return settlement + "_" + bounds.col() + "_" + bounds.row();
    }

    private Workplace workplace(VillageResident resident) {
        if (resident.work == null || !ROLES.containsKey(resident.role)) return null;
        var room = building(resident.settlementId, resident.work.buildingId());
        if (room == null || room.role() != ROLES.get(resident.role)) return null;
        return new Workplace(resident.work.buildingId() + "/" + resident.npcId,
                resident.settlementId, resident.work.buildingId(), resident.npcId, room);
    }

    private boolean working(Player p, VillageResident npc, VillageLayout.Building room) {
        if (room == null) return gp.travelers.canTrade(p, npc);
        if (p == null || p != gp.localPlayer() || !p.canResolveWorldActions() || p.isDead || p.HP <= 0
                || gp.isNetworked || gp.quests.inDungeon() || gp.arena.training || gp.gameState != gp.playState
                || !npc.visible || npc.HP <= 0 || npc.threat != null || npc.activity != ResidentProfiles.Activity.WORKING
                || !npc.work.cell().equals(npc.destination) || !npc.arrived()) return false;
        int minute = (int) (gp.lighting.cycle.hour() * 60);
        if (ResidentProfiles.DATA.shift(npc.role, Math.floorMod(minute - npc.scheduleOffset, 1440))
                .activity() != ResidentProfiles.Activity.WORKING) return false;
        return SlimeMotion.distance(p, npc) <= gp.tileSize * 2
                && SlimeMotion.sight(gp, p, npc)
                && gp.villageDefense.nearbyThreat(npc, 3) == null
                && gp.villageResidents.hasUsableWorkplace(npc, room);
    }

    /** Returns false so the resident can use their regular dialogue while off duty. */
    public boolean interact(Player p, VillageResident npc, Runnable conversation) {
        Workplace place = workplace(npc);
        if (place == null) return false;
        if (!working(p, npc, place.room)) {
            gp.ui.addMessage(npc.name + " is currently off duty.");
            return false;
        }
        return openSession(p, npc, place, conversation);
    }

    public boolean openTraveler(Player p, VillageResident npc, Runnable conversation) {
        if (!gp.travelers.canTrade(p, npc)) return false;
        return openSession(p, npc,
                new Workplace(gp.travelers.stockId(npc.npcId), null, null, npc.npcId, null), conversation);
    }

    public boolean openAuthored(Player p,AuthoredNpc npc,Runnable conversation){
        if(npc.service.role()==CharacterService.Role.RESIDENT || !workingAuthored(p,npc))return false;
        return openSession(p,npc,new Workplace(stockId(npc),null,null,npc.npcId,null),conversation);
    }

    private boolean workingAuthored(Player p,AuthoredNpc npc){
        return p!=null && p==gp.localPlayer() && !gp.isNetworked && !p.isDead && p.HP>0
                && !gp.quests.inDungeon() && !gp.arena.training && gp.gameState==gp.playState
                && Arrays.asList(gp.npc).contains(npc)
                && (SlimeMotion.distance(p,npc)<=gp.tileSize*2 || gp.interactions.validator.innkeeperReach(p,npc));
    }

    private boolean workingSession(){
        return merchant instanceof AuthoredNpc custom ? workingAuthored(player,custom)
                : working(player,(VillageResident)merchant,work.room);
    }

    private boolean openSession(Player p, Entity npc, Workplace place, Runnable conversation) {
        p.resetForInteraction();
        player = p;
        merchant = npc;
        work = place;
        talk = conversation;
        p.merchantOpen = true;
        p.shopChangedInputTick = gp.currentTick;
        gp.inventoryOpen = false;
        gp.mouseH.leftClicked = gp.mouseH.leftPressed = false;
        message = "";
        restock();
        select(Menu.SERVICES);
        return true;
    }

    public void close() {
        if (player != null) {
            player.merchantOpen = false;
            player.shopChangedInputTick = gp.currentTick;
            gp.mouseH.leftClicked = gp.mouseH.leftPressed = false;
        }
        player = null;
        merchant = null;
        work = null;
        talk = null;
        rows = List.of();
        fade = 0;
    }

    public void update(int mouseX, int mouseY, boolean clicked) {
        if (player == null) return;
        if (sleeping()) {
            updateSleep();
            return;
        }
        if (!workingSession() || !player.merchantOpen) {
            if (!player.isDead) gp.ui.addMessage(merchant.name + " is no longer available.");
            close();
            return;
        }
        if (displayedDay != gp.lighting.cycle.day()) {
            restock();
            refresh();
        }
        window.click(mouseX, mouseY, clicked);
    }

    public void key(int code) {
        if (player != null && !sleeping()) window.key(code);
    }

    public void releaseKey(int code) { window.releaseKey(code); }

    public void draw(java.awt.Graphics2D g, java.awt.Font font) {
        if (player != null) window.draw(g, font);
    }

    private MerchantData restock() {
        MerchantData state = merchants.computeIfAbsent(work.id,
                id -> new MerchantData(id, work.settlement, work.building, work.resident, new EnumMap<>(ItemType.class)));
        int worldDay = gp.lighting.cycle.day();
        int day = travelingMerchant() ? gp.travelers.periodStart(merchant.npcId, worldDay) : worldDay;
        for (Product product : sessionProducts()) {
            if (product.maximum() == 0) continue;
            Batch previous = state.stock.get(product.type());
            if (previous == null || previous.lastRestockDay() > day) {
                state.stock.put(product.type(), new Batch(product.maximum(), day));
            } else {
                int elapsed = day - previous.lastRestockDay();
                int periods = product.restockDays() > 0 ? elapsed / product.restockDays() : 0;
                if (periods > 0)
                    state.stock.put(product.type(), new Batch(product.maximum(),
                            previous.lastRestockDay() + periods * product.restockDays()));
                else if (previous.quantity() > product.maximum())
                    state.stock.put(product.type(), new Batch(product.maximum(), previous.lastRestockDay()));
            }
        }
        displayedDay = worldDay;
        return state;
    }

    private int stock(Product product, MerchantData state) {
        return product.maximum() == 0 ? Integer.MAX_VALUE
                : Math.min(product.maximum(), state.stock.get(product.type()).quantity());
    }

    private Entity icon(ItemType type) {
        return icons.computeIfAbsent(type, value -> ItemRegistry.create(value, gp));
    }

    Menu menu() { return menu; }
    List<Row> rows() { return rows; }
    int coins() { return player.coin; }
    String message() { return message; }
    String title() { return merchant.name; }
    int fade() { return fade; }
    String restAction() { return merchant instanceof AuthoredNpc ? "Rest" : "Rent"; }
    boolean shopTabs() {
        return buys()
                && (menu == Menu.BUY || menu == Menu.SELL);
    }

    String occupation() {
        if (travelingMerchant()) return gp.travelers.occupation(merchant.npcId);
        if(merchant instanceof AuthoredNpc custom)return custom.service.role().label;
        return switch (role()) {
            case "innkeeper" -> "Innkeeper";
            case "blacksmith" -> "Blacksmith";
            default -> "General Shopkeeper";
        };
    }

    void select(Menu selected) {
        menu = selected;
        window.reset();
        refresh();
    }

    void back() {
        if (menu == Menu.SERVICES) close();
        else select(Menu.SERVICES);
    }

    void act(int index, int amount) {
        if (merchant == null || !workingSession() || index < 0 || index >= rows.size()
                || actionTick == gp.currentTick) return;
        actionTick = gp.currentTick;
        Row row = rows.get(index);
        if (amount > 0 && amount <= row.limit) row.action.accept(amount);
        else if (!row.details.isEmpty()) fail(row.details.getLast());
        if (player != null && merchant != null) refresh();
    }

    private void refresh() {
        var next = new ArrayList<Row>();
        switch (menu) {
            case SERVICES -> serviceOptions(next);
            case BUY -> {
                MerchantData state = restock();
                for (Product offer : sessionProducts()) {
                    Entity item = icon(offer.type());
                    int available = stock(offer, state);
                    var def = EquipmentDatabase.forItem(item);
                    int level = def == null ? 1 : def.minLevel();
                    var details = new ArrayList<String>();
                    details.add(available == Integer.MAX_VALUE ? "Unlimited stock" : "In stock   " + available);
                    if (level > 1) details.add("Character level " + level);
                    int limit = player.level < level ? 0 : Math.min(MAX_QUANTITY,
                            Math.min(available, player.coin / offer.price()));
                    limit = capacity(offer.type(), limit);
                    if (limit == 0) details.add(available == 0 ? "Out of stock."
                            : player.level < level ? "Character level too low."
                            : player.coin < offer.price() ? "Not enough coins." : "Your bag is full.");
                    next.add(new Row(item.name, item, offer.price(), limit, details, quantity -> buy(offer, quantity)));
                }
            }
            case SELL -> {
                for (int slot = 0; slot < player.inventorySlots.length; slot++) {
                    Entity item = player.inventorySlots[slot];
                    int price = salePrice(item);
                    if (price == 0) continue;
                    int index = slot;
                    int limit = Math.min(MAX_QUANTITY, Math.min(item.stackCount, (Integer.MAX_VALUE - player.coin) / price));
                    var details = new ArrayList<String>();
                    details.add("In bag   " + item.stackCount);
                    if (limit == 0) details.add("Your coin balance is full.");
                    next.add(new Row(item.name, item, price, limit, details,
                            quantity -> sell(index, item, quantity)));
                }
            }
            case ROOM -> {
                if(merchant instanceof AuthoredNpc custom){
                    next.add(new Row("Rest until morning",null,custom.service.restPrice(),1,
                            List.of("Restore health, mana, and gathering energy."),ignored->restAuthored(custom)));
                    break;
                }
                var details = List.of("Wake at %02d:00".formatted(WAKE_HOUR),
                        "Restore health, mana, and gathering energy.", "Use the assigned bed after booking.");
                next.add(new Row("Rent a guest bed", null, ROOM_PRICE, 1, details, ignored -> rent()));
            }
            case UPGRADE -> {
                for (int slot = Player.EQUIP_WEAPON; slot <= Player.EQUIP_HEADPIECE; slot++)
                    upgradeRow(next, player.equippedItem(slot), "Equipped");
                for (Entity item : player.inventorySlots) upgradeRow(next, item, "In bag");
            }
            case COMMISSION -> {
                for (Commission commission : COMMISSIONS) {
                    Entity item = icon(commission.recipe().output());
                    next.add(new Row(item.name, item, commission.fee(), 1, requirements(commission.recipe().ingredients()),
                            ignored -> commission(commission)));
                }
            }
            case RECIPES -> {
                for (var recipe : RecipeRegistry.RECIPES) {
                    int cost = currentRecipePrice(recipe.id());
                    if (cost == 0) continue;
                    Entity item = icon(recipe.output());
                    boolean known = player.craftingProgress.knows(recipe.id());
                    var details = requirements(recipe.ingredients());
                    details.add("Crafting level " + recipe.level() + "   ·   Station " + recipe.station());
                    if (known) details.add("Already learned");
                    next.add(new Row(item.name, item, cost, known ? 0 : 1, details,
                            ignored -> learn(recipe)));
                }
            }
        }
        rows = List.copyOf(next);
    }

    private int capacity(ItemType type, int limit) {
        Entity sample = icon(type);
        long capacity = 0;
        for (Entity slot : player.inventorySlots) {
            if (slot == null) capacity += sample.maxStackSize;
            else if (slot.canStackWith(sample)) capacity += Math.max(0, slot.maxStackSize - slot.stackCount);
        }
        return (int) Math.min(limit, capacity);
    }

    private void serviceOptions(List<Row> options) {
        options.add(option("Talk", () -> {
            Runnable conversation = talk;
            close();
            conversation.run();
        }));
        if (travelingMerchant()) {
            if (!sessionProducts().isEmpty()) options.add(option("Browse goods", () -> select(Menu.BUY)));
            if (gp.travelers.buys(merchant.npcId)) options.add(option("Sell items", () -> select(Menu.SELL)));
            if (gp.travelers.hasRecipes(merchant.npcId)) options.add(option("Buy crafting recipes", () -> select(Menu.RECIPES)));
            options.add(option("Goodbye", this::close));
            return;
        }
        if(merchant instanceof AuthoredNpc custom){
            authoredOptions(options,custom);
            options.add(option("Goodbye",this::close));
            return;
        }
        switch (role()) {
            case "innkeeper" -> {
                options.add(option("Rent a room", () -> select(Menu.ROOM)));
                options.add(option("Buy food and drinks", () -> select(Menu.BUY)));
            }
            case "blacksmith" -> {
                options.add(option("Upgrade equipment", () -> select(Menu.UPGRADE)));
                options.add(option("Request exclusive crafting", () -> select(Menu.COMMISSION)));
                options.add(option("Buy crafting recipes", () -> select(Menu.RECIPES)));
                options.add(option("Browse equipment", () -> select(Menu.BUY)));
            }
            case "shopkeeper" -> {
                options.add(option("Buy items", () -> select(Menu.BUY)));
                options.add(option("Sell items", () -> select(Menu.SELL)));
            }
        }
        options.add(option("Goodbye", this::close));
    }

    private void authoredOptions(List<Row> options,AuthoredNpc npc){
        var settings=npc.service;
        if (!settings.rumors().isEmpty()) options.add(option("Ask for rumors", () -> shareRumor(npc)));
        switch(settings.role()){
            case INNKEEPER -> options.add(option("Rest until morning",()->select(Menu.ROOM)));
            case STORE_OWNER -> {
                if(settings.buys())options.add(option("Sell items",()->select(Menu.SELL)));
            }
            case BLACKSMITH -> {
                if(settings.upgrades())options.add(option("Upgrade equipment",()->select(Menu.UPGRADE)));
                if(settings.commissions())options.add(option("Request exclusive crafting",()->select(Menu.COMMISSION)));
                if(settings.recipes())options.add(option("Buy crafting recipes",()->select(Menu.RECIPES)));
            }
            case RESIDENT -> {}
        }
        if(!sessionProducts().isEmpty())options.add(option(switch(settings.role()){
            case INNKEEPER -> "Buy food and drinks";
            case BLACKSMITH -> "Browse equipment";
            default -> "Buy items";
        },()->select(Menu.BUY)));
    }

    private void shareRumor(AuthoredNpc npc) {
        var rumors = npc.service.rumors();
        var listener = player;
        if (npc.service.role() == CharacterService.Role.INNKEEPER) {
            int day = gp.lighting.cycle.day();
            var rumor = dailyRumors.get(work.id);
            if (rumor == null || rumor.day() != day) {
                int index = java.util.concurrent.ThreadLocalRandom.current().nextInt(rumors.size());
                rumor = new DailyRumor(day, rumors.get(index));
                dailyRumors.put(work.id, rumor);
            }
            rumors = List.of(rumor.line());
        }
        close();
        listener.openVillageDialogue(null, npc.name, rumors);
    }

    private void restAuthored(AuthoredNpc npc){
        if(!safe(player)){
            fail("It is too dangerous to sleep.");
            return;
        }
        if(!pay(npc.service.restPrice(),Map.of(),Map.of()))return;
        gp.advanceToMorning(WAKE_HOUR);
        player.resetHPandMP();
        success("Rested until morning.");
        close();
    }

    private static Row option(String text, Runnable action) {
        return new Row(text, null, 0, 1, List.of(), ignored -> action.run());
    }

    private List<String> requirements(Map<ItemType, Integer> materials) {
        var details = new ArrayList<String>();
        materials.forEach((type, amount) -> details.add(icon(type).name + "   "
                + InventoryTransaction.count(player, type) + " / " + amount));
        return details;
    }

    private void upgradeRow(List<Row> next, Entity item, String location) {
        if (!enhanceable(item)) return;
        int rank = item.enhancementRank;
        Enhancement nextRank = enhancement(item);
        var details = new ArrayList<String>();
        boolean weapon = weapon(item);
        int base = weapon ? weaponBase(item) : defenseBase(item);
        String stat = weapon ? "Weapon power" : "Defense";
        details.add(location + "   ·   Enhancement +" + rank);
        details.add(stat + "   " + scale(base, rank) + (nextRank == null ? "" : " → " + scale(base, rank + 1)));
        if (nextRank == null) details.add("Maximum enhancement");
        else details.addAll(requirements(nextRank.materials()));
        next.add(new Row(item.name + " +" + rank, item, nextRank == null ? 0 : nextRank.fee(),
                nextRank == null ? 0 : 1, details, ignored -> upgrade(item, rank)));
    }

    private void buy(Product product, int quantity) {
        MerchantData state = restock();
        if (quantity > stock(product, state)) {
            fail("This item is out of stock.");
            return;
        }
        var def = EquipmentDatabase.forItem(icon(product.type()));
        if (def != null && player.level < def.minLevel()) {
            fail("Requires character level " + def.minLevel() + ".");
            return;
        }
        if (!pay((long) product.price() * quantity, Map.of(), Map.of(product.type(), quantity))) return;
        if (product.maximum() > 0) {
            Batch previous = state.stock.get(product.type());
            state.stock.put(product.type(), new Batch(previous.quantity - quantity, previous.lastRestockDay));
        }
        if (travelingMerchant()) gp.travelers.purchased(merchant.npcId, product.type().name(), quantity);
        success("Purchased " + icon(product.type()).name + " ×" + quantity + ".");
    }

    private void sell(int slot, Entity expected, int quantity) {
        int price = salePrice(expected);
        long amount = (long) price * quantity;
        if (price <= 0 || (long) player.coin + amount > Integer.MAX_VALUE) {
            fail("That sale cannot be completed.");
            return;
        }
        var plan = InventoryTransaction.sale(player, slot, expected, quantity);
        if (plan == null) {
            fail("That stack is no longer in the bag.");
            return;
        }
        plan.apply(player);
        player.receiveCoins((int) amount);
        success("Sold " + expected.name + " ×" + quantity + ".");
    }

    private boolean pay(long fee, Map<ItemType, Integer> costs, Map<ItemType, Integer> outputs) {
        if (fee < 0 || fee > player.coin) return fail("Not enough coins.");
        for (var ingredient : costs.entrySet())
            if (InventoryTransaction.count(player, ingredient.getKey()) < ingredient.getValue())
                return fail("Not enough " + icon(ingredient.getKey()).name + ".");
        var plan = InventoryTransaction.plan(gp, player, costs, outputs);
        if (plan == null) return fail("Make room in your bag or check your materials.");
        plan.apply(player);
        player.coin -= (int) fee;
        return true;
    }

    private void upgrade(Entity item, int rank) {
        if (item.enhancementRank != rank || !owns(item)) {
            fail("Select the equipment again.");
            return;
        }
        Enhancement upgrade = enhancement(item);
        if (upgrade == null) {
            fail("This equipment cannot be enhanced further.");
            return;
        }
        if (!pay(upgrade.fee(), upgrade.materials(), Map.of())) return;
        item.enhancementRank++;
        player.getAttack();
        player.getDefense();
        success(item.name + " upgraded to +" + item.enhancementRank + ".");
    }

    private boolean owns(Entity item) {
        for (Entity slot : player.inventorySlots) if (slot == item) return true;
        for (int slot = Player.EQUIP_WEAPON; slot <= Player.EQUIP_HEADPIECE; slot++)
            if (player.equippedItem(slot) == item) return true;
        return false;
    }

    private void commission(Commission commission) {
        if (pay(commission.fee(), commission.recipe().ingredients(), Map.of(commission.recipe().output(), commission.recipe().count())))
            success("Crafted " + icon(commission.recipe().output()).name + ".");
    }

    private void learn(RecipeRegistry.Recipe recipe) {
        if (player.craftingProgress.knows(recipe.id())) {
            fail("You already know this recipe.");
            return;
        }
        int price = currentRecipePrice(recipe.id());
        if (price > 0 && pay(price, Map.of(), Map.of())) {
            player.craftingProgress.learned.add(recipe.id());
            if (travelingMerchant()) gp.travelers.purchased(merchant.npcId, "recipe:" + recipe.id(), 1);
            success("Learned the " + icon(recipe.output()).name + " recipe.");
        }
    }

    private boolean fail(String text) {
        message = debugFailure = text;
        return false;
    }

    private void success(String text) {
        message = text;
        gp.ui.addMessage(text);
        gp.playSE(1);
    }

    private void rent() {
        if (booking != null) {
            var room = building(booking.settlement, booking.building);
            if (room != null && chooseBed(room, booking.settlement, booking.furnishing, booking.bedside) != null) {
                fail("You already have a reserved bed.");
                return;
            }
            // An edited or removed bed cannot strand a paid entitlement.
            Bed replacement = chooseBed(work.room, work.settlement, null, null);
            if (replacement == null) {
                fail("No guest beds are available.");
                return;
            }
            book(replacement);
            success("Your booking moved. Face the marked bed and press F.");
            return;
        }
        Bed bed = chooseBed(work.room, work.settlement, null, null);
        if (bed == null) {
            fail("No guest beds are available.");
            return;
        }
        if (!pay(ROOM_PRICE, Map.of(), Map.of())) return;
        book(bed);
        success("Guest bed reserved. Face the marked bed and press F.");
    }

    private void book(Bed bed) {
        booking = new Booking(work.settlement, work.building, bed.furnishing.id(), bed.bedside);
    }

    private Bed chooseBed(VillageLayout.Building room, String settlement, String required, Cell requiredSide) {
        var layout = gp.buildings.residentLayout(room.bounds());
        var door = layout.structures().get(room.door());
        if (door == null || door.shape() != BuildElements.Shape.DOOR) return null;
        Cell outside = room.door().offset(room.facing().dx, room.facing().dy);
        while (room.bounds().contains(outside.col(), outside.row()))
            outside = outside.offset(room.facing().dx, room.facing().dy);
        var nav = VillageNavigation.forGuests(gp.generatedWorld, room.bounds().expand(2), layout, outside);
        int tile = gp.tileSize;
        for (Decoration bed : layout.decorations()) {
            Cell cell = new Cell((int) (bed.x() / tile), (int) (bed.y() / tile));
            if (!bed.element().startsWith("bed_") || required != null && !required.equals(bed.id())
                    || !room.bounds().contains(cell.col(), cell.row())
                    || gp.villageResidents.ownsBed(settlement, bed.id())) continue;
            Rectangle bedFoot = bedBounds(bed);
            if (gp.villageResidents.occupies(bedFoot) || gp.villageDefense.guardOccupies(bedFoot)) continue;
            for (int side = 0; side < 4; side++) {
                Cell bedside = cell.offset(building.BuildingLayout.DC[side], building.BuildingLayout.DR[side]);
                if (requiredSide != null && !requiredSide.equals(bedside)
                        || !layout.floors().containsKey(bedside) || !room.bounds().contains(bedside.col(), bedside.row())
                        || !nav.reachesCenter(bedside)) continue;
                Rectangle body = SlimeMotion.body(gp.localPlayer(), bedside.col() * tile, bedside.row() * tile);
                if (!SlimeMotion.clear(gp, body) || gp.villageResidents.occupies(body)
                        || gp.villageDefense.guardOccupies(body)) continue;
                return new Bed(bed, bedside);
            }
        }
        return null;
    }

    private static Rectangle bedBounds(Decoration bed) {
        return PropCatalog.get(bed.element()).bounds(bed.x(), bed.y(), bed.flipped(), bed.rotation()).getBounds();
    }

    public void drawBooking(java.awt.Graphics2D original, java.awt.Font font) {
        if (booking == null || open() || gp.quests.inDungeon()) return;
        var p = gp.localPlayer();
        if (p == null || p.isDead) return;
        var room = building(booking.settlement, booking.building);
        if (room == null || !room.bounds().contains(p.worldX / gp.tileSize, p.worldY / gp.tileSize)
                || gp.buildings.decoration(booking.furnishing) == null) return;
        int x = booking.bedside.col() * gp.tileSize + gp.tileSize / 2 - p.worldX + p.screenX;
        int y = booking.bedside.row() * gp.tileSize - p.worldY + p.screenY - 15;
        if (x < 0 || x >= gp.screenWidth || y < 0 || y >= gp.screenHeight) return;
        var g = (java.awt.Graphics2D) original.create();
        try {
            var target = gp.interactions.target();
            boolean facingBed = target != null && target.id().startsWith("guest-bed:");
            String text = facingBed ? "Rest [F]" : "Reserved bed";
            g.setFont(font.deriveFont(java.awt.Font.BOLD, 13f));
            int width = g.getFontMetrics().stringWidth(text);
            main.WindowStyle.draw(g, x - width / 2 - 8, y - 18, width + 16, 26);
            g.setColor(new java.awt.Color(238, 204, 137));
            g.drawString(text, x - width / 2, y);
        } finally {
            g.dispose();
        }
    }

    public void collectTargets(InteractionTargetResolver resolver) {
        if (booking == null || gp.isNetworked || gp.quests.inDungeon()) return;
        var p = resolver.player();
        var at = resolver.validator.tile(p);
        if (!at.equals(new Point(booking.bedside.col(), booking.bedside.row()))) return;
        Decoration bed = gp.buildings.decoration(booking.furnishing);
        if (bed != null && bed.element().startsWith("bed_"))
            resolver.offer(bed, "guest-bed:" + bed.id(), bedBounds(bed), 6, () -> beginSleep(p, bed));
    }

    private boolean safe(Player p) {
        return !p.isDead && p.HP > 0 && !p.attacking && !p.invincible && !gp.quests.inDungeon()
                && gp.currentTick - p.lastCombatTick >= 180
                && gp.villageDefense.nearbyThreat(p, 5) == null;
    }

    private void beginSleep(Player p, Decoration bed) {
        if (!safe(p)) {
            gp.ui.addMessage("It is too dangerous to sleep.");
            return;
        }
        if (!validBedside(p, bed)) {
            gp.ui.addMessage("This bed is blocked. Speak to an innkeeper about your booking.");
            return;
        }
        p.resetForInteraction();
        player = p;
        p.merchantOpen = true;
        p.shopChangedInputTick = gp.currentTick;
        fade = 1;
        gp.mouseH.leftPressed = gp.mouseH.leftClicked = false;
    }

    private boolean validBedside(Player p, Decoration bed) {
        if (booking == null || bed == null || !booking.furnishing.equals(bed.id())) return false;
        var room = building(booking.settlement, booking.building);
        if (room == null || room.role() != VillageLayout.Role.INN) return false;
        var chosen = chooseBed(room, booking.settlement, booking.furnishing, booking.bedside);
        var body = InteractionValidator.bounds(p);
        var validator = gp.interactions.validator;
        return chosen != null && SlimeMotion.clear(gp, body)
                && !gp.villageResidents.occupies(body) && !gp.villageDefense.guardOccupies(body)
                && validator.valid(p, bedBounds(bed), bed);
    }

    private void updateSleep() {
        if (fade == FADE_TICKS) {
            Decoration bed = gp.buildings.decoration(booking.furnishing);
            if (!safe(player) || !validBedside(player, bed)) {
                gp.ui.addMessage("Your rest was interrupted. Your booking is still active.");
            } else {
                gp.advanceToMorning(WAKE_HOUR);
                player.resetHPandMP();
                booking = null;
                success("Rested until morning.");
            }
        }
        if (++fade > FADE_TICKS * 2) close();
    }

    public String diagnostics(String settlement) {
        var text = new StringBuilder();
        int day = gp.lighting.cycle.day();
        for (var data : merchants.values()) {
            if (!settlement.equals(data.settlement)) continue;
            if (!text.isEmpty()) text.append("\n");
            String role = gp.villageResidents.roleOf(settlement, data.resident);
            text.append(data.id).append(" · ").append(data.settlement).append(" · ")
                    .append(merchant != null && data.resident.equals(merchant.npcId)
                            ? "serving " + merchant.name : gp.villageResidents.serviceStatus(settlement, data.resident));
            for (Product product : products(role)) {
                Batch batch = data.stock.get(product.type());
                if (batch != null) {
                    long next = product.restockDays() > 0
                            ? (long) batch.lastRestockDay + product.restockDays() : Long.MAX_VALUE;
                    text.append("\n").append(product.type()).append(" ").append(batch.quantity)
                            .append("/").append(product.maximum()).append(" · last ").append(batch.lastRestockDay)
                            .append(" · next ").append(next == Long.MAX_VALUE ? "never" : Long.toString(next))
                            .append(day >= next ? " (due)" : "");
                }
            }
        }
        if (booking != null && booking.settlement.equals(settlement))
            text.append("\nBooking ").append(booking.furnishing).append(" @ ").append(booking.bedside);
        var local = gp.localPlayer();
        if (local != null) {
            text.append("\nWeapon +").append(rank(local.currentWeapon))
                    .append(" · Shield +").append(rank(local.currentShield))
                    .append(" · Torso +").append(rank(local.equippedItem(Player.EQUIP_TORSO)));
            text.append("\nLearned ").append(local.craftingProgress.learned);
        }
        if (!debugFailure.isEmpty()) text.append("\nLast failure · ").append(debugFailure);
        return text.toString();
    }
}
