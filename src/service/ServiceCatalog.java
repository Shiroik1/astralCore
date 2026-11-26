package service;

import crafting.RecipeRegistry;
import entity.Entity;
import main.MiniJson;
import object.EquipmentDatabase;
import object.ItemRegistry;
import object.ItemType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Static village economy data. Sale eligibility is an explicit allowlist. */
public final class ServiceCatalog {
    public record Product(ItemType type, int price, int maximum, int restockDays) {}
    public record Commission(RecipeRegistry.Recipe recipe, int fee) {}
    public record Enhancement(int fee, Map<ItemType, Integer> materials) {}

    private static final Map<?, ?> DATA = load();
    public static final int ROOM_PRICE = positive(DATA.get("roomPrice"));
    public static final int WAKE_HOUR = bounded(DATA.get("wakeHour"), 0, 23);
    private static final int SALE_PERCENT = bounded(DATA.get("salePercent"), 1, 99);
    private static final int BONUS = bounded(DATA.get("enhancementPercent"), 1, 100);
    private static final List<?> FEES = (List<?>) DATA.get("enhancementCoins");
    public static final int MAX_RANK = FEES.size();
    private static final Map<String, List<Enhancement>> FAMILIES = enhancementFamilies();
    private static final Map<ItemType, Integer> SALE_VALUES = amounts(map(DATA, "acceptedSales"));
    private static final Map<String, Integer> RECIPE_PRICES = recipePrices();
    private static final Map<String, List<Product>> PRODUCTS = products();
    public static final List<Commission> COMMISSIONS = commissions();

    private ServiceCatalog() {}

    public static List<Product> products(String role) { return PRODUCTS.getOrDefault(role, List.of()); }
    public static int recipePrice(String id) { return RECIPE_PRICES.getOrDefault(id, 0); }

    public static int salePrice(Entity item) {
        ItemType type = ItemRegistry.typeFor(item);
        if (type == null || item.isPlaceholder || item.enhancementRank != 0) return 0;
        return (int) (SALE_VALUES.getOrDefault(type, 0) * (long) SALE_PERCENT / 100);
    }

    public static int scale(int base, int rank) {
        return (int) Math.round(base * (1 + BONUS / 100.0 * Math.clamp(rank, 0, MAX_RANK)));
    }

    public static int rank(Entity item) { return item == null ? 0 : item.enhancementRank; }

    public static void restoreRank(Entity item, int rank) {
        if (item != null) item.enhancementRank = Math.clamp(rank, 0, MAX_RANK);
    }

    public static int defenseBase(Entity item) {
        var definition = EquipmentDatabase.forItem(item);
        return item.defenseValue > 0 ? item.defenseValue : definition == null ? 0 : definition.armor();
    }

    public static int weaponBase(Entity item) {
        if (item instanceof object.OBJ_rewardweapon reward) {
            if (item.type == Entity.type_staff) return reward.kind.isHell() ? 12 : 7;
            if (reward.kind.isDaggers()) return reward.kind.isHell() ? 13 : 9;
        }
        return item.attackValue;
    }

    public static double enhancedPower(Entity item, int base) {
        return base * (1 + BONUS / 100.0 * Math.clamp(item.enhancementRank, 0, MAX_RANK));
    }

    public static boolean weapon(Entity item) {
        return item != null && (item.type == Entity.type_sword || item.type == Entity.type_bow
                || item.type == Entity.type_staff);
    }

    public static Enhancement enhancement(Entity item) {
        if (item == null || item.isPlaceholder || item.stackable || item.enhancementRank >= MAX_RANK
                || (!weapon(item) && defenseBase(item) <= 0)
                || (weapon(item) && item.attackValue <= 0) || ItemRegistry.typeFor(item) == null) return null;
        ItemType type = ItemRegistry.typeFor(item);
        String family = item.type == Entity.type_staff ? "staff"
                : item.type == Entity.type_bow || type == ItemType.WOODEN_SWORD || type == ItemType.SHIELD_WOOD
                ? "wood" : item instanceof object.OBJ_apparel apparel
                && apparel.berserkerGear == null && apparel.paladinGear == null
                && type != ItemType.WARRIOR_ARMOR ? "cloth" : "metal";
        return FAMILIES.get(family).get(item.enhancementRank);
    }

