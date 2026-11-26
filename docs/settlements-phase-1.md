# Procedural settlements in AstralCore

Generator v12 plans Temperate Grassland villages for new procedural worlds. Each accepted site is an empty grassland clearing with a construction footprint, an exterior buffer, and a walkable entrance corridor. The implementation uses the existing terrain, collision, chunk streaming, construction, and character-save paths.

The standalone Phase 0 audit was unavailable. The implementation was grounded in the current generator and checked against the two matching Phase 1 briefs, the existing procedural world documentation, and the BuildingMaker blueprints in `maps/blueprints/`.

## Modified files

| File | Responsibility |
| --- | --- |
| `src/world/generation/SettlementConfig.java` | Centralized defaults and validation for village size, buffer, entrance, spacing, density, search, and score weights. |
| `src/world/generation/SettlementInstance.java` | Immutable settlement identity, seed, bounds, elevation, and entrance geometry. |
| `src/world/generation/SettlementPlanner.java` | Seeded candidate selection, collision-aware approaches, reservations, final validation, and diagnostics. |
| `src/world/generation/SettlementManager.java` | World-level registry with ID, starter, bounds, tile, and chunk queries. |
| `src/world/generation/SettlementDebugOverlay.java` | Developer-only overlays and live display of cached generation results. |
| `src/world/generation/GeneratedWorld.java` | Owns the registry and marks zones in the existing terrain and access reservation grids. |
| `src/world/generation/WorldConfig.java` | Introduces generator v12. |
| `src/world/generation/WorldGenerator.java` | Integrates planning, saved-plan replay, and final access validation. |
| `src/world/generation/WorldSettings.java` | Serializes accepted plans into the existing versioned descriptor. |
| `src/world/generation/VegetationGenerator.java` and `PlacementRules.java` | Apply reservations to decoration geometry and allow nonblocking flowers in the outer buffer. |
| `src/world/building/BuildSystem.java` | Keys v12 construction files by the pinned descriptor so a different plan for the same seed gets its own file. |
| `src/main/Gamepanel.java` | Installs pinned plans from saves and multiplayer snapshots and calls the overlay renderer. |
| `src/main/CommandProcessor.java` | Exposes the `/settlements` debug command. |
| `docs/procedural-world.md` | Updates the current generator version and links to settlement configuration. |
| `docs/settlements-phase-1.md` | Records the implementation, defaults, and verification status. |

## Generation and protection

1. Generate region masks, starting resource reservations, base terrain, the playable boundary, ponds, incidental paving, and the Slime Nest. These features retain placement priority.
2. Plan villages in the remaining land. Evaluate the existing starter tree and rock collision footprints before searching for safe approaches. Reuse the engine's walkable terrain and tile collision rules.
3. Mark the selected footprint, buffer, and corridor in the existing reservation grids. Change any dirt or incidental cobble in the footprint and its one-tile shoulder to grass. Retain generated color and baked grass variations. Reserve enough collision space to protect the route to each entrance from spawn.
4. Grow inland cliffs, compute pond shore vegetation bands, and generate Golden Meadows, props, tall grass, and resources. Cliffs and Golden Meadow planning use the existing terrain reservation queries. Vegetation uses the existing sprite and collision footprint checks. Small flowers may fit entirely within the outer buffer. Ponds, their shore bands, and the Slime Nest are already in place.
5. Check final spawn reachability using the decorated world. Require a same-elevation buffer, a reachable center, and a reachable corridor across its full width. The world plan is complete before chunk streaming consumes any placements.

Wilderness encounters in and around village clearings use the existing spawn and starting resource protections.

## Defaults

All options are Java system properties with the prefix `astral.settlement.`.

