# Phase 5 — Village services and equipment enhancement

Press **F** while facing an on-duty village resident to open their services. Normal conversation remains available through **Talk** and when the NPC is off duty. The service checks the resident's actual work assignment, shift, route to their workplace, proximity, and safety. An open service closes when the resident leaves their shift or the interaction becomes invalid.

The Java2D panel supports mouse selection, arrow keys, Page Up and Page Down, Enter to confirm, Backspace to return to the service menu, and Escape to exit. Use **Max** or **M** for the maximum affordable quantity that fits in the bag. The General Shop's Buy and Sell tabs also support Tab. Confirmation requires a fresh Enter press.

## Services

| Service | Availability and initial offerings |
| --- | --- |
| Inn | Grilled fish, hearty meals, and herbal drinks use the existing consumable effects. A bed costs 15 coins and is reserved until used. |
| General Shop | Healing and mana potions, greater healing potions, wooden arrows, fiber, rope, logs, stone, grilled fish, and crude pickaxes. Buys explicitly priced wilderness materials and provisions. |
| Blacksmith | Equipment enhancement, a Village Roundshield commission, crafting recipe purchases, wooden shields, and iron axes. |

An Inn booking assigns a reachable bed that belongs to the Inn, is unoccupied, and is available to guests. Follow the gold marker to the bedside, face the bed, and press **F**. The fade advances the world clock to the next 06:00 and restores HP, MP, and gathering energy. The payment covers one completed rest. Recent combat or a nearby visible threat blocks sleep. Interrupted rests retain the reservation, and an innkeeper can move a booking if its original spot becomes unusable.

The world-time advance is a bounded event. The calendar and moon phase use the existing day counter, residents resume the current schedule, and guards resolve eligible recovery using the elapsed time. Existing guard replacement and skeleton activity use the new calendar on their next update. The rest consumes the booking and retains combat resources, cooldowns, and persistent world state.

## Currency, stock, and crafting

- Coins use the existing integer character balance. The inventory transaction planner validates space and materials before applying a transaction, and the same game-loop action commits its coins and stock. Sales take the selected live stack from the bag, update hotbar shortcuts, and reject a balance that would overflow.
- The accepted sales list gives each item a base value. The General Shop pays 40%, rounded down. The sale list only contains designated wilderness materials and provisions. Sales consume the materials without creating buyback stock. The initial prices leave a loss on buy-and-resell and on buying fiber to craft rope for resale.
- Limited stock is independent for each settlement, building, and assigned resident. Most offers refill daily. Blacksmith equipment refills every two world days. The game calculates elapsed restocks from each product's saved quantity and last restock day when a merchant is next used, including after sleep. Closing the menu, unloading a chunk, and reloading a save preserve stock.
- Enhancement applies to the equipped or bagged instance of eligible weapons and armor. Each rank scales the item's base weapon power or Defense by 5%. Combat uses the existing rounding, attributes and talents. Small integer stats can display the same value at consecutive ranks. The five ranks cost 25, 50, 100, 175 and 300 coins plus materials from the wood, metal, cloth or staff family. The current tables use logs, planks, rope, iron ingots, fiber and slime gel.
- The Village Roundshield commission costs 35 coins, 5 planks, 2 iron ingots and 1 rope. It uses existing roundshield art, has 5 Defense, and equips at character level 5. Commission work awards zero player Crafting XP.
- The Blacksmith sells permanent knowledge for Iron Pickaxe (35), Wooden Palisade (28) and Wooden Gate (45). Crafting still checks Crafting Level, Mining where applicable, the station and materials. Existing characters that have previously crafted a recipe keep access. Paid recipe gating applies when the world has an assigned Blacksmith. Worlds without one keep the existing crafting progression.

Save records preserve stock, booking, coin balance, learned recipes, equipped and carried enhancement ranks, and ranks on ground drops and death memorial items. Older village saves initialize merchant stock when a player first uses the existing staff. The game uses saved building geometry and resident identities.

## Authoring and debugging

