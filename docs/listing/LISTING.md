# Store listings (CurseForge + Modrinth)

Copy-paste source for both project pages. Keep the two in step when features change.

## Basics

| Field | Value |
|---|---|
| Name | City Builder for MineColonies |
| Slug | `city-builder-for-minecolonies` (CurseForge) / `mccitybuilder` (Modrinth) |
| Summary (CurseForge, max 256) | Plan and build your MineColonies town from the sky: an overhead city-builder view to place huts and decorations, draw walls and roads with your style pack's pieces, and run your builders. Beta. |
| Summary (Modrinth, max ~250) | Same as above. |
| Release type | **Beta** |
| Version | 0.1.0 |
| Game version / loader | 1.21.1 / NeoForge |
| Environment (Modrinth) | Client: required · Server: required |
| License | MIT |
| Source | https://github.com/VolcanicMG/mccitybuilder |
| Issues | https://github.com/VolcanicMG/mccitybuilder/issues |
| Dependencies | MineColonies (required), Structurize (required) |
| CurseForge categories | Map and Information, Utility & QoL, Addons (MineColonies if offered) |
| Modrinth categories | Utility, Management, Decoration |
| Icon | `src/main/resources/icon.png` (128 px, in-game); 400 px store icon is the same art at 7× |

## Description (Markdown, both sites)

```markdown
# City Builder for MineColonies

**Plan and build your MineColonies town from the sky.**

Press **J** inside your colony and the camera lifts into an overhead, city-builder view. Place huts and decorations,
draw walls and roads with your style pack's real pieces, and run your builders, all through MineColonies' own build
and work-order system. Your character stays where you left it.

> **Beta.** Tested in survival, creative and on dedicated servers, but expect rough edges. Bugs and ideas:
> [issue tracker](https://github.com/VolcanicMG/mccitybuilder/issues).

## Features

**Overhead camera**: pan, zoom, turn and tilt over your colony. It glides over hills and keeps to your colony.

**Place huts and decorations**: pick from your style packs, preview with Structurize's ghost, rotate, mirror and
nudge. Survival places the hut and sends a build request; creative pastes it instantly at any level.

**Walls and roads**: draw segments with your style pack's wall and road pieces. Corners, T-junctions and crossroads
join automatically, loops close with one click, and *Fill gaps* closes the cells whole pieces can't reach.

**Auto-route**: pick two points and the road tool finds a way round buildings and walls; Accept it, or Try another.

**Join and branch**: a new road can T into the middle of a road you already built, and a built T becomes a cross. In
Instant mode the pieces are swapped in place; in Builders modes the new T / cross piece is an ordinary builder order that
builds over the old road, so the road stays walkable.

**Routes to doors**: a route can end at a hut's front door; the road reaches the door cell.

**Slopes**: Height "Follow ground (slopes)" swaps your style pack's slope pieces in where the ground climbs, so a road
goes up a hill in steps the set can cover (for sets that have slope pieces, e.g. Shogun's avenue or Caledonia).

**Single piece**: pick one piece from the set in a 3D picker and place it flush against what is already there; placed
pieces can be edited (drag, nudge, raise, turn, mirror, delete).

**Materials check**: totals for the plan and each item's stock split into you, the warehouse and your builders' own inventories.

**Walls face outward**: a wall ring turns its good side out by itself, and a gate is one click.

**Fix joints**: a badge counts joints that don't fit; Set up pieces and the joint editor mend them. The editor has a Simple mode that lists the set's joints with a check mark each, and Reset to default.

**Hand stepping**: Shift / Ctrl + wheel raises the road you are drawing, a segment or one piece, with a live "Y nn (+n)" readout.

**Endpoint markers**: open ends glow, with corner brackets, chevrons and a joint badge ("L / T / + · fits") before you click.

**Guide**: the ? on the road / wall panel opens a 3D step-by-step guide.

**Builder queue**: every work order with its builder, stage and progress. Drag to reorder, assign the next builder,
or cancel.

**Manage buildings**: click any building to upgrade, repair, move (creative) or remove it. In survival, Upgrade opens
MineColonies' own window with the materials and builder pick.

**See your colony**: citizen markers show what each worker holds and wears. Hover one to see what's stopping them
working, their status, health, food, happiness factors and job skills. Selecting a hut draws lines to its workers.

**Plan mode**: lay out a whole district first, then build it all at once or piece by piece.

**Built-in help**: a 3D, step-by-step guide for walls and roads, and a controls panel that only shows the keys for
what you're doing.

**Multiplayer**: colony members share built walls and roads, every action is checked by the server against
MineColonies permissions, and admins get settings for survival access.

## Creative and survival

- **Survival** works like playing by hand: you need the hut item, builders do the work, and materials come from your
  colony.
- **Creative** adds instant tools: place, upgrade, repair, move and remove buildings and decorations at once.
  Removing restores the ground that was there before.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1.262+
- MineColonies 1.1.1403+ and Structurize 1.0.832+
- Install on **both client and server**.

## Server settings

In `world/serverconfig/mccitybuilder-server.toml`:

- `plannerRemoteInventories` (off): lets survival players open hut and citizen inventories from the overhead view.
- `strictInventoryReach` (off): closes any hut, rack, grave or citizen inventory a survival player opens from beyond
  reach, including MineColonies' own remote windows.

## Getting started

1. Stand in your colony and press **J**.
2. Pick a hut on the left, move it, click to place.
3. **N** for roads, **B** for walls: click to start, click to drop.
4. The **?** on the road/wall panel opens the guide.
```

