# Phase 8 · Traveling NPCs and rare encounters

Phase 8 adds persistent travelers to offline procedural overworlds. A world receives three to six ordinary travelers from the authored roster, depending on the number of finalized villages, and one Zawgyi record. The roster includes traveling merchants, a wandering adventurer, a scholar, a craftsman, and a pilgrim. Larger layouts can draw additional profiles from the roster.

## Travel and village visits

- The saved world seed, traveler ID, visit number, and world day drive weighted destination selection. Travelers favor different villages, forest groves, and pond shores according to occupation. Village capacity is three visitors, including travelers expected to arrive. Wilderness destinations require reachable lowland outside settlement buffers, protected encounter areas, and the Slime Nest. Water and blocking construction are excluded.
- Long routes use bounded path searches over the generated reachability map and live construction collision. Routes are cached against the construction topology. Travelers using a village arrive by its entrance, operate the existing paired palisade gates and doors, and close automatically opened doors clear of occupants. Accessible routes grant passage to nearby actors through the normal collision system. Temporary visitors can reroute around the player, villagers, and guards.
- Visitors take a temporary plaza work position and follow the existing civilian schedules. They use available Inn social anchors or outdoor leisure spots. At rest they can claim an unbooked guest bed for their shift. Residents keep their assigned beds and workplaces, and the player's booking takes precedence over visitor reservations. Travelers fall back to an outdoor Inn anchor if a suitable bed is unavailable.
- Wilderness travelers may stop for a short visit or make camp. Camps reuse the campfire graphic and a crate as world-space visuals. They belong to the traveler record and are reconstructed on demand. Their cleanup affects only those visuals. Forest and pond clearings can host Zawgyi.
- Active travelers move and animate with the existing civilian sprites and collision helpers. Outside active chunks, elapsed world time advances journeys and visits analytically. Routes and actors are created on demand. The registry requests no chunks. Hostile threats interrupt conversations and trade, and travelers flee and recover while preserving their stock and identity.
- Arrival, departure, and recovery timestamps use absolute world time. An Inn time jump folds the elapsed leg or visit into the current schedule. A finished visit releases its temporary anchors and routes the traveler toward the exit before leaving the visible area.

## Trading and The Laughing Alchemist

Travelers share the village service window, coin and inventory transactions, character-level restrictions, and recipe learning. Each trader owns stock under `traveler/<id>`, so buying a product in one location reduces the same batch at the next location. The seed, ID, and absolute restock period determine weighted rolls. Reopening a shop or reloading a save preserves the roll and the quantities already purchased.

Zawgyi first appears under the title **The Laughing Alchemist**. His default settings allow one opportunity per eligible day at 12%, a five-day minimum gap, and a forced opportunity after 18 days when a valid destination is available. His visits last one to two days and his stock rotates every five days. He uses the existing civilian locomotion rig with pearl messy hair, a closed crescent expression and smile, crimson and gold clothes, and the existing Hearthcrown staff. He can trade recovery items, uncommon materials, and an existing recipe. Dialogue changes across distinct visits, starting with jokes and recognition and allowing later reflections. There is no new main-story quest or boss encounter.

## Saves, sightings, and quest support

The character save stores traveler identity and appearance, position, destinations, travel and visit dates, encounter history, purchase totals, dialogue flags, campsite ownership, and story overrides. Shop quantities and restock days live in the existing village-services save. Routes are transient. Older saves initialize missing traveler data using the saved world and clock.

`Travelers.sighting(id)` and `sightings()` expose the current state, expected destination, and last player encounter as separate fields. The existing village conversation can mention visitors who are currently registered at that village. The Phase 7 rumor system is absent in this checkout. The bounty service can accept a delivery to an authored traveler ID and show its latest available location. Procedural bounty generation continues to use its existing targets.

Future quest code can use `beginStoryEncounter(id, event, anchor, dialogueNode)` and `endStoryEncounter(id, event)` to temporarily use the same traveler identity for a scripted scene. The begin call can defer while the traveler or the scripted relocation would be on screen. It returns false when the proposed anchor is invalid or that traveler is already in another encounter. Quest code owns its progression and supplies the event and optional authored dialogue node.

## Authoring