| To add or tune | Change |
| --- | --- |
| Merchant products and Inn consumables | Add an existing ItemType beneath the appropriate products role in res/village/services.json. Each entry contains buy price, maximum stock, and restock days. A maximum of 0 explicitly enables unlimited stock. A restock interval of 0 gives a finite, nonrefilling offer when the maximum is positive. |
| Prices and resale eligibility | Set each role's buy price in products, the accepted item's base value in acceptedSales, and the resale percentage in salePercent. When adding a sale entry, check that the resale price stays below its lowest buy price and input costs. |
| Enhancement ranks or materials | Edit enhancementCoins and the corresponding entries in every enhancementMaterials family. Each family needs one material map per rank. Adjust enhancementPercent to change the per-rank multiplier. |
| Blacksmith-exclusive crafting | Add an ID, registered output, fee and material map to commissions. It uses the existing recipe shape and inventory planner. Use res/equipment/items.json for the base stats of equipment entries. |
| Purchasable recipe knowledge | Add the ID of an existing res/crafting/recipes.json entry to recipePrices and set its coin cost. |
| Service buildings | Export a valid BuildingMaker blueprint to maps/blueprints/ with category BLACKSMITH, GENERAL_SHOP or INN, or set its role in maps/blueprints/settlement-metadata.json. Give it a reachable entrance and open, unobstructed floor for staff. Optional npcAnchors can identify a counter or work tile. Leave the Inn at least one reachable guest bed beyond those assigned to residents. The settlement planner uses the blueprint for future generated sites. |

With developer mode enabled, **/settlements on** shows nearby saved merchant IDs, resident status, stock amounts, restock dates, the booking, player equipment ranks, learned recipe IDs, and the last failed transaction.

The shipped world has an Inn. Blacksmith and General Shop activation awaits compatible BuildingMaker blueprints. Phase 5 uses the existing offline procedural village simulation. The authored trading post remains available through its original system. Skeletons presently drop coins, so the phase uses the Roundshield commission and existing material drops.

## Implementation files

- Added src/service/VillageServices.java, src/service/ServiceCatalog.java, src/service/ServiceWindow.java, and res/village/services.json.
- Linked this report from docs/procedural-world.md. Updated crafting and inventory in CraftingManager.java, CraftingProgression.java, CraftingUI.java, InventoryTransaction.java, and GameUI.java.
- Updated equipment and currency in Entity.java, Player.java, ItemType.java, OBJ_bronzecoin.java, Merchant.java, StarterQuests.java, QuestManager.java, WorldObject.java, and res/equipment/items.json.
- Integrated village services and sleep through Gamepanel.java, UI.java, KeyHandler.java, InteractionTargetResolver.java, VillageResidents.java, VillageGuard.java, VillageDefense.java, VillageNavigation.java, BuildSystem.java, DayCycle.java, Lighting.java, and SettlementDebugOverlay.java.
- Extended persistence through CharacterData.java, CharacterState.java, SaveStore.java, StoredItem.java, ObjectState.java, PlayerState.java, SnapshotBuilder.java, and GameClient.java.

## Verification and Phase 6 readiness

The Java 21 build and release JAR bundle passed. The headless service checks passed from the packaged JAR in a temporary directory, including the Java2D service panel and developer overlay, Inn purchases and reservations, same-day stock after chunk reactivation and save/load, sleep safety and clock advancement, guard recovery, gathering energy recovery, trade capacity and overflow, equipment damage and Defense, the +5 cap, memorial and ground-item metadata, commissions, and permanent recipe purchases. Existing resident regression checks passed for workplace staffing, doors, schedules, civilian recovery, persistence, and Phase 3 save migration.

The General Shop and Blacksmith checks used a temporary settlement layout that assigned their roles to two reachable buildings. The shipped maps still need their authored service buildings. The packaged headless benchmark measured about 0.006 ms median and 0.007 ms p95 for an open service update. The closed service took less than 0.001 ms per update in that check. Desktop frame rate, interactive audio, LAN gameplay and native installers remain unverified.

Phase 6 can use the existing service IDs and the world-time advance event. The Bounty Guild still uses its existing resident dialogue.
