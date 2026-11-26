package crafting;

import entity.*;

import main.*;

import net.InputState;

import object.*;

import world.*;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;

/** Offline overworld prototype, matching the existing building subsystem's authority boundary. */
public final class CraftingManager {
    private final Gamepanel gp;
    public final CraftingUI ui;
    public boolean open;
    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final world.spatial.SpatialIndex<Node> nodeIndex;
    private final Map<Long, Node> tallGrassNodes = new HashMap<>();
    private final world.spatial.SpatialIndex<Station> stationIndex;
    private final Map<String, BufferedImage> stationArt = new HashMap<>();
    private final List<Station> stations =
            new ArrayList<>() {
                /** Evaluates the add condition for . */
                @Override
                public boolean add(Station value) {
                    boolean added = super.add(value);
                    stationIndex.add(value, value.bounds().rectangle());
                    return added;
                }

                /** Evaluates the remove condition for . */
                @Override
                public boolean remove(Object value) {
                    boolean removed = super.remove(value);
                    if (removed && value instanceof Station station) stationIndex.remove(station);
                    return removed;
                }

                /** Performs the clear operation for . */
                @Override
                public void clear() {
                    super.clear();
                    stationIndex.clear();
                }
            };
    private final Map<String, Integer> savedHits = new LinkedHashMap<>();
    private long seed = Long.MIN_VALUE;
    private boolean initialized;
    private int cooldown;
    private final Map<ItemType, Integer> bountyCapacity = new EnumMap<>(ItemType.class);
    private long bountyCapacityTick = Long.MIN_VALUE;
    private art.ObjectArt.Sprite looseStoneSprite;
    private String placing;
    public String feedback = "E: inventory/crafting · F: gather/use station · G: recover station";

    /**
     * Creates a CraftingManager instance and initializes the state required by its collaborators.
     */
    public CraftingManager(Gamepanel gp) {
        this.gp = gp;
        nodeIndex = new world.spatial.SpatialIndex<>(gp.tileSize);
        stationIndex = new world.spatial.SpatialIndex<>(gp.tileSize * 2);
        ui = new CraftingUI(this, gp);
    }

    /** Cancels the placement for CraftingManager. */
    public void cancelPlacement() {
        placing = null;
    }

    /** Evaluates the placing object condition for CraftingManager. */
    public boolean placingObject() {
        return placing != null;
    }

    /** Resolves the grass key result used by CraftingManager. */
    private static long grassKey(int col, int row) {
        return ((long) col << 32) | (row & 0xffffffffL);
    }

    /** Collects the targets for CraftingManager. */
    public void collectTargets(interaction.InteractionTargetResolver resolver) {
        if (!available()) return;
        ensureWorld();
        Player p = resolver.player();
        for (Node node : nodeIndex.query(resolver.validator.frontBounds(p)))
            if (nodes.get(node.id) == node && canHarvest(p, node))
                resolver.offer(
                        node,
                        node.id,
                        node.footprint(),
                        node.kind.equals("twig") || node.kind.equals("stone") ? 4 : 1,
                        () -> gather(p, node));
        for (Station station : stationIndex.query(resolver.validator.frontBounds(p)))
            resolver.offer(
                    station,
                    "station:" + station.id,
                    station.bounds().rectangle(),
                    3,
                    () -> {
                        open = true;
                        feedback = "Nearby " + station.type + " ready.";
                    });
    }

    /** Resolves the required tool result used by CraftingManager. */
    private String requiredTool(Node node) {
        return switch (node.kind) {
            case "tree" -> "axe";
            case "rock", "iron" -> "pickaxe";
            case "grass" -> "cut";
            default -> "";
        };
    }

    /** Evaluates the usable target condition for CraftingManager. */
    public boolean usableTarget(Object token) {
        return !(token instanceof Node node) || canHarvest(gp.localPlayer(), node);
    }

    /** Reports whether this component can harvest for CraftingManager. */
    private boolean canHarvest(Player p, Node node) {
        if (node.exhausted() || node.source != null && !gp.worldObjects.contains(node.source))
            return false;
        if (node.kind.equals("grass")
                && !gp.grass.isHarvestable(
                        Math.floorDiv(node.x, gp.tileSize), Math.floorDiv(node.y, gp.tileSize)))
            return false;
        String required = requiredTool(node);
        if (required.isEmpty()) return true;
        RecipeRegistry.Item tool = p.currentWeapon instanceof OBJ_crafted c ? c.definition : null;
        String category =
                tool != null
                        ? tool.tool()
                        : p.currentWeapon == null || p.currentWeapon.isPlaceholder
                                ? ""
                                : p.currentWeapon.type == Entity.type_axe
                                        ? "axe"
                                        : p.currentWeapon.type == Entity.type_sword ? "cut" : "";
        return category.equals(required) || required.equals("cut") && category.equals("axe");
    }

    /** Evaluates the available condition for CraftingManager. */
    public boolean available() {
        Player p = gp.localPlayer();
        return !gp.isNetworked
                && p != null
                && !p.inWell
                && !p.isDead
                && !p.inDialogue
                && !world.InnInterior.contains(gp, p);
    }

    /** Performs the message operation for CraftingManager. */
    public void message(String text) {
        feedback = text;
        gp.ui.addMessage(text);
    }

    /** Evaluates the key condition for CraftingManager. */
    public boolean key(int code) {
        if (placing != null && code == KeyEvent.VK_ESCAPE) {
            placing = null;
            return true;
        }
        if (code == KeyEvent.VK_K) {
            if (available()) {
                open = !open;
                placing = null;
                gp.inventoryOpen = false;
                gp.buildings.stop();
            } else message("Crafting currently requires the single-player overworld.");
            return true;
        }
        if (!open) return false;
        switch (code) {
            case KeyEvent.VK_ESCAPE -> open = false;
            case KeyEvent.VK_UP, KeyEvent.VK_W -> ui.select(-1);
            case KeyEvent.VK_DOWN, KeyEvent.VK_S -> ui.select(1);
            case KeyEvent.VK_ENTER ->
                    craft(
                            ui.recipe(),
                            gp.localPlayer().craftingProgress.level >= 9 ? ui.quantity : 1);
            case KeyEvent.VK_P -> beginPlace(ui.recipe().output());
            case KeyEvent.VK_EQUALS, KeyEvent.VK_ADD -> {
                if (gp.localPlayer().craftingProgress.level >= 9)
                    ui.quantity = Math.min(99, ui.quantity + 1);
            }
            case KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT ->
                    ui.quantity = Math.max(1, ui.quantity - 1);
            default -> {}
        }
        return true;
    }