| Option | Default |
| --- | --- |
| `enabled` | `true` |
| `width`, `height` | 36 × 34 tiles |
| `compactFallback` | `true`, with a 32 × 32 fallback for the starter search |
| `buffer` | 3 tiles on each side |
| `entranceWidth`, `approach` | 3 tiles wide, extending 2 tiles beyond the buffer. The corridor is 6 tiles long including the entrance tile. |
| `spacing` | 80 tiles between village centers |
| `landmarkClearance` | 15 tiles from a village footprint to the Slime Nest footprint |
| `starterMinDistance`, `starterMaxDistance` | Preferred 15–30 tile walking approach from the spawn area |
| `tilesPerVillage` | 10,000. The size-based target rounds to the nearest village, with a minimum of one if a site fits and a ceiling of 64. |
| `candidateLimit` | Up to 12,000 distinct footprint positions across the primary and compact searches. With compact fallback enabled, the first search uses at most half the limit and the fallback has the remainder. |
| `flatnessWeight`, `accessibilityWeight`, `spaceWeight`, `landmarkWeight`, `surroundingsWeight` | 30%, 25%, 20%, 15%, 10%. Values are normalized by their sum. |
| `debug` | `false`. Overlay also requires `-Dastral.dev=true`. |

The 36 × 34 default leaves a 34 × 32 interior inside a future one-tile perimeter. Within that interior, the 25 × 17 inn can fit next to an 8-tile-wide strip for compact shops. A second row can fit the checked-in 11 × 12 and 10 × 9 houses with plaza space and a path between rows. The compact fallback assumes a smaller inn based on the 12 × 10 tavern example and two 8 × 8 cottages. Dedicated shop and blacksmith blueprints are still a Phase 2 layout decision. These are space estimates from the existing blueprints.

## Site selection

A seed-specific stream traverses a bounded permutation of top-left positions. Three summed-area tables make terrain rejection and scoring independent of a candidate's footprint area. Sites require continuous lowland within the playable border, a connected same-level corridor, and clearance from the Slime Nest and starting reservations. The flood fill avoids the Slime Nest and its immediate margin. Selected village buffers and corridors must be disjoint and meet center spacing.

Scores combine the amount of natural grass, the quality and walking distance of the approach, room around the buffer, hostile landmark clearance, and forest density. Each candidate can face any cardinal direction. The starter selection ranks entrances within the preferred walking distance first, then considers farther reachable sites. Ties use tile coordinates and the fixed entrance evaluation order. The compact search runs when the configured footprint produces no valid candidates. If neither search finds a site, the generation log and debug status report the failure and the world remains playable. Village dimensions and hard suitability limits remain in effect.

The starter is named Alderbrook to keep its identity distinct from the authored Astravale map. Settlement IDs use their top-left coordinates within the world, and layout seeds derive from the world seed and those coordinates.

## Persistence and chunk streaming

Each v12 save and multiplayer world descriptor contains every accepted plan, including the ID, name, type, theme, layout seed, elevation, starter flag, footprint, buffer, and exact entrance geometry. Loading reuses the stored sites and reconstructs the protected routes using the versioned world generator. Saves with an empty plan retain that result. Changing generation properties only affects newly planned worlds. Generator v11 and older keep their existing layout logic and construction keys. Authored worlds retain their existing flow.

The registry indexes the buffer and corridor against the existing chunk size. A village that spans multiple chunks is the same immutable record in each. Scenery and resource streaming continue to load their existing world-plan indices, which already exclude blocked placements. Chunk loading order has no role in selection or ID assignment.

## Debugging and verification

With `-Dastral.dev=true`, type `/settlements` to toggle the overlay or `/settlements status` to see the planning summary. The overlay shows yellow footprints, green buffers, blue corridors, center markers, entrance direction, ID, name, type, theme, dimensions, elevation, starter status, and cached spawn reachability. Development logging records rejection counts, selected scores, fallback use, and planning duration.

| Verification | Status |
| --- | --- |
| Java 21 source compilation | Passed |
| Seed and world-size matrix, including constrained terrain | Pending project-owner approval |
| Settlement counts, reachability, and determinism verification | Pending project-owner approval |
| Chunk reload, save/load, and multiplayer verification | Pending project-owner approval |
| Gameplay overlay and performance measurements | Pending project-owner approval |

## Phase 2 integration

Read `GeneratedWorld.settlements()` to obtain the registry. Use `getStarterSettlement()`, `getSettlementById()`, `intersecting()`, or `getSettlementsIntersectingChunk()` to find records without loading village entities. Use the footprint and seed to plan blueprint positions, plaza and decorations. Use the buffer to plan a palisade perimeter and the entrance's direction, width, corridor, and exterior connection tile to anchor the gate and road to the overworld.
