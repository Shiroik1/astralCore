package quest;

import main.MiniJson;
import object.ItemType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class BountyCatalog {
    enum Tier { NOVICE, ADVENTURER, VETERAN, LEGENDARY }
    enum Objective { KILL_ENEMY, GATHER_RESOURCE, DELIVER_ITEM, CRAFT_ITEM, DISCOVER_LOCATION,
        VISIT_LOCATION, DELIVERY, KILL_ELITE, DEFEAT_BOSS }

    record Template(String id, Tier tier, String issuer, String title, String description, Objective type,
                    String target, int min, int max, int coins, int xp, int weight, boolean repeatable,
                    String item, int itemCount, String recipe) {}

    private static final Map<?, ?> DATA = load();
    static final int OFFERS = number(DATA, "offers", 1, 12), ACTIVE = number(DATA, "activeLimit", 1, 20),
            TRACK = number(DATA, "trackLimit", 1, 5), HOUR = number(DATA, "refreshHour", 0, 23),
            ADVENTURER_LEVEL = number(DATA, "adventurerLevel", 1, 100),
            NOVICE_REQUIRED = number(DATA, "adventurerNovice", 1, 100),
            VETERAN_LEVEL = number(DATA, "veteranLevel", 1, 100),
            VETERAN_REQUIRED = number(DATA, "veteranTotal", 1, 100);
    static final List<Template> TEMPLATES = templates();

    private BountyCatalog() {}

    private static Map<?, ?> load() {
        try (var in = BountyCatalog.class.getResourceAsStream("/quest/bounties.json")) {
            if (in == null) throw new IllegalStateException("Missing bounty templates");
            return (Map<?, ?>) MiniJson.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bounty templates", e);
        }
    }

    private static List<Template> templates() {
        List<Template> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object value : (List<?>) DATA.get("templates")) {
            var row = (Map<?, ?>) value;
            String id = required(row, "id");
            if (!id.matches("[a-z0-9_]+") || !ids.add(id)) throw new IllegalArgumentException("Invalid bounty ID " + id);
            String item = (String) row.get("item"), recipe = (String) row.get("recipe");
            int min = number(row, "min", 1, 1000);
            result.add(new Template(id, Tier.valueOf(required(row, "tier")), required(row, "issuer"),
                    required(row, "title"), required(row, "description"), Objective.valueOf(required(row, "type")),
                    required(row, "target"), min, number(row, "max", min, 1000),
                    number(row, "coins", 0, 10000), number(row, "xp", 0, 10000),
                    number(row, "weight", 1, 1000), !Boolean.FALSE.equals(row.get("repeatable")),
                    item, item == null ? 0 : number(row, "itemCount", 1, 99), recipe));
        }
        return List.copyOf(result);
    }

    static ItemType item(String name) {
        if (name == null) return null;
        try { return ItemType.valueOf(name); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    private static String required(Map<?, ?> row, String key) {
        if (row.get(key) instanceof String s && !s.isBlank()) return s;
        throw new IllegalArgumentException("Missing bounty field " + key);
    }

    private static int number(Map<?, ?> row, String key, int lo, int hi) {
        if (row.get(key) instanceof Number n && n.doubleValue() == n.intValue()
                && n.intValue() >= lo && n.intValue() <= hi) return n.intValue();
        throw new IllegalArgumentException("Invalid bounty value " + key);
    }
}