    /** Advances this component for one simulation tick. */
    public void update() {
        Player resting = gp.localPlayer();
        if (resting != null && gp.currentTick % 30 == 0 && cooldown == 0)
            resting.progression.energy =
                    Math.min(resting.progression.maxEnergy(), resting.progression.energy + 2);
        if (cooldown > 0) cooldown--;
        if (!available()) {
            open = false;
            placing = null;
            return;
        }
        ensureWorld();
    }

    public boolean requiresRecipeKnowledge(RecipeRegistry.Recipe recipe) {
        return gp.villageResidents.hasStaffedBlacksmith() && service.ServiceCatalog.recipePrice(recipe.id()) > 0;
    }

    /** Resolves the craft error result used by CraftingManager. */
    public String craftError(RecipeRegistry.Recipe r, int quantity) {
        Player p = gp.localPlayer();
        if (!available()) return "Craft in the single-player overworld.";
        if (quantity < 1 || quantity > 99 || quantity > 1 && p.craftingProgress.level < 9)
            return "Batch crafting unlocks at Level 9.";
        if (requiresRecipeKnowledge(r) && !p.craftingProgress.knows(r.id()))
            return "Learn this recipe from a village blacksmith.";
        if (p.craftingProgress.level < r.level())
            return "Requires Crafting Level " + r.level() + ".";
        String profession = professionError(p, r);
        if (profession != null) return profession;
        if (!stationAvailable(r.station(), p))
            return "Move within two tiles of a " + r.station() + ".";
        Map<ItemType, Integer> costs = costs(r, quantity);
        for (var cost : costs.entrySet())
            if (InventoryTransaction.count(p, cost.getKey()) < cost.getValue())
                return "Not enough " + RecipeRegistry.item(cost.getKey()).name() + ".";
        if (InventoryTransaction.plan(gp, p, costs, Map.of(r.output(), r.count() * quantity))
                == null) return "Inventory full: make room for the output.";
        return null;
    }

    /** Resolves the costs result used by CraftingManager. */
    public Map<ItemType, Integer> costs(RecipeRegistry.Recipe r, int n) {
        Map<ItemType, Integer> costs = new LinkedHashMap<>();
        int saving = progression.LifeSkills.perks(gp.localPlayer(), 0) * 4;
        r.ingredients()
                .forEach((id, q) -> {
                    int amount = Math.multiplyExact(q, n);
                    costs.put(id, Math.max(1, amount - amount * saving / 100));
                });
        return costs;
    }

    /** Resolves the profession error result used by CraftingManager. */
    public boolean bountyRecipeAvailable(RecipeRegistry.Recipe recipe, Player p, int outputRequired) {
        if (professionError(p, recipe) != null) return false;
        if (!recipe.station().equals("hand") && stations.stream().noneMatch(station -> station.type.equals(recipe.station())))
            return false;
        int batches = Math.ceilDiv(outputRequired, recipe.count());
        return costs(recipe, batches).entrySet().stream().allMatch(ingredient -> {
            int missing = ingredient.getValue() - InventoryTransaction.count(p, ingredient.getKey());
            return missing <= 0 || hasBountyResource(ingredient.getKey(), missing);
        });
    }

    public boolean hasBountyResource(ItemType type, int quantity) {
        if (gp.generatedWorld == null || type == null) return false;
        if (bountyCapacityTick != gp.currentTick) {
            bountyCapacity.clear();
            bountyCapacityTick = gp.currentTick;
        }
        Integer known = bountyCapacity.get(type);
        if (known != null) return known >= quantity;
        int capacity = bountyResourceCapacity(type);
        bountyCapacity.put(type, capacity);
        return capacity >= quantity;
    }

    private int bountyResourceCapacity(ItemType type) {
        String kind = switch (type) {
            case LOG -> "tree";
            case STONE -> "stone";
            case FIBER -> "grass";
            case TWIG -> "twig";
            case IRON_ORE -> "iron";
            default -> "";
        };
        if (kind.isEmpty()) return 0;
        var world = gp.generatedWorld;
        int count = 0;
        if (kind.equals("grass")) {
            if (!ownsHarvestTool("cut")) return 0;
            for (int row = 0; row < gp.maxWorldRow; row++)
                for (int col = 0; col < gp.maxWorldCol; col++)
                    if (gp.grass.isHarvestable(col, row) && world.heights().reachable(col, row)
                            && savedHits.getOrDefault("tallgrass:" + col + ":" + row, 1) > 0
                            && (count += 3) >= 1000) return count;
            return count;
        }
        if (kind.equals("tree")) return ownsHarvestTool("axe") ? bountyTrees(1000) : 0;
        if (kind.equals("iron") && !ownsHarvestTool("pickaxe")) return 0;
        boolean pickaxe = kind.equals("stone") && ownsHarvestTool("pickaxe");
        for (var resource : world.resources())
            if (resource.kind().equals(kind) && availableBountyResource(resource.col(), resource.row(),
                    "generated:" + resource.col() + ":" + resource.row())
                    && (count += kind.equals("iron") ? 3 : 1) >= 1000) return count;
        for (var prop : world.objects()) {
            var object = prop.type();
            int yield = switch (kind) {
                case "stone" -> switch (object) {
                    case ROCK_SMALL, ROCK_SMALL_MOSS -> 1;
                    case ROCK_LARGE, ROCK_LARGE_MOSS -> pickaxe ? 4 : 0;
                    default -> 0;
                };
                case "twig" -> object == WorldObjectType.TWIG ? 1 : 0;
                default -> 0;
            };
            if (yield > 0 && availableBountyResource(prop.col(), prop.row(),
                    "scenery:" + object + ":" + prop.col() + ":" + prop.row())
                    && (count += yield) >= 1000) return count;
        }
        return count;
    }

    public boolean canGatherBountyLogsLater(int quantity) {
        Player p = gp.localPlayer();
        return p != null && (InventoryTransaction.count(p, ItemType.TWIG) + (hasBountyResource(ItemType.TWIG, 3) ? 3 : 0) >= 3)
                && (InventoryTransaction.count(p, ItemType.STONE) + (hasBountyResource(ItemType.STONE, 2) ? 2 : 0) >= 2)
                && bountyTrees(quantity) >= quantity;
    }

    private int bountyTrees(int quantity) {
        int count = 0;
        for (var prop : gp.generatedWorld.objects())
            if (prop.type().swaysInWind() && availableBountyResource(prop.col(), prop.row(),
                    "scenery:" + prop.type() + ":" + prop.col() + ":" + prop.row())
                    && (count += 4) >= quantity) return count;
        return count;
    }

