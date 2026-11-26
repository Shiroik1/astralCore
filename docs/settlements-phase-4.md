# Village residents and daily routines

Phase 4 adds persistent civilians to completed, generated villages. A village can have an innkeeper, a blacksmith, a shopkeeper, a Bounty Guild representative, and residents assigned to houses. Existing village layouts and guard rosters provide the starting point when an older save first receives civilians.

## Population and appearance

A settlement's seed determines names, appearances, personalities, and schedule offsets. Each role or resident slot gets a stable ID. Generation prefers unused names in the configured Burmese-inspired and medieval fantasy name pools. Civilians share the existing humanoid rendering rig and its idle and walking animations. Existing skins, hairstyles, hybrid clothing themes, and muted palettes distinguish residents. Gray hair and dialogue signal elderly profiles within the shared rig.

Workers require a reachable workplace in the live building snapshot. The innkeeper uses the counter anchor if available. A smith or shopkeeper requires an actual occupied building of the matching role. The guild representative uses the planned Bounty Board location if it is reachable. The default role data requests one worker per role. Village layouts currently place up to one building of each occupational type.

Household capacity follows reachable indoor standing tiles and actual bed furniture. A bed can contribute one reachable bedside anchor. Houses with enough space can supply additional indoor resting anchors. Residents use separate home positions. The normal population target is four to eight, capped by available housing. Workers can use valid Inn resting positions or available housing. A small or edited village may support fewer residents.

Home and workplace assignments are stable building identities and tile positions. Runtime occupancy leases distinguish personal assignments from public plaza, road, and dining anchors. Civilians reserve distinct destinations while they use them. Where the Inn has dining tables, nearby proven floor positions become dining anchors. Paths keep civilians out of unrelated player buildings. Guard combat remains under the Phase 3 system.

## Schedules and interaction

Schedules use the existing world clock. Role definitions express transitions in minutes after midnight. A persisted offset of up to 15 minutes by default staggers most transitions. The innkeeper works during the Inn's scheduled daytime and evening hours. Smiths, shopkeepers, and the guild representative have a midday break and return for afternoon duties. House residents stroll, dine, socialize, and head home at night. Personality and the daily seed influence Inn visits and optional leisure, with three-to-ten-second social pauses after arrival.

Civilians navigate with the existing village collision raster, using smaller foot bodies and short, cached waypoint routes. Live movement checks scenery, building collision, nearby players, guards, and civilian occupants. One new route per update is the default budget. Residents use existing door toggles inside their assigned or visited buildings, and closes respect occupants and player operation. Blocked routes retry on a timer and can use a fallback anchor.

Press **E** when facing a reachable resident to open the existing dialogue panel with their name. Repeated visits cycle through introductory, occupational, personality, time-of-day, and background lines. Conversation pauses the resident and lets them resume the current schedule afterward. A sleeping resident offers a resting notice. Walls and interaction distance use the existing target validator.

Nearby visible threats interrupt civilian activities. Residents seek a safe indoor or public position away from the threat and yield combat to guards. Ordinary hostile melee can knock civilians out temporarily. Essential workers stay at a minimum of one HP by default. Other civilians recover after the threat clears and their recovery delay expires.

## Streaming and saves

A settlement and chunk index activates nearby populations. Distant residents retain their identities and positions without movement, animation, or path searches. On activation the latest clock determines the next activity. An eligible off-camera actor can reconcile to its destination off camera. Actors in view travel to their destinations normally.

The existing character save stores identity, name, role, personality, appearance, home and work assignments, schedule offset, position, meeting count, and recovery data. Paths and public anchor leases are transient. A Phase 2 or Phase 3 save builds its first roster from the saved layout and live construction, then persists that roster on its next save. Civilian simulation is single-player, matching the guard simulation boundary.

## Configuration and extension