## First changelog (0.1.0)

```markdown
First public release.

- Overhead planner view for MineColonies colonies (J).
- Place huts and decorations with style-pack previews; creative instant place, upgrade, repair, move and remove.
- Wall and road tools with automatic joints, loop closing and Fill gaps.
- Auto-route for roads (Accept / Try another), Materials check including your builders' stock, walls that face outward, Fix joints, Shift / Ctrl hand stepping, endpoint markers and the built-in guide.
- Builder queue with reordering and assignment.
- Citizen markers with hover cards (blockers, status, needs, happiness, skills) and hut-to-worker lines.
- Plan mode for whole districts.
- 3D step-by-step help and context-aware controls.
- Multiplayer sync of built walls and roads; server settings for survival inventory access.
```

## Gallery to capture (screenshots / GIFs)

### Shots for 0.3.3 (1920x1080, `Downloads/citybuilder-curseforge/`, `cf3-*`)

Real screenshots of the Showcase world (Colonial pack; roads and walls rebuilt with the 0.3.3 code; routecheck on the
rebuilt town: 40 pieces, offline 0, stick 0, uncovered 0, incomplete 0). No painting over; only the planner's own UI.
The colony border line is hidden with a dev-bridge command where the HUD is cleared. Retaken 2026-12-04 (01, 02, 06) after
a road was laid straight out of the town hall's gate (Colonial, Instant: a T at -40,8 joining the cross arm, running south
to z 39; routecheck offline 0, stick 0, uncovered 0, no grass in the deck).

- `cf3-01-hero.jpg`: the town from the planner camera, HUD cleared, the town hall's road lined up with its gate.
- `cf3-02-hero-low.jpg`: second hero, low angle down the town hall's road and its T, no UI.
- `cf3-03-draw-road.jpg`: drawing a road over bare ground with the live ghost ("24 blocks · 3 pieces").
- `cf3-04-snap-t.jpg`: drawing a road that ends on a built road, the live ghost showing "16 blocks · 5 pieces" and a "2 pieces" tag (green in-world ghost).
- `cf3-05-t-and-cross.jpg`: a cross and a T on built roads, joints lined up, grass on both sides.
- `cf3-06-walled-town-gate.jpg`: the walled town from outside with the gate in the south wall.
- `cf3-07-auto-route.jpg`: auto-route preview (62 blocks, 1 turn) with Accept / Try another / Cancel.
- `cf3-10-materials.jpg`: Materials panel (Need, Have, Short columns for road items, "Needs 131 items · covered").
- `cf3-12-pieces-picker.jpg`: Pieces panel with the 3D picker open ("Straight: pick a piece").
- `cf3-13-fix-joints.png`: Fix joints, Simple mode (joint list with check marks, Reset to default, green Save).
- `cf3-14-citizen-card.png`: citizen hover card for an idle Builder (Health 20/20, Food Full, Happiness Content with its factors, skills 99).
- `cf3-16-plan-mode.jpg`: plan mode with two planned huts and a planned road, HUD on (plan panel with "2 planned · 0 conflicts").
- `cf3-17-guide.png`: the 3D guide, "Joints" page.
- `cf3-18-wall-ghost.jpg`: drawing an Ancient Athens fortress wall with the live ghost ("32 blocks · 4 pieces", "4 pieces" tag).
- `cf3-19-wall-ring-closing.jpg`: a Colonial palisade ring one click from closing ("L · approx" joint badge, "Joint · end moves", "Chain: 3 segments, 7 pieces").
- `cf3-20-wall-gate.jpg`: a built palisade ring with a gate in its south wall, the town hall behind, no UI.
- `cf3-21-joint-towers.png`: Fix joints on a Nordic Spruce corner, the corner and tower variants listed, the tower with both walls attached in the preview.
- `cf3-22-hut-ghost.jpg`: placing a Composter's Hut, its ghost on the ground and the hut panel (rotation, height, level, build mode, materials).
- `cf3-23-building-panel.jpg`: a clicked Residence with its panel (Upgrade, Repair, Open hut, Clean, Move, Remove, build mode).

Not taken: the slopes road (no pack gave a clean climb; Shogun's avenue left the deck buried in the hill, fixed since; Caledonia's stairs
did not fit a gentle slope); route to a door and the single-piece corner (no clean frame); the builder queue (the builder
stalls on a tool request, so no one works on a site); hut-to-worker lines (the Showcase workers stand inside their huts,
so the lines have no length). Findings are kept outside the repo.

### Older list (0.1 / 0.2 captures)

1. Hero: a finished colony from above with walls and roads (the page banner).
2. Placing a hut with the ghost preview.
3. Drawing a wall loop that snaps closed and drops.
4. Fill gaps before / after.
5. Builder queue with orders in progress.
6. Citizen hover card (a worker missing a tool).
7. Selected hut with lines to its workers.
8. The 3D help (Closing a loop).
9. Plan mode district before Build all.