    private boolean availableBountyResource(int col, int row, String id) {
        if (gp.buildings.coversGround(col, row) || savedHits.getOrDefault(id, 1) <= 0) return false;
        var heights = gp.generatedWorld.heights();
        if (heights.reachable(col, row)) return true;
        return heights.playable(col, row)
                && (heights.reachable(col - 1, row) || heights.reachable(col + 1, row)
                    || heights.reachable(col, row - 1) || heights.reachable(col, row + 1));
    }

    private boolean ownsHarvestTool(String tool) {
        Player p = gp.localPlayer();
        if (isHarvestTool(p.currentWeapon, tool)) return true;
        return Arrays.stream(p.inventorySlots).anyMatch(item -> isHarvestTool(item, tool));
    }

    private static boolean isHarvestTool(Entity item, String tool) {
        if (item == null || item.isPlaceholder) return false;
        String category = item instanceof OBJ_crafted crafted ? crafted.definition.tool()
                : item.type == Entity.type_axe ? "axe" : item.type == Entity.type_sword ? "cut" : "";
        return tool.equals(category) || tool.equals("cut") && category.equals("axe");
    }

    private String professionError(Player p, RecipeRegistry.Recipe r) {
        if (r.output() == ItemType.HEARTY_MEAL && progression.LifeSkills.level(p, 3) < 5)
            return "Requires Cooking Level 5.";
        if (r.output() == ItemType.HERBAL_DRINK && progression.LifeSkills.level(p, 3) < 7)
            return "Requires Cooking Level 7.";
        if (r.station().equals("forge")) {
            int needed = r.output() == ItemType.IRON_INGOT ? 3 : 5;
            if (progression.LifeSkills.level(p, 1) < needed)
                return "Requires Mining Level " + needed + ".";
        }
        return null;
    }

    /** Evaluates the craft condition for CraftingManager. */
    public boolean craft(RecipeRegistry.Recipe r, int quantity) {
        String error = craftError(r, quantity);
        if (error != null) {
            message(error);
            return false;
        }
        Player p = gp.localPlayer();
        if (!InventoryTransaction.commit(
                gp, p, costs(r, quantity), Map.of(r.output(), r.count() * quantity))) return false;
        p.progression.journal.event("craft:" + r.output(), r.count() * quantity);
        gp.quests.bounties.crafted(p, r.id(), r.count() * quantity);
        boolean cooking = progression.LifeSkills.food(r.output()),
                mining = r.station().equals("forge");
        int level = p.craftingProgress.level, gained;
        if (cooking || mining) {
            int skill = cooking ? 2 : 0;
            gained =
                    Math.max(
                                    1,
                                    r.xp()
                                            / (1
                                                    + progression.Progression.skillLevel(
                                                                    p.progression.lifeXP[skill])
                                                            / 8))
                            * quantity;
            p.progression.life(skill, gained);
        } else gained = p.craftingProgress.award(r, quantity);
        message(
                "Crafted "
                        + r.count() * quantity
                        + " "
                        + RecipeRegistry.item(r.output()).name()
                        + " · +"
                        + gained
                        + (cooking ? " Cooking XP" : mining ? " Mining XP" : " Crafting XP"));
        if (p.craftingProgress.level > level)
            message("Crafting Level " + p.craftingProgress.level + "! New recipes unlocked.");
        return true;
    }

    /** Evaluates the station available condition for CraftingManager. */
    public boolean stationAvailable(String type, Player p) {
        return type.equals("hand")
                || stationIndex
                        .query(
                                new Rectangle(
                                        p.worldX - gp.tileSize * 3,
                                        p.worldY - gp.tileSize * 3,
                                        gp.tileSize * 6,
                                        gp.tileSize * 6))
                        .stream()
                        .anyMatch(s ->
                                s.type.equals(type) && stationDistance(s, p) <= gp.tileSize * 2.5);
    }

    /** Begins the place for CraftingManager. */
    public void beginPlace(ItemType item) {
        var def = RecipeRegistry.item(item);
        if (def == null || def.place().isEmpty()) {
            message("Select a placeable recipe first.");
            return;
        }
        if (InventoryTransaction.count(gp.localPlayer(), item) < 1) {
            message("Craft or retrieve this item first.");
            return;
        }
        open = false;
        if (Set.of("floor", "wall", "door", "bed_blue", "palisade", "palisade_gate")
                .contains(def.place())) {
            gp.buildings.start(def.place());
            return;
        }
        placing = def.id();
        message("LMB: place " + def.name() + " within reach · Escape: cancel");
    }

    /** Evaluates the handle input condition for CraftingManager. */
    public boolean handleInput(Player p, InputState in) {
        if (!available()) return false;
        ensureWorld();
        if (open) {
            in.suppressGameplay();
            return true;
        }
        if (placing != null) {
            if (in.escapePressed) {
                placing = null;
                in.escapePressed = false;
            } else if (in.leftClicked) {
                placeStation(p, in.aimWorldX, in.aimWorldY);
            }
            in.suppressGameplay();
            return true;
        }
        if (in.ePressed && gp.interactions.interact()) {
            in.ePressed = false;
            in.leftClicked = false;
            return true;
        }
        if (in.leftClicked && !gp.buildings.active && !gp.inventoryOpen) {
            var target = gp.interactions.target();
            if (target != null && target.token() instanceof Node node && canHarvest(p, node)) {
                gp.interactions.interact();
                in.leftClicked = false;
                in.leftHeld = false;
                return true;
            }
        }
        return false;
    }