Resident configuration uses Java system properties under `astral.resident.`. Defaults include `minVillagers=4`, `maxVillagers=8`, `speed=3` pixels per tick, `scheduleOffset=15` minutes, `pathRequests=1` per update, `retryTicks=90`, `threatTicks=30`, `dangerRadius=5` tiles, `socialMinTicks=180`, `socialMaxTicks=600`, `innVisitors=3`, `recoveryTicks=300`, and `essentialProtection=true`.

| Addition | Where to add it |
| --- | --- |
| Appearance or name | Add an entry in `res/village/residents.json`. Use an existing clothing theme, hairstyle ID, and exported hair palette index. Skin and torso colors are RGB hex values. |
| Personality | Add its ID and Inn preference in the resident profiles. Add a `personality_<id>` dialogue node. |
| Dialogue profile | Add role and contextual nodes in `res/dialogue/village-residents.json` using the existing graph format. Keep node IDs stable. |
| Occupation | Add a role with a supported village building role or `BOUNTY_BOARD` as its workplace and an existing schedule ID. Add a `role_<id>` dialogue node. |
| Daily schedule | Add a schedule to the profiles using sorted minute and activity pairs, starting at minute zero. Reference it from a role. |
| BuildingMaker anchor | Add a local zero-based `npcAnchors` entry in the blueprint metadata sidecar. Use a reachable clear floor tile. Workplace selection prioritizes names containing `counter` or `work`. |

Enable `-Dastral.dev=true` and use `/settlements` to see resident names, IDs, activities, homes, workplaces, planned paths, and scheduled transitions. `/settlements status` reports resident counts, housing capacity, bedside occupancy, navigation failures, and unstaffed roles.

## Files

| Files | Responsibility |
| --- | --- |
| `VillageResidents.java`, `VillageResident.java` | Resident populations, assignments, activities, movement, interactions, and persistence records |
| `ResidentProfiles.java`, `ResidentConfig.java`, `res/village/residents.json`, `res/dialogue/village-residents.json` | Names, appearances, occupations, personalities, schedules, dialogue, and tuning |
| `VillageNavigation.java`, `BuildSystem.java`, `WorldChunks.java` | Live navigation and door handling, topology revisions, and active chunk index |
| `Player.java`, `UI.java`, `InteractionTargetResolver.java`, `CharacterSprites.java` | Player targeting, dialogue speaker, and shared animation |
| `MON_GreenSlime.java`, `MON_Skeleton.java`, `VillageDefense.java` | Civilian threat response and existing hostile melee hooks |
| `Gamepanel.java`, `CharacterData.java`, `SaveStore.java`, `SettlementDebugOverlay.java` | Lifecycle integration, save migration, and debug tools |

## Phase 5 readiness and verification

Stable occupation identities, work anchors, and the existing dialogue surface are available for service commands in Phase 5. The shared civilian atlas uses stationary poses at work, at meals, and while resting. Specialized hammering, dining, sitting, and sleeping sprites are unavailable in the current assets.

Java 21 compilation and the approved headless checks passed. The default village had seven civilians, including five house residents, an innkeeper, and a guild representative. Checks covered morning departures, civilian-operated doors, daytime work, Inn visits, dialogue interruption and resumption, wall-blocked interaction, nighttime returns, danger response, and recovery. An isolated workplace fixture verified that accessible Smith and Shop building roles produce the corresponding workers. The usual reserved plots stayed unstaffed.

Temporary character saves verified resident identity, assignments, conversation state, Phase 3 migration, and preservation of the existing construction and guard roster. A 240 × 200 multi-village world verified suspended off-screen movement, schedule catch-up on return, and stable resident IDs across chunk visits.

The default village measured **0.002 ms median** and **0.017 ms p95** per resident update over 600 headless samples. Warm Java2D rendering at the same camera position measured **13.16 ms median with civilians** and **13.07 ms with the civilian layer removed**. Live playthroughs and in-window FPS were outside the headless checks.
