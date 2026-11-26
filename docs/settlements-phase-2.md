# Procedural village construction

Generator v13 uses Phase 1 settlement reservations to build furnished Temperate Grassland villages. A finalized layout contains an inn, two to four houses, a cobblestone plaza, connected dirt roads, a two-tile wooden gate, a palisade perimeter, service plots, and future interaction positions. The existing building system owns every wall, door, floor, and furnishing.

## Blueprint library

The planner discovers BuildingMaker exports in `maps/blueprints/`. Packaged builds include the repository exports and also scan the application's writable `maps/blueprints/` directory. Files are discovered in order, duplicate blueprint IDs are used once, and options are applied by blueprint ID.

| Role | Current presets |
| --- | --- |
| Inn | `inn_1`, assigned through the metadata sidecar |
| House | `house_1`, `house_2`, and `cottage` |
| Blacksmith | Reserved grass plot |
| General Shop | Reserved grass plot |

To add a preset, export it from BuildingMaker into `maps/blueprints/` with a unique ID. Use the category `house`, `inn`, `blacksmith`, or `general_shop`. If the export already uses a different category, add its ID to `maps/blueprints/settlement-metadata.json` and specify the intended role. For example, this entry would recognize a future export with ID `village_smith`.

```json
{
  "village_smith": {
    "role": "BLACKSMITH",
    "theme": "TEMPERATE_GRASSLAND",
    "entrance": { "col": 3, "row": 4, "facing": "SOUTH" },
    "placementWeight": 1,
    "npcAnchors": { "smith_work": { "col": 3, "row": 2 } }
  }
}
```

Merge the new entry with the inn entry already in the file. Dimensions, floors, walls, doors, and furnishings come from the export. Entrance coordinates are zero-based, relative to the blueprint, and refer to an exterior door. The planner can infer an entrance for straightforward buildings with a door between an interior floor and a clear exterior. Explicit metadata is preferable for buildings with several exterior doors. NPC anchors are optional and kept only when a player-sized body can reach the specified clear floor tile. Placement weights default to one. Generation uses the original exported orientation.

Both service plots default to **6 × 5 tiles**. Matching presets that fit and have connected frontage can populate newly generated layouts automatically. Restart the game before creating a world with newly exported presets, or use `/regenworld` in a v13 development world. Saved worlds keep their finalized layouts. An oversized or unavailable preset leaves a grass plot.

The registry checks service exports for reachable floor beyond the doorway with the same 32-pixel collision model used for the finished village. The layout search gives priority to placing both eligible services. If attempts with both services run out, it tries each independently and can finish with reserved grass plots. Generation diagnostics identify registered services for which the village found no usable placement.

## Layout and collision

The layout search uses the settlement seed and stable blueprint ordering. It varies the plaza position, lot positions, house count, and house variations. It reserves the gate apron and a perimeter before placing the inn, plaza, houses, and service lots on temporary occupancy data. Layout attempts can switch houses and service lots in the placement order. The search can reduce the house count to two or the plaza to 5 × 5 when the standard layout is too crowded. An exhausted search leaves the Phase 1 reservation as a clearing and records a diagnostic.

Dirt roads use bounded grid routing between the gate, the plaza, official blueprint doors, and both service plots. The main road widens where clear. Plaza cobble and roads use the existing outdoor terrain transitions. A bounty board position is reserved on the plaza. Potted plants use the existing construction catalog and are placed on available frontage and plaza edges. The collision check uses the same wall, door, and furniture geometry as the game and a 32-pixel player body. It checks the exterior-to-plaza route, roadway cells, service frontage, building doors, and reachable furnished interior floor space with operable doors. All blueprint furnishing coordinates, flips, rotations, and original door states carry into the construction snapshot.

The rectangular palisade uses the shared `PalisadePerimeter` planner and the normal connection masks. Its two-part gate starts open. The gate and regular doors use existing game interactions and save states.

## Configuration

Set Java system properties with the `astral.village.` prefix.

Generator v14 reserves the plaza first, starting at the settlement center. Fresh sites target a 36 × 44 tile settlement and a 17 × 11 tile plaza. The planner shifts or reduces the plaza as needed to preserve building access. A particularly tight site can use the compact layout search. Dirt shoulders and yard patches use the terrain's existing path texture and are derived from the saved layout and settlement seed. Saved v13 worlds keep their original terrain and plaza.