    /**
     * Applies a valid directional tool hit, consumes gathering energy and emits loot when the
     * resource is depleted.
     */
    private void gather(Player p, Node n) {
        if (cooldown > 0 || !canHarvest(p, n) || !gp.interactions.accepts(p, n.footprint(), n))
            return;
        RecipeRegistry.Item tool = p.currentWeapon instanceof OBJ_crafted c ? c.definition : null;
        String required = requiredTool(n);
        String category =
                tool != null
                        ? tool.tool()
                        : p.currentWeapon == null || p.currentWeapon.isPlaceholder
                                ? ""
                                : p.currentWeapon.type == Entity.type_axe
                                        ? "axe"
                                        : p.currentWeapon.type == Entity.type_sword ? "cut" : "";
        if (!required.isEmpty()
                && !(category.equals(required)
                        || required.equals("cut") && category.equals("axe"))) {
            message(
                    "Requires "
                            + (required.equals("cut") ? "a cutting weapon or axe" : required)
                            + ".");
            cooldown = 15;
            return;
        }
        int profession = n.kind.equals("rock") || n.kind.equals("iron") ? 1 : 2,
                perk = progression.LifeSkills.perks(p, profession);
        if (!required.isEmpty() && !p.progression.spendEnergy(perk >= 1 ? 1 : 2)) {
            message("Rest briefly to recover Gathering Energy.");
            cooldown = 15;
            return;
        }
        int power = required.isEmpty() ? n.hits : tool == null ? 1 : tool.gather();
        if (!required.isEmpty() && perk >= 5) power++;
        if (n.hits <= power) {
            ItemType drop =
                    switch (n.kind) {
                        case "tree" -> ItemType.LOG;
                        case "rock", "stone" -> ItemType.STONE;
                        case "grass" -> ItemType.FIBER;
                        case "iron" -> ItemType.IRON_ORE;
                        default -> ItemType.TWIG;
                    };
            int amount =
                    switch (n.kind) {
                        case "tree" -> 4;
                        case "rock" -> 4;
                        case "grass" -> 3;
                        case "iron" -> 3;
                        default -> 1;
                    };
            if (!required.isEmpty()) {
                amount += perk / 2;
                if (n.kind.equals("grass") && progression.LifeSkills.level(p, 2) >= 3) amount++;
                if (n.kind.equals("tree") && perk >= 1) amount++;
            }
            Rectangle footprint = n.footprint();
            if (required.isEmpty()) {
                if (!InventoryTransaction.commit(gp, p, Map.of(), Map.of(drop, amount))) {
                    message("Inventory full. Resource remains here.");
                    return;
                }
                message("Collected " + amount + " " + RecipeRegistry.item(drop).name());
                gp.spawnFloatingText(
                        footprint.x + footprint.width / 2,
                        footprint.y,
                        "+" + amount + " " + RecipeRegistry.item(drop).name(),
                        new Color(220, 231, 185));
            }
            gp.quests.bounties.gathered(p, drop, amount);
            p.progression.life(
                    n.kind.equals("rock") || n.kind.equals("iron") ? 0 : 1,
                    required.isEmpty() ? 1 : 8);
            n.hits = 0;
            if (n.source != null) n.source.resourceDepleted = true;
            if (!required.isEmpty()) {
                // Separate pieces fan out from the depleted resource's ground footprint.
                for (int i = 0; i < amount; i++)
                    gp.quests.dropLoot(
                            object.ItemRegistry.create(drop, gp),
                            footprint.x + footprint.width / 2 - gp.tileSize / 2,
                            footprint.y + footprint.height / 2 - gp.tileSize / 2);
            }
        } else n.hits -= power;
        savedHits.put(n.id, n.hits);
        cooldown =
                required.isEmpty()
                        ? 8
                        : Math.max(14, 24 - (perk >= 3 ? 4 : 0) - (perk >= 5 ? 2 : 0));
        if (!required.isEmpty()) {
            Rectangle footprint = n.footprint();
            if (n.kind.equals("tree") && n.source != null) n.source.chopped(p);
            Color material =
                    switch (n.kind) {
                        case "tree" -> new Color(181, 144, 102);
                        case "grass" -> new Color(142, 165, 111);
                        default -> new Color(171, 163, 155);
                    };
            Particle.spray(
                    n,
                    Particle.Style.CHIP,
                    material,
                    n.exhausted() ? 12 : 6,
                    5.5f,
                    28,
                    2.5f,
                    -Math.PI / 2,
                    Math.PI * .55,
                    footprint.x
                            + footprint.width / 2f
                            - n.worldX
                            - n.solidArea.x
                            - n.solidArea.width / 2f,
                    footprint.y
                            + footprint.height / 2f
                            - n.worldY
                            - n.solidArea.y
                            - n.solidArea.height / 2f);
            p.animState = "attack";
            p.spriteNum = 1;
            p.attacking = true;
        }
    }

    /** Draws the preview for CraftingManager. */
    public void drawPreview(Graphics2D original) {
        if (placing == null || !available()) return;
        Player p = gp.localPlayer();
        var def = RecipeRegistry.item(placing);
        BufferedImage art = CraftingArt.icon(def);
        int x = gp.mouseH.getScaledX(),
                y = gp.mouseH.getScaledY(),
                w =
                        (def.place().equals("workbench")
                                        ? 81 // match the enlarged overworld sprite
                                        : def.place().equals("forge") ? 72 : 48)
                                * gp.tileSize
                                / 48,
                h = art.getHeight() * w / art.getWidth();
        Graphics2D g = (Graphics2D) original.create();
        g.setComposite(AlphaComposite.SrcOver.derive(.55f));
        g.drawImage(art, x - w / 2, y - h, w, h, null);
        g.dispose();
    }

    /** Performs the place station operation for CraftingManager. */
    private void placeStation(Player p, int x, int y) {
        if (placing == null) return;
        var def = RecipeRegistry.item(placing);
        Station station = new Station(UUID.randomUUID().toString(), def.place(), placing, x, y);
        Rectangle box = station.bounds().rectangle();
        if (gp.memorials.covers(box)) {
            message("A permanent memorial rests here.");
            return;
        }
        if (world.TerrainHeightResolver.active(gp)
                && !gp.generatedWorld.lowland(
                        Math.floorDiv(x, gp.tileSize), Math.floorDiv(y, gp.tileSize))) {
            message("Station needs connected lowland ground.");
            return;
        }
        if (Math.hypot(x - p.worldX, y - p.worldY) > gp.tileSize * 3) {
            message("Place within three tiles.");
            return;
        }
        if (gp.tileM.blocksMovement(box.x, box.y, box.x + box.width - 1, box.y + box.height - 1)
                || blocks(box)
                || gp.buildings.blocksArea(box.x, box.y, box.width, box.height)) {
            message("Station needs clear, level ground.");
            return;
        }
        int level =
                gp.tileM.buildingElevation(
                        Math.floorDiv(x, gp.tileSize), Math.floorDiv(y, gp.tileSize));
        for (int r = Math.floorDiv(box.y, gp.tileSize);
                r <= Math.floorDiv(box.y + box.height - 1, gp.tileSize);
                r++)
            for (int c = Math.floorDiv(box.x, gp.tileSize);
                    c <= Math.floorDiv(box.x + box.width - 1, gp.tileSize);
                    c++)
                if (c < 0
                        || r < 0
                        || c >= gp.maxWorldCol
                        || r >= gp.maxWorldRow
                        || gp.tileM.buildingElevation(c, r) != level) {
                    message("Station needs level ground.");
                    return;
                }
        for (WorldObject o : gp.worldObjects)
            if (o.blocksArea(box.x, box.y, box.width, box.height)) {
                message("Blocked by scenery.");
                return;
            }
        for (Player actor : gp.players)
            if (actor != null
                    && box.intersects(
                            actor.worldX + actor.solidArea.x,
                            actor.worldY + actor.solidArea.y,
                            actor.solidArea.width,
                            actor.solidArea.height)) {
                message("An actor is standing here.");
                return;
            }
        for (Entity actor : gp.monster)
            if (actor != null
                    && box.intersects(
                            actor.worldX + actor.solidArea.x,
                            actor.worldY + actor.solidArea.y,
                            actor.solidArea.width,
                            actor.solidArea.height)) {
                message("An actor is standing here.");
                return;
            }
        for (Entity actor : gp.npc)
            if (actor != null
                    && box.intersects(
                            actor.worldX + actor.solidArea.x,
                            actor.worldY + actor.solidArea.y,
                            actor.solidArea.width,
                            actor.solidArea.height)) {
                message("An actor is standing here.");
                return;
            }
        if (InventoryTransaction.commit(gp, p, Map.of(def.type(), 1), Map.of())) {
            for (Node n : nodes.values())
                if (box.contains(n.x, n.y)) {
                    n.hits = 0;
                    savedHits.put(n.id, 0);
                    if (n.source != null) n.source.resourceDepleted = true;
                }
            p.progression.journal.event("build:" + def.place(), 1);
            stations.add(station);
            gp.placementEffects.object(
                    station.id, station.worldX, station.worldY, station.bounds().width());
            placing = null;
            message("Placed " + def.name() + ". F to use; G to recover.");
        }
    }

