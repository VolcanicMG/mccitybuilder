# City Builder for MineColonies design (mod id `mccitybuilder`, formerly ColonyPlanner)

An overhead, RTS-style planner for MineColonies (NeoForge 1.21.1, MineColonies 1.1.1285+, Structurize 1.0.832+; internals below were read from 1.1.1403).
It reuses MineColonies' and Structurize's own placement and work-order machinery; it adds no server logic.

## Phase 0 spike: findings (javap on the pack jars)

### Hut placement (Structurize build tool → MineColonies survival handler)

- Client sends `com.ldtteam.structurize.network.messages.BuildToolPlacementMessage(HandlerType, handlerId,
  structurePackId, blueprintPath, BlockPos pos, RotationMirror)` (`sendToServer()` from ldtteam-common's
  `IServerboundDistributor`). The build tool window (`WindowExtendedBuildTool`) builds it with
  `HandlerType.Survival`, the handler id and `blueprintPath = packMeta.getSubPath(blueprint.getFilePath().resolve(
  blueprint.getFileName() + ".blueprint"))`.
- Server: `onExecute` → `BlueprintPlacementHandling.handlePlacement`: if the server lacks the pack it asks the client
  for the blueprint (`ClientBlueprintRequestMessage`), else loads it through `StructurePacks.getBlueprintFuture` and
  `ServerFutureProcessor`, then for Survival calls `SurvivalBlueprintHandlers.getHandler(handlerId).handle(...)`.
  **No item-in-hand, reach, distance or line-of-sight check in Structurize.**
- MineColonies registers `com.minecolonies.core.placementhandlers.main.SurvivalHandler` with id `"minecolonies"`.
  Its `handle` checks, in order:
  1. client-only (custom) packs refused (`structures.nocustomhuts`);
  2. `IColonyManager.getClosestColony(level, pos)` and `colony.isCoordInColony(level, pos)`;
  3. `colony.getPermissions().hasPermission(player, Action.MANAGE_HUTS)` (`placement.noperm`);
  4. town hall: `isFarEnoughFromColonies`; other huts: the whole blueprint inside the colony (`isBlueprintInColony`);
  5. the hut block in the player's inventory unless creative (`InventoryUtils.findFirstSlotInItemHandlerWith`), and
     the item's `ColonyId` component matching the colony (`buildtool.wrongcolony`);
  6. places the hut block, `AbstractBlockHut.onBlockPlacedByBuildTool`, posts `BlockEvent.EntityPlaceEvent`,
     removes one hut item, sets the building's pack / blueprint path / rotation, places construction tape.
  It does **not** create a work order: the hut stands at level 0.
- **Result: nothing blocks placing from a detached camera.** The player's position is only used for sounds and
  messages. No server-side workaround (and no server half of this mod) is needed.

### Build requests and the work-order queue (MineColonies)

- `BuildRequestMessage(IBuildingView, Mode BUILD | REPAIR | REMOVE, BlockPos builder)`: BUILD calls
  `IBuilding.requestUpgrade(player, builder)` (level 0 → 1 is the initial build), REPAIR `requestRepair`, REMOVE
  `requestRemoval`; with a pending work order it removes it instead. `BlockPos.ZERO` = no particular builder.
  It extends `AbstractBuildingServerMessage` → `AbstractColonyServerMessage`: colony by id + dimension, the
  message's `permissionNeeded()` checked against the colony permissions, optional owner-only. No distance check.
- `WorkOrderChangeMessage(IBuildingView anyBuildingOfTheColony, int workOrderId, boolean remove, int priority)`:
  remove → `WorkManager.removeWorkOrder`, else `setPriority`. `WorkManager` hands out work orders by priority
  descending (`Comparator.comparing(getPriority).reversed().thenComparing(WORK_ORDER_COMPARATOR)`).
- `BuilderSelectWorkOrderMessage(builderHutView, workOrderId)`: the builder claims that work order.
- Client data: `IColonyManager.getClosestColonyView / getColonyView(id, dim)`, `IColonyView.getWorkOrders()`
  (`IWorkOrderView`: id, priority, type BUILD/UPGRADE/REPAIR/REMOVE, current/target level, display name,
  `isClaimed`, `getClaimedBy` = builder hut pos, `getStage`), `getClientBuildingManager().getBuildings()/getTownHall()`,
  builder huts are `BuildingBuilder.View` (`getWorkerName`).
- Hut window: `IBuildingView.openGui(boolean)` opens the BlockUI window client-side.

### Blueprint preview

- `RenderingCache.queue(String key, BlueprintPreviewData)`: Structurize renders every queued preview in the world
  from the current camera. `BlueprintPreviewData(false)` (no server sync), `setBlueprint`, `setRotationMirror`
  (rotates the blueprint), `setPos`, `setGroundOffset`. The build tool uses key `"blueprint"`; the planner uses
  `"mccitybuilder"` so both coexist.
- Hut blueprints: `StructurePacks.findBlueprintFuture(pack, predicate, registries)`; the planner takes the level-1
  blueprint whose primary (anchor) block is the hut (`getFileName().endsWith("1")`), cached per pack and hut.
- Ground: the build tool's default ground style sets `groundOffset = getGroundAnchorOffset(bp, 1) - 1`, and
  `setGroundOffset` *shifts the existing pos* (`pos = pos.below(old).above(new)`, so it NPEs with no pos). The
  planner never calls it: its anchor is the looked-at block raised by `getGroundAnchorOffset(bp, 1) - 1` (PgUp/PgDn
  adjust), set with `setPos`. Order: `setBlueprint` → `setRotationMirror` → `setPos`, and nothing is queued until
  the blueprint is loaded and the cursor hits the ground (`getBlueprint()` also returns null while pos is null).
- Fail-safe: every planner entry point (tick, frame, world render, screen handlers) runs through `Planner.guard`;
  an exception is logged once, our preview is removed and planner view exits (camera, HUD, hand restored).

### Camera

- Least invasive, no mixin: a client-only `Marker` entity set with `Minecraft.setCameraEntity`, moved every frame
  (`RenderFrameEvent.Pre`, old position = new so no interpolation lag). The player is not the camera entity, so its
  body renders where it stands; movement input stops because a screen is open (`setScreen` releases all keys).
  Chunk culling and sections follow the camera; the pan target is kept within the player's render distance.
  `RenderHandEvent` and `RenderGuiLayerEvent.Pre` are cancelled while planning.
- One height reference: `TerrainFollow.baseline()`, the median surface (no leaves) on a 4-block grid within 28 blocks
  of the camera's x/z, sampled at 4 Hz, moved only when the sample differs by more than 4.5 blocks and eased with a
  1.2 s time constant. It depends neither on the camera's height nor on where the centre ray lands (the old
  centre-hit reference fed back into the height: endless bobbing). Scroll limits (min / 160), the render-distance
  ceiling (`limitCeiling`, only when it binds, 2-block deadband), the remembered height and the fog / border
  "height above ground" all use it; terrain follow (default on) shifts the altitude by its per-frame change. The
  centre hit is only for zoom-to-cursor, the turn pivot and pan speed.
- Column heights come from `planner/Columns`: clients only receive the WORLD_SURFACE and MOTION_BLOCKING heightmaps
  (`Heightmap.Types.sendToClient`); a client chunk's MOTION_BLOCKING_NO_LEAVES map exists but stays empty and reads
  minBuildHeight. "Ground" is therefore MOTION_BLOCKING walked down past leaves and non-solid, fluid-free blocks
  (at most 40). Using NO_LEAVES made the baseline about -64 in a real game: the zoom-out cap sat ~30 above the land
  and the zoom-in floor underground.