| Property | Default |
| --- | --- |
| `minHouses`, `maxHouses` | 2, 4 |
| `plaza`, `plazaDepth` | 17 × 11 tiles in v14, 7 tiles square in v13 |
| `mainRoad` | 2 tiles wide where space permits |
| `clearance` | 1 tile between lot rectangles |
| `plotWidth`, `plotHeight` | 6, 5 tiles |
| `attempts` | 320 layout attempts per settlement |

These settings affect layout generation inside the existing Phase 1 footprint. The world generator retains the Phase 1 site-selection settings.

## Persistence and streaming

Village layout version, building blueprint IDs and positions, road tiles, plaza, gate coordinates, plot metadata, and anchors are pinned in the existing world generation descriptor. Live building elements, furnishings, removed items, and door states remain in the existing construction snapshot. Save loading replays the pinned terrain and reads the saved construction state without consulting the blueprint collection. Version 12 and earlier saves retain their generator version.

The live structures are global construction records, drawn and collided through the existing local caches. The world-level plan is applied once before any terrain chunks bake. A multiplayer host sends the pinned layout and current construction snapshot on join and includes authoritative door states in subsequent snapshots. Editing construction remains single-player.

With `-Dastral.dev=true`, use `/settlements` for the overlay or `/settlements status` for a summary. The overlay shows the initial footprints, blueprint IDs, plaza, plots, road surfaces, gate, and anchor positions. The tile and construction data remain available to Phase 3 through `GeneratedWorld.village(id)` and the existing settlement registry.

## Changes

| Files | Responsibility |
| --- | --- |
| `VillageBlueprints.java`, `maps/blueprints/settlement-metadata.json` | Blueprint discovery and role, entrance, weight, and anchor metadata |
| `VillageConfig.java`, `VillagePlanner.java`, `VillageNavigation.java` | Layout search, road routing, construction planning, and geometry validation |
| `VillageLayout.java`, `GeneratedWorld.java`, `WorldConfig.java`, `WorldGenerator.java`, `WorldSettings.java` | Versioned plan data, generator integration, and persistence |
| `BuildSystem.java`, `Gamepanel.java`, `SaveStore.java` | Initial construction snapshot, saved edits, and world installation |
| `GameServer.java`, `GameClient.java`, `JoinAccepted.java`, `SnapshotBuilder.java`, `WorldSnapshot.java` | Host construction and door-state replication |
| `SettlementDebugOverlay.java`, `docs/procedural-world.md`, `docs/settlements-phase-2.md` | Layout diagnostics and documentation |

## Phase 2 verification

The approved headless checks constructed 20 villages across default, compact, and larger worlds. Every Phase 1 reservation produced by the sampled seeds yielded a validated Phase 2 layout. At 100 × 100, seeds 0, 7, and 42 produced no Phase 1 reservation under the existing site rules. The constrained 48 × 48 seed-42 world also had no reservation.

Deterministic regeneration, encoded plan round trips, terrain replay, the actual character save/load path, gate collision, construction snapshot replication, and chunk traversal passed. The save check preserved a closed gate and a removed furnishing. The replication check exercised the payload and receiving logic locally.

On the default seed, median headless generation time was 22.07 ms for v12 and 37.69 ms for v13. Rendering the same camera position over the empty v12 reservation took 7.22–7.35 ms median. The furnished v13 village took 12.85–14.75 ms median, with a 13.08–19.96 ms 95th percentile. These are software-rendered frame-work measurements. The full live multiplayer session, hardware-accelerated FPS, and service placement with the future production exports remain unverified.

The service blueprint follow-up updated `VillageBlueprints.java`, `VillageNavigation.java`, and `VillagePlanner.java`. The Java 21 compile and headless fixture checks passed. An inaccessible Smith export left a grass plot while the valid Shop export placed. Two valid exports filled both plots, produced repeatable layouts, and left pinned saves intact. Another run produced 17 validated villages across nine seed and size configurations. The disk-save, chunk traversal, and replicated gate collision checks also passed.

The follow-up measured default-seed v13 generation at 38.32 ms median and software rendering at 12.43–13.56 ms median. The village layout, entrance, and gate data are ready for Phase 3 consumers. Actual Smith and Shop exports, desktop FPS, and a live multiplayer session remain unverified.