    /** Evaluates the recover station condition for CraftingManager. */
    public boolean recoverStation(Player p) {
        gp.interactions.refresh();
        Station s = gp.interactions.token() instanceof Station station ? station : null;
        if (s == null) return false;
        if (InventoryTransaction.commit(
                gp, p, Map.of(), Map.of(RecipeRegistry.item(s.item).type(), 1))) {
            stations.remove(s);
            message("Recovered station.");
        } else message("Inventory full.");
        return true;
    }

    /** Resolves the collision owner result used by CraftingManager. */
    public Object collisionOwner(Object token) {
        return token instanceof Node node && node.source != null ? node.source : token;
    }

    /** Evaluates the blocks condition for CraftingManager. */
    public boolean blocks(Rectangle box) {
        return blocksExcept(box, null);
    }

    /** Evaluates the blocks except condition for CraftingManager. */
    public boolean blocksExcept(Rectangle box, Object ignored) {
        if (!availableWorld()) return false;
        return stationIndex.query(box).stream().anyMatch(s -> s != ignored);
    }

    /** Evaluates the available world condition for CraftingManager. */
    private boolean availableWorld() {
        return !gp.isNetworked && gp.localPlayer() != null && !gp.localPlayer().inWell;
    }

    /** Adds the draw layers for CraftingManager. */
    public void addDrawLayers(List<Entity> layers) {
        if (!availableWorld()) return;
        ensureWorld();
        for (Node n :
                nodeIndex.query(
                        new Rectangle(
                                gp.localPlayer().worldX - gp.localPlayer().screenX - gp.tileSize,
                                gp.localPlayer().worldY - gp.localPlayer().screenY - gp.tileSize,
                                gp.screenWidth + gp.tileSize * 2,
                                gp.screenHeight + gp.tileSize * 2)))
            if (nodes.get(n.id) == n
                    && n.source == null
                    && !n.kind.equals("grass")
                    && !n.exhausted()) layers.add(n);
        layers.addAll(stationIndex.query(gp.chunks.camera(4)));
    }

    /** Performs the prepare resource art operation for CraftingManager. */
    private void prepareResourceArt() {
        if (looseStoneSprite == null) looseStoneSprite = new art.ObjectArt(gp.tileSize).rockSmall();
        CraftingArt.inventoryIcon(RecipeRegistry.item("twig"), gp.tileSize / 2);
        CraftingArt.inventoryIcon(RecipeRegistry.item("iron_ore"), gp.tileSize * 3 / 4);
    }

