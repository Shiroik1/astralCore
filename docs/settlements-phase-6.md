# Phase 6 — Bounty Boards and the Adventurer Guild

Face the board in a generated village plaza and press **F** to see the current requests. The board is available after dark. Face the Guild Girl at her workplace during her shift and press **F** to claim rewards from that village or choose **About the Guild** for an introduction. The board uses the existing wooden sign art and interaction outline. The Guild Girl works beside it. Existing save files receive the board at their saved plaza location and keep the Guild Girl's identity.

Press **J** to open the Quest Journal. **Tab** cycles through Active, Ready, History, Main Quest and Starter Quests. Use **↑/↓** to select a request, **Enter** to track or untrack it, and **Backspace** followed by confirmation to abandon it. The board and Guild windows use Enter for acceptance and claiming. The journal and board also support mouse controls and page keys. Track up to three bounties in the HUD and accept up to five at a time.

## Bounty content

| Tier | Unlock | Initial requests |
| --- | --- | --- |
| Novice | Immediate | Slime Trouble, Stone from the Trail, Fresh Grass Fiber, Timber for the Inn, The Quiet Watch, A Sturdy Knot, Where the Slimes Gather |
| Adventurer | Level 8 or five Novice completions | A Safer Road, Fletcher's Practice, A Parcel for the Inn, Check the Slime Nest, Along the Pond Shore |
| Veteran | Level 16 and ten total completions | The Long Watch, The Crowned Disturbance, Chart the Far Road |
| Legendary | Reserved | None in Phase 6 |

Unlocks and completion totals carry across villages. The board fills up to five offers from eligible templates, sampling by template weight and favoring a mix of lower and unlocked tiers. Locked offers show their requirements. The deterministic selection uses the world seed, settlement ID and board period. Offers for a visited board are saved. At **06:00**, a board starts a new period. Its next use generates only the current period, including when an Inn stay skips time. Accepted requests and ready rewards persist across dawns, deaths and chunk changes.

Ordinary hunting credits the existing player-owned defeat event, which also handles eligible guard-assisted kills. Guard-only deaths and despawns grant no bounty credit. Crowned Slime objectives use the persistent nest identity, appear only on the nearest board, and become unavailable after a permanent clear. Gathering credits the harvesting action that consumes a resource node. Crafting credits the recipe's actual output count after the crafting transaction completes. Trade, ground drops, death-bag retrieval and Blacksmith commissions do not produce these events.

Material delivery shows what is currently carried. A successful claim consumes the materials and awards the reward in one game-thread action. Coins use the existing balance and XP uses the existing character progression. Failed capacity or coin-overflow checks preserve the items, quest and rewards. First-time location discovery uses the existing Slime Nest milestone. Visits can target the nest, a reachable procedural region, or a neighboring village. For courier requests, the quest instance holds the sealed parcel identity and the intended persistent NPC. Hand it over while that NPC is working, then return to the originating Guild Girl. This keeps parcels outside ordinary inventory, trade and death-drop systems.

An accepted request snapshots its description, issuer, target, quantity and rewards. Only one active request can use the same objective type, target and recipient. Abandoned requests remain unavailable on that board for the rest of the period. Missing targets are shown as blocked and can be abandoned. The developer settlement overlay shows offer IDs, objective states, guild counts and recent rejections under **/settlements on**.

## Add or balance quests

Edit [bounties.json](../res/quest/bounties.json). Set a stable ID, tier, issuer role, title, description, type, target, quantity range, reward, and selection weight. Use an existing issuer role and set repeatable to false for a one-time request.

| Objective | Template target |
| --- | --- |
| KILL_ENEMY | slime or skeleton |
| GATHER_RESOURCE | A supported resource ItemType ID, such as STONE or FIBER |
| DELIVER_ITEM | A registered ItemType the character can obtain or already carries |
| CRAFT_ITEM | Existing recipe ID. Eligibility checks learning requirements, Crafting Level, profession, station and expected material quantities. |
| DISCOVER_LOCATION | nest, while undiscovered |
| VISIT_LOCATION | nest, village, pond, grove or meadow |
| DELIVERY | Working resident role in another reachable village, such as innkeeper |
| DEFEAT_BOSS | nest, while the persistent boss remains available |

Set coins and xp together or include an existing item ID, itemCount and recipe ID. Novice rewards start at 25–38 coins and 80–110 XP, Adventurer at 75–85 coins and 180–190 XP, and Veteran at 180–220 coins and 400–480 XP. The timber delivery rewards 32 coins for eight to ten logs, below the General Shop's five coins per log. Supported higher tiers use configurable thresholds. A future playable tier needs an unlock rule and a board distribution entry. A future dungeon or elite objective needs a persistent reachable target resolver and an authoritative completion event. Legendary, elite hunts, dungeon quests and multiplayer bounty synchronization are outside Phase 6.

## Implementation files

- Added quest/BountyCatalog.java, quest/BountyGuild.java, quest/BountyWindow.java, res/quest/bounties.json and this report.
- Connected the existing QuestManager, Player, CraftingManager and SlimeNestEncounter to objective progress and reward handling.
- Connected WorldObject, WorldObjectType, WorldChunks, VillageResidents, VillageDefense and InteractionTargetResolver to board placement and Guild or courier interactions.
- Connected Gamepanel, UI, KeyHandler, MouseHandler and SettlementDebugOverlay to the journal, input, dawn and diagnostics.
- Extended CharacterData and SaveStore with optional bounty data. Existing authored quest and progression save fields continue to serve their original features.

Phase 7 can reuse the objective events, persistent requests, reward transaction and journal views for additional supported target types.

## Verification

The Java 21 compile and release JAR build passed. Two headless checks passed against the packaged game. They exercised nighttime board interaction and the white outline, Java2D board and journal draws, same-day offer stability, rank thresholds, guard-only and guard-assisted kills, crafting failures and successful output, material delivery readiness, multi-village courier handoff, origin-only claims, inventory-capacity failures, one-time rewards, dawn transitions, abandonment, death, and disk save/load. A separate source build check harvested an actual loose stone through the directional interaction and verified its bounty credit.

The packaged board's idle update averaged 0.29 microseconds over 2,000 calls in a headless fixture. This isolates the open panel's cached update path. Desktop FPS, a full live boss encounter, interactive audio and native installers remain unverified.
