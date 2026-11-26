package world.travel;

import crafting.RecipeRegistry;
import dialogue.DialogueGraph;
import main.MiniJson;
import object.ItemType;
import service.ServiceCatalog.Product;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class TravelerProfiles {
    record Stock(ItemType item, int price, int min, int max, int weight) {}

    record VisitDays(int min, int max) {
        int pick(SplittableRandom random) { return random.nextInt(min,max+1); }
    }
    record Profile(String id, String name, String occupation, String appearance, String personality,
                   String schedule, String dialogue, boolean unique, int villageWeight, int forestWeight,
                   int pondWeight, int restock, int slots, boolean sells, List<Stock> stock, Map<String,Integer> recipes,
                   double chance, int minimumGap, int maximumAbsence, VisitDays rareVisit) {
        List<Product> products(long seed, int period) {
            var random = new SplittableRandom(seed ^ id.hashCode() ^ period * 0x9e3779b97f4a7c15L);
            var shown = new ArrayList<Stock>();
            var pool = new ArrayList<Stock>();
            for (var s : stock) (s.weight == 0 ? shown : pool).add(s);
            while (shown.size() < slots && !pool.isEmpty()) {
                int pick = random.nextInt(pool.stream().mapToInt(Stock::weight).sum());
                for (var choices = pool.iterator(); choices.hasNext();) {
                    var entry = choices.next();
                    pick -= entry.weight;
                    if (pick < 0) {
                        shown.add(entry);
                        choices.remove();
                        break;
                    }
                }
            }
            return shown.stream().map(s -> new Product(s.item, s.price,
                    random.nextInt(s.min, s.max + 1), restock)).toList();
        }
    }

    static final TravelerProfiles DATA = new TravelerProfiles();
    final int minimum, maximum, visitors, speed;
    final VisitDays villageVisit, campVisit;
    final List<Profile> profiles;
    private final DialogueGraph dialogue;

    private TravelerProfiles() {
        try (var in = TravelerProfiles.class.getResourceAsStream("/village/travelers.json")) {
            if (in == null) throw new IOException("Missing traveler definitions");
            var root = (Map<?, ?>) MiniJson.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            minimum = number(root, "minimumGenerics", 0, 6);
            maximum = number(root, "maximumGenerics", minimum, 6);
            visitors = number(root, "visitorLimit", 1, 3);
            speed = number(root, "speed", 1, 4);
            villageVisit = duration(root,"villageVisitDays");
            campVisit = duration(root,"campVisitDays");
            int defaultGap = number(root, "rareGap", 1, 60);
            int defaultAbsence = number(root, "rareMaximumAbsence", defaultGap, 120);
            double defaultChance = chance(root.get("rareChance"));
            VisitDays defaultVisit = duration(root,"rareVisitDays");
            dialogue = DialogueGraph.load("/dialogue/travelers.json").orElseThrow();
            var all = new ArrayList<Profile>();
            var ids = new HashSet<String>();
            for (var value : (List<?>) root.get("travelers")) {
                var row = (Map<?, ?>) value;
                String id = (String) row.get("id"), text = (String) row.get("dialogue");
                if (id == null || !id.matches("[a-z0-9_]+") || !ids.add(id) || dialogue.node(text) == null)
                    throw new IllegalArgumentException("Invalid traveler " + id);
                var goods = new ArrayList<Stock>();
                var types = EnumSet.noneOf(ItemType.class);
                if (row.get("stock") instanceof List<?> rows)
                    for (var raw : rows) {
                        var fields = (List<?>) raw;
                        ItemType item = ItemType.valueOf((String) fields.getFirst());
                        int price = n(fields.get(1), 1, 10000);
                        int min = n(fields.get(2), 1, 99);
                        if (!types.add(item)) throw new IllegalArgumentException("Duplicate traveler product");
                        goods.add(new Stock(item, price, min, n(fields.get(3), min, 99), n(fields.get(4), 0, 1000)));
                    }
                var recipes = new LinkedHashMap<String,Integer>();
                if (row.get("recipes") instanceof Map<?,?> entries)
                    entries.forEach((key, price) -> {
                        String recipe = (String) key;
                        if (RecipeRegistry.RECIPES.stream().noneMatch(r -> r.id().equals(recipe)))
                            throw new IllegalArgumentException("Unknown traveler recipe " + recipe);
                        recipes.put(recipe, n(price, 1, 10000));
                    });
                int gap = row.containsKey("rareGap") ? number(row,"rareGap",1,60) : defaultGap;
                int absence = row.containsKey("rareMaximumAbsence") ? number(row,"rareMaximumAbsence",gap,120)
                        : Math.max(gap,defaultAbsence);
                double chance = row.containsKey("rareChance") ? chance(row.get("rareChance")) : defaultChance;
                var duration = row.containsKey("rareVisitDays") ? duration(row,"rareVisitDays") : defaultVisit;
                all.add(new Profile(id, (String) row.get("name"), (String) row.get("occupation"),
                        (String) row.get("appearance"), (String) row.get("personality"), (String) row.get("schedule"),
                        text, Boolean.TRUE.equals(row.get("unique")), number(row,"villageWeight",0,99),
                        number(row,"forestWeight",0,99), number(row,"pondWeight",0,99),
                        row.get("stock") == null ? 0 : number(row,"restock",0,60),
                        row.get("stock") == null ? 0 : number(row,"slots",1,12), Boolean.TRUE.equals(row.get("sells")),
                        List.copyOf(goods), Collections.unmodifiableMap(recipes), chance, gap, absence, duration));
            }
            profiles = List.copyOf(all);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read traveler profiles", e);
        }
    }

    boolean hasDialogue(String id) { return dialogue.node(id)!=null; }

    String text(String id) { return hasDialogue(id) ? dialogue.node(id).text() : ""; }

    private static VisitDays duration(Map<?,?> row,String key) {
        var range = (List<?>) row.get(key);
        int min = n(range.getFirst(),1,30);
        return new VisitDays(min,n(range.get(1),min,30));
    }

    private static double chance(Object value) {
        if (value instanceof Number n && n.doubleValue() >= 0 && n.doubleValue() <= 1) return n.doubleValue();
        throw new IllegalArgumentException("Invalid rare traveler chance");
    }

    private static int number(Map<?, ?> map, String key, int min, int max) { return n(map.get(key), min, max); }
    private static int n(Object value, int min, int max) {
        if (value instanceof Number x && x.doubleValue() == x.intValue() && x.intValue() >= min && x.intValue() <= max)
            return x.intValue();
        throw new IllegalArgumentException("Invalid traveler number " + value);
    }
}