    /** Resolves the station image result used by CraftingManager. */
    private BufferedImage stationImage(String type, String item) {
        return stationArt.computeIfAbsent(
                type,
                key -> {
                    BufferedImage image = CraftingArt.icon(RecipeRegistry.item(item));
                    int
                            w =
                                    (type.equals("workbench")
                                                    ? 81 // +12.5% over the shared 72px station base
                                                    : type.equals("forge") ? 72 : 48)
                                            * gp.tileSize
                                            / 48,
                            h = image.getHeight() * w / image.getWidth();
                    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D scaled = out.createGraphics();
                    try {
                        scaled.setRenderingHint(
                                RenderingHints.KEY_INTERPOLATION,
                                RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                        scaled.drawImage(image, 0, 0, w, h, null);
                    } finally {
                        scaled.dispose();
                    }
                    return out;
                });
    }

    /** Restores this component to its initial runtime state. */
    public void reset() {
        for (WorldObject o : gp.worldObjects) o.resourceDepleted = false;
        initialized = false;
        stationsRestored=false;
        nodes.clear();
        nodeIndex.clear();
        tallGrassNodes.clear();
        savedHits.clear();
        bountyCapacity.clear();
        bountyCapacityTick = Long.MIN_VALUE;
        stations.clear();
        open = false;
        placing = null;
        seed = Long.MIN_VALUE;
    }

    /** Ensures the world for CraftingManager. */
    private boolean stationsRestored;

    private void loadTownCrafting(java.util.Properties data){
        for(String key:data.stringPropertyNames()){
            boolean station=key.startsWith("station.");
            if(station ? stationsRestored : !key.startsWith("resource.") || gp.generatedWorld!=null)continue;
            String[] at=key.split("\\.");
            int col=Integer.parseInt(at[1]),row=Integer.parseInt(at[2]);
            int x=col*gp.tileSize+gp.tileSize/2,y=(row+1)*gp.tileSize-4;
            String item=data.getProperty(key);
            if(station)stations.add(new Station("town_"+col+"_"+row,RecipeRegistry.item(item).place(),item,x,y));
            else addNode("town:"+col+":"+row,item.equals("iron_ore")?"iron":item,x,row*gp.tileSize+gp.tileSize/2,null);
        }
    }
    public void ensureWorld() {
        if (gp.arena.training) return;
        if (gp.localPlayer() == null || gp.localPlayer().inWell || gp.quests.inDungeon()) return;
        if (initialized && seed == gp.worldConfig.seed()) return;
        if (initialized && seed != gp.worldConfig.seed()) reset();
        prepareResourceArt();
        initialized = true;
        seed = gp.worldConfig.seed();
        nodes.clear();
        nodeIndex.clear();
        for (WorldObject o : gp.worldObjects) {
            String kind =
                    o.kind.swaysInWind()
                            ? "tree"
                            : (o.kind == WorldObjectType.ROCK_LARGE
                                            || o.kind == WorldObjectType.ROCK_LARGE_MOSS)
                                    ? "rock"
                                    : (o.kind == WorldObjectType.ROCK_SMALL
                                                    || o.kind == WorldObjectType.ROCK_SMALL_MOSS)
                                            ? "stone"
                                            : o.kind == WorldObjectType.TWIG ? "twig" : null;
            if (kind != null)
                addNode(
                        "scenery:" + o.kind + ":" + o.col + ":" + o.row,
                        kind,
                        o.worldX,
                        o.worldY,
                        o);
        }
        if(gp.tileM.town!=null)loadTownCrafting(gp.tileM.town);
        if(gp.generatedWorld!=null)for(var village:gp.generatedWorld.villages())
            if(!village.editorData().isEmpty())loadTownCrafting(authoring.TownFiles.decode(village.editorData()));
        if (gp.chunks.enabled()) {
            gp.chunks.reloadResources();
            return;
        }
        if (gp.generatedWorld != null && gp.generatedWorld.generatorVersion >= 6) {
            for (var resource : gp.generatedWorld.resources())
                addNode(
                        "generated:" + resource.col() + ":" + resource.row(),
                        resource.kind(),
                        resource.col() * gp.tileSize + gp.tileSize / 2,
                        resource.row() * gp.tileSize + gp.tileSize / 2,
                        null);
        } else {
            // Traverse walkable ground from spawn: guaranteed starter pickups cannot be on
            // inaccessible islands.
            Player p = gp.localPlayer();
            int
                    sx =
                            gp.generatedWorld == null
                                    ? p.worldX / gp.tileSize
                                    : gp.generatedWorld.spawnCol,
                    sy =
                            gp.generatedWorld == null
                                    ? p.worldY / gp.tileSize
                                    : gp.generatedWorld.spawnRow;
            ArrayDeque<Point> queue = new ArrayDeque<>();
            Set<Long> seen = new HashSet<>();
            List<Point> clear = new ArrayList<>();
            queue.add(new Point(sx, sy));
            while (!queue.isEmpty() && clear.size() < gp.maxWorldCol * gp.maxWorldRow) {
                Point at = queue.remove();
                long key = ((long) at.x << 32) | (at.y & 0xffffffffL);
                if (!seen.add(key)) continue;
                if (!clearGround(at.x, at.y)) continue;
                clear.add(at);
                for (int[] d : new int[][] {{0, 1}, {1, 0}, {0, -1}, {-1, 0}})
                    queue.add(new Point(at.x + d[0], at.y + d[1]));
            }
            SplittableRandom random = new SplittableRandom(seed ^ 0x4352414654L);
            int starter = 0;
            for (Point at : clear) {
                double distance = Math.hypot(at.x - sx, at.y - sy);
                String kind = null;
                if (distance > 0 && distance < 5 && starter < 12) {
                    kind = starter++ < 7 ? "twig" : "stone";
                } else if (random.nextDouble() < .09)
                    kind =
                            switch (random.nextInt(10)) {
                                case 0, 1, 2 -> "twig";
                                case 3, 4 -> "stone";
                                case 5 -> "iron";
                                default -> null;
                            };
                if (kind != null)
                    addNode(
                            "generated:" + at.x + ":" + at.y,
                            kind,
                            at.x * gp.tileSize + gp.tileSize / 2,
                            at.y * gp.tileSize + gp.tileSize / 2,
                            null);
            }
        }
        for (int row = 0; row < gp.maxWorldRow; row++)
            for (int col = 0; col < gp.maxWorldCol; col++)
                if (gp.grass.isHarvestable(col, row))
                    addNode(
                            "tallgrass:" + col + ":" + row,
                            "grass",
                            col * gp.tileSize + gp.tileSize / 2,
                            row * gp.tileSize + gp.tileSize / 2,
                            null);
    }

    /** Resident node objects are disposable; compact savedHits is the persistent authority. */
    public void loadChunk(world.chunk.WorldChunks.Chunk chunk) {
        if (!initialized) return;
        int size = world.chunk.ChunkConfig.SIZE, ts = gp.tileSize;
        for (WorldObject o :
                gp.worldObjects.query(
                        new Rectangle(
                                chunk.x * size * ts, chunk.y * size * ts, size * ts, size * ts))) {
            if (Math.floorDiv(o.col, size) != chunk.x || Math.floorDiv(o.row, size) != chunk.y)
                continue;
            String kind =
                    o.kind.swaysInWind()
                            ? "tree"
                            : (o.kind == WorldObjectType.ROCK_LARGE
                                            || o.kind == WorldObjectType.ROCK_LARGE_MOSS)
                                    ? "rock"
                                    : (o.kind == WorldObjectType.ROCK_SMALL
                                                    || o.kind == WorldObjectType.ROCK_SMALL_MOSS)
                                            ? "stone"
                                            : o.kind == WorldObjectType.TWIG ? "twig" : null;
            if (kind != null)
                addNode(
                        "scenery:" + o.kind + ":" + o.col + ":" + o.row,
                        kind,
                        o.worldX,
                        o.worldY,
                        o);
        }
        for (var r : chunk.resources)
            addNode(
                    "generated:" + r.col() + ":" + r.row(),
                    r.kind(),
                    r.col() * ts + ts / 2,
                    r.row() * ts + ts / 2,
                    null);
        for (int row = chunk.y * size; row < Math.min(gp.maxWorldRow, (chunk.y + 1) * size); row++)
            for (int col = chunk.x * size;
                    col < Math.min(gp.maxWorldCol, (chunk.x + 1) * size);
                    col++)
                if (gp.grass.isHarvestable(col, row))
                    addNode(
                            "tallgrass:" + col + ":" + row,
                            "grass",
                            col * ts + ts / 2,
                            row * ts + ts / 2,
                            null);
    }

    /** Performs the unload chunk operation for CraftingManager. */
    public void unloadChunk(world.chunk.WorldChunks.Chunk chunk) {
        int size = world.chunk.ChunkConfig.SIZE;
        var iterator = nodes.values().iterator();
        while (iterator.hasNext()) {
            Node n = iterator.next();
            int col = n.source == null ? Math.floorDiv(n.x, gp.tileSize) : n.source.col,
                    row = n.source == null ? Math.floorDiv(n.y, gp.tileSize) : n.source.row;
            if (Math.floorDiv(col, size) != chunk.x || Math.floorDiv(row, size) != chunk.y)
                continue;
            nodeIndex.remove(n);
            if (n.kind.equals("grass")) tallGrassNodes.remove(grassKey(col, row));
            iterator.remove();
        }
    }

    /** Resolves the station distance result used by CraftingManager. */
    private double stationDistance(Station s, Player p) {
        return s.bounds()
                .distance(
                        p.worldX + (int) p.solidArea.getCenterX(),
                        p.worldY + (int) p.solidArea.getCenterY());
    }

    /** Evaluates the grass harvested condition for CraftingManager. */
    public boolean grassHarvested(int col, int row) {
        Node n = tallGrassNodes.get(grassKey(col, row));
        return availableWorld() && n != null && n.exhausted();
    }

    /** Evaluates the near tall grass condition for CraftingManager. */
    public boolean nearTallGrass(int col, int row) {
        Node node = tallGrassNodes.get(grassKey(col, row));
        return node != null && !node.exhausted() && gp.interactions.selected(node);
    }

    /** Evaluates the near harvestable condition for CraftingManager. */
    public boolean nearHarvestable(WorldObject object) {
        if (object.resourceDepleted) return false;
        Node node = nodes.get("scenery:" + object.kind + ":" + object.col + ":" + object.row);
        return node != null && !node.exhausted() && gp.interactions.selected(node);
    }

    /** Clears the ground for CraftingManager. */
    private boolean clearGround(int c, int r) {
        if (c < 1 || r < 1 || c >= gp.maxWorldCol - 1 || r >= gp.maxWorldRow - 1) return false;
        int t = gp.tileSize, x = c * t, y = r * t;
        if (gp.tileM.blocksMovement(x + t / 4, y + t / 4, x + t * 3 / 4, y + t * 3 / 4))
            return false;
        for (WorldObject o : gp.worldObjects)
            if (o.blocksArea(x + t / 4, y + t / 4, t / 2, t / 2)) return false;
        return true;
    }

    /** Adds the node for CraftingManager. */
    private void addNode(String id, String kind, int x, int y, WorldObject source) {
        Node n = new Node(id, kind, x, y, source);
        n.hits = savedHits.getOrDefault(id, n.hits);
        if (gp.buildings.coversGround(Math.floorDiv(x, gp.tileSize), Math.floorDiv(y, gp.tileSize)))
            n.hits = 0;
        Node old = nodes.put(id, n);
        if (old != null) nodeIndex.remove(old);
        nodeIndex.add(n, n.footprint());
        if (kind.equals("grass"))
            tallGrassNodes.put(
                    grassKey(Math.floorDiv(x, gp.tileSize), Math.floorDiv(y, gp.tileSize)), n);
        if (source != null) source.resourceDepleted = n.exhausted();
    }

    /** Resolves the building item result used by CraftingManager. */
    public ItemType buildingItem(String element) {
        return switch (element) {
            case "palisade" -> ItemType.WOODEN_PALISADE;
            case "palisade_gate" -> ItemType.WOODEN_GATE;
            case "floor" -> ItemType.WOODEN_FLOOR;
            case "wall" -> ItemType.WOODEN_WALL;
            case "door" -> ItemType.WOODEN_DOOR;
            case "bed_blue" -> ItemType.SIMPLE_BED;
            default -> null;
        };
    }

    /** Commits construction costs and refunds even when development diagnostics are enabled. */
    public boolean buildingTransaction(Map<String, Integer> costs, Map<String, Integer> refunds) {
        Map<ItemType, Integer> take = new LinkedHashMap<>(), give = new LinkedHashMap<>();
        for (var entry : costs.entrySet()) {
            if (entry.getValue() <= 0 || entry.getKey().equals("palisade_gate_tail")) continue;
            ItemType type = buildingItem(entry.getKey());
            if (type == null) {
                message("This building element has no survival recipe yet.");
                return false;
            }
            take.merge(type, entry.getValue(), Integer::sum);
        }
        for (var entry : refunds.entrySet()) {
            ItemType type = buildingItem(entry.getKey());
            if (type != null && entry.getValue() > 0)
                give.merge(type, entry.getValue(), Integer::sum);
        }
        if (!InventoryTransaction.commit(gp, gp.localPlayer(), take, give)) {
            message("Missing crafted components or inventory space for recovered parts.");
            return false;
        }
        return true;
    }

    /** Resolves the world json result used by CraftingManager. */
    public String worldJson() {
        StringBuilder out =
                new StringBuilder("{\"seed\":").append(gp.worldConfig.seed()).append(",\"hits\":{");
        int i = 0;
        for (var e : savedHits.entrySet()) {
            if (i++ > 0) out.append(',');
            out.append('"').append(e.getKey()).append("\":").append(e.getValue());
        }
        out.append("},\"stations\":[");
        i = 0;
        for (Station s : stations) {
            if (i++ > 0) out.append(',');
            out.append("{\"id\":\"")
                    .append(s.id)
                    .append("\",\"item\":\"")
                    .append(s.item)
                    .append("\",\"x\":")
                    .append(s.worldX)
                    .append(",\"y\":")
                    .append(s.worldY)
                    .append('}');
        }
        return out.append("]}").toString();
    }

    /** Resolves the saved world seed result used by CraftingManager. */
    public static long savedWorldSeed(String json) {
        var matcher =
                java.util.regex.Pattern.compile("\\A\\s*\\{\\s*\"seed\"\\s*:\\s*(-?\\d+)\\s*[,}]")
                        .matcher(json);
        if (!matcher.find()) throw new IllegalArgumentException("Missing exact saved world seed");
        return Long.parseLong(matcher.group(1));
    }

    /** Validates the saved world for CraftingManager. */
    public static void validateSavedWorld(
            String json, int width, int height, int tileSize, long expectedSeed) {
        if (json == null || json.isBlank()) return;
        Object parsed = MiniJson.parse(json);
        if (!(parsed instanceof Map<?, ?> root)
                || !(root.get("seed") instanceof Number seed)
                || savedWorldSeed(json) != expectedSeed
                || !(root.get("hits") instanceof Map<?, ?> hits)
                || !(root.get("stations") instanceof List<?> stations))
            throw new IllegalArgumentException("Invalid crafting state or different world seed");
        for (var entry : hits.entrySet()) {
            if (!(entry.getKey() instanceof String id)
                    || !id.matches("(?:scenery:[A-Z0-9_]+|generated|tallgrass):[0-9]+:[0-9]+")
                    || !(entry.getValue() instanceof Number hp)
                    || hp.doubleValue() != hp.intValue()
                    || hp.intValue() < 0
                    || hp.intValue() > 100000)
                throw new IllegalArgumentException("Invalid resource state");
        }
        Set<String> ids = new HashSet<>();
        for (Object value : stations) {
            if (!(value instanceof Map<?, ?> station)
                    || !(station.get("id") instanceof String id)
                    || !id.matches("[a-zA-Z0-9_-]{1,100}")
                    || !ids.add(id)
                    || !(station.get("item") instanceof String item)
                    || !(station.get("x") instanceof Number x)
                    || !(station.get("y") instanceof Number y)
                    || x.doubleValue() != x.intValue()
                    || y.doubleValue() != y.intValue()
                    || x.intValue() < 0
                    || y.intValue() < 0
                    || x.intValue() >= (long) width * tileSize
                    || y.intValue() >= (long) height * tileSize
                    || !Set.of("workbench", "campfire", "forge", "chest")
                            .contains(RecipeRegistry.item(item).place()))
                throw new IllegalArgumentException("Invalid saved crafting station");
        }
    }

    /** Restores the world for CraftingManager. */
    public void restoreWorld(String json) {
        validateSavedWorld(
                json, gp.maxWorldCol, gp.maxWorldRow, gp.tileSize, gp.worldConfig.seed());
        reset();
        if (json == null || json.isBlank()) {
            ensureWorld();
            return;
        }
        Map<?, ?> root = (Map<?, ?>) MiniJson.parse(json);
        if (savedWorldSeed(json) != gp.worldConfig.seed())
            throw new IllegalArgumentException(
                    "Saved crafting world seed differs from current world");
        ((Map<?, ?>) root.get("hits"))
                .forEach((k, v) -> {
                    int hp = ((Number) v).intValue();
                    if (hp < 0 || hp > 100000)
                        throw new IllegalArgumentException("Invalid resource state");
                    savedHits.put((String) k, hp);
                });
        stationsRestored=true;
        Set<String> ids = new HashSet<>();
        for (Object value : (List<?>) root.get("stations")) {
            Map<?, ?> s = (Map<?, ?>) value;
            String id = (String) s.get("id"), item = (String) s.get("item");
            var def = RecipeRegistry.item(item);
            int x = ((Number) s.get("x")).intValue(), y = ((Number) s.get("y")).intValue();
            if (!Set.of("workbench", "campfire", "forge", "chest").contains(def.place())
                    || x < 0
                    || y < 0
                    || x >= gp.maxWorldCol * gp.tileSize
                    || y >= gp.maxWorldRow * gp.tileSize
                    || id == null
                    || !id.matches("[a-zA-Z0-9_-]{1,100}")
                    || !ids.add(id)) throw new IllegalArgumentException("Invalid saved station");
            stations.add(new Station(id, def.place(), item, x, y));
        }
        ensureWorld();
    }

    private record Box(int x, int y, int width, int height) {
        /** Resolves the rectangle result used by Box. */
        Rectangle rectangle() {
            return new Rectangle(x, y, width, height);
        }

        /** Resolves the distance result used by Box. */
        double distance(int px, int py) {
            return Math.hypot(
                    Math.max(x - px, Math.max(0, px - x - width)),
                    Math.max(y - py, Math.max(0, py - y - height)));
        }
    }

    private final class Station extends Entity {
        final String id, type, item;
        private final BufferedImage display;

        /** Creates a Station instance and initializes the state required by its collaborators. */
        Station(String id, String type, String item, int x, int y) {
            super(CraftingManager.this.gp);
            this.id = id;
            this.type = type;
            this.item = item;
            worldX = x;
            worldY = y;
            display = stationImage(type, item);
        }

        /** Resolves the bounds result used by Station. */
        Box bounds() {
            int w = 60 * gp.tileSize / 48;
            return new Box(worldX - w / 2, worldY - gp.tileSize / 3, w, gp.tileSize / 3);
        }

        /** Returns the current world y value. */
        @Override
        public int sortY() {
            return worldY;
        }

        /** Renders this component into the supplied Java2D graphics context. */
        @Override
        public void draw(Graphics2D g) {
            Player p = gp.localPlayer();
            int x = worldX - p.worldX + p.screenX - display.getWidth() / 2,
                    y = worldY - p.worldY + p.screenY - display.getHeight();
            Graphics2D visual = (Graphics2D) g.create();
            gp.placementEffects.object(
                    visual, id, worldX - p.worldX + p.screenX, worldY - p.worldY + p.screenY);
            if (gp.interactions.selected(this)) art.InteractionOutline.draw(visual, display, x, y);
            visual.drawImage(display, x, y, null);
            visual.dispose();
        }
    }

    private final class Node extends Entity {
        final String id, kind;
        final int x, y;
        final WorldObject source;
        int hits;
        private Rectangle interactionBounds;

        /** Creates a Node instance and initializes the state required by its collaborators. */
        Node(String id, String kind, int x, int y, WorldObject source) {
            super(CraftingManager.this.gp);
            this.id = id;
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.source = source;
            worldX = x;
            worldY = y;
            hits = RecipeRegistry.HARDNESS.getOrDefault(kind, 1);
        }

        /** Resolves the footprint result used by Node. */
        Rectangle footprint() {
            if (interactionBounds == null)
                interactionBounds =
                        source != null && !source.solidArea.isEmpty()
                                ? interaction.InteractionValidator.bounds(source)
                                : new Rectangle(
                                        Math.floorDiv(x, gp.tileSize) * gp.tileSize,
                                        Math.floorDiv(y, gp.tileSize) * gp.tileSize,
                                        gp.tileSize,
                                        gp.tileSize);
            return interactionBounds;
        }

        /** Evaluates the exhausted condition for Node. */
        boolean exhausted() {
            return hits <= 0;
        }

        /** Returns the current y value. */
        @Override
        public int sortY() {
            return y;
        }

        /** Renders this component into the supplied Java2D graphics context. */
        @Override
        public void draw(Graphics2D g) {
            Player p = gp.localPlayer();
            int px = x - p.worldX + p.screenX, py = y - p.worldY + p.screenY, t = gp.tileSize;
            if (px < -t || py < -t || px > gp.screenWidth + t || py > gp.screenHeight + t) return;
            if (kind.equals("grass")) return;
            if (kind.equals("stone")) {
                BufferedImage image = looseStoneSprite.image;
                int sx = px - looseStoneSprite.footX, sy = py - looseStoneSprite.footY;
                if (gp.interactions.selected(this)) art.InteractionOutline.draw(g, image, sx, sy);
                g.drawImage(image, sx, sy, null);
            } else {
                int size = kind.equals("iron") ? t * 3 / 4 : t / 2;
                BufferedImage image =
                        CraftingArt.inventoryIcon(
                                RecipeRegistry.item(kind.equals("iron") ? "iron_ore" : kind), size);
                if (gp.interactions.selected(this))
                    art.InteractionOutline.draw(g, image, px - size / 2, py - size / 2);
                g.drawImage(image, px - size / 2, py - size / 2, null);
            }
        }
    }
}