    public static boolean enhanceable(Entity item) {
        return item != null && (item.enhancementRank > 0 || enhancement(item) != null);
    }

    private static Map<?, ?> load() {
        try (var stream = ServiceCatalog.class.getResourceAsStream("/village/services.json")) {
            if (stream == null) throw new IllegalStateException("Missing village services configuration");
            return (Map<?, ?>) MiniJson.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read village services configuration", e);
        }
    }

    private static Map<?, ?> map(Map<?, ?> root, String key) { return (Map<?, ?>) root.get(key); }
    private static int positive(Object value) { return bounded(value, 1, Integer.MAX_VALUE); }

    private static int bounded(Object value, int min, int max) {
        if (!(value instanceof Number n) || n.longValue() < min || n.longValue() > max
                || n.doubleValue() != n.longValue()) throw new IllegalArgumentException("Invalid village service value " + value);
        return n.intValue();
    }

    private static Map<ItemType, Integer> amounts(Map<?, ?> row) {
        var amounts = new LinkedHashMap<ItemType, Integer>();
        row.forEach((key, value) -> amounts.put(ItemType.valueOf((String) key), positive(value)));
        return Collections.unmodifiableMap(amounts);
    }

    private static Map<String, List<Enhancement>> enhancementFamilies() {
        var result = new HashMap<String, List<Enhancement>>();
        for (String family : List.of("wood", "metal", "cloth", "staff")) {
            var rows = (List<?>) map(DATA, "enhancementMaterials").get(family);
            if (rows.size() != MAX_RANK) throw new IllegalArgumentException("Missing enhancement ranks for " + family);
            var enhancements = new ArrayList<Enhancement>();
            for (int rank = 0; rank < MAX_RANK; rank++)
                enhancements.add(new Enhancement(positive(FEES.get(rank)), amounts((Map<?, ?>) rows.get(rank))));
            result.put(family, List.copyOf(enhancements));
        }
        return Map.copyOf(result);
    }

    private static Map<String, List<Product>> products() {
        var products = new HashMap<String, List<Product>>();
        map(DATA, "products").forEach((role, items) -> {
            var list = new ArrayList<Product>();
            ((Map<?, ?>) items).forEach((type, values) -> {
                var row = (List<?>) values;
                int max = bounded(row.get(1), 0, 10000);
                list.add(new Product(ItemType.valueOf((String) type), positive(row.get(0)), max, bounded(row.get(2), 0, Integer.MAX_VALUE)));
            });
            products.put((String) role, List.copyOf(list));
        });
        return Map.copyOf(products);
    }

    private static Map<String, Integer> recipePrices() {
        var prices = new LinkedHashMap<String, Integer>();
        map(DATA, "recipePrices").forEach((key, value) -> {
            String id = (String) key;
            if (RecipeRegistry.RECIPES.stream().noneMatch(recipe -> recipe.id().equals(id)))
                throw new IllegalArgumentException("Unknown village recipe " + id);
            prices.put(id, positive(value));
        });
        return Map.copyOf(prices);
    }

    private static List<Commission> commissions() {
        var commissions = new ArrayList<Commission>();
        map(DATA, "commissions").forEach((id, value) -> {
            var row = (Map<?, ?>) value;
            var recipe = new RecipeRegistry.Recipe((String) id, 1, "blacksmith",
                    amounts(map(row, "materials")), ItemType.valueOf((String) row.get("output")), 1, 0, 0);
            commissions.add(new Commission(recipe, positive(row.get("fee"))));
        });
        return List.copyOf(commissions);
    }
}
