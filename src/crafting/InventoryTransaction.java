package crafting;

import entity.Entity;
import entity.Player;
import main.Gamepanel;
import object.ItemRegistry;
import object.ItemType;

import java.util.Map;

/** Plans changes without mutating live stacks or replacing unaffected item instances. */
public final class InventoryTransaction {
    private InventoryTransaction() {}

    public static int count(Player player, ItemType type) {
        int total = 0;
        for (Entity item : player.inventorySlots)
            if (item != null && ItemRegistry.typeFor(item) == type) total += item.stackCount;
        return total;
    }

    public static final class Plan {
        private final Entity[] slots;
        private final int[] counts;

        private Plan(Entity[] inventory) {
            slots = inventory.clone();
            counts = new int[slots.length];
            for (int i = 0; i < slots.length; i++)
                if (slots[i] != null) counts[i] = slots[i].stackCount;
        }

        private void take(int slot, int amount) {
            counts[slot] -= amount;
            if (counts[slot] == 0) slots[slot] = null;
        }

        public void apply(Player player) {
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] != null) slots[i].stackCount = counts[i];
                player.inventorySlots[i] = slots[i];
            }
            player.hotbar.normalize(player);
        }
    }

    public static Plan sale(Player player, int slot, Entity expected, int amount) {
        if (slot < 0 || slot >= player.inventorySlots.length
                || expected == null || player.inventorySlots[slot] != expected
                || amount < 1 || amount > expected.stackCount) return null;
        Plan plan = new Plan(player.inventorySlots);
        plan.take(slot, amount);
        return plan;
    }

    public static Plan plan(Gamepanel gp, Player player,
                            Map<ItemType, Integer> costs, Map<ItemType, Integer> outputs) {
        Plan plan = new Plan(player.inventorySlots);
        for (var cost : costs.entrySet()) {
            int left = cost.getValue();
            if (left < 0) return null;
            for (int i = 0; i < plan.slots.length && left > 0; i++) {
                Entity item = plan.slots[i];
                if (ItemRegistry.typeFor(item) != cost.getKey()
                        || item == null || item.enhancementRank != 0) continue;
                int take = Math.min(left, plan.counts[i]);
                plan.take(i, take);
                left -= take;
            }
            if (left > 0) return null;
        }
        for (var output : outputs.entrySet()) {
            int left = output.getValue();
            if (left < 0) return null;
            Entity sample = ItemRegistry.create(output.getKey(), gp);
            if (sample.stackable)
                for (int i = 0; i < plan.slots.length && left > 0; i++) {
                    Entity item = plan.slots[i];
                    if (item == null || !item.canStackWith(sample)) continue;
                    int add = Math.min(left, Math.max(0, item.maxStackSize - plan.counts[i]));
                    plan.counts[i] += add;
                    left -= add;
                }
            for (int i = 0; i < plan.slots.length && left > 0; i++) {
                if (plan.slots[i] != null) continue;
                Entity item = ItemRegistry.create(output.getKey(), gp);
                plan.slots[i] = item;
                plan.counts[i] = Math.min(left, item.maxStackSize);
                left -= plan.counts[i];
            }
            if (left > 0) return null;
        }
        return plan;
    }

    public static boolean commit(Gamepanel gp, Player player,
                                 Map<ItemType, Integer> costs, Map<ItemType, Integer> outputs) {
        Plan plan = plan(gp, player, costs, outputs);
        if (plan == null) return false;
        plan.apply(player);
        return true;
    }
}
