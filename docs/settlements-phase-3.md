# Village protection and guards

Finalized villages now register spawn protection and a local guard roster. Phase 2 saves adopt guards when loaded. The same pinned layout and saved construction data remain the source of the village.

## Protection and encounters

The protected rectangle starts one tile inside the Phase 2 perimeter. It includes building interiors, plots, roads, and the plaza. The exterior buffer and approach remain wilderness. Protection is keyed to the completed layout and uses the Phase 1 chunk index. A removed palisade leaves a physical opening, while the settlement's registered protection still applies to natural spawns.

The ordinary encounter director checks village protection before allocating a slime or skeleton and again during its common body-footprint validation. The slime preflight includes the adjoining tile its collision body overlaps. Skeleton daytime, night, and full-moon candidates use the same check. Authored boss encounters retain their existing placement path.

Slimes and skeletons avoid choosing the protected interior as a wandering destination. Melee attacks and committed movements use their existing terrain, construction, and sight checks. Ordinary pursuit into the village is limited to the entrance area. Enemies that lose pursuit try the gate or a nearby opening, and a stalled escape can be retired out of sight through the ordinary encounter cleanup. This cleanup grants no combat rewards.

## Guards

The default roster has one entrance guard and one patrol guard. The entrance guard uses a walkable side position connected to the road. The patrol guard uses clear plaza and road waypoints. Duty placements that conflict with terrain or construction are skipped. Guards share AstralCore's existing armored humanoid and basic sword animation. Dedicated guard artwork can be substituted later.

Guards defend nearby threats, favoring an enemy retaliating against them, then an enemy inside the settlement, then an enemy threatening a player near the gate. They retain a valid target through minor priority changes. Pursuit and retreat use the existing bounded pathfinder and actor collision. Sight, range, and the target are checked again at the sword impact frame. Walls, stations, furniture, and closed gates block movement or sight through the same geometry used by the game. Gate operation is manual.

| Setting under `astral.guard.` | Default |
| --- | --- |
| `entranceGuards`, `patrolGuards` | 1, 1 |
| `hp`, `attack`, `defense` | 250 HP, 13 attack power, 3 defense |
| `moveSpeed` | 3 pixels per simulation tick |
| `attackTicks` | 54 ticks |
| `detectionTiles`, `exteriorTiles`, `dutyTiles` | 7, 5, 12 tiles |
| `scanTicks` | 22 ticks, staggered by guard ID |
| `recoveryDelay`, `recoveryPerSecond` | 600 ticks, 2% maximum HP per second |
| `replacementDays` | 1 in-game day |
| `playerDamageFraction` | 25% of the enemy's maximum HP for assisted credit |

Guard attack power goes through the shared effective armor calculation. Guard hits apply the existing monster reaction, impact effects, immunity, and death animation. Slimes and skeletons can retaliate with their regular attacks. A player whose actual damage meets the participation threshold receives the ordinary XP, mastery, progression, and loot result even if a guard lands the final blow. A guard-only defeat plays out with cleanup and carries no player rewards. The contribution check currently credits damage, including accepted bleed ticks.

Guard state covers on duty, patrol, pursuit, attack, return, recovery, and defeat. The guard recovers when disengaged and replaces on or after the configured day if the duty tile is clear. A defeated guard retains its identity and carries no dropped inventory. Guards leave room for players on shared roads and are accounted for when a gate closes.

## Save, streaming, and debug

The character save stores stable guard IDs, assignments, positions, HP, recovery delay, and replacement day, plus the village protection flag. The first load of a Phase 2 save creates its roster from the existing layout. Subsequent loads restore the saved roster. Player changes to the construction snapshot are respected. Set `-Dastral.village.protection=false` when creating a world to disable the ordinary spawn exclusion for that save.

Only guards near active chunks are simulated. Active guards share a local hostile index refreshed at a bounded cadence. Routing reuses pathfinder waypoints between updates and tests movement against current collision, including player edits. Protection queries remain available when actors and terrain caches are inactive. Guard simulation is available in single-player. The host's normal spawn protection still applies in multiplayer.

Enable `-Dastral.dev=true` and use `/settlements` for boundaries, duty positions, patrol lines, detection and leash rings, health/state labels, target lines, and recent rejected spawn tiles. `/settlements status` summarizes the starter village's protection, guard counts, and hostiles inside. Phase 4 can reuse the persistent Phase 2 settlement and anchor data alongside the guard roster.

## Files

| Files | Responsibility |
| --- | --- |
| `VillageProtection.java`, `GeneratedWorld.java`, `VillageDefense.java` | Chunk-indexed interior queries, guard roster, local hostile queries, and diagnostics |
| `GuardConfig.java`, `VillageGuard.java`, `Pathfinder.java` | Configuration, guard movement, attacks, recovery, and shared routing |
| `SlimeSpawner.java`, `SpawnDebugInfo.java` | Ordinary spawn preflight, rejection reporting, and stalled-enemy retirement |
| `MON_GreenSlime.java`, `MON_Skeleton.java`, `SlimeMotion.java` | Targeting, retaliation, wandering restrictions, and escape through physical openings |
| `Monster.java`, `CombatHit.java`, `Player.java`, `Gamepanel.java` | Shared armor, accepted damage contributions, defeat credit, and simulation/render integration |
| `BuildSystem.java`, `SettlementDebugOverlay.java` | Guard-aware construction intersections and debug visualization |
| `CharacterData.java`, `SaveStore.java` | Character save integration and Phase 2 migration |

## Verification

Java 21 compilation passed. The approved headless checks used the default 100 × 100 world and a 240 × 200 multi-village world with seed 42. They exercised the common slime and skeleton spawn validator during day, night, and full moon. They also verified closed-gate hostile movement, melee sight and slime projectile collision, plus the opening's restored collision state.

The guard checks executed a sword attack through patrol AI, verified the hostile retaliation target, and verified that guard-only deaths award neither player XP nor mastery nor loot. Player-assisted XP passed. Guard damage, recovery, defeated-state save/load, next-day replacement, and roster stability after chunk movement also passed.

The default village's guard update measured **0.002 ms median** and **0.012 ms at the 95th percentile** over 400 warm headless samples. These figures cover guard simulation only. Live playthroughs, audio, and full-frame FPS were outside the headless verification. The Phase 2 report contains the generation, construction persistence, and headless rendering measurements.