| To add or tune | Where and how |
| --- | --- |
| Ordinary traveler | Add a profile to `res/village/travelers.json` with a unique, stable lowercase ID, display name, occupation, appearance, personality, schedule, and dialogue node. Generic entries fill the configured roster in file order. Keep IDs stable for save compatibility. |
| Unique traveler and encounter conditions | Set `unique` on a separately authored profile. Give it an independent ID and dialogue. Override `rareChance`, `rareGap`, `rareMaximumAbsence`, or `rareVisitDays` on the profile to change its eligibility and duration. Use the story encounter API for quest-controlled availability. |
| Appearance | Add an appearance to `res/village/residents.json` using the existing gender, tone, clothing theme, hairstyle, and hair-color fields. Reference its ID from the traveler. The `zawgyi_travel` preset in `VillageResident` adds Zawgyi's expression and held staff to the same rig. |
| Schedule | Add a sorted schedule to `res/village/residents.json` starting at minute zero. Choose existing civilian activities such as `WORKING`, `DINING`, `SOCIALIZING`, and `SLEEPING`. Reference the schedule key as the traveler's `schedule`. |
| Destinations | Use `villageWeight`, `forestWeight`, and `pondWeight` on the profile. Zero disables a listed destination category. Use `villageVisitDays`, `campVisitDays`, and `visitorLimit` for roster-wide tuning. |
| Stock and recipes | Add rows in `[ItemType, price, minQuantity, maxQuantity, weight]` format. Weight zero makes an item guaranteed. Positive weight enters the rotating pool until `slots` is filled. Set `restock` to the interval in world days or zero for a permanent batch. Use `sells: true` to let the player sell items and the optional `recipes` map to price existing recipe IDs. |
| Dialogue | Add a node to `res/dialogue/travelers.json` and reference it from the profile. Zawgyi's authored lines also use `zawgyi_return`, `zawgyi_joke`, and `zawgyi_reflect`. |

With `-Dastral.dev=true`, use `/travelers` to inspect identities, status, planned dates, locations, route progress, camps, stock and last restock days, rejection reasons, and path search times. `/settlements on` also draws active traveler routes. The existing developer day command can be used on a disposable slot to exercise rare opportunities and stock periods.

## Changed files

- `src/world/travel/{Travelers,TravelRoutes,TravelerProfiles}.java` and `res/{village,dialogue}/travelers.json` implement the roster, schedules, routes, stock, and dialogue.
- `Gamepanel`, `CharacterData`, `SaveStore`, and `InteractionTargetResolver` connect the registry to updates, drawing, saves, and directional interaction.
- `VillageResident`, `CharacterArt`, `VillageResidents`, `ResidentProfiles`, `BuildSystem`, and `VillageServices` provide civilian rendering, reuse of village anchors and paired gates, and compatibility with Inn and merchant services.
- `BountyGuild`, `CommandProcessor`, and `SettlementDebugOverlay` expose moving recipients and developer inspection.

## Verification

Java sources compile with `javac --release 21`. Headless checks exercised natural village arrival and departure, directional interaction, failed payment and a successful finite-stock purchase, reopening stock, a disk save round trip, rare scheduling, and the unique story hook. A separate camp fixture passed checks for campsite ownership, camp trading, the five-day stock boundary, civilian threat protection, dawn advancement, and initialization from a pre-traveler save. The existing bounty smoke check passed. The Inn smoke check passed booking, payment, save/load, sleep, and restock with 16-tile test chunks. Its later synthetic general-shop fixture failed to locate a shopkeeper in both the pre-Phase-8 build and Phase 8. The same smoke fixture's unload assertion also failed in both builds with the default 32-tile test chunks.

The startup and warmed scene benchmark used the same generated world and Java2D off-screen drawing for the pre-Phase-8 build and the Phase 8 build. Each measured scene used 140 frames after warmup. Across three paired runs, the middle of the three per-run medians was:

| Measurement | Before Phase 8 | Phase 8 |
| --- | ---: | ---: |
| Construct and set up game | 4.10 s | 4.08 s |
| Plaza frame, including resident and traveler updates | 6.22 ms | 6.25 ms |
| Wilderness frame, including resident and traveler updates | 11.55 ms | 11.67 ms |
| New traveler route search, sampled during startup visit | — | 0.17–0.22 ms mean, 0.35–0.53 ms peak |

The final follow-up measured 3.95 s startup, 6.24 ms in the plaza, 11.14 ms in the wilderness, and 0.16 ms mean across four new route searches. These are off-screen timings. Native window presentation, player-reported village FPS, many different world seeds, and long multi-village playthroughs need live verification. The headless machine has no Java audio Clip line.

Phase 9 can build on the stable traveler IDs, sightings, and story hooks. Dedicated Zawgyi walking art, dedicated campsite bedroll art, broad live performance validation, and future authored story content remain open. Multiplayer traveler synchronization stays outside Phase 8.