- The per-frame loop is `planner/CameraRig` (pure, driven by a `World` of column heights): baseline sampling at 4 Hz,
  terrain follow, ceiling, then `DroneCamera.step` with two surface inputs (leaves included), both continuous in x / z
  so moving or orbiting never steps them by a whole block (whole-block window edges were the jitter near terrain):
  the **clearance** obstacle (columns within 2 blocks of the drawn and target position at full height, then 1 block
  lower per block out to 4; and every 4 blocks ahead along the drawn camera's own last movement - pan, orbit or
  glide - up to one frame + 1.5 s + 4 blocks, at most 64; nothing ahead while it isn't moving, so turning in place
  never reacts to what the view sweeps across), which lifts the camera through the clearance (a critically damped
  spring toward the need, acceleration capped at 150 blocks/s², held 0.6 s before it releases) and the speed cap; and
  the **hard floor**: 2.1 above the column under the drawn camera (clear of two-block plants, which the heightmap skips), 2 lower per block of distance for the columns
  within 2 (never inside one), applied before and after the frame's move. Where the move would need more climb than
  the vertical cap allows this frame (a wall), the drawn x / z is held while the clearance climbs; anything less is a
  climb, so the hold no longer toggles over small bumps. The full 3-block clearance comes from the eased path. The
  vertical cap is max(16, 3 x height over the obstacle, 8 x the remaining gap) blocks/s. Pan speed is from the
  altitude above the terrain baseline (minus a turn's held follow), not the screen-centre hit, so looking at a hill
  doesn't slow it. While a turn holds terrain follow back, the ceiling and the saved height use the baseline minus
  the held change; yaw-only turns keep the current distance to the pivot, and a turn clamped by the bounds moves the
  pivot with the camera (it slides along the edge at the same radius). The zoom minimum is
  `max(baseline, last floor) + minHeight`. SelfCheck runs the rig end to end (open, zoom fully out / in, flat / hill /
  tower / trees, panning into a 60-block wall) and measures jitter (orbits beside steps and over trees, an orbit into
  the box edge, pans along a ridge, over trees and past a hill).
- No jumps: `DroneCamera.y()` / `camX()` / `camZ()` (what is drawn and picked from) follow the targets at capped
  speeds (vertical max(16, 3 x height above local terrain) b/s; horizontal max(32, 6 x height, 1.5 x pan velocity)),
  so clamps, turns and any remaining discontinuity glide. A pivot farther than 4 x its height below the camera turns
  in place; zoom-to-cursor shifts at most 2 x the altitude change; a terrain sample with under half its columns
  loaded keeps the previous value; clearance (3 blocks above the highest non-leaf column within 3) eases at 0.2 s.
  Shift multiplies the pan speed (`fastPanMultiplier`).
- Placing a hut / decoration: the pick ray stops on tall grass, flowers and snow layers (OUTLINE clip), so the ground
  under the cursor is the hit block settled down past blocks that aren't ground (`Columns.settle`, the same rule the
  line tools' column heights use); the ghost then stands on the soil, not one up on the grass.
- Drone camera (`planner/DroneCamera`, pure): position + yaw + pitch; the user owns the altitude. Scroll changes only
  the altitude (11% of the height above the terrain baseline per notch, ≥ 1 block, clamped to
  ground + `minHeight` (10) .. ground + 160, eased ~0.12 s; the clamp is on the target, so it glides into the limit).
  WASD / edge pan move horizontally relative to yaw at `panSpeed` per 20 blocks of height, ≤ 0.1 s acceleration,
  immediate stop. Q/E (`turnSpeed`, 90°/s) and right-drag (a right press that moves ≥ 4 px; a shorter one is the back-out click, on release) turn and tilt around the ground point at the screen centre
  (ray hit when the turn starts; in place with no hit): the camera keeps its height and swings to the horizontal
  distance the pitch needs, so that point stays centred. Terrain never changes the altitude; a clearance offset
  (eased ~0.15 s) lifts the camera 3 blocks above the highest surface within 3 blocks while it is needed.
  `followTerrain` (opt-in) carries the altitude with the smoothed ground. Bounds: the player's loaded area and the
  colony's claimed chunks + 32 blocks. Entry: 30 blocks above the ground at the player, 60° down, player's yaw.
- Ray picking: the ray through the mouse from the camera's yaw / pitch, the options FOV (vertical) and the window
  aspect (`planner/CameraMath.ray`), then `Level.clip` from the marker's position.

### Creative placement (decompiled, Structurize 1.0.832 / MineColonies 1.1.1403)

- The build tool sends `BuildToolPlacementMessage` with `HandlerType.Complete` (paste) or `Pretty` (paste with
  "pretty" placement) for creative players; `Survival` otherwise (`WindowExtendedBuildTool.handlePlacement`).
- Server: `BlueprintPlacementHandling.process` has **no creative / permission check of its own** for Complete or
  Pretty. For a hut anchor (`ISpecialCreativeHandlerAnchorBlock`) it calls `AbstractBlockHut.setup(...)`, then pastes
  through `CreativeBuildingStructureHandler` (`fancyPlacement` = Pretty).
- **Pretty is what the planner sends** (place, and "build now" on an unbuilt hut). Fancy placement resolves the
  markers: `SubstitutionPlacementHandler` leaves the world block, solid substitution → `getSolidBlockForPos` fill,
  fluid substitution → the dimension's fluid, tag substitution → its replacement block, MineColonies'
  `SolidPlaceholderPlacementHandler` → its replacement, and `WayPointBlockPlacementHandler` removes the block and
  registers a colony waypoint instead.
- Pretty `setup` (creative or not): `canPaste` (colony at the anchor or a town hall, `Action.PLACE_HUTS`, `canPlaceAt`)
  unless `blueprintBuildMode`; `destroyBlock(pos, true)` (drops whatever is there, incl. an existing hut and its
  inventory), places the hut, `onBlockPlacedByBuildTool` → `setPlacedBy` → `addNewBuilding` (building registered),
  sets pack / path / rotation and the level parsed from the path. **The parse reads the second-to-last character**
  (`substring(len - 2, len - 1)` of `baker3`) → `NumberFormatException` → **level 1 for any blueprint level**. The
  paste then skips the anchor (`HutPlacementHandler.doesWorldStateMatchBlueprintState` = same state), so the hut's
  schematic data from the blueprint is never applied and nothing raises the level afterwards.
- Complete + creative: `setup` returns at once; `HutPlacementHandler` calls `setPlacedBy` only for fancy placement, so
  a Complete paste of a new hut places the block **without registering a building**, and placeholders / waypoint
  blocks stay. Over an existing hut the anchor is skipped and the level is not changed.
- Without the server part, repair in creative stays a work order for the same reason, and a Pretty paste would not clean old placeholders
  anyway: the substitution handlers count a world block equal to the blueprint's placeholder as already placed.
- Without the server part (see Instant creative builds), upgrade in creative: a built hut gets a normal work order (Pretty would reset it to level 1 and spill its inventory;
  Complete leaves placeholders and the old level). An unbuilt (level 0) hut gets a Pretty paste of its level-1
  blueprint.
- The planner pastes only when the client player is in creative (the gate the build tool's UI applies). The
  server-side gaps above are MineColonies'/Structurize's, not opened further by the planner.

### MineColonies 1.1.1420's building-message range check (server part, `mixin/BuildingMessageRangeMixin`, `server/PlannerRange`)

- 1.1.1420 made `AbstractBuildingServerMessage` (46 messages: `BuildRequestMessage`, `BuilderSelectWorkOrderMessage`,
  hire / fire, hut inventory and transfer messages, ...) implement `IRangeRestrictedPacket`: its final
  `onExecute(IPayloadContext, ServerPlayer, IColony)` returns silently unless `isInRange(player.blockPosition(),
  building.getID())` (interface default: `distSqr <= 225`, `getMaxRange` unused). The planner's player stands still
  while the camera flies, so every building action beyond 15 blocks (Build / Upgrade / Repair / Remove, BuildUp, the
  build request after placement, queue builder picks, MineColonies' hut windows opened from the planner) was lost.
- Mixin (config `mccitybuilder.mixins.json`, `[[mixins]]` in `neoforge.mods.toml`, no refmap: NeoForge 1.21.1 runs
  Mojang names and MineColonies isn't obfuscated): MixinExtras `@WrapOperation` on the `INVOKE`
  `AbstractBuildingServerMessage.isInRange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Z` inside
  `onExecute(Lnet/neoforged/neoforge/network/handling/IPayloadContext;Lnet/minecraft/server/level/ServerPlayer;Lcom/minecolonies/api/colony/IColony;)V`:
  the original result, or `PlannerRange.planning(player, colony)`. Only the distance test changes; the message's
  permission checks (`AbstractColonyServerMessage`) run before and its own handler after. `require = 0`, config not
  required: 1.1.1403 has no such call and the mixin just doesn't apply.
- `PlannerRange.Open(colony)` (play-to-server, protocol 11): sent when the planner opens (its colony id) and closes
  (0). The server records it only for a non-spectator member with hut access of that colony (PlanShare's member
  rule), with the dimension; `planning` needs the same colony id and dimension, the player standing inside that
  colony (`IColony.isCoordInColony`, the planner's own rule: it closes when they leave) and re-checks membership.
  The client also sends the close from `Planner.fail()`'s last-resort path. Cleared on
  close, logout, dimension change and server stop. Scoped to the planned colony, so the flag can't widen another
  colony's range; a forged flag skips only the distance test for a colony the player may already manage.
- Client: on 1.1.1420+ (the interface class is present) `BuildUp` sends its level orders only while the planner is
  open and the server has City Builder, instead of losing them to the range check (and then giving the target up).

### Instant creative builds (server part, `server/InstantBuild`)

- An optional play-to-server payload (`mccitybuilder:instant_build`, registered `optional()`): clients and servers
  without the mod still connect; the client uses it only when `hasChannel` says the server has it and the player is
  in creative, else it falls back (Pretty paste for placing, work orders for built huts).
- Re-checked again on the server thread once the blueprint has loaded (player still creative and permitted, the
  building still absent / at the expected level). One paste per player and per position at a time (stale after
  5 min); per-player state is dropped on logout. Every chunk under the footprint must be loaded and owned by the
  colony (`ColonyUtils.getOwningColony`, MineColonies' own rule), for all modes. Before anything changes, a NeoForge
  `BlockEvent.BreakEvent` is posted for every block that will be replaced and one `EntityPlaceEvent` per chunk that
  gets blocks placed into air; any cancellation (claims, protection mods) aborts the whole paste. Side effects,
  accepted for a creative-only tool: listeners that react to breaks (quests, stats, vein mining) see thousands of
  synthetic breaks, and the events fire when the paste is queued, a few ticks before the blocks change. Running
  pastes lock their footprint chunks, so overlapping pastes can't interleave; a hut placed for a building that then
  fails to register is put back. Block entity data that only operators may set (signs, spawners) is dropped unless
  the player may use game-master blocks. Place paths are normalised (`\` to `/`) first, then must be relative, without `..` or `:`, not `scans/`, resolve
  inside the pack and carry the requested level digit; packs under the server's `blueprints/clients/` (client-synced)
  are refused by absolute path. Command,
  structure and jigsaw blocks are never pasted. Place requires `PLACE_HUTS` as well, a replaceable block at the
  anchor and a level within the hut's max, all checked before the hut is placed.
- Server checks, all re-done there: creative, a 1 s per-player rate limit, a loaded position, a colony there with
  `MANAGE_HUTS`; upgrade = current + 1 <= max, repair = current >= 1, place = no building there yet, a hut anchor,
  the footprint corners in the colony and `canPlaceAt`. Rejections are logged, nothing is sent back.
- Paste: the target level's blueprint (the building's own pack / path / rotation for upgrade and repair), rotated;
  every position where `PasteRules.decide` says SKIP (the hut block, or the world already has exactly that block state) or
  KEEP (storage: a `Container` block entity or an item handler on any side, empty or not, or a hut block;
  other block entities such as beds, signs and banners are replaced) becomes Structurize's
  substitution block, which fancy placement leaves untouched; the primary offset is restored afterwards.
  `PlaceStructureOperation` with a `CreativeStructureHandler` (fancy) subclass whose `onCompletion` finishes.
- Finish = `AbstractWorkOrder.onCompleted`: the blueprint's `blueprintDataProvider` tile data goes to the hut's block
  entity (`readSchematicDataFromNBT` -> `onUpgradeSchematicTo` -> `upgradeBuildingLevelToSchematicData`: corners,
  level, `onUpgradeComplete`); if the hut has no such data, the builder's fallback `onUpgradeComplete` (1.1.1285 has
  `(int)`, 1.1.1368+ `(Blueprint, int)`: `InstantBuildPaste.upgradeComplete` picks by reflection) +
  `setBuildingLevel`. Then every block in the footprint goes through `IBuilding.registerBlockPosition` (racks, beds,
  module blocks), as the builder's `BuildingStructureHandler.triggerSuccess` does.
- Place first puts the hut block and calls `onBlockPlacedByBuildTool` (registers the building at level 0), then the
  same paste and finish take it to the chosen level.

### Creative build mode and free materials (protocol 11, `server/FreeMaterials`)

- Client config `creativeBuildMode` (INSTANT default, BUILDERS_FREE, BUILDERS), cycled in the placing, selected-hut,
  road / wall and plan panels while in creative. `Planner.instant()` (creative and INSTANT) replaces `creative()` at
  every "paste now" branch: place, Upgrade / Build, Repair, Build all, road / wall Build (DECO vs DECO_ORDER) and
  `BuildUp` (which ran only outside creative). Move, Remove, Clean and decoration Move / Repair / Delete stay
  creative-instant. Builder modes show the builder picker and take the survival paths.
- Hut placement in a builder mode uses MineColonies' survival handler (verified in 1.1.1403 `SurvivalHandler.handle`:
  no hut item in the inventory is accepted for a creative player, `new ItemStack(hut)` stands in; `reduceStackInItemHandler`
  then takes one only if the inventory holds one). Build all counts every hut as held and skips the research check.
- `FreeMaterials.Fund(sites, window)` (play-to-server, up to 16 positions): sent just before the order-making
  messages in BUILDERS_FREE, one message per batch (Build all's huts, `BuildUp`'s due levels of a tick, a piece
  batch). `window` = the order comes from a MineColonies window (Upgrade's `WindowBuildBuilding`, the survival
  decoration window); otherwise a request already on its way (the placement whose build request follows within the
  15 s building-view wait, `BuildUp`'s next level, Repair, a DECO_ORDER request or piece batch). The server keeps a
  mark (dimension, colony at the site, site, sender, highest order id at that moment, kind) only for a creative
  sender with `allowed(UPGRADE)` (MANAGE_HUTS), at most 20 messages / s and 256 marks per player; a waiting mark at
  the same site is renewed (with the new kind).
- Every 40 ticks: an unbound mark binds the lowest order id at its site above the stored id and not bound by another
  mark (`QueueOrder.fundedOrder`; ids only grow, so an older order there is never taken), or goes after 60 s (a
  sent request) / 5 min (a window) (`QueueOrder.fundExpired`); a bound mark goes when its order is gone (built or
  cancelled) or its colony is. Known gap: a window closed without ordering leaves its mark for up to 5 min, and an
  order anyone makes at that exact site in that time is funded (still only while the marker is online, creative and
  permitted). When the marker is online, in creative and still `allowed`, and the order's claiming builder hut
  (`AbstractBuildingStructureBuilder`) has that order as its current one, the open `IDeliverable` requests (not
  `Food`, not `MinimumStack`) of its first loaded builder and of the hut itself are filled: the builder's own list
  (tools, some stacks) and `getOpenRequests(-1)`, where MineColonies 1.1.1420 files most of an order's materials
  (live-verified: furnace, planks, bed, door…). That hut list also holds the builder hut's minimum-stock requests
  (`MinimumStockModule` files `MinimumStack` there) and leftovers of earlier, unfunded orders, so from it only items
  the current order still needs are filled, at most that many: the `BuildingResourcesModule`
  (`getFirstModuleOccurance`) `getNeededResources()` entry with the same item and components
  (`ItemStack.isSameItemSameComponents`), its `getAmount()` (MineColonies lowers it as blocks are placed; its
  `available` is only refreshed for views, so it isn't used). Each is filled the way MineColonies'
  creative fulfil does it (`RequestWindowCitizen` → `TransferItemsToCitizenRequestMessage` +
  `UpdateRequestStateMessage(OVERRULED)`): `IRequestManager.overruleRequest(token, stack)` with the request's first
  display stack (if it matches) at the requested count, then, only if that returned, those items into the citizen's
  inventory (what doesn't fit is dropped). Each mark's step is wrapped (a `RuntimeException` is logged once per mark
  and retried next round), so a MineColonies failure can't stop the server tick.
- While a funded order runs, materials taken out of the builder hut are asked for again and filled again (capped at
  what the order still needs), the same as MineColonies' own creative fulfil.
- Marks are `SavedData` in the overworld (`mccitybuilder_funded`), so orders stay funded across restarts.

### Moving and removing (server part, protocol 4)

- `Request` carries a source position and rotation (`from`, `fromRot`); `PieceBatch` a mode instead of a survival
  flag. Modes: MOVE (a building), DECO_DELETE, DECO_MOVE, DECO_REMOVE_ORDER (survival).
- MOVE: creative, MANAGE_HUTS + PLACE_HUTS, the source building exists at its level (>= 1), is not the town hall and
  has no parent or children, the target has no building, both in the same colony; the source's own pack / blueprint
  at its level; then every PLACE check at the target (hut anchor, replaceable, `canPlaceAt`, level within max,
  footprint chunks loaded + owned, break / place events all or nothing) and the source footprint's chunks loaded,
  owned and locked with the target's; both positions busy-marked. The new building is placed and pasted exactly like
  PLACE (abort = nothing lost: the old building is untouched until the paste completed), then `moveFinish`: every
  item handler in the old footprint (the hut's inventory included) is emptied into the handler at the same
  blueprint-relative position of the new one (`newPos = pos + (oldRot.calcDifferenceTowards(newRot)).applyToPos(old -
  from)`; the rotation difference is checked with `add`, else inverted), leftovers go to the new hut's inventory, then
  the player's inventory, then are dropped at the player; each `IAssignsCitizen` module of the old building hands its
  citizens to the module of the same class in the new one; the custom name is copied; `destroy()`, the old hut block
  removed, then `delete` over the old footprint. Module settings are not carried (said in the chat summary).
- `delete` (DECO_DELETE, and a move's retirement): only blocks that still equal the blueprint's state go
  (`PasteRules.remove`): never a hut, storage that still holds items, or an item-holding entity's support; an emptied
  container goes; one BreakEvent per block before anything changes, all or nothing; removed top down.
- Snapshots (`server/Snapshots`): every creative paste (PLACE, DECO and so road / wall pieces, the new site of MOVE
  and DECO_MOVE) first stores its footprint box as it stands (block states and block entity data, no container
  contents; cells the paste keeps marked untouched; a decoration's block that already stood there counts as its own, so an
  older placement's removal leaves it, and its own restore doesn't touch it), one compressed NBT per placement under
  `<world>/data/mccitybuilder/snapshots/<sha1 of key>.nbt` (key: dimension + record key, or dimension + colony + hut
  position). DECO_DELETE and a move's old site restore it instead of `delete` when it exists: only non-placeholder
  cells the paste may have changed, never a cell inside another live record's box (`BuiltRecords` keeps boxes for
  records added since) or a building's corners, a hut or an item-holding entity's support; liquids drained first;
  storage now holding items hands them to the player (or drops them at the player) first; break events per removed
  block and a place event per chunk, all or nothing; placed bottom up; the file is deleted afterwards. Older
  placements (no file) and builders' pieces keep match-and-refill: a snapshot over them that holds mostly their blocks
  (`InstantBuildClear.holds`; air and soil don't count) is newer, its cells stay, and it takes the refill over as its
  "before", so nothing comes back when it goes; any other is older and doesn't keep their blocks standing. Survival is unchanged (a REMOVE order drops the file). Over 262,144
  cells, or with the folder over 512 MB, no snapshot is taken (logged). Consequence (measured on a hill, smoke_builtt_builders): taking down a road builders
  built (orders) leaves the land they cut away above its deck and refills only to the deck's foot, so the land is lower
  than before (67 -> 65 there); an Instant road taken down restores it exactly. The builder-T smoke puts the land back with a
  vanilla clone (kept underground: above the site the planner would take the copy for the ground) before its second part.
- DECO_MOVE: the DECO paste at the target, then the container copy and the matching delete of the old (from +
  fromRot). DECO_REMOVE_ORDER: MineColonies' `WorkOrderDecoration` with REMOVE (the builder removes whatever stands
  at the blueprint's solid positions), MANAGE_HUTS, owned chunks, one order per location, the 64 open-order cap.
- Client: a Move button on a built building (creative + server part; off for the town hall and parent / child
  buildings): the hut goes out as a ghost at the building's level, placed like a new hut (rotate, mirror, nudge),
  confirm sends MOVE. Removing a built road / wall record (Del / Remove) also takes its stored pieces down: creative
  DECO_DELETE batches, survival DECO_REMOVE_ORDER batches with the warning. Decorations placed from the palette
  leave the plan when built, so they have no record to move or delete from the planner (the server modes are there
  for a later entry point; decoration controllers aren't read on the client).

- Only what City Builder built: `server/BuiltRecords` (per-dimension `SavedData`) records every decoration / piece
  placed (DECO completion, DECO_MOVE's new spot) or ordered (DECO_ORDER) as colony | pack | path | anchor | turn
  (`PasteRules.recordKey`). DECO_DELETE, DECO_MOVE and DECO_REMOVE_ORDER need an exact record (removed on success or
  when the removal order is placed), refuse a footprint that overlaps any building's corners, a hut block or storage
  with contents (`touchesOthers`), a removal order needs the decoration mostly standing (half its solid blocks), and
  removal orders count toward the 64-order cap. A move's source and target footprints may not overlap
  (`PasteRules.overlap`); the one loaded blueprint is turned to the source's rotation for its footprint and the
  clean-up, to the target's for the paste. A claim refusing the clean-up after a move leaves the move done and says
  "old site partly kept". The client has no list of those records yet (palette decorations still aren't selectable
  for move / delete; a sync on planner open would give that).
- Built segments freeze the pieces their accepted batches actually sent (`PlanView.batchSent`), never a later layout.

### Decorations, cleaning, entities (phase A)

- Palette: after the hut categories come "Deco: <folder>" categories, one per folder of the style pack holding
  blueprints whose anchor is not a hut (folders found by walking the pack, each folder's blueprints loaded with
  `StructurePacks.getBlueprintsFuture` in the background; a folder appears once loaded and non-empty). A scrollable
  name list (wheel over the palette); search filters it. Ghost, rotate, mirror, height and materials as for huts.
- Creative: the server part's DECO mode (same checks as PLACE: path, pack, footprint chunks, events, storage and huts
  kept; the anchor must not be a hut; no building is registered), else Structurize's own Pretty paste. Survival
  (verified in `SurvivalHandler`): a non-hut anchor makes MineColonies send `OpenDecoBuildWindowMessage`, so the
  planner sends the normal Survival placement and MineColonies' decoration build window opens (builder work order).
- Instant creative upgrade / repair remove the building's queued work orders (`WorkManager.removeWorkOrder(id)`,
  what `WorkOrderChangeMessage` does) when the paste is queued.
- Entities: Structurize's placer only spawns blueprint entities (deduplicated) and never removes any (verified in
  `StructurePlacer`). Entities holding items in the footprint (filled item frames, armour stands with gear,
  container entities, anything with an item handler) keep the blocks they occupy, the block under them and, for
  hanging entities, the block they hang on (KEEP).
- CLEAN (creative, server part): Structurize substitution / solid / fluid / tag substitution blocks and MineColonies
  waypoint blocks in the building's current-level footprint become the blueprint's block there, or, where the
  blueprint itself has a placeholder, the fill (`BlockUtils.getSubstitutionBlockAtWorld`), the dimension's fluid or
  air; waypoints are registered with the colony. Same permission, footprint, rate-limit and break-event checks.
- Border fog: drawn with a fog-less shader after the level, so each vertex is fogged on the CPU with the terrain fog
  the planner set (cylindrical distance, linear mix to the fog colour). The bright pass still shows through water on
  Fabulous (the composite keeps water depth in another target); not fixed.

### Overlay (`client/OverlayView`, `planner/Overlays`)

- One combined overlay, always on (no switcher); client config `showCitizens` / `showStaffing` (default on) hide
  parts of it. Rebuilt from the client colony view at most 4 times a second; positions from the citizen entity when
  loaded, else `ICitizenDataView.getPosition()`.
- Staffing: per hut, the `WorkerBuildingModuleView`s' assigned citizens vs `getMaxInhabitants()` as an "a/b" label
  (red none, amber under, green full; a label overlapping one already drawn is skipped, labels fade above 90 blocks)
  and red / amber boxes around unstaffed / under-staffed huts.
- Citizens: a marker in a stable colour per job id; hover = name, job, "needs help" (blocking interactions); click =
  MineColonies' `MainWindowCitizen`.
- Builders: instead of a citizen marker, a hammer badge (drawn last, above the dots, and hit-tested first); their
  claimed work order's site boxed in cyan with a faint line from the hut; the badge tooltip lists up to 8 waiting
  materials from the hut's `BuildingResourcesModuleView` (DONT_HAVE / NEED_MORE / IN_DELIVERY, amount - available);
  clicking it selects the builder's hut.

- Citizen markers and builder badges are drawn only at a live citizen entity on the client (`Overlays.showCitizen`;
  the entity must be a citizen entity with this citizen's id, alive). Verified in 1.1.1403: `ICitizenDataView
  .getPosition()` is `CitizenData.lastPosition`, set by the server while the entity ticks but only sent with a
  citizen view update, so it lags (indoors, asleep, moved, despawned, dead); markers from it appeared in empty
  fields. No "last known" marker beyond tracking range either: the camera stays inside the loaded area, and that
  position can't be trusted. Builder sites (from the work order) still show without the badge.

### Plan mode (phase C, `client/PlanView`, `planner/Plan`)

- K or the "Plan" button toggles it. While on, confirming a ghost (Enter / the check button) adds a plan entry
  instead of building: hut id (or none for a decoration), pack, blueprint path at the chosen level, anchor,
  RotationMirror and the footprint box. Entries render as Structurize previews (one RenderingCache key each, our own
  rotated blueprint copy per pack / path / rotation) with outlines: green, red with a conflict, white when selected.
- Click inside a planned footprint selects the entry (before buildings). Arrows (camera-relative, Shift = 5),
  PgUp / PgDn, R, M, [ ] (hut level within the pack's files) and Delete edit it; the box follows rotations and levels
  once the rotated blueprint is known.
- Conflicts (pure `Plan.conflicts`): outside the claims (every footprint chunk, MineColonies' rule), overlapping an
  existing building's box, overlapping another entry.
- Saved on every change to `mccitybuilder/plans/<sp_world or mp_server>/<dimension>_<colonyId>.txt` under the game
  directory: a header line and one tab-separated line per entry; damaged lines are skipped.
- Single entries through the server part (creative huts and decorations, survival decorations) go one at a time
  through `planner/BuildQueue` and stay in the plan until the server answers (`batch_result` with the request's id,
  protocol "3"; the server answers with the request's own id, also late and also after an exception, which counts as
  refused): accepted once the paste finished (or the work order was made), "busy" (another paste / batch /
  rate limit: sent again after 1.5 s, up to 40 times) or "refused" (stays; the server log says why); no answer in
  2 minutes: stays (a late yes still moves it to built, so it isn't sent twice). The run ends with "Built n / m" and each entry that stayed. (Before, the next request went out
  when the previous hut's building view appeared, while its paste still ran: the server refused it as busy and the
  entry was already gone from the plan, so only one of two huts was built.)
- Build all / Build selected cover structures and road / wall segments (`Plan.decide` / `decideLine`, pure). Every
  Build answers in chat and as a toast: "Building N structures and M segments", or "Nothing to build", plus each
  reason something stayed (outside or into a building, no hut item / research, decorations or segments needing
  the server part, segments still loading or without pieces, or already sending). The plan and line panels show "Building i / n".
  The plan panel stacks above the line panel (it used to sit under it and take its clicks, and Build all was
  disabled for a plan of segments only, the "Build all does nothing" bug). Outside-the-colony entries stay. Creative: a client queue sends one request at a time
  (server part PLACE / DECO, next once the hut's building view appears or after 15 s / 3 s; without the server part
  Structurize Pretty pastes 1.5 s apart). Survival: huts with an item in the inventory and no research lock are
  placed at level 1 with MineColonies' survival handler and get their build requests when the building views appear;
  the rest stay in the plan. Decorations stay in survival (MineColonies opens one decoration window per placement).
  The queue only runs while planner view is open.
- Survival decorations in Build all (server part): the server part's DECO_ORDER mode does what MineColonies'
  `DecorationBuildRequestMessage` does (MANAGE_HUTS; `WorkOrderDecoration.create(BUILD, pack, path, name, pos, rot,
  0)`, `setBlueprint`, `addWorkOrder`), after the same checks as DECO (pack path rules, client packs refused, the
  anchor is not a hut, every footprint chunk owned by the colony) and refusing a location that already has a work
  order (MineColonies' message would toggle it off). It doesn't need creative. Without the server part decorations
  stay in the plan (MineColonies' window, one by one).

### Roads and walls from the style's own pieces (`client/LineView`, `client/PieceCatalog`, `planner/PieceSets`, `planner/PieceLayout`)

- Own tools (N = road, B = wall, or the buttons beside Plan); hut / decoration placement is unchanged. Chains are
  drawn city-builder style (`LineSnap`): click a start (a planned segment's end, or onto a segment, which splits it
  there so the branch starts at a joint), a live segment follows the cursor along 0 / 90° (the packs' pieces are
  straight runs; no diagonals in v1), each click drops a segment into the plan and starts the next at its end.
  Right-click / Esc ends the chain (again: leaves the tool), Backspace takes back the chain's last segment.
- Pieces (verified against MineColonies 1.1.1403's 22 bundled packs): road pieces live under
  `infrastructure/roads/**`, wall pieces under `walls/**`. `PieceSets` sorts them: families = folder (role-named
  sub-folders like `walls/corner`, `walls/gate`, `roads/straight` fold into their parent), split by a style prefix
  (`cobble_`, `fancy_`, `plain_`; not role words like `long_`); roles from name keywords (gate / drawbridge /
  barbican; inner corner; T: tjunction / tcorner / junction; cross / intersection; corner / curve / outer; tower /
  pillar; stairs / climb / step / incline = slope; end; straight / segment / wall / long / short / path / section);
  numbered groups are levels when their footprints differ (medieval `segment1..5`) and variants when equal
  (fortress `wall1..4`, nordic `loooong1..3`). A family needs a straight to be offered. Packs without road / wall
  folders show "this style has no roads / walls".
- Other packs (0.3, checked against Byzantine 51.1's four packs and Sword and Kingdom 1.6: `./gradlew pieceScan
  -Pjars=a.jar,b.jar [-Pshow=regex]` prints folder → family → role per piece). Folders: road synonyms as a whole
  segment under `infrastructure/` (road(s), street(s), avenue*, boulevard(s), highway(s), path(s), 道路), wall
  synonyms anywhere (walls, rampart(s), fortification(s), palisade(s), retainingwall(s), 城墙; bare `wall` only outside
  `infrastructure/`, where it is a building's: Rebel Base's hangar), not when the path names a non-piece (bridge,
  tunnel, aqueduct, railing, streetlight, lamp, sewer, pier). The old rule is checked first, so bundled pieces keep
  their tool. Names: a bracketed tag decides first (【long】 straight, 【curve】 corner, 【↑】 slope, [╲] / grade
  separation not used; a bare glyph like [■] is unreadable); crossthree before cross; diag* / offset* / ess* / shim are
  never set pieces. A corner / inner corner by name whose shape is an S-jog (`openSides` = `THROUGH`, `PieceSets.through`:
  the body crosses two opposite sides in bands within a cell of each other's width, each narrower than that side,
  touches the other two sides with fewer cells than either band, and the bands are offset sideways or the body bulges
  out of both other sides; never in place of a straight's E+W / N+S reading or a full block, so no shape straight is
  lost) is OTHER (`decide`): Shogun's and Nile's `bend` / `bend_short` and Shogun's dark `curve`,
  where an L got one and its far run met it 3 off. Shapes only; a curved L (turnwide) has bands on adjacent sides.
  Over the fixtures only those corners change role; offsets, diagonals, inclines and some gates now read `jog` as
  shapes (`P` lines 16), their named roles unchanged; no bundled piece changes role. `dio` / `bevel` suffixes split folders like style prefixes.
- Shape (`PieceSets.body`, `openSides`, `shapeRole`; pure, SelfCheck cases): body = road columns topped within 1 of
  the most common top height, wall columns topped at least half as high as the highest; sparse edge layers
  (merlons) are trimmed; a side is open when the body covers a fifth of its edge and its lowest-quarter run inward is
  at least half the depth (a face band along a side, like a T's bar or a corner's outer sides, runs deep only where
  another arm crosses it); a nearly full oblong is a straight, a full square is unclear. Shape names a piece only when
  its name is unreadable (`decide`); it never overrides a worded name: on the bundled packs it contradicted ~50 good
  ones (thin walls read as crosses, lamp posts as straights), so it is only a hint (`shapeHint`, the set-up screen's
  tooltip and a debug log line). `src/test/resources/bundled-piecesets.txt` records every bundled piece's family /
  role / group / axis; SelfCheck fails on any change (rewrite it with `pieceScan -Pjars=golden,<file>` when a change is
  meant). Shape-only straights (S&K's arches) sort after named ones in `straights()`, so the main straight is a plain
  wall; a shape-only wall crossing that is a square wider than the wall is a tower ([■] bastions). Hut blueprints
  (anchor on a hut block, S&K's guardtower1-5) are no decorations (`Blueprints.decorations`), so never pieces; the
  scan skips them too. `tee` is a whole-word keyword (not "street"), which made caledonia's and pagoda's tees T pieces in 0.3.
- Run axis (`PieceSets.classify`, `sharedWidth`): a family's straights all run along one axis, from its longest
  non-square straight. Its longer side was taken as the run, but with a square straight in the family the width is
  known (a square one is as long as the road is wide): the one side every straight shares, so the run is the other
  side even when it is the shorter one (Byzantine avenues: 12x12 straights and a 6x12 short were laid 90° off, curbs
  across their ends, Ethan's "the black should line up with the corner's"). Without a square straight the old rule
  stays: a shared side can as well be the run (birch's 4x10 / 5x10 paths, Byzantine's 12x7 / 12x5 small walls).
  Guarded: only when a square corner / T / cross piece of the family is at least that wide (the joint spans the road;
  original cobble walls have a 10x10 corner on 9-wide walls: an exact-width guard kept them on the old axis, where 41 of
  their joint runs touch nothing against 10). Checked against a slice-similarity measure (consecutive cross-sections alike along the run): it agrees on every family
  the rule changes. Changed: Byzantine avenue (z to x) and avenue_early (x to z); bundled ancientathens
  grand_processional, caledonia avenues, original walls/cobble (z to x; cobble_gate now follows). openSides can't tell
  (a full block reads as running along its long side). The test harness (`JointCases.straight`, `WallJoints`) now turns
  straights by the piece's axis like the planner (`sturn`), not by their longer side: jungle's square walks and
  caledonia / colonial streets lay out as the game does (road-layouts.tsv, no-contact.tsv rewritten; jungle's corners
  now turn both ways).
  Walls whose straights' shapes all run across their longer side (`PieceSets.shapeAxis`: every straight's `openSides`
  is E+W or N+S, the same for all, and no square straight gives the width) run along the shape's axis: Minecolonies
  Original's / Nordic Spruce's palisade (`palisade_wall` / `palisade_platform`, a 6-long log wall on a 7-deep berm)
  were laid 90° off, so each straight stood across the line and no corner turn met both runs (16 runs touching nothing
  per family, now 1). Over every bundled pack it changes only those two families (their gates follow); roads keep the
  size rule (their shapes disagree with good axes: nordic's 8x3 long straights read N+S). The harness
  (`JointCases.classify`) and the golden now classify with every piece's `openSides`, as the game does.
- Third-party pack fixtures (`src/test/resources/packs/<pack>.txt`, checked by SelfCheck): we can't ship other mods'
  blueprints, so each file holds only what `PieceSets.classify` reads: a `P` line per road / wall piece (path, size,
  `openSides` of its top-down body; the body itself is not stored, `openSides`/`body` have their own cases) followed by
  the recorded result (`C` family / role / group / levels / path / axis lines, `O` lines = the Other-tab pieces).
  SelfCheck re-classifies the `P` lines and prints the lost / new result lines on a mismatch. Regenerate (a meant
  change, or a new pack) from the pack jars: `./gradlew pieceScan -Pfixtures=src/test/resources/packs
  -Pjars=Byzantine-1.21.1-51.1.jar,sword_and_kingdom_schematic-1.6.jar` (one file per pack with road / wall pieces;
  Rebel_Base has none; a non-ASCII pack folder gets a `pack<hash>.txt` name: S&K's 剑与王国风格 is kept as
  `sword_and_kingdom_zh.txt`, rename after regenerating).
- In-game smoke suite (`tools/smoke.sh [checkout|--no-launch]`; dev bridge only, never shipped): launches the dev
  client through `~/mcdev/tools/splaunch.sh`, then per pack (Byzantine_for_1.20, Sword and Kingdom, Colonial) switches
  the palette tabs, opens the road / wall tools, role panel, Set up pieces, joint editor + Mirror (M twice) +
  Auto-fix (Cancel each), draws a crossing, mirrors then turns its joint piece (joint menu), clears it, searches Huts
  for "quarr"; then draws Minecolonies Original's palisade as a ring clockwise and counter-clockwise (every wall
  flipped / none, screenshots `smoke-palisade-ring-cw` / `-ccw`), and finally scans `logs/latest.log` for `CityBuilder failed`, `baked no blocks` and exceptions
  mentioning mccitybuilder. PASS / FAIL per step; non-zero exit on any. Bridge commands it uses (DevBridge): `tab`,
  `search`, `palette`, `tool`, `rolepanel`, `open setup|joint`, `close`, `autofix`, `editorturn`, `jointorient
  turn|mirror|show x z`, `clearlines`.
- Set-up (`client/PieceSetScreen`, keys in the per-pack overrides file next to the role picks and alignments; the
  mod's `alignments/<pack>.txt` built-ins use the same keys, the player's win): `tool|<folder or blueprint>` = road /
  wall / none (the nearest key up the path wins, `PieceSets.toolOf`), `piece|<blueprint>` = a role, `variant:<base>`
  (joins that group) or `excluded`. `PieceCatalog.setup` merges them; `families`, the Decorations tab filter and the
  planner's piece checks go through `toolOf`. The screen previews `classify` with unsaved changes, writes only keys
  that differ from detection, and after saving offers the joint check (JointEditorScreen). The server doesn't know the
  player's set-up (protocol stays 11), so its piece check (`InstantBuild`, not_piece) takes any safe path in a known
  pack (hut anchors are refused per piece); the open-orders cap counts orders a batch made (`BuiltRecords.markPiece`,
  saved) besides MineColonies' road / wall folders. Fill gaps crops are taken the same way: a window of any decoration
  the batch would take whole (no hut anchor), shorter than it; `Crops.tooBig` refuses sources bigger than road / wall pieces and
  `Crops.store` caps the crop pack (2000 files, 16 MB), which joining players download. Client side a piece is
  `PlannerDecos.linePiece`: MineColonies' folders (the 0.2 rule), or this player's built line pieces in a set folder; a
  standalone decoration there keeps its decoration ground offset and removal path.
- Fill gaps' answer (`LineActions.fillGaps`, `PieceCatalog.fillWhy`, `PieceLayoutCrops.fillMessage`): a trial layout
  with the fill flag records, per run left open, why: a piece still loading ("try again", and only for 10 s: after that
  "still haven't loaded"), a piece that failed to load for good (named, "check it in Set up pieces"), or no piece fits
  ("No piece can fill a 1-block gap here: move the end by 1 or use Single piece"); singular and plural keys. Before, every
  open gap was reported as "still loading", which retries never cleared.
- Completeness (`PieceSets.slots / missing`): roads straight / corner / T / crossing / end cap, walls also gate and
  tower; each missing one has a plain-words line (`mccitybuilder.sets.missing.<role>`: butt joint, no cap, no gate).
- Palette tab Other (`PlannerScreen` `otherTab`, `PieceCatalog.other`, pure `PieceSets.toolPieces`): a road / wall
  folder blueprint (set-up applied) that no family with a straight uses in a tool role (straight, corner, inner, T,
  cross, end, gate, tower; the player's role picks applied). Cached per families + set-up instance, so a set-up save
  moves pieces at once. Placed like a decoration (single request; height by `mineColoniesTool`). The Decorations tab is
  unchanged (a folder of only pieces still shows them all).
- Hut blocks: the quarries (`simplequarry`, `mediumquarry`, `largequarry`; production) are offered like huts
  (MineColonies places them through the same hut path; their dig area below isn't in the planner's footprint). Still
  hidden: fields and plantation fields (placed through their hut), barracks towers (placed by the barracks), the
  postbox and stash (no pack has blueprints for them), and level-0 hut blueprints (Byzantine's `*0` sub-buildings,
  e.g. `subalchemist0`: placed by their parent building, not on their own). Quarry shafts are not hut-anchored: they
  stay on the Decorations tab with the mineshafts.
- Layout (`PieceCatalog.layout`, math in `PieceLayout`): per segment, joints where 2+ lines of the same family meet
  (two in a straight line: none; else corner / T / cross by count, or a tower when the line asks) are placed once,
  centred on the joint cell, turned to the quarter turn whose faces toward the lines best match a straight's end
  face (solid-cell profiles, Jaccard over lateral shifts within 3), and the straights are shifted across the line by
  the best profile match at their start joint. Free ends get an end cap when the family has one; a gate (selected
  wall segment, G) goes in the middle. Straights fill the rest: lengths of the same width as the primary straight,
  least left over then fewest pieces (coin change); what can't be covered is reported as "short". Each piece sits on
  the ground at its own centre (stepped; Follow ground (slopes) swaps slope pieces in, below), anchored like the hut
  ghost (top ground block + the blueprint's ground anchor offset - 1). Planned pieces show as Structurize ghosts with
  footprint outlines (red: outside the claims or into an existing building).
- Smart slopes (height option "Follow ground (slopes)", off by default; saved as `S lineKey` rows so older builds load
  plain Follow; Flat / Flat chain / Smooth never use slopes). Measure, don't trust names: `PieceLayoutSlopes.analyse` reads a
  SLOPE piece's unturned blocks (its axis, else both) in half blocks (bottom slabs from the client's `halves`): per
  slice the walkable deck (lamps, rails, stubs ignored), width, rise, the end surfaces and faces. `autoFit` keeps it
  only when its deck only climbs by whole blocks, it is as wide as the straight, its low end's surface is the
  straight's and its high end's the straight's + rise (no slab lip: half-inclines stay picker-only), and both faces
  match (Jaccard 0.8) going up and going down: turned half round, else mirrored (asymmetric kerbs). `slopeOrient` gives
  the exact transform the check used. In `PieceCatalog.layout`, after levels / shareSeams / the filler and before the
  steps by hand, `slopeSwaps` (pure, never re-tiles) replaces 1-3 low-side tiles at each step whose rises sum to it:
  a slope of the tile's length, or a shorter one plus a straight of the rest (the straight on the low side); gentlest
  first, then fewest pieces, then path order. Steady grades climb continuously; opposite-way slopes keep a plain tile
  between them (else neither); a one-tile bump keeps its steps. Never swapped: gates and their seam tiles, caps, Fill
  gap crops, built, stepped by hand; end tiles at a joint are fixed by it (it re-levels them). A cap's seam tile may
  slope: shareSeams left it at the cap's level, so the slope's end meets the cap's deck (the cap is never tilted). The live preview lays out
  the same way. Ctrl + wheel on a slope is refused ("step the straights beside it"). The height picker skips the option
  with a flash (and greys it, with the reason as its tooltip) when the set has no slope piece that fits.
- Joints, reserved before the runs (`PieceLayout.reach / square / owner / offset`, SelfCheck covers L both ways, T,
  cross and a straight chain): with a joint piece every run starts right past its face. Without one (e.g. spacewars
  roads have no corner) it is a butt joint: the square where the lines' bands cross is covered by one line (one with
  a line straight opposite, so a T's bar runs through, else the first drawn), which reaches back across it; the
  others stop at its face. Straight chains therefore no longer share their joint row. Cells no piece fits go to a free
  end (`runStart`), so runs always meet their joints; they are drawn as an amber box. With joints at both ends there is
  no free end: the gap stays beside the second joint (by design; it is reported as "short" and drawn). The joint's quarter turn scores
  each face toward a line against a straight's end face by shape and by block (a road corner's open and closed sides
  can share a shape; the open ones share the road's blocks), and every turn must be loaded before one is picked.
  The layout reports completeness per line: a line whose pieces or joint piece were still loading (a missing piece,
  or a butt joint standing in for a corner / T / cross) is never built (`Plan.decideLine` → LOADING, "still
  loading"). A blueprint that failed to load is logged once and skipped, never waited for.
  The straights' lateral shift comes from the start's joint, else the end's.
- Drawing: before the first click, a ghost of the current straight lies across the screen under the cursor. While
  dragging, the live segment is laid out (with the plan, so its joints are real) into Structurize ghosts (`_live_<n>`
  cache keys) with an outline per piece (green, red outside the claims or into a building) and the amber gap, only
  when the key (start, snapped end, plan layout version, options) changes (`LineSnap.relayout`). The live layout is the
  plan's layout with the live segment added, so the segments it attaches to (their joint, cap, shift and heights
  change) are drawn from it too and the plan skips its own ghosts for them meanwhile (`LineView.liveTouches`);
  before, only the joint piece came from the live layout and the old segment kept its cap and unshifted end beside
  the new run (Ethan's "snap: joint" preview). A label at the midpoint shows
  "N blocks · M pieces" or "Too short: needs ≥ N"; the cursor shows the gap, the too-short hint or what snapped. The
  cursor labels (warning / snap badge, single piece ghost label, wheel-step hint) stack clear of the readout and each
  other (`PlannerScreen.stackLabel`: below, else above, on screen; one moved stays moved until 8 px clear). World
  labels (readout, end badges) over a panel are left out. A
  click on a segment shorter than its need (`PieceLayout.need`; `LineSnap.canDrop`) is refused with a hint.
- Snapping (radius `LineSnap.radius`: 2.5 blocks, growing with the camera's height to 10). Start: a segment's end
  within the radius, or anywhere over an open end's piece and a cell round it (`LineSnap.endUnder`; the whole end face,
  so an axis snap never starts a parallel road beside an end; while drawing, that wider face only joins in place, never
  moves the end to the cursor, so a T aimed into a road's last piece stays a T; Shift skips start snapping, to start a
  road beside another on purpose), else onto a segment anywhere across its width at the
  middle of its nearest piece (the branch splits it there: a T away from seams), else onto the segments' axes and their seam
  grid (start + whole straights), with a guide line. End: a segment's end in line with the start, else a
  perpendicular segment the run crosses (`LineSnap.crossing`; previewed split, split on the click: a T), else the
  nearest length the family's straights cover exactly between the joint / cap offsets (`LineSnap.snapLength`, no
  "short" gap; Shift = any length). The offsets come from the previous live layout (same start).
- Joint faces (`PieceLayout.Grid / attach / faceScore`, pure, from the turned blueprint's blocks): a run meets the
  joint piece's body, not its box. `Grid.inset` skips layers holding under half the blocks of the fullest layer (a
  tower's parapet overhang, an empty margin) on both the joint and the straight; the run starts right after the
  body face, and the sideways shift (within max(3, width)) is the best profile overlap, ties broken by centring the
  run on the face (a thin wall fits a wide tower face at several shifts; the old pick, 0, put it off-centre).
  Profiles compare height above the ground anchor, so pieces with different foundations line up. SelfCheck reads
  medievaloak's segment5 / tower5 from the MineColonies jar and checks every face and turn: the run never overlaps
  destructively, starts on the body face where that is safe, and its centreline is within 0.75 of the face centre.
- Built plain ends (`Plan.builtEndOverlap`, `PieceCatalog.endExempt`): a built segment is laid out from its frozen pieces, its last
  straight / cap on the free end cell included, and a new segment's joint is placed at that cell, so the joint's box overlaps
  the frozen end piece (the frozen run can't move back as an unbuilt one would). That designed overlap is exempt in both clash
  loops (`LineView.aim`'s live preview and `PlanView.refreshLines`' all-pairs check, so `Plan.decideLine` isn't OUTSIDE): a
  frozen piece of a built segment against a joint piece of an unbuilt one whose box covers one of the built segment's end
  cells that has no built joint piece. Everything else still clashes (a joint over a built joint, a straight over built pieces,
  mid-segment overlaps). The live hint then reads `mccitybuilder.line.overlaps_built` ("Overlaps a built piece") for a clash
  with a built segment's piece, and keeps `mccitybuilder.line.crossing` for a real crossing.
- T into a built road's body, and a built T made a cross (0.3.3-test9; `Plan.splitBuilt / rejoinBuilt / replacesBuilt /
  teeUpgrade`, `PieceCatalog.replaceBuilt`, `PieceLayout.refill`, `InstantBuild.DECO_REPLACE`):
  - Plan: a segment ending on (or a chain / route starting on) a BUILT segment's body, across it, same tool, no built joint
    piece there, splits it into two built halves at the cell (`splitBuilt`); each half keeps the frozen pieces whose box
    centre is on its side, re-keyed, so nothing is un-built. A half never starts empty: the piece over the cell goes to
    an empty side (the T replaces it anyway), and a one-piece road isn't split (no T there). A built half whose pieces all
    get replaced (no refill left on it) leaves the plan when the batch is accepted. The preview splits a copy the same way (`LineView.splitBuiltPreview`, the layout reading that
    copy), so the held-snap / live ghost shows the T in place, green. A branch start that is never drawn, and Undo of the
    drop, put the whole segment back (`rejoinBuilt`, only while the halves' pieces are unchanged; once built, it's built).
  - Layout (`replaceBuilt`, after levels): at a cell where an unbuilt segment places a joint and built segments meet,
    `Plan.replacesBuilt` decides: a T with two built arms and one new, or a cross with three built arms and one new, all
    one tool / pack / family, every built piece under the joint's box within a block of the joint's level (a road following the ground; the joint stands at the highest). Then those built pieces leave
    the built segments' layouts (no clash, no outline) and, per built arm, the cells from the joint's face to the nearest
    remaining built piece (or as far as the replaced ones reached) are refilled with the arm's straights and the rest one
    straight cropped to it (`PieceLayout.refill`: whole straights by `fill`, then a Fill gaps crop), at the level of the pieces they replace,
    sent with the new segment but recorded on the built half they lie on (`Swap.arms`), so the branch never owns the
    through road's cells. `Layout.replaced` lists per segment the old pieces and the new
    ones (`Swap`). A built T a fourth arm reaches (three built arms + one new, `upgrade`) is left out of its segment's
    frozen pieces, so the new arm places the cross; it goes back if the cross doesn't qualify. Anything else keeps its
    overlap (red): a straight across a built road (refused on the drop as before), a joint over a built joint that isn't
    T to cross, another tool (no split: a wall T onto a road clashes), another level.
  - Build: any mode (`Plan.decideReplace`: only `REPLACE_TOO_BIG` over one batch). The new joint and refill go in one
    piece batch with the old pieces (rotation | `REMOVE_FLAG`), before the segment's other batches: `DECO_REPLACE` in
    Instant, `DECO_REPLACE_ORDER` in builder modes and survival.
  - A road placed but not built yet (a replaced piece's own build order still open at its anchor; the server judges,
    `QueueOrder.oldOrder`). Only City Builder's own order is replaced (`InstantBuild.ownOrder`: a decoration BUILD at that
    anchor and turn whose own pack / path City Builder recorded there, the piece's blueprint or its crop), and only while
    no builder has begun it (`InstantBuild.started`: not cleared, and not its claiming builder hut's current order). It is
    never cancelled up front: the new pieces are ordered (or pasted) first, a new piece may take its anchor meanwhile, and
    the old order goes (with its record) only once every new piece of the batch is in (`settleOld`, at the old piece's
    step, or at batch end / logout for one whose step was refused or never ran). A new piece refused: the old order just
    stays, so the old road still gets built. A begun order, or any other order there, refuses the batch
    (`replace_building`: "That road is being built right now: add the branch once it is done"); the segment stays in the
    plan. Not queued behind it: a refusal the player sees beats a T laid later over a road still changing. Known gap: a
    server stop between a batch and its old pieces' step leaves the old order standing (no hole; it builds the old piece).
  - Builder modes (`InstantBuild.DECO_REPLACE_ORDER`, `server/ReplaceOrders`): MineColonies' builder runs a decoration
    order's CLEAR stage first (every non-air block in the box that differs from the blueprint, placeholders left; verified
    in 1.1.1420 `AbstractEntityAIStructure.skipClearing` + Structurize's iterator), then builds. So a new piece's own
    order replaces the old piece's blocks in its box and no removal order is made (builders take orders in any order: a
    removal order could have run first and left a hole). Each new piece is an ordinary DECO_ORDER work order (same
    checks, cap, chosen builder; Builders (free) funds it through the client's `Fund` of the new anchors), named for the
    queue (`QueueOrder.replaceName`: "T junction (replaces road)"), refused when its box holds a hut or storage with items
    (a builder can't keep them the way a paste does). The old pieces only leave `BuiltRecords` (and their snapshots), and
    only once every new piece of the batch is really in the work manager; otherwise they stay and are answered `kept x y
    z` as in Instant. Old cells outside the new boxes stay standing (under a raised joint they are its support). Removed
    blocks go where MineColonies' builder puts what it mines (its inventory, then its hut); nothing is refunded on top.
    Between orders the road is whole whichever order runs first; inside one order the builder's clear-then-build is
    MineColonies' own (differing deck blocks are briefly air).
  - Cancelling (`ReplaceOrders`, `QueueOrder.replaceStep`, overworld `SavedData` `mccitybuilder_replacing`, so pending
    replacements survive a restart): each new order is watched with the world's blocks at the blueprint's solid cells when
    it was ordered (`solids`; air cells left out, so grass, snow, a torch or a neighbour's construction tape never count).
    Every 40 ticks (before FreeMaterials' tick, so a funded order's mark is still there to copy): open, wait; gone with
    90 % of the piece's solid blocks standing (by block, not state), done; gone with those cells as when ordered
    (`QueueOrder.untouched`: at most 2 %, at least 1, changed: cancelled before the builder touched it), done, the old
    road still stands; its record gone (removed on purpose), done; otherwise the builder stopped partway, so the same
    piece is ordered again (same builder pick, funded again when it was), the colony's managers told, at most
    `MAX_REORDERS` (3) times, then a warning. Only while nothing else is ordered at that anchor. Known limits: a player's
    deliberate cancel after the builder began is ordered again (MineColonies' cancel isn't told apart from a builder
    dropping the order); an untouched cancel leaves the planner's T (and its record) as any cancelled piece order does.
  - Instant: the server pastes the new pieces as DECO in order, then takes each old piece down as DECO_DELETE only if every new piece
    of that batch was pasted and recorded (`Replace` per batch, a weak map of its requests) and the old piece has an
    exact `BuiltRecords` record (never a builder's live controller), with the usual claims, chunk ownership, per-block
    events and `touchesOthers`. A refused new piece leaves the old ones standing (no hole). The take-down never touches the
    new pieces' columns (every cell under or in their pasted boxes, `Replace.boxes`): a snapshot restore and the
    no-snapshot `delete` both keep them, so a joint a block above the old deck has no void under it. Old cells outside
    them go back to the snapshot (or the ground). Plain DECO_DELETE is unchanged. An old piece kept (a new one failed, a
    claim refused) is answered on the batch's id as `kept x y z`, and the client puts it back in its record. On the
    batch's yes the client records the refill on its halves and drops the replaced pieces (`PlanView.dropBuilt`).
  - Remove on a built branch: its joint where two or more other built segments end (a T or cross in a through road)
    stays, handed to one of them (`Plan.sharedJoints`), so the through road keeps no hole; the T stays a T (a new branch onto that
    two-armed T is refused like any built joint for now).
- Overlap rule (`PieceLayoutJoints.destructive`, grids keep air apart from substitution): a run reaches into the joint's
  trim only as far as no cell would clear or replace a block of the other piece in EITHER build order (air pasted
  clears the world; substitution leaves it; survival builders work in any order); otherwise it stops at the joint's
  box (centred, with a cosmetic gap). The medievaloak tower's ring holds air next to the parapet, so runs meet the
  body on some faces and keep a 1-block gap on others. SelfCheck runs every bundled road / wall family's corner / T
  / cross / tower in every turn against its main straight both ways round: no destructive overlap; it prints which
  families meet the body exactly and which keep a gap. Planned and live pieces that would clear or replace each
  other's blocks (crossing segments, a road through a wall) are drawn red (`PieceCatalog.clash`, all pairs).
- Deliberate overlap (1.1.0): a player alignment marked `o` (the editor's "Save with overlap") is honoured by
  `PieceLayoutAlign.fitWith` even when destructive (its `Fit.overlap`); a built-in never is (`PieceSets.alignLookup` drops
  a built-in's `,o`, `tools/merge_builtins.py` skips them). The layout records each exact {joint piece, run end piece}
  pair (`Layout.chosen`, only while the run end stands exactly where its fit put it, box and joint level + dy, `PieceLayoutJoints.chosenHolds`: the segment's one shift may come from its other end); PlanView's and LineView's clash checks skip
  that pair only (`PieceLayoutJoints.chosenPair`, by identity), everything else still clashes. `PlanCommit` sends the
  joint pieces of every segment of a Build first, then all runs, so creative pastes end with the run on top; builders
  take orders in any order (the confirmation says so). Dev bridge: `jointnudge <run> <dShift> <dDepth> <dDy>` (open
  editor; answers each run's shift / depth / dy and bad / chosen), `jointsave`, then `modal discard` (Save with overlap)
  or `modal keep` (Save the others). In the world: `tools/smoke_jointdy.sh` (sourced by smoke.sh; Colonial roads) saves dy +2 /
  -1 and a shift, draws the L (end pieces at joint level +2 / -1, flat and on a filled slope), builds it and reads every block
  back (`pieceinfo <line>`, `piececheck <line> <index> [x0 z0 x1 z1]`: a piece's blueprint against the world), then a saved
  overlap builds with the run's blocks in the joint's cells. Note: saving a nudge stores the joint's turn, so a road corner
  turned off its contact pick then moves as a fixed-turn corner (`cornerMove`, centred on its lines) instead of keeping its
  runs to its outer edge (`roadMove`): compare positions against the joint box, not the auto layout.
- Heights (`PieceLayoutHeights.levels`, per segment, saved): follow the ground (each piece at its centre's ground, as
  before), flat (every piece at the highest ground under any of its pieces), flat chain (the chain's shared level:
  `chainBase`, the highest ground of its segments so far; a higher segment lifts the earlier ones), smooth (raised so
  neighbours differ by at most 1, never below their ground); plus `dy` blocks (PgUp / PgDn). A player alignment's own dy
  (the joint editor's Up / Down) lifts only the run's end piece at that joint: `jointNext` carries it,
  `jointLevel(own, nb, kinds, dy)` takes each end at its level - dy (so joint and run don't keep lifting each other) and
  the end is raised / set to the joint's level + dy; a flat run doesn't move, so dy holds only where it sets the level;
  on roads `clampClimb` pins that end tile, so |dy| >= 2 may leave a step (the player's choice). One Y at every seam: a
  joint piece stands as high as its own ground or the first piece of any run meeting it (`jointLevel`), and those
  first pieces (follow / smooth runs) rise to it; a cap or gate and the pieces next to it take their highest level
  (`shareSeams`); runs step only further from a joint (Ethan's sloped L: the horizontal run sat a block above the
  vertical one at the corner). Roads in Follow ground (either kind; walls and the other modes unchanged) never step
  more than 1 block at a seam a slope doesn't cover (a player jumps one): after the joints have levelled the runs' ends
  (`PieceCatalog.climb`), two segments meeting with no joint piece get the lower end raised to within one of the other,
  then each run goes through `PieceLayoutHeights.clampClimb` (pure): seams a slope covers count their rise as flat, the end
  tiles at a joint / another segment (and a cap against a slope) are pinned, and the rest take the midpoint of the raised envelope (an
  embankment) and the cut one (into the hill), ties raised, each only as far as the piece allows: `PieceLayoutHeights.cover`
  measures a piece's grid (cached per path / turn): raised, the lowest block of every deck column must still rest on
  the land (a one-layer piece: 1); cut, the layers above its ground layer must paste in every deck column (air or
  blocks replace the hill; substitution leaves it on the deck; a one-layer piece: 0). The bounds are taken from where
  plain Follow ground puts the piece (its own centre ground + dy), except that land elsewhere under it never stays over its deck (`PieceLayoutHeights.bounds`: the
  lowest level is the highest of its own ground and `land`, less its cut; `land` is the highest slice across the run by the
  slice's middle height of natural ground (`PieceCatalogPlace.terrain`: worked blocks on it don't count), so a ridge counts and
  a wall or trunk doesn't; the piece's own centre ground is the plain surface, so a road still goes onto a platform). The end
  tiles a joint levels take the same bound before the joint does; a built joint's level wins): the ridge raises the piece, even past its raise (uneven ground below a rigid
  piece isn't held against it). Joints and one-piece runs take the same bound. Deep blueprints (Caledonia: 8 layers of dirt below, air above) split the climb either way (a
  3-block terrace under 19-long tiles is 2 up / 2 down, not 4 either way); thin ones (Shogun / Byzantine straights,
  12 x 1 x 4) only rise 1 per piece. Out of reach of every piece's cover too, the segment is flagged (below) and the
  cover is the first thing let go (the free ends' 1 block is kept longer), only at the pieces that can't hold it: the others keep
  theirs, never-buried before never-floating, the least out of reach first (`PieceLayoutHeights.keep`). (A `Grid`'s `ground` is
  the layer below the surface: `cover` counts from `ground + 1`, the layer that replaces the ground's top block.) Free ends (no joint or segment there, a cap included) stay on their own ground (+ the segment's dy), else
  within 1 of it (no lip onto the road). Too steep for that (the run too short for its climb): the pins alone hold,
  every seam stays within 1, and the free end left furthest off its ground is reported (`Clamp.steep`); pins too close
  for their difference raise the lower one and report it. A reported piece gets an amber box (planned and live,
  `Layout.steep`) and the panel's segment line says "Too steep to walk here (amber): lengthen, add a turn, or
  use slopes" on two wrapped lines (the panel grows a line for it; ellipsis + hover if still too long; tiers 3-4 have
  no info line, the box still shows). In Follow ground (slopes) the run is first
  shaped with the same clamp at the set's tallest slope as the step (`swapSlopes`, before `slopeSwaps`): a climb too
  steep for 1-block steps becomes slope-sized steps the swap can cover (Caledonia's 6 over 5 tiles: 2, 2, 2, 0, three
  rise-2 slopes); then the final clamp to 1 (bounded: shape, swap, clamp, once each).
  Hand steps (Shift / Ctrl + wheel, pieceDy) are exempt from the 1-block rule: they ride on top untouched (the
  player's own choice), and a seam they leave over 1 block is pointed out with the same amber box and hint; a slope's filler straight moves with it. Not covered: a flat / chain run
  meeting a follow run at a joint (the flat run doesn't move), T / cross butt joints. The panel reads "Y 72 (+3)" for flat modes. Air under a
  raised piece (2+ blocks over the lowest ground under it) is drawn as an amber box: builders and pastes don't fill
  it, the blueprint stays as it is (a "fill foundations" option could come later).
- Flip (R, per segment): straights and gates turned 180° (a wall's other side out); joints re-score their turn
  against the flipped straights.
- Walls face out on their own (`Plan.outwardFlip`, pure; `LineView.faceOut` = `Plan.faceChain` after every drop and
  when the chain ends, in the drop's undo step; `flipFor` gives the live segment the same side). `faceChain` first
  finds the chain again in the plan: a split (a lasso ending on its own wall, a self-crossing), a moved end, a refit or
  a new height made new records, and each stale one is replaced by the plan's segments lying along it. A chain the planner faces is decided as a
  whole (`Plan.autoFlip`: its current flips don't count), so a decision that changes mid-chain (an open chain closing
  into a ring that encloses away from the town hall) turns every segment, never leaves it mixed. A loop closed through
  other walls or onto the chain's own earlier segment (`Plan.loopFlips`: the connected walls, tails pruned, one simple
  cycle) faces out of what it encloses, turning the chain and the walls of earlier chains that still have the side
  the planner gave them. That is a per-line flag, `Plan.Line.faced` (set by the tool's auto side, `Line.faced(f)`;
  cleared by any player flip, `withFlip`; carried by split, moved ends, refits and heights through `between` / `with*`;
  saved as `A x0 z0 x1 z1` rows beside `F`; lines without one, older or shared over the network, count as the
  player's, so nothing already planned turns). Undo restores it with the lines. A wall's outside is the right of its
  drawing direction (`PieceLayout.outside`; flip: the left), checked on the bundled pieces (Original basic: walkway
  left of travel, low ground right; the palisade's ladder side left). The chain's flip, first rule that applies: closed
  on its own start, the shoelace sum's sign (out of the enclosed area, drawn either way); started on another wall,
  that wall's outside carried on (flowing on from a wall's end: its flip; leaving its start: the other; a T on a body
  or split: the half arriving at the joint), else ended on one the same way; else away from the town hall (the
  shoelace sum around it, `IColonyView`'s town hall position, else the colony centre); none: the default stays. A
  chain whose segments have different flips is left alone. The player's side wins: with the panel's Flip on nothing
  is changed, and R (no selection) while drawing turns the chain so far and its next segments to the other side and
  stops it for that chain (`chainFlip`, kept in the undo snapshot; a chain started with Flip on sets it too, and the
  Flip button shows it); flips set in edit mode are never revisited.
  Saved plans aren't touched; roads never change.
- Joint types (per joint cell, saved as `J x z type` rows; `Plan.J_*`): auto, tower, corner, inner corner, T, cross,
  none (butt joint). Auto: an L gets a corner, inner when both walls face out into the L's own quadrant
  (`PieceLayout.concave`, from each line's direction and flip; walls facing inconsistent ways: outer), outer
  otherwise; never where a built wall meets (it may have been built before the rule without a frozen record; frozen
  built joints are fixed pieces anyway) nor at an auto joint carrying a Turn / Mirror (set before the rule, for the
  corner; turning an auto L now pins its type to the piece it shows); three lines a T, four a cross; two in a straight line nothing. A tower is used when chosen, for old
  segments drawn with Towers, or as auto's fallback when it keeps strictly more whole straights than auto's piece
  (`PieceLayout.pickJoint`; among a role's variants the one leaving the fewest uncovered cells wins). The panel's
  joint picker sets the default for new joints (applied to a dropped segment's ends) or, in edit mode, the selected
  joint's type (C / T cycle).
- The "walls get removed" bug: medievaloak's T piece (9 x 9) reaches one block further than its corner (7 x 7), so
  walls sized for a corner lost a whole straight each (9 long, no shorter piece) when a third wall joined: 3 of 6
  straights kept. Auto now falls back to the tower there (all 6 kept; SelfCheck uses the real blueprints).
- Gaps: a gap the main straights leave is filled with the family's shorter pieces of the same width (any level /
  variant, end pieces), longest first. Length snapping keeps room at a free end for the joint the next segment will
  bring (`PieceCatalog.expectedReach`), so chained walls stay whole; Done / right-click / Esc trims a gap left at
  the chain's free end. Starting on another segment's free end grows that segment by the fewest cells that keep its
  straights whole once the joint takes its share (`LineSnap.extension`). Going straight on extends the last segment
  instead of butting a second one against it. SelfCheck prints, per bundled family, the uncovered cells at a T of
  walls sized for the corner with the T piece vs auto's pick (medievaloak / medievalbirch / medievaldarkoak / medievalspruce walls: 24 -> 2,
  via the tower; lostcity roads 6 -> 0; most roads without towers or shorter straights stay as they were).
- Ending: another segment's end within the snap radius (about 24 GUI pixels at the cursor's distance,
  `LineSnap.radiusPx`), from any side, wins over length snapping: in line with the start the joint is there;
  across a segment whose free end is off the line, that end moves along its own axis onto the line
  (`LineSnap.joinEnd`) and the joint forms there. Onto a segment's body: a T where the run crosses it. A live
  segment that would still clear or replace a planned piece is red with "crosses a segment without a joint". The
  target joint and its snap points show before the click.
- Intersections (`Plan.crossings` / `splitThrough`): a segment drawn through a perpendicular unlocked segment of the
  same tool (inside both, at neither's end) splits both there on the drop (one undo step) and in the live preview, so
  a four-way joint forms (auto: the cross piece, else the tower, else a butt joint, `PieceLayout.jointRoles`).
  Crossing a built or sending segment is refused on the drop ("can't cross a built wall") and shows red; a diagonal
  run makes none; only the crossed segment of the run's tool splits, and a split keeps a gate on the half holding the
  segment's middle. The cells show as cyan boxes while drawing.
- T to cross: a T's joint menu (and the C cycle) offers Cross when the family has a cross piece (three arms meet the
  runs, the fourth stays open; `Plan.menuTypes`, harness `T-cross` cases). Drawing out of a T's open side, or into it,
  makes a four-way joint (auto: the cross piece); a segment along an arm already there is refused (`Plan.arms`), and
  so is a new arm at a joint of built or sending segments. Hovering a T with the line tool shows its open side (cyan).
- Snap feedback: shown by its result, no marker of its own. Before a start, a snap onto an end, joint or piece held
  `LineSnapView.PROBE_MS` (300 ms) lays out the click's result as the live ghost (`probe`: a short run out of the snapped
  cell, in line from an open end, else to the free side nearest the cursor; the touched segments drawn from that
  layout, so the joint replaces the piece there); nothing is drawn over the plan before the hold (the plain hover
  piece used to sit on the snapped piece and read as a red clash). A result that would be red isn't shown: the label
  says why (`probeWhy`). `LineRender.renderSnap` outlines the target (the joint piece, the segment a T splits, seam
  ticks for a whole-pieces length). The label is a badge (`CursorLabels.snapBadge`): the Pieces panel's icon of the
  joint it makes (`LineSnapView.snapIcon`), a short text ("End · continue or turn", "T · middle of piece", "In line"), a
  thin border and text in the state's colour (cyan snapped, green its result shown / fits, amber / red a problem,
  saying it), a border glow on a new target; two lines at most, kept on screen.
- Direction-free joints (`PieceLayout.frameRot`, `rotBox`, `fitBack`): a joint is laid out in its configuration's own
  frame (an L with its arms west and north, a T open to the north, a free end's tower pointing west, a cross with its
  odd straight west, else the key's rotation) and turned back, piece box included, so a shape drawn any way round lays
  out the same, turned (the boxes' centring and the search's ties aren't symmetric; 1,034 cases differed by direction,
  0 now: SelfCheck's direction pass, `JointCases.rot`). Built-in settings apply in that frame. Player alignments saved
  before `#v2` (world shifts) are read in the joint's frame, so on a turned joint they may land a cell off until re-saved.
  `wallJoints -Dplan=<plan file>` lays out a saved plan's joints (`JointCases.fromPlan`).
- Gaps between two joints (`PieceLayout.overlapFill`): a run the straights miss by 1-2 cells uses straights that
  long and reaches that far into a joint when that breaks nothing (the start's joint, then the end's; checked again at
  the final levels against the joint and every piece in its box, unknown blocks counting as a clash, else the layout
  runs again with that end keeping its gap); else the amber
  gap stays (a free end still takes the gap, `runStart`). A joint takes the widest meeting line's level, then the
  highest (`PieceLayout.jointLevelLine`), so the drawing order no longer picks it.
- Edit mode (X or the Edit button; the line tools then draw nothing): hover highlights a joint (a segment end) or
  a segment; a click selects one. Dragging an end of the selected segment, the segment or the selected joint moves
  it (`Plan.move`, pure): segments ending at a moved point follow, along their axis by changing length, across it
  by shifting whole when their other end is free (else that component is dropped); directions and lengths >= 1 are
  kept, built / sending segments never move, a single dragged point snaps onto another end, joint types move with
  their joints. R flips, Del removes, C sets the joint type, Esc deselects (then leaves edit mode); leaving clears
  the selection. Draw mode keeps no selection.
- Joint alignment editor (`client/JointEditorScreen`; "Joint alignment…" in the Pieces editor, "Adjust alignment…"
  under the Edit-mode joint menu with the joint's style, family, role and turn pre-selected): pack, family, joint
  role (corner, inner corner, T, cross, tower, end cap), case (L-left / L-right / T / cross / end, flipped), the
  joint's turn (auto or fixed); a 3D view of the joint and its runs (`PieceView.renderScene`, each piece baked once)
  and a top-down map (joint box yellow, runs green, the selected one cyan, destructive red; click a run to select
  it). Per run: sideways shift, contact depth and up / down (dy, -8..8: the end piece over the joint's level; fitAt /
  lineUp match the cross-sections that much higher, destructiveAt / openingAt place it there; the 3D view raises it),
  the visible cross-section match, red when destructive (drafted into the world as an overlap; Save asks "Save with
  overlap / Save the others" (Esc: nothing saved): yes stores it with `o` and it then draws orange, `Run.chosen`, the check lists `chosenoverlap`, MINOR
  and out of the bridge's strict count, only once saved (`Run.chosen` reads the saved value: an unsaved overlap drafted into the world still reads `overlap`); "Save the others" keeps it a draft). Saved per pack in `mccitybuilder/piecesets/<pack>.txt` as `align|<joint path>|<joint turn - d>|<straight
  path>|<straight turn - d>` -> `shift,depth[,dy][,o]` (plain `shift,depth` when dy is 0 and no overlap, so older versions read it; keyed relative to the run's direction, so it holds for every
  orientation of the shape; the family and role are implied by the joint piece). The stored shift is the run box's
  right-hand edge (looking along the run) less the joint box's (`PieceLayoutAlign.worldShift` / `alignShift`): a world
  shift would land differently once the shape turns, as the boxes' centring isn't symmetric. Files are written with a
  `#v2` first line; a file without it (`PieceSets.loadOverrides`) holds world shifts, so its alignments are marked
  `shift,depth,w` and `fit` uses them as world shifts (exactly what the player saw) until the editor re-saves them. `PieceLayout.fit` asks the
  override source (`setAlign`, the client's per-pack overrides by grid identity) before the memo and the search; a
  destructive override is ignored unless marked `o` (a deliberate overlap, above). Adjustments show in the planned walls at once: unsaved drafts live in a separate
  in-memory overlay read before the saved overrides and never written to the file (`PieceSets.alignLookup`); it is
  cleared whenever the editor screen goes (`removed()`: Esc, death, another screen), when the planner exits or hides.
  Save asks before keeping drafts that would break blocks; on "Save the others" it skips them and says how many (`PieceSets.saveable`); Reset returns a run to auto.
- The editor's mouse (`client/JointEditorMouse`): a press on a piece's block (`JointHelp.hit`, a ray through the cursor, cell by
  cell) selects it and drags it over the ground in whole blocks (`JointHelp.slid`: along the run = depth, across = shift);
  beside the pieces it turns the view; right / middle drag pans, the wheel zooms at the cursor. The top-down map drags, pans
  and zooms the same way. Everything saved is a run against the joint piece, so dragging the joint piece moves every run
  the other way and draws the scene off by as much (`offX`, `offZ`): the runs stay put on screen. A run can't leave the
  joint piece's side (depth -1), so a run the joint piece is pulled away from follows it, and is found where it was
  when the joint piece moves back (`JointEditorScreen.wanted`). The view is framed once per joint (`show`), on the joint
  piece and 14 blocks round it, and never turns by itself (`PieceView.still`).
- Flat road corners (a deck at most 3 high, `PieceLayoutJoints.flat`) whose shape reads as a corner (`cornerSides`) take the
  turn that opens toward the runs (`shapeTurn`) instead of the one with the most contact, and a run that meets them badly
  butts on the arm's tip, flush with the outside of the bend (`tipFit`; centred when no wider than the tip): Sword and Kingdom's crescent has 3-wide tips on a 5-wide road, and the back of
  its bend is a longer edge than its tips. Its old built-in settings ran the road 8 blocks into the bend; they are gone.
- Joint check and editor helpers (`JointEditorScreen.openCheck(pack, family)`; package-private, called by the set-up
  screen's "Check joints" and by the editor's own button): lays out every joint case the family has (corner and inner
  corner in both hands, T, cross, tower, end cap) against its main straight with `layout(role, case, faces, turn)`
  (the same code as the editor, so saved and drafted alignments count) and lists each as OK or with its problems:
  overlap (`PieceLayoutAlign.destructiveAt` on the laid-out fit), no fit (`JointEditorScreen.meets`: no contact or a
  Jaccard match under 0.3, unless a run without contact still lines up, `PieceLayoutAlign.lineUp` >= 0.5: the joint's
  and the run's near layers, each as deep as the run is wide, cover each other both ways; stakes and posts never fill
  half a layer), off-centre (a run's lateral centre more than a cell from the joint box's, unless it continues the
  joint's face: match >= 0.9 or lined up, a piece whose arms sit off its middle by design). Walls face: a wall's
  straight is placed by the side it faces out (`PieceLayout.outside`), so each case carries `faces`, a per-wall flip
  of its own layout; corners lay out as the planner uses them (`facing`: an inner corner where the walls' outside wraps
  the bend). Where the straight differs from itself turned round, the list adds the layouts the planner also builds:
  a corner on the other bend when the set lacks that piece, a T's branch on the main wall's inside, a wall's other end,
  a tower at a corner / inner corner / T (both) / crossing / end (both ends), a T's main wall and branch each either
  way; Advanced's "Flip this wall" reaches any other mix (a corner by hand on the bend its set has a piece for, walls
  facing different ways, a crossing). Each layout has its own alignment keys. A wall's L is one case per bend: turning
  left and right are the same corner turned, and the planner lays an L out in frame A (arms west and north) unless
  frame B (west and south) meets its runs strictly better (`PieceLayout.frameRots`, `frameScore`, `outerFlush`), so
  the editor picks the frame the same way (`JointEditorScreen.frame`, cached per tuning state) and tunes the keys the
  world reads; roads have no outside, so their two hands stay separate cases (with "Copy to"). `lineUp` also refuses
  two or more layers of air along the run. Known limits: off-centre is waived for a run without contact that lines
  up, which on a uniform stake face would also pass a run moved to its edge; the planner's arm-shape tie-break passes
  the laying line's raw flip (`armClosed(..., l.flip())`), so on a contact tie a line drawn out of the joint can pick
  another turn than the editor shows. Fix opens the editor on that case with the
  first no-fit run selected. The editor's case list (both modes; `JointEditorDraw.caseList`) shows the same verdicts,
  the shown case highlighted, and Advanced adds Prev / Next. A corner opens on its first case (turning left). Both modes
  draw a side panel (`JointEditorDraw.framed`) as tall as its content: header (Advanced / Simple), a body that scrolls
  with the wheel when the window is short (clipped hits dropped), and Save (green) / Cancel or Reset / Close pinned
  at the bottom. Auto-align removes the
  saved alignments of the case's runs and its `joint|` setting (a built-in one still applies; the note says so). Try
  next best steps the selected run through `PieceLayoutJoints.ranked` (the automatic pick, then every safe {shift, contact
  layer} by match, depth, |shift|; an unsaved draft, dy 0, as Auto-fix and the deep fix). Arrow keys nudge shift (left / right) and depth (up shallower /
  down deeper), PgUp / PgDn dy, R turns the joint piece. The first draft pins the shown turn (and a wall L's frame,
  `pinnedFrame`, while drafts last): both are scored with the drafts applied, so a nudge lowering the match (a raised
  end piece always does) flipped to another turn / frame whose runs have other keys and the draft vanished; Save then
  keeps that turn, as Auto-fix does. Copy to mirrored case (L-left <-> L-right of a corner / inner corner) saves
  each run's alignment with its gaps to the joint box swapped to the other side (a reflection swaps left and right),
  depth and dy carried over, skipping a copy that would break blocks.
- Built-in joint settings (`src/main/resources/mccitybuilder/alignments/<pack name>.txt`, `PieceSets.builtIn`, the
  overrides file format; the pack name as the game knows it, `[^A-Za-z0-9._-]` -> `_`): hand-checked fixes for
  joints the search lays out badly. One line per configuration, `joint|<joint path>|<out:straight path:straight
  turns>,...` (every line's out and straight relative to the rotation whose key sorts first, `PieceLayoutAlign.jointKey`)
  -> `<turn> <out>:<shift>,<depth> ...` (the joint's turn and each run's alignment in that rotation). It applies to
  that exact configuration only (`PieceLayoutAlign.jointFix`): the turn replaces the turn search and each run's setting
  goes to `fit` after a player's alignment and before the search; nothing reaches other joints or their turn
  scores. A player's saved override of the configuration key wins (`PieceCatalog.jointLookup`), and a player's
  `align|` alignment (saved or drafted) for one of the configuration's runs under some turn keeps that turn, the
  built-in's runs stepping aside (`PieceCatalog.playerAligned`). A straight that is the same turned 180° counts its
  turns modulo 2 in the key, so its aliases hit the same line.
  The client applies it in `joint()` (per joint cell, `jointFixes`), the editor shows it as the auto turn, and the
  harness reads the same files (`JointCases`, the folder's pack.json name via `PackPieces.packName`); SelfCheck's
  optimality check skips cases a built-in lays out (`Case.fixed`). The fixes were derived with: the turn whose open
  sides face the arms, each run's outer edge flush with the joint's (for the filled square corners of original/basic,
  the run's wall face flush with the corner's rim), and through arms of a cross on one lateral line. SelfCheck lists (not gating) every
  family / level / case where the L turning left and the one turning right got the same turn of a corner that isn't
  the same a quarter turn on: one of the two has its arms backwards (or the piece is nearly symmetric).
  The planner's exit closes the editor too, the editor returns to the planner only while it runs, and a leftover
  planner screen closes plainly (no soft-lock).
- Shipped set tuning (the built-ins hold what was already tested, so a player never redoes it; their own saves still win):
  the files `alignments/<pack>.txt` are produced in the dev client, not by hand. Per pack and family / level, the bridge's
  `inv count|<family>|<level>` is the Fix joints badge (the check list's verdicts) and `inv tune|<family>|<level>[|<min
  match>]` runs `JointTuning.tune`: for each failing case the editor's Auto-fix, else `deepFix` (the best total
  match over all eight joint orientations and every safe run alignment whose run touches, is centred and matches at
  least `min match`, default 0.6), then Save; a case that doesn't lay out clean (overlap, no fit, off-centre) with every
  run at that match keeps the automatic layout, nothing broken or sloppy is saved. Role picks that detection misread
  are set through the set-up screen (`panelstate setrole`). The dev game's `mccitybuilder/piecesets/<pack>.txt` is then
  merged into the resource file by `tools/merge_builtins.py` (a key already there is replaced, a new one appended, the
  `#v2` header dropped). Built-in `align|` keys are read under the player's (`PieceCatalog`'s align source: draft,
  saved, built-in), `joint|` and role keys as before. Kept honest by `tools/smoke.sh` (every row of
  `src/test/resources/joint-tuned.txt`, pack / family / level / max bad, asserts `inv count` is at or under the max: the
  third-party blueprints aren't in the unit test, so the check list can't run there) and SelfCheck (`builtInSettings`:
  well-formed files; for a third-party pack with a fixture every piece a key names exists in it and every role pick names
  one of its groups). To record a new fix: tune it, merge it, lower its row in `joint-tuned.txt`.
- Joint audit and offline tuning of the bundled packs (`docs/joint-audit.md` has the inventory and what is left; `JointAudit`,
  `JointTune`, `JointSheet`, `Probe` in the test sources, Gradle tasks `jointAudit`, `jointTune`, `jointSheet`, `probe`, `wallJoints`):
  `jointAudit` lays out every bundled pack x family x level x joint case (`JointCases`) and checks it the way the editor does
  (overlap / opening / towergap / nofit / offcentre / througharms), plus wallCornerTurns, noOverhang, road corners facing their
  runs, arms off the drawn line's axis, and corner-straight-corner chains of opposite turns (the straight on one band inside both
  boxes). `jointTune` is the dev client's Auto-fix / deep search run offline: per joint configuration (the key, `PieceLayoutAlign.jointKey`)
  it drafts the orientation and run alignments with the best total match, lays the candidate out again as every case that shares the
  key (rotations of one configuration can differ by a cell with an even box), and writes the `joint|` row into
  `alignments/<pack name>.txt` only when all of them come out clean; a style-only fix (a corner's open side, an arm on its axis)
  never weakens the weakest run, a real defect may. No-contact runs are never introduced (`no-contact.tsv`). Fixes that came out of
  it as code: a raised walkway's deck is the surface the opening check reads (`PieceLayoutAlign.surfaceLift`, dark oak's treehouse
  roads), a bridge's pieces are no cross / straight / tower (`PieceSets.role`, lostcity), diagonal walks and jogs are no straights
  (`PieceSets.notInSet`, jungle: its primary straight was longdiagonalwalk). Not-tunable leftovers (a plaza T whose profile is
  nothing like the road, a tower piece wider than the wall) are listed with the best match any alignment reaches.
- Joint continuity (`PieceLayout.fit`, replacing the inset rule): the ground truth is the placed blocks. For each
  sideways shift (within max(3, width)) the run's end face (the straight's solid face toward the joint, trim skipped)
  meets the joint at the first layer from its face inward that holds blocks in front of at least half the face's
  visible cells (`PieceLayout.visible`: the ground layer and up; foundations are buried and never decide), unless
  that overlap is destructive in either build order (then the run stops at the joint's box). The shift with the
  best match of the two visible cross-sections wins (Jaccard: 1 = same shape, no air gap, no sideways step), then
  the shallowest contact, then centring on the joint's fullest visible layer, then the smallest shift. The joint's
  turn maximises every run's match plus block match, each line's straight as it is really placed (a line arriving
  at the joint runs the other way from one leaving it). The old rule scored the rows "as wide as most rows", which
  for the medieval walls were the nine buried foundation rows: it lined up the foundations and stepped the visible
  wall by one block (Ethan's screenshots). End caps meet their run the same way (turn along the line by face score;
  the cap follows the run's shift). SelfCheck (`JointCases`) lays out every bundled road / wall family's corner,
  inner corner, T, cross, tower and end cap, both turn directions, flipped and unflipped, voxelises the result
  (blueprint blocks at their final turned / offset positions, the same path as the ghosts) and asserts per run that
  the placed cross-sections match as well as any shift could (brute force on the blocks) and that the fit's own
  number equals the one measured on the blocks; medievaloak's wall body (rows 3..6) must continue exactly at every
  corner and T. It prints the continuous joints and a table of the rest with the rows that differ (most are a
  joint arm wider or narrower than the straight, or a tower's air ring). `./gradlew wallJoints -Pout=dir` writes
  top-down PNGs of every case (columns by highest block, joint box yellow, run boxes green, one contact strip per
  run); add `-PallLevels` for every level / variant number (names get " L<n>"; the default is each group's top) and
  `-Ponly=<regex>` to write only matching file names.
  SelfCheck's joint checks run over all levels as ratchets against `src/test/resources/joint-baseline.txt`
  (wallCornerTurns, noOverhang, throughArmsAligned, tShiftCentred) and `no-contact.tsv` (runs touching nothing per
  family) and `joint-audit.tsv` (the audit below, per pack and issue): a new failure or a baselined case that now passes
  fails; `-DwriteBaseline=true` on SelfCheck rewrites them (`-PscArgs=...` passes it through Gradle).
  A run touching nothing stays inside the joint's lateral span, centred (a tower's centre line), unless the joint's
  outer face clearly continues the straight's end elsewhere; a corner's turn goes by contact first, and only when no
  turn touches any run by how much its arms (against its closed sides) look like the straight's end. The test reader (`PackPieces`) takes the ground layer like the game: primary offset y minus the
  `groundlevel` tag's depth below the anchor (1 without one).
- Mirrored joint pieces (after 0.3.1): a piece orientation is quarter turns 0-3, or `PieceLayout.MIRROR | t` (mirrored,
  then t turns). The flag is far from the turns (1 << 16) on purpose: any other int is plain turns modulo 4
  (`normOrient`), so turn arithmetic on straights (`sturn` + 2 for a flip, `- rot` into a joint's frame) can never land
  on a mirror. A first cut used the RotationMirror ordinal itself (4-7 = mirrored) and every flipped line heading the
  back way (sturn 4 / 5) laid out, ghosted and pasted mirrored straights (review); `sturn` now also wraps to 0-3
  (`PieceLayout.straightTurns`, SelfCheck drives it for both axes x 4 directions x flip x frame turns). `orient` adds
  turns keeping the mirror; `ordinal` / `fromOrdinal` convert at the edges (`PieceCatalog.rotation`, `PlannerDecos.turns`,
  the joint editor's picker). `Grid.mirrored` / `oriented` = Mirror.FRONT_BACK, x to sx-1-x, then the turns.
  `PieceCatalog.rotation / rotated / grid`, `Placed.turns`, ghosts, batches and the server carry it (the wire takes the
  RotationMirror ordinal 0-7, as before). Built records (`P` rows) write a mirrored turn as `2m`; a plain number reads
  modulo 4 (0.3.1 wrote 4 / 5 for flipped straights; the server recorded their ordinal 0 / 1, which removal still
  sends). Straights and gates are never mirrored (the smoke suite draws flipped lines west and north and reads the
  ordinals, `/lineturns`).
  The automatic search still tries the four plain turns only; a mirror comes from a setting: per style, the joint
  editor's Mirror (M) saves `joint|` values like `2m` (`jointValue` / `jointFix`; plain values unchanged, a damaged or
  out-of-range turn ignores the line) and a mirrored joint's run alignments use `align|..|<turn>m|..` keys; per joint,
  the joint menu's Turn ⟳ / Mirror ⇋ (refused at a built or sending joint) store an orientation in the plan's joint
  map value (`Plan.jointType` = low 4 bits, `jointOrient` = the RotationMirror ordinal + 1 from bit 4, `withOrient`; a
  `J` row with a plain type reads as before; 0.3.1 skips rows of 8 and up, so such a joint opens there as auto; a type
  picked in the menu clears it), which `PieceCatalog.joint` uses over the search and over the style's setting (whose run
  alignments then step aside). End caps take neither (they follow their run).
  The palisade complaint ("posts on the outside, not inward"; no orientation of `palisade_corner` met both runs, one
  arm always "Gap") was the straights' run axis, not the turn: they were laid across the line (see Run axis). Along
  it, the search turns the corner's log L onto both runs (match 0.97 each) for a ring drawn either way, with no
  setting. The outside itself comes from the walls' flips, now set automatically (Walls face out on their own); the
  automatic search still tries plain turns only (a mirror of a corner keeps its inside inside, so it can't move a
  walkway across the bend). Straights get no mirror: Flip already puts a wall's other side out, and a
  lengthwise mirror only moves end details along a tiled run (87 of 116 bundled wall straights differ end to end).
- Auto is from the topology and the walls' outside (`PieceLayout.autoRole`): an L gets the outer corner, the inner
  corner when the walls face out into its bend (`concave`; a ring's reflex corner, whichever way it was drawn, since
  the flips now follow the ring), three = T, four = cross; the tower only when chosen per joint. (Before automatic
  flips every L got the plain corner: a left turn and a right turn drawn the same way differed only by drawing
  direction, which Ethan read as inconsistent.) Stand-ins
  (`PieceLayout.jointRoles`, used by the layout, the reach estimates and the joint menu): a missing corner takes the
  inner corner and the other way round, a missing T or cross takes the tower, else it is a butt joint (the old code
  put the corner at a T, which faces two of three walls). Roles come from the piece's file name
  (`PieceSets.role`, most specific keyword first: gate > inner > T > cross > corner/curve/outer > tower/pillar >
  stairs > end > straight); so original walls/cobble's `cobble_corner` (a 10 x 10 tower-like block) is its corner
  and `cobble_tower` its tower, nothing else. The tower's gap is still computed, for the edit-mode hint
  ("T · gap 4 (tower: 0)").
- A branch onto a wall's body (`LineSnap.crossing` + `Plan.split`: the end lands on the wall's axis cell, the click
  splits it there, three ends meet) lays out like any T; with no T piece or tower the butt joint's branch meets the
  owner wall's body with `fit` (the owner's straight stands in for the joint piece: the box may hold an air margin),
  so it starts at the first layer holding blocks in front of its face when that overlap is non-destructive, else at
  the box (a 1-block gap where the margin is air: birch, incan, lostcity walls - the table says so). SelfCheck's
  `T-split` cases build it through those two calls; `T-split-butt` covers the families without a T piece.
- Closing a ring: the end snap onto the chain's own start (any free end) wins over the T snap when that end is
  within the snap radius of the T cell, so a ring never splits its first wall a cell from its start and leaves the
  corner without a joint; each corner then has two ends and gets the chain's joint (towers when drawn with towers).
- Joint menu rows show the alignment too: "fits · 92% aligned" (green from 90%, amber below; the least run match at
  the joint, `PieceCatalog.jointMatch`), and each type is tried with every flip of the unlocked walls there (a corner
  piece's ledge sits on one side): the trial that fits, then matches best, then flips fewest wins, "flips 1 wall" says
  so, and applying it flips them. The harness's medievaloak inner corner cases (both turns, both flips, walls arriving
  or leaving) are all 0.77 (plinth row only) or 1.00, so an offset there in game isn't the turn or the flip.
- Towers: a run stops at a tower's box when the ring beside the body is air (an overlap would clear it in either
  build order); the edit-mode joint label says "1-block gap (the joint's ring holds air ...)" (`jointGapAir`). A
  thin wall on a wide tower is centred to half a block (shift 0 on ties: walls stay straight through a tower).
  Dormant: `PieceLayoutJoints.jointFirst` + `destructiveAfter` (only a run's air over a joint block counts, so a run may
  fill the ring: 127 of 162 tower cases would reach the body, medievaloak included; 35 still stop). It is OFF
  (`PlanView` sets it false) because nothing guarantees the paste order the rule assumes: the server pastes in
  the order it receives, a refused or timed-out batch drops only its own segment's rest while other segments' runs
  still go, Build selected can send runs before their joint's owner, and a joint next to an already built run is
  never first; in each case the joint's air would clear standing run blocks. `commit` still sends a segment's own
  joints first (harmless). Turning it on needs a server-side atomic paste of a joint together with its touching run
  ends, or a server re-check of a joint paste against standing blocks (skip its air cells over them); survival
  would keep the gap either way (builders take orders in any order).
- Drawing past a perpendicular wall's free end (`LineSnap.passing`): an unlocked free end within the snap radius of
  the live line, between its start and its end, moves onto the line along its own axis (`adjust`) and the live
  segment is split there on the click (`teeCell`): a T with the chosen joint type, shown live ("snap: T with a
  wall's end"), the same result as dragging that end onto the line in edit mode.
- Clear asks "Click Clear again to remove all N planned wall segments" (3 s), then removes every planned segment of
  the tool at once (the chain ends, the plan is laid out again) and says what stayed: "N built or sending walls kept
  (Remove deletes built ones)".
- Joint menu (edit mode, a click on a joint node; `LineJointMenu.openJointMenu`, `Plan.menuTypes`): the types that mean
  something for the node's shape (a free end: auto = its cap, end cap, tower standing at the wall's end, none; an L:
  auto, corner, inner corner, tower, none; a T: auto, T, tower, none; a cross: auto, cross, tower, none; straight
  on: auto, tower, none), the panel saying "This end" / "This joint"; an end's type is saved per cell like a joint's
  (`J x z type`, pruned with the end) and laid out at the free end by the same fit rules (a tower there is a joint
  with one run), only those the family has a piece for, each with a 3D thumbnail
  (`PieceView`), its name and "fits" / "won't fit: a wall lacks N blocks" (the same trial `setJointType` refuses
  with); hovering a row shows it in the world (the type is set without saving, `PlanView.relayout`, and put back),
  a click applies, Esc or any other press closes. C still cycles.
- Lengths: a chain's free end tiles exactly (no reserved room); when the next segment turns, the last one grows at
  the corner by what the corner takes (`chainGrowth`, shown live) and the new segment moves out with it. Edits never
  silently drop a straight: an edit drag snaps (without Shift) to positions where every run with joints at both
  ends still fits exactly (`Plan.fitMove`; the status turns amber with Shift when a piece would be lost), runs with a
  free end re-fit after a move or a joint-type change (`Plan.refitFree`, growing first), a joint type that would cost
  a run fixed at both ends a straight is refused with how many blocks it needs, and a drop that turns a corner into
  a T grows the affected walls' free ends (or warns).
- Edit mode UX: amber diamond rings at every segment end / joint and a small amber diamond mid-segment (never the
  citizen markers' squares), constant size, picked within 12 GUI pixels (nodes first, `LineSnap.pickHandle`); paler
  on hover, white-hot selected, green / orange / red while dragging; the joint types over the joints; a label for the selection ("Segment 2/5 · 9 blocks", "Whole wall
  · 5 segments · 47 blocks"); a status line while dragging, Esc cancels; a flash on release ("Moved", or why not);
  a hint at the cursor. Selection: a body click = that segment; Alt, a double-click or the Whole wall mode (Tab /
  the panel toggle) = every segment connected through joints (`Plan.connected`); a body drag moves the selection,
  attached ends follow. R and Del act on all selected segments, C only on a selected joint. The panel's Edit button
  is full width ("✎ Edit (X)" / "✎ Editing — click to draw", header "Wall · Editing").
- Clear (line panel): removes the tool's planned segments (built and sending ones, huts, decorations and the
  other tool's segments stay; `Plan.clearTool`), after a second click within 3 s; Undo restores them as one group.
- Removing (line tool): the planned segment under the cursor is highlighted; Del, right-click (no chain active) or
  Remove deletes it, and its neighbours' joints are laid out again; Undo (Backspace) with no chain brings removed
  segments back (last 32).
- Built records: a segment whose batches were all accepted stays in the plan as built (faint grey outline, no ghost,
  never built again, removable), so new segments snap and join onto walls already built. Segments whose batches are on
  their way are never split; a built one splits only for a T into its body (above), else overlaps show red. A built segment never owns
  a new joint piece: an unbuilt segment meeting it places that one.
- Committed pieces: each gets its own outline the height of its blueprint box, inset (Structurize draws its own
  white box around every ghost, which can't be turned off), green / red per piece, white for the selected segment,
  yellow for the hovered one.
- Panel (`PlannerScreen.linePanel`; icons in `client/PanelIcons`, pixel art drawn with `g.fill`): header (tool icon,
  title, [?] help, [Pieces]), the Edit button (full width, green while on) and, in edit mode only, the Picks row
  (segment / whole road or wall). PIECES: family, level or variant (only with more than one; variants: one, or mixed by
  piece index), the 3D preview of the selected part (`previewRole`; arrows browse that part's pieces, the planned piece
  under the cursor shows instead), piece-type tiles (click picks the part; parts the set lacks are dimmed) and, walls
  only, a Gate toggle (the selected segment, or the next one drawn; reset after a drop). SHAPE: Height, Joints, Flip,
  Fill gaps, the segment's numbers. BUILD: mode, builder, Undo / Remove / Clear / Done / Build. The preview shrinks
  (100 to 48) and then drops when the screen is too short. Hovering a tile or an arrow draws a 3D tooltip (Minecraft's
  tooltip look, z 1000, left of the panel) last, above every panel.
- Pieces panel (`piecesPanel`, opened by the Pieces button, beside the line panel): one row per role with a green check
  badge when the role resolves to a piece, arrows through auto / none / every group of the family (hover: the piece it
  switches to, in 3D), and Set up pieces... / Fix joints. Picks are saved per pack in `mccitybuilder/piecesets/<pack>.txt`.
  Anything drawn over the 3D views (arrows, captions) is lifted to z 500: the views draw at z 400 with depth.
- Materials (new payload types, protocol stays 11; `planner/Materials` pure, `client/MaterialsView`, `server/WarehouseStock`): the line panel's
  "Needs 2,140 items · short 340" row above the footer (amber short, green covered) opens the Materials panel in the Pieces
  panel's place (`piecesBox` is whichever side panel is open; one at a time; same BLOCK hit priority, fit and tooltip rules;
  the wheel scrolls its list). Tabs All / Roads and walls / Huts (huts include decorations); rows: item icon, name, need, have,
  short (red); refresh button; hint "Have = your inventory + warehouse + builders" (an older server: "...warehouse racks."), wrapped on up to two
  lines (any more cut, whole on hover); every cut text in the panel (title, summary, item names, tabs) shows whole on hover. Needs =
  `Blueprints.cost` (the palette's own GET_RES_REQUIREMENTS walk, any pack / path; a cropped straight is cropped first) of
  every plan entry (a hut at level L counts levels 1..L, each its own blueprint, as survival builds it; decorations once) plus every piece of every planned, unbuilt line (`PlanView.linePieces`, built lines
  skipped; entries leave the plan once built), merged per distinct blueprint. Totals are cached on
  `(layoutVersion, entries hash, Blueprints.generation, PieceCatalog.loadVersion)` and recomputed only on a change (or half
  a second after a list was still loading), at most 3 new blueprint walks per pass. Have = the player's inventory +
  `WarehouseStock`: client `Query(colony)` (on first show, every 10 s while shown, and the refresh button, at most one per 2.2 s)
  to the server, which checks `ACCESS_HUTS` in that colony, rate limits one per player per 2 s (`Materials.allowed`; a too-soon request gets the last answer again), sums every
  `IWareHouse`'s `getContainers()` racks (`AbstractTileEntityRack.getInventory()`, loaded racks only) and replies
  `Stock(colony, dimension, item -> count)` (the client matches both). Builders' stock (`Query2` / `Stock2`, `stock_query_b_11` /
  `stock_b_11`, a second payload pair beside the first so protocol 11 keeps its meaning: an older server lacks the channel and the
  client asks with `Query` instead, an older client only ever sends `Query` and gets the warehouse counts): `Stock2` carries item ->
  {warehouse, builders}; the builders' count is every `ModBuildings.builder` hut's `getContainers()` (each read once through `WarehouseStock.inventoryAt`: a rack's own
  `getInventory()`, the hut block included (it is a rack too; its capability is every rack of the building combined, which counted each item
  three times in the first version), a plain container through its `Container`, else the capability; loaded positions only, a position already counted for a warehouse or another hut skipped) plus each assigned
  citizen's inventory once (`ICitizenData.getInventory()`); only inventories are read, so what a builder placed is never stock.
  The same permission check, rate limit and last-answer replay serve both. Have = `Materials.total(you, warehouse, builders)`; the
  hover over a row's Have lists the sources (`Materials.breakdown`); wide numbers shorten (`Materials.compact`) with the whole number
  on hover. Dev bridge: `citizenstock x y z item n`, `hire x y z`, `materials` rows end in `you= wh= bu=`. Hidden when nothing is consumed: `Planner.instant()` (creative + Instant) or `Planner.funded()`
  (creative + Builders (free) on a City Builder server). Not reachable from the plan panel (its row would need its own
  placement rule); huts show in the line panel's All and Huts tabs. Dev bridge: `materials [open|close|all|roads|huts|refresh|mode X]`.
- Joint count (`client/JointCheck`, `JointTuning.Probe`, pure tally in `planner/JointCount`): the Pieces button's amber badge and
  "Fix joints (N)" count the family's cases with a REAL problem: `overlap` (`PieceLayoutAlign.destructiveAt`: blocks would break) or
  `opening` (`PieceLayoutAlign.openingAt`: a whole slice across the run's axis, between the joint's last block toward the run and the run's
  first, with no block at all: for a wall air base to top across its thickness, for a road the surface band `y -2..1` around the ground).
  `nofit` (a gap or poor match that leaves blocks in every slice: trim, berm, kerb, parapet) and `offcentre` are MINOR (`JointCount.stateOf`), and so is an opening at a TOWER joint, reported as `towergap` (a 1-2 block slit where the parapet ring meets a wall end; it reads as the stakes' own rhythm in game):
  no badge, a grey "(N minor)" and a grey heading in the hover. The dev bridge's `inv count` still leads with the strict count (real +
  minor), which the tuned-joint ratchet keeps; it also prints `real=`, `minor=` and `oldreal=` (the earlier overlap-or-nofit rule). A
  headless editor instance lays out one case per frame (`Probe.step`), so nothing stalls; the cache key is pack, family,
  `setupVersion`, `loadVersion`, the overrides' hash and the level; cases still loading are retried after a second.
  The count shows only once every case has a verdict. Hover lists the real joints (amber heading) then the minor ones (grey); a click opens the first real one, else the first minor one.
- Hits: a panel drawn over others puts its hits first, then a no-op `BLOCK` hit over its box (`raise`, `blockerAt`): clicks,
  wheel and tooltips stop there. The line panel does so over the queue panel, the Pieces panel, the joint menu, the coach tip
  and the large preview likewise.
- Set-up screen (`client/PieceSetScreen`): rows grouped by role now (`current`), items scroll by item; the picker's arrows /
  value button call `stepRole` (the same the dev bridge's `setupstep` calls); the right panel is a 2-column role tile grid
  (`PieceSets.slots` of the family's tool) with a rich tooltip (`drawRich`), the 3D preview and More / Cancel / Save. Edits stay
  in `changes` until Save (`PieceCatalog.setSetup`), as before. Bridge: `/open setup road|wall`, `setupstate`, `setupstep`, `anchor`
  (tile_ROLE, row_i, row_prev_i / row_next_i, save, cancel, more) work on this screen too.
- Dev bridge for the panels: `anchor <name>|list` (boxes of the drawn controls), `tip` (the 3D tooltip's text),
  `panelstate picks|preview|layout|dragging|has|role|setrole`, `jointcount` (ref / probe / panel counts and timing), `jointmenu open|type|set`, `inv info|open|count|tune` (the current pack's families, a joint case in the editor, a family's joint count, Auto-fix + Save; see Shipped set tuning).
- Preview (`client/PieceView`): Structurize has no GUI blueprint renderer (its `BlueprintRenderer` draws in the
  world stage only), so each piece is baked once into vertex buffers (one per entity render type, the block models
  the world uses, full-bright, at most 6000 blocks; animated / entity-model blocks such as chests are left out) and
  drawn with inventory lighting in a scissored box: slow turn, drag to turn, wheel to zoom. Arrows browse every piece the line uses at its level / variant
  (`PieceSets.browse`: straights, corner, inner corner, T, cross, end, gate, tower); the planned piece under the
  cursor shows instead; the corner button opens a large view.
- Style: the palette and the line tools use the colony's own style pack (`IColonyView.getStructurePack`) each time,
  unless the player picked another for that colony this client session; a style that isn't installed falls back to
  the first pack with a chat hint (once per colony and session).
- Build: each piece is a normal decoration from the real pack, through the server part as `piece_batch` messages of
  up to 16 pieces in drawing order; the server runs them one by one through the same DECO (creative paste) /
  DECO_ORDER (survival builder work order) checks as single decorations, plus: every path must be a road / wall
  piece, a batch can queue behind a running one (96 queued at most, one kind - creative or survival - at a time),
  at most 64 open road / wall decoration work orders per colony (counted from the colony's orders, so restarts don't
  forget them, and checked again right before each order is added), one summary message per run (placed / ordered
  vs skipped). The server answers every batch (`batch_result`: accepted, or refused with a reason); the client sends
  the next batch only after that answer (10 s timeout) and keeps a segment in the plan until all its batches were
  accepted (refused: it stays, its other batches are dropped, the reason is shown). A run whose piece never released
  is resumed by the player's next request. Payload protocol "3" (optional; "2" before single requests got answers): a client and server of different builds refuse the
  channel instead of mis-decoding; answers go only to clients that have the `batch_result` channel. Busy marks are
  time-stamped, and a request releases only its own (a stuck piece finishing late can't clear a newer mark). Survival is checked when ordered: builders later replace what is there
  when they build.

### Recorded pieces back into the plan (`planner/Adopt`, `client/PlanAdopt`)

- End joins, T's and crosses work off built `Plan.Line`s and their `builtPieces`; a road the server recorded
  (`BuiltRecords`) but the plan has no built segment for (a plan file lost or emptied, a removal refused after the
  segment had left the plan) was only a decoration. `PlanAdopt.check` (top of `PlanView.refreshLines`, keyed by
  decosVersion / builtVersion / setupVersion / line count; nothing while `PlanView.busy()`) takes this player's records
  outside the plan (`PlannerDecos.otherPieces` + `own`: owner = player, unknown only in singleplayer), per pack and
  family, and `Adopt` rebuilds them: touching pieces form a group; runs = straight / gate / cap / slope pieces side by
  side along one axis; joints = corner / inner / T / cross / tower pieces at a run's end. Unknowns (each joint's cell,
  shared by the runs between joints; a free run's line across; the leftover cells at a free end; the drawing
  direction + flip) start from the boxes and are moved by laying the guess out with the normal
  `PieceCatalog.layout` and comparing: a joint piece off by (dx, dz) moves its cell by that; a joint of another piece
  gets the record's role as its joint type; a run that doesn't match tries one more leftover cell, then the other
  direction flipped. A group is adopted only when the layout puts down exactly its records (path, orientation, anchor
  x / z; the record's y is kept: the ground has changed since), whole or not at all; failures are logged once
  ("kept as they are") and not tried again for the same records and set-up. Varied (variant -1) and slope-swapped
  runs, by-hand joint turns, and groups touching a segment already in the plan stay decorations.
- Pieces that just left the plan's built pieces (taken down, replaced by a T) wait until the server's record pages stop
  listing them (at most 2 min): a removal's records go piece by piece after its answer, so it never comes straight back.
  A plan load resets this. Blueprints still loading are retried every 2 s, every 30 s after five tries; a failed
  blueprint or a pack the client lacks stays a decoration.
- Removing a built segment (Remove / Del, `LineActions.removeHovered`) keeps it in the plan, built, until the server
  accepts the removal (`PlanView.onBatchResult`): refused or unanswered it stays and the player is told
  (`line.remove_refused`); without the server part nothing is sent and it stays (`line.built_kept`). A T's replaced
  segment that the server kept a piece of (`kept x y z`) comes back into the plan with that piece.

A group the normal layout doesn't reproduce is tried once more with the corners centred on their cells
(`PieceCatalogJoints.noCornerMove`): roads built before corners moved onto their lines' axes, or with a saved corner
nudge. Adoption depends on the piece-set tuning in force: with Ethan's tuning 73 of his 74 recorded pieces come back, on
default sets 55 (a loop he built with the nudges can't match without them). Adopted pieces are frozen, so later tuning
changes don't undo an adoption. Known limit: in a set with only long pieces an adopted road's free end can lie a few
cells past its last piece.

### Single pieces (`SinglePicker.singlePanel`, `PlannerPlacing.single`, `PieceLayout.snapFlush`)

- The road / wall panel's Single piece button (beside Edit) opens a picker where the Pieces panel opens: the family's
  groups at the line's level / variant, grouped Straights / Joints / Slopes / Ends & more (every SLOPE piece; a set
  without one shows a "Set up pieces" hint instead of an empty group). Rows scroll with the wheel.
- A picked piece is decoration placement with piece semantics: its anchor sits like the line tools' pieces (ground
  offset minus one), its ghost snaps flush to the nearest face of a planned or built piece within 2 blocks (pure
  `snapFlush`: no gap, no overlap, side edges lined up; that piece's ground level), Alt places freely. Each click plans
  it as a `Plan.Entry` with `single = true` (one LineView undo step, entries included) and the piece stays picked.
- Singles are entries, so Build sends them like decorations (server part DECO / DECO_ORDER), Materials counts them with
  the roads and walls, and they render whenever plan mode or a line tool is on. Saved as `SP` + the entry's 14 fields
  (older builds read only 14-field rows: they skip them). They never take part in joints or layouts.
- Editing (`PlanView.singleSelected / singleAt`, `LineEdit.press / singleDrag / singleRelease`): with the road / wall
  tool's Edit on, a single under the cursor wins the click over a segment (outlined while hovered, white when
  selected) and takes the plan-entry keys (`GuideCoach.entryKeys`: arrows, PgUp / PgDn, R, M, Del; Backspace stays
  Undo; `[ ]` stay the tool's level). A drag lifts it out of the plan into the Single piece ghost (`PlannerPlacing.liftSingle`,
  its turn kept), so it snaps flush like placement; the release plans it there (no second undo step), Esc puts it back.
  Every single edit is one LineView undo step (entries included), saves and re-runs the clash pass; one in the entry
  queue (being built) is refused with a flash. Built singles leave the plan, so there is nothing to edit. Plan mode
  selects singles too (its edits are now undo steps for singles).
- Hand steps in Edit: `LineWheel.scrollStep` runs in Edit (not during a drag or a lifted single). The thing under the
  cursor wins: a hovered single takes Shift / Ctrl + wheel as raise / lower, else a hovered segment steps; a selected
  single takes Shift + wheel with nothing under the cursor. A planned segment hovered 0.7 s shows the wheel keys by the
  cursor (two rows at most).
- The Pieces panel's rows open a part picker (`PlannerScreen.rolePicker`): the < > arrows' choices (auto, none, every
  group of the family) as tiles drawn by the Single picker's `tileAt`, the current one framed white, a click sets the
  part like the arrows (override + relayout). Left of the Pieces panel, else over it; wheel scrolls; Esc / outside closes.

### How-to guide (`client/PonderScreen`, `planner/Ponder`)

- Scenes: each step is a small plan laid out by the planner itself on a plate (`PieceCatalog.groundOverride`: flat or a slope), always
  in MineColonies' own Colonial, whatever style the player builds with: tall or
  leafy walls and styles with few pieces hid what a page shows (`PonderScreen.pack`). `Ponder` holds the scripts as pure data; `PieceCatalog.pieceDy` (hand steps) is ignored while a scene lays out.
- The plate is baked per step and per phase (`held` before a click, `sink` while the previous step's pieces go): a piece stands in a hole
  of the plate from its lowest block up, so the pieces of the step before keep their holes until they have sunk (without them they sat
  buried in grass and showed as dashes). They sink at the click when some of the step's pieces stay, at once when the scene is replaced.
- The cursor is `Ponder.cursorAt(topic, step, t, ...)`, a pure function: waypoints (`m` move, `c` click, `p` press and hold, `d` drag
  to) glide eased in turn, starting from the last waypoint of the nearest earlier step with a cursor (so no step starts with a jump: it is
  kept in cells and projected every frame, so a moving camera carries it), with a ripple and the pointer's pressed look at a click. The
  click time of a step (`Ponder.clickAt`) gates when its new pieces drop. `Step.label` is the planner's cursor label shown once the cursor
  has arrived (the loop page's "connect: L"). SelfCheck checks continuity, smoothness and the loop page's final click.
- Tools: a topic names its tool (most pages walls, Gaps / Building / Auto-route roads; a page that types a tower takes a wall family with
  tower pieces when the style has one), a step may name another (`Step.tool`: the Walls and roads page's road);
  each step's coordinates use its own tool's longest straight. Waypoints, marks and callouts on a segment end follow that end when `~` /
  `gap` moved it (`Scene.moved`, `PonderScreen.at`: the step's own layout, else the step before's, so a drag presses the node it left).
- Edit drags (`Step.move`: `p`, `d`, then `r` lets go) preview like `LineRender.renderEdit`: a flat cyan strip along every segment of the
  step before, the pressed node (or the middle handle's segment, both ends) moved by the cursor's whole cells; the step's pieces drop at
  the release (`clickAt`), the old ones sink then.
- Huts (`Step.hut`, the route page): the style's residence (else builder's hut) from `Blueprints`, turned so its front door
  (`Blueprints.front`) faces the road, the cell outside the door on the given cell; they stand from the first step and the camera frames
  the whole stage while they are in it.
- Text that does not fit ends in "..." with the whole text as a tooltip (`fit` in `PonderScreen`, `PlannerScreen`): the planner's panels use
  `PlannerScreen.fit(text, x, y, w)`, which adds the hover box.
- Dev bridge: `ponder <topic> <step> [t]` opens the guide at a topic index and step (1-based), held at fraction t of the step (omitted: playing);
  `ponder dump` prints the step's layout.

### Stepping planned segments and pieces by hand (`planner/ScrollStep`, `client/LineWheel.scrollStep`)

- Shift / Ctrl + wheel while drawing (Shift alone before the first click with nothing hovered) changes `LineView.dy`
  (`LineWheel.draftStep`), for the segment being drawn and the chain's next ones (one going straight on takes it:
  `LineView.onward`); `endChain` and the tool going off set it back to 0, the undo snapshots hold it.
- Before the first click `dy` is the tool's own start height (`Config.ROAD_RAISE` / `WALL_RAISE`, `LineView.raiseTo`): the panel's
  Raise row, PgUp / PgDn and Shift + wheel over anything but a planned segment set it, and the hover preview stands at it. While
  drawing `dy` is that chain's; its end goes back to the start height (`dropDy`). Roads default to +1. Starting on a
  road or wall takes its `dy` (`LineView.heightFrom`), so extending an older one makes no step.
- Shift + wheel on a hovered planned segment (road / wall tool on, not drawing, not editing) changes its `dy` (the PgUp / PgDn offset);
  Ctrl + wheel changes `PlanView.pieceDy` for the hovered piece (key: `Plan.pieceKey` = tool + the piece's box corner, not the segment's own key, which changes on a split / join, so steps survive a branch start, a T, drawing across and their Undo; `prunePieceDy` drops keys whose corner lies inside no same-tool segment any more). A hut ghost keeps Shift + wheel,
  the camera zoom keeps the plain wheel.
- `ScrollStep` accumulates deltas (a trackpad's fractions), steps when a whole notch gathered, at most every 120 ms, forgets after a pause
  or a turn; steps clamp to +-16 (`clamp`); steps within 0.5 s share one undo checkpoint.
- Layout: `PieceCatalog.layout` adds `pieceDy` to a run piece's level after the mode's heights, seam sharing and fills; built lines never
  take it. Joints are not stepped: a joint stands as high as its own ground or the first piece of any run meeting it, and those pieces rise
  to it (the existing rule), so raising a segment raises its joint with it and lowering stops at the joint (the end piece stays flush).
  Ctrl on a joint says so.
- Saved as `O tool x z dy` rows (`Plan.write` / `readPieceDy` / `prunePieceDy`; older builds skip the row type, old plans load unchanged; rows
  without a line from the first draft are dropped); the undo snapshot carries them and an undo assigns them without saving (its `setLines` saves
  once, against the restored lines). The file write is held while a gesture runs (`PlanView.holdSave`) and written when it pauses, or at once when the planner closes or another plan loads (`flushSave`); the flat Y /
  "Y nn" label is the segment's own level, not a stepped first piece's. The wheel accumulator resets when the hovered segment or piece changes. "Y 72 (+3)" is `LineWheel.stepText()` at the cursor; the amber air under raised pieces is the existing
  `PlanView.floating`. Dev bridge: `step whole|piece delta`, `stepstate`.

### Snap-endpoint markers (`client/EndMarkers`, `planner/EndMark`)

- Drawing only; the snapping is `LineView`'s and unchanged. Every open end of the tool's own kind (`endCount == 1`; built ends too) is a
  marker, cached per `layoutVersion` / lines / tool. No circles: at each end the END FACE of the segment's last piece (its real width x
  height on the open side, from `PlanView.linePieces`) glows (a translucent quad in `EndMarkers.QUADS`, drawn in its own pass after the lines
  batch from `PlannerBorder.renderWorld`), crisp corner brackets (short L-shaped line pairs, ~0.45 block per leg) frame its four corners, and
  two small solid chevrons (filled arrowheads) lie flat just past the end pointing the way a new segment continues. Brackets and chevrons
  grow with the camera height (`EndMark.scale`).
- State per frame: faint (idle, or not near: faint cyan face, brackets, chevrons), near (drawing, cursor within 3 capture radii, not under
  Shift: the face pulses, brackets opaque, chevrons march outward one after the other, a thin dashed pull line from the cursor to the face),
  snapped (`LineSnapView.snappedTo`, which also covers a free end that moves, `join_moved`: solid green face and brackets, chevrons hidden, the
  badge) or blocked (an arm already runs that way, or the set has no piece for the joint: amber face and brackets, an X on the face and the
  reason in the badge).
- Badge (`CursorLabels.endBadges`, billboarded, sized to its text, wrapped onto at most two 180 px rows, flipped to the other side of the end when it would run off the screen): the joint word (L, T, Cross, Tower from
  `EndMark.joint`) and the verdict from the live layout's `jointMatch` / `jointGapAir` (`EndMark.verdict`: gap -> problem, amber; below
  90% -> minor, grey; else fits, green). Dev bridge: `endmarks`.

### First person and caves (`client/FlyCamera`, `mixin/FlyLightMixin`)

A second planner camera with the player's own limits: it moves in small steps and stops at blocks, so it can't show what the
player couldn't see by being there (a cutaway view was tried and dropped for that reason; don't bring one back). Under a roof it
is the only camera. Cave light is a weak night vision on the light texture, client only. Shader
packs ignore that texture, so `mixin/FlyShaderLightMixin` also answers Iris when it asks for night vision (optional: no Iris, no mixin).

### Roads and walls below the surface (`planner/LineLevels`, `client/LineFloor`)

A segment is stored by x, z only; below the surface it also keeps `Line.near`, the floor level at its start (`NO_BASE`: the
surface). From there the floor is followed cell to cell (up 3, down 4; more is rock to go through or a gap to bridge).

- Matching segments by cell always asks at that cell: `Plan.isAway(l, c)` against the run being drawn, `LineLevels.apart` between
  two segments. A road can meet a tunnel at the foot of a hill and pass over it at the top, so one answer per segment is wrong.
  `Plan.away` is only what the cursor doesn't see (hover, picking); a drag in edit mode keeps the one it started with.
- A built segment's level comes from its pieces: the blocks there now are its own (a wall's top isn't a floor).
- Layout: without a `near` segment the code path is the one it always was. With one, each group of `LineLevels.groups` (0 is
  the surface and what meets it) is laid out alone and the results are merged; the others become blanks far away so that a
  segment keeps its index, which picks its piece variants.
- Saved as its own `U <lineKey> <level> <nth> <flags>` row, which older builds skip (the segment lands on the surface there). Shared plans use
  flag bit 4 and the base field.
- `PlanBuilt.lineKey(Line)` carries the level, so segments may lie over each other with the same ends; a `P` row is followed by a
  `PN <level>` row (skipped by older builds, which keep the piece), `U` rows say which of them they mean.
- A joint type chosen by hand counts at its x, z on every level.

### Auto-route (`planner/Route`, `client/RouteView`)

- The road panel's Route toggle (SHAPE row: Flip | Fill gaps | Route; icons only when the panel is narrow). Clicks then
  go to `RouteView`: a start, then an end (`pickCell`: a click inside a building's or plan entry's box is pulled out
  first (below), before any road end in snap reach outside that box (one inside it is still snapped to); else a planned road's end, else onto a road's body = a T, else the
  clicked cell; on or within the road's half width of a building's or plan entry's box it moves out, `Route.pullOut`:
  first the cell in front of the hut's door (`Blueprints.front`: the rotated blueprint's lower door half nearest the
  box's edge, lowest first), then each side nearest the click, each sliding up to `Route.SLIDE` cells along the side,
  until the road's square is clear of every box and claimed; every box the click is on or beside is tried, so a click
  between two huts can leave by the other's side; none clear = the clicked cell, refused). A pulled end is kept
  (`Params.keepStart` / `keepEnd`): the search treats it as free, but it never moves in by the leftover: a one-segment
  route trims its other end, else the door segment is laid with Fill gaps on (`fill`), so the road reaches the door.
  (Making it a joined end instead forced its first segment to tile exactly from the door, which cost detours and
  turns.) A refused end says
  which and why (`RouteView.failText`: inside a named building / plan, outside the border or unloaded, on a planned
  wall), wrapped on two lines in the panel's info slot like the too-steep hint. Esc / right-click back out (a search or preview is cancelled, the plan untouched;
  at the start the mode ends); Enter accepts. Turning on edit mode, another tool or leaving the planner ends it.
- Snapshot (client thread, `COLUMNS_PER_FRAME` = 3000 columns per frame, so no frame stalls): the ends' box widened by
  `Route.margin` (what the remaining length allows, at most 48). Per column: ground (`Planner.groundAt`), water (fluid
  under the ground block; lava, unloaded or unclaimed columns are blocked); boxes of buildings, plan entries and
  planned walls are BLOCKED, planned roads' piece boxes ROAD. The search then runs on a single daemon thread; the
  frame polls its future ("Routing…"), cancel flips an AtomicBoolean the search polls.
- Search (`Route.find`, pure, SelfCheck `routes()`): A* over (cell, axis of the last segment); a move is a whole
  segment along the other axis, so every route is straight runs with L turns. Lengths: a segment between two corners
  tiles exactly (`LineSnap.exact` with the corner's `expectedReach` both ends); the first / last tile exactly too when
  the end joins a road (its offset: the corner's, or the T's on a body), else (a free end) any droppable length and the
  route's end moves in by what its pieces leave over (like Done trimming a chain), so no amber gap is left; an
  uncovered tail at a joined end costs `GAP` per cell. A set without a corner piece (`corner` 0) has butt corners: the
  earlier segment runs through the corner square (`cornerEnd`, negative), the next starts past it (`cornerStart`), so
  a segment between two is its pieces plus one cell. A route never runs into itself (`Route.ahead`). Cost per block 1, per turn `routeTurnCost` (12), per block of
  height step 1.5 and 12 more per block beyond 1 (steep grades are gone round, a gentle rise is climbed), routes shown
  before 3 per cell (Try another; the same route again reads "no other route"). Obstacles and water are widened by
  the road's half width; ROAD cells are free only near the two ends (a route never runs along another road), and the
  first / last segment never leave / arrive along an arm already there (`Plan.arms`). Refused: ends farther apart than
  `routeMaxLength` (Manhattan), ends whose road squares overlap with no straight between them (`touching`, `Route.touching`: off line,
  or in line but shorter than the offsets plus the shortest straight; a pulled door cell on the street it is beside,
  whose only route was a loop round the hut), an end on an obstacle, no way within the length, and a short hop the
  long way round (`too_close`, `Route.tooClose`: ends under `SHORT_HOP` (10) apart, Manhattan, whose best route is over
  `DETOUR` (4) times that; "draw it by hand or use Single piece"). Longer detours are only shown (the player accepts or not).
- Preview: the route's segments (`LineView.next`, the panel's options) laid out with the plan, its ends split as the
  drop will, as the live ghosts (`LineView.showPreview`, so the roads it joins are drawn from the same layout), a cyan
  centreline, the label "Route: N blocks · M turns" and a floating Accept / Try another / Cancel bar under its end.
  Accept = `LineView.dropRoute`: each segment checked with the line tool's `refused` first, then one checkpoint, the
  start split, every leg dropped through `drop` (T at the end, refit of joined roads), the chain ended; afterwards they
  are ordinary planned roads.
- Bridges (inventoried 0.3.x): the pathfinder can cross water straight (`Params.bridges`, at most `bridgeMax` cells,
  no corner on water, level over the water; SelfCheck covers it), but the client never turns it on, because no style
  has bridge pieces the road tool can lay. MineColonies 1.1.1403: lostcity's road families (plain / simple / nice /
  fancy) each have a `*_bridge_segment` straight (5 x 6, the road is 5 wide), `*_bridge_start`, `*_bridge_pillars`,
  `*_bridge_cross_pillars`, but the layout uses one straight group per line, so a bridge span would need a per-segment
  straight choice (a `Plan.Line` field, saved, and `PieceCatalog.primary` / `runLengths` reading it) and its look over
  water / joins at the banks are unchecked; jungle's `bridge1-4` (10 x 20, OTHER) don't match its 8-wide roads;
  lostcity's wall bridges are walls. Byzantine 51.1: `infrastructure/bridge/{main,main_odd,road,wood}` (flat, spans,
  ramps, piers; road kit 10 wide against 11 / 12-wide avenues) is a separate kit under a folder piece detection skips
  (`bridge` names a non-piece). Sword and Kingdom 1.6: `Small bridge【1】/【2】` (7 x 5, 10 x 5 decorations of one
  length). Fixture packs (Nile, Shogun): none. Water is therefore always gone round.
- Smoke: `tools/smoke_route.sh` (sourced by smoke.sh, or alone against a running client) via the bridge's `/route`
  (`on|off`, `at x z`, `accept`, `another`, `cancel`, `undo`, `lines`, no args = state).

### Opening and staying inside the colony

- J opens only where the player stands in a chunk claimed by a colony (MineColonies' client claim data,
  `IColonyManager.getClaimData(dim, chunk).getOwningColony()`, 0 = none) whose view the client has, with the player a
  member (`IPermissions.isColonyMember`) and allowed `ACCESS_HUTS` (`ColonyGeometry.openCheck`, pure); otherwise an
  action-bar message: outside, not a member, no permission, or "still loading" (no claim data for the player's
  chunk and none within 8 chunks - `getClaimData` is null both for unclaimed and for not-yet-synced chunks - or the
  owning colony's view not synced yet). (It used to take the closest colony view, which from
  outside left the colony box and the loaded circle disjoint: the clamps fought and the camera glitched.)
- While open: the player's chunk owned by another colony or unclaimed closes it (`ColonyGeometry.leftColony`; a
  missing entry counts as unclaimed only when claim data exists within 2 chunks), and so does a colony
  box that overlaps the loaded circle by less than 8 blocks (`DroneCamera.outOfBounds`), before the clamps can pin the
  camera over unloaded land.

### Height, fog and what stays visible

- Vanilla limits: `SectionOcclusionGraph.getRelativeFrom` drops sections more than `renderDistance * 16` blocks above
  or below the camera, and terrain fog uses `FogShape.CYLINDER`, which in `fog.glsl` is `max(length(xz), abs(y))`,
  so fog also ends `renderDistance * 16` blocks straight down. Climbing past that hid the buildings, and the outlines
  too, because lines are fogged as well.
- The planner pushes terrain fog out by the camera's height above the ground (`ViewportEvent.RenderFog`, planner view
  only) and caps the zoom at `min(160, renderDistance * 16 - 16)` above the ground (re-clamped each frame, so a
  lower render distance or a valley pulls the camera down). Without a mixin this is the hard limit: at render
  distance 11+ the whole 10..160 range works, at 8 the ceiling is 112. Loaded chunks are still the server's, around
  the player.
- The height above the ground is remembered for the client session and restored, clamped, when the planner reopens.

### Colony border

An amber ribbon of quads (not GL lines) along the claim edges, in 2-block steps whose endpoints sit 0.2 above the
highest of the four columns at that corner, so it follows the terrain without gaps. Width about
2.5 screen pixels at each vertex's distance from the camera, at most 0.75 blocks. Two passes with custom `RenderType`s: no depth test at 30 % alpha
(seen through hills), then depth-tested at 90 %. Drawn at `AFTER_LEVEL` (model-view pushed by hand), after every
vanilla pass and the Fabulous composite, not inside the translucent chunk pass where the other overlays draw.

### Building selection

- `IBuildingView` carries no corners. The box is the building's current blueprint (`getStructurePack` /
  `getStructurePath`) rotated like the building (`getRotationMirror`), anchored at its hut block: what MineColonies'
  `ColonyBlueprintRenderer` (build goggles) outlines. Loaded once per pack/path/rotation on our own copy and rotated
  on the client thread; the hut block alone while loading. A click or hover picks the smallest box containing the
  hit block (`ColonyGeometry.smallestContaining`), re-picked every frame (reach 1024) and held for 6 frames on a miss. Open uses `IBuildingView.openGui(false)` (client-side window).

### Creative palette

Creative adds an "All huts" category, the default, so every hut is in one grid (survival keeps its categories). It
has no item or research gate; a hut whose lookup found no blueprint in the style pack is
greyed. Picking one shows a level picker (1 .. the highest `<name>N.blueprint` next to the level-1 file); the ghost,
materials and paste use that level's blueprint. Decorations are not offered (they need a pack browser).

### Placement modes

`planner/PlacementState` (pure): FOLLOW (ghost under the cursor, ground-aligned anchor + height offset) → click →
ADJUST (ghost fixed; arrow keys move it 1 / Shift 5 blocks along the camera's dominant axes; left-drag moves it by
whole blocks; Shift+scroll, PgUp/PgDn or ▲▼ change the height offset; G snaps to ground; R/M rotate/mirror) →
Enter / ✓ places; Esc or right-click goes back to FOLLOW, and again ends placing. A floating action bar of vanilla
buttons is projected under the anchor (`CameraMath.project`, the inverse of the picking ray).

### UI size and hidden panels (`client/UiScale`, `PlannerScreen.panelsHidden`)

- City Builder's screens run the window at their own GUI scale (`plannerGuiScale`, 0 = the game's; otherwise
  `calculateScale(plannerGuiScale)`, i.e. capped only by what the window fits, like the game's own option):
  `init()` (opening and every resize go through it) calls `Window.setGuiScale` and sizes the screen; `removed()` puts
  the game's scale back (`Window.calculateScale(options.guiScale, enforceUnicode)`). Set in the config screen only
  (no in-planner button: Ethan 2026-12-19); it applies at the next `init`. `Minecraft.setScreen` calls the
  old screen's `removed()` before the new one's `init`, so moving between our screens keeps ours. Mouse, tooltips and
  screen edges all read the window, so nothing else scales by hand.
- Hidden this frame (`panelsHidden()`, decided first in `renderImpl`) = `menuHidden` (the queue header's Hide, this
  session) or `placingHides()` (a chain is drawn: `LineView.start`, not Route or Edit; or a hut / decoration ghost in
  FOLLOW; ADJUST shows them for its level / design pickers) unless Show Menu was pressed during this placing
  (`shownWhilePlacing`, cleared when placing ends). Palette, queue, selection, line and plan panels skip; the line panel
  still runs its per-frame resets, then returns. Toolbar, guide, coach tips and cursor labels stay; Show Menu (gold,
  pulsing) takes the queue's top-right corner.

### Choosing from a list (`client/ChooserScreen`)

A "< name >" picker given `Choices` opens every choice when its name is clicked (style packs, categories, sets, hut designs,
builders; numbers and the two or three-way options keep only their arrows). It is a NeoForge GUI layer over the screen it
opens from, whose `removed()` never runs, so the joint editor's drafts and views stay. Choosing calls the picker's own arrow
action with the distance to the choice, so an unsaved draft still asks first. Pack pictures (`StructurePackMeta.getIconPath`)
are read off the render thread when their card first shows, and freed with the screen.

### Which way a set's straights run (`PieceSets.classify`, `tunnel`, `RUN`)

In order: the player's `<family>|RUN` line in the piece set file (`x` or `z`, the "Turn direction" button), a tunnel's way
through, then the size rules (shared width, else the longest straight's longer side; walls also by their open sides; roads
by width clusters). `PieceSets.shape` adds `TUNNEL_X` / `TUNNEL_Z` to a road's open sides when a passage two blocks high,
floored and roofed for three quarters of it, crosses the piece along one axis only: the arch under a bridge has no floor,
turns and crossings go through both ways or neither. It counts only when every straight of the set agrees, and role readings
mask it out. Issue #4: Byzantine's avenue tunnel is 12 (and 6) long and 14 wide.
The `|RUN` and `|ROLE` lines sit under the family's key, which a set-up change can rename (a folder splits by style once it
has two, or changes tool). Set up pieces moves them with the click that renames it: each family takes those of the old one it is
made of (`PieceSets.carried`). A key a pack update renames isn't followed.

A wall piece's outside is its blueprint's south side (along x). Packs don't all keep to that: Byzantine's and Shogun's palisades (the same files) all face
north, and its retaining wall mixes both (`longdbl`, `shortwide` and `widearch` against `long`, `short` and the corners), so
the outer corner met the backs of its walls and a tiled run swapped its parapet's side. The mod's own file for the pack marks
such pieces (`back|<path>`: `Piece.back`, `nativeDir` + 2) and corrects a piece anchored at another height than its set
(`ground|<path>` = blocks added to its ground offset; the palisade tower stood 3 above its walls). The layers
above the corrected ground all count in the joint fit (`Grid.hidden` leaves the correction out). `piece|<path>` gives a piece
its role where a pack names it the other way round (Space Wars' and Ancient Athens fortress' outer / inner corners). The
joint audit can't see a wall facing the wrong way when every fit is equal, so a new pack is judged from pictures of each case. Built-in only, no setting
in the game. The joint check can't see either: it scores what touches, not what looks right.

### Previews never ask the server (`mixin/PreviewLevelMixin`)

In singleplayer `BlueprintBlockAccess.anyLevel()` is the server's level, and `BlockUtils.getWorldgenBlock` looks up the
chunk and biomes there for every solid placeholder (and every neighbour the ambient occlusion reads): the render thread
waits for the server thread each time. At ~420 ms ticks one hospital froze the client for over 90 s (issue #3). With the
planner open the mixin answers the client's level, and `client/PreviewGround` picks the ground from the client's chunks:
the natural block at the placeholder, or the nearest under it (covered grass is dirt, anything not natural too), in
multiplayer as well. Structurize bakes a preview once per blueprint and turn, so a ghost carried into another biome keeps
the ground it was first drawn on until it goes unused for 45 s.

### Polish details

- Materials: MineColonies' build window computes them with Structurize's `StructurePlacer` and
  `Operation.GET_RES_REQUIREMENTS` over a `LoadOnlyStructureHandler`, stepping until `FINISHED` and adding each
  step's `getRequiredItems()`. The planner does the same once per blueprint on a fresh copy (the preview's copy is
  rotated) in empty air above the build area so existing blocks don't count.
- Colony border: `IColonyManager.getClaimData(dimension)` (client claim data) → chunks owned by the colony; the
  server's footprint rule (`SurvivalHandler.isBlueprintInColony`: every chunk under the blueprint owned by the colony)
  is checked on the client the same way. Invalid placements get a translucent red box over the footprint and the
  reason at the cursor; valid ones a green outline.
- Research: `AbstractBlockHut.areRequirementsMet / getRequirements(level, pos, player)` grey a hut and list why.
- Queue progress: the client view only has the builder's stage (`IWorkOrder.getStage`), shown as a stage-based bar.
- Workers: `IBuildingView.getAllAssignedCitizens()`; a pending work order (`hasWorkOrder`) disables Upgrade/Repair.

## Packages

| Package | Minecraft? | What |
|---|---|---|
| `planner` | no | `DroneCamera` (the camera model; `step` = turn + move with the pivot carried along), `PlacementState` (follow / adjust), `CameraMath` (ray, pan, ease, clamp), `ColonyGeometry` (claims, footprint, border, bounds, building pick), `Costs` (material list), `Materials` (plan totals, shortfall), `QueueOrder` (priorities, stage progress), `QueueIcons`, `HutCatalog` (palette categories, level paths), `Hints` (controls guide) |
| `client` | yes | `Planner` (state, selection, confirm) with `PlannerCamera` / `PlannerPlacing` / `PlannerDecos` / `PlannerBuilders` / `PlannerBorder`, `PlannerScreen` (UI shell) with its panels and `PlannerInput`, `Blueprints` (hut blueprint lookup), `VanillaUi`, `PlannerClient` (key, events) |

### Where the big classes' code lives

The large client / planner classes are split by area; each helper owns its static state. The helper classes of the
screens (`PlannerScreen`, `JointEditorScreen`, `PonderScreen`) hold their screen as `ui` and are created by it
(`PlannerScreen.markerOverlay`, `.linePanel`, ...); the statics-only ones (`LineView`, `Planner`, `PieceLayout` families)
call each other through plain static imports. A name you can't find in the old file is in one of these:

| Old class | Stays in it | Split out |
|---|---|---|
| `PlannerScreen` | frame loop, toolbar / banner / plan panel, shared widgets (`fit`, `stackLabel`, `picker`, `iconButton`), pack choice | `LinePanel` (road / wall panel, tiers), `PiecesPanel` (role rows, preview card, 3D tip), `RolePicker`, `SinglePicker`, `MaterialsPanel`, `PalettePanel` (huts, decos, Other, search), `QueuePanel`, `SelectionPanel` (upgrade / repair / remove), `CursorLabels` (length readout, badges, edit overlay), `MarkerOverlay` (citizen markers, joint menu), `GuideCoach` (guide, coach tips, key bars), `PlannerInput` (clicks, drags, wheel, keys) |
| `LineView` | chain state, `aim` (live preview), `click` / `drop`, routing glue | `LineSnapView` (snapping, auto-connect, probe), `LineEdit` (edit mode, drags), `LineSingle` (single-piece edit), `LineJointMenu` (joint types, menu), `LineUndo`, `LineOptions`, `LineWheel` (Shift / Ctrl + wheel), `LineActions` (raise, fill gaps, remove, clear, gate), `LineRender` (world outlines) |
| `PieceLayout` | tiling, `Grid` / `Fit`, joint squares, run starts | `PieceLayoutJoints` (joint fit, face scores, turn choice, memo), `PieceLayoutAlign` (alignments, override keys, `JointFix`), `PieceLayoutHeights` (levels, smoothing, climb clamp), `PieceLayoutSlopes`, `PieceLayoutGround`, `PieceLayoutCrops` |
| `Planner` | active / enter / exit / tick, selection, confirm and the creative actions | `PlannerCamera` (drone, zoom, picking), `PlannerPlacing` (ghost, rotate, drop, validate), `PlannerDecos` (decoration / other-pieces sync), `PlannerBuilders`, `PlannerBorder` (border, world render) |
| `JointEditorScreen` | state, layout, saving, input | `JointTuning` (check / auto-fix engine), `JointEditorDraw`, `JointEditorMouse` (dragging pieces, the view and the map) |
| `PieceCatalog` | `Placed`, pack caches (blueprints, families, load state), `layout` itself, the joint / fill state it writes | `PieceCatalogSetup` (set-up, overrides, alignment drafts), `PieceCatalogGrids` (profile grids, bodies, ground offsets, block counts), `PieceCatalogFill` (built pieces a new joint replaces), `PieceCatalogClimb` (cut / raise limits, climb levels), `PieceCatalogPick` (reaches, run lengths, primary straight, slope fits, preview), `PieceCatalogJoints` (joint piece choice, joint configs), `PieceCatalogPlace` (placing on ground, clash tests) |
| `InstantBuild` | payload records (`Request`, `Piece`, `PieceBatch`, `BatchResult`), registration, busy / hold bookkeeping, request checks (`submit`, `load`, `allowed`), protection and clean-up helpers | `InstantBuildBatch` (piece batches: queue, replacing groups, old orders), `InstantBuildPaste` (`start` paste, `finish`, `moveFinish`, `levels`), `InstantBuildClear` (footprint checks, `delete` / `restore`, ground refill) |
| `PlanView` | plan state (entries, lines, layout results), `load` / `unload` / `save`, `refreshLines` (the layout driver), `linesChanged`, held saves | `PlanSingles` (single pieces and the selected entry: add, move, rotate, delete), `PlanRender` (per-frame boxes and conflicts, world outlines), `PlanCommit` (survival / creative commit, queue, progress), `PlanLines` (line add / remove / split, joint settings, built-segment removal, selection), `PlanBatches` (road / wall batches in flight, server answers, adopt) |
| `Plan` | the records (`Entry`, `Line`, `BuiltPiece`, `Faced`), `Conflict` / `Build` and the decide rules, joint types and cells, by-hand piece steps, `conflicts`, address key, shared-plan checks | `PlanText` (`write` / `read*`), `PlanBuilt` (built segments and joints over them), `PlanRoute` (`split`, `elbows`, `crossings`, `splitThrough`, arms), `PlanFacing` (wall facing of a chain, flips), `PlanMove` (`move`, `unsplit`, refit, `restore`, `clearTool`) |
| `PonderScreen` | topic / step state, input | `PonderStage` (3D scene), `PonderOverlays` (captions, timeline, controls), `PonderDraw` (easing, icons) |

## Flow

Place: palette click → `PlannerPlacing.startPlacing(hut)` → ghost follows the cursor (`RenderingCache`) → click →
`BuildToolPlacementMessage` (Survival, "minecolonies") → when the hut's building view appears in the colony view
(≤ 15 s) → `BuildRequestMessage(BUILD)` creates the builder work order.

Queue: rows sorted like `WorkManager` (priority desc, id). Drag a row → `QueueOrder.move` gives priorities n..1 for
the new order → one `WorkOrderChangeMessage` per changed work order. "B" asks the next builder hut to take it, "x"
cancels it.

Select: click or hover anywhere inside a building's box (see Building selection) → Upgrade / Repair / Open.

Exits: J / Esc, death, damage (`hurtTime`), dimension change, disconnect. A hut window opened from the planner
returns to the planner when it closes.
