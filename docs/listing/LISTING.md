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

**Materials check**: totals for the plan and each item's stock split into you, the warehouse and your builders' own inventories.

**Walls face outward**: a wall ring turns its good side out by itself, and a gate is one click.

**Fix joints**: a badge counts joints that don't fit; Set up pieces and the joint editor mend them.

**Hand stepping**: Shift / Ctrl + wheel raises a segment or one piece, with a live "Y nn (+n)" readout.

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

1. Hero: a finished colony from above with walls and roads (the page banner).
2. Placing a hut with the ghost preview.
3. Drawing a wall loop that snaps closed and drops.
4. Fill gaps before / after.
5. Builder queue with orders in progress.
6. Citizen hover card (a worker missing a tool).
7. Selected hut with lines to its workers.
8. The 3D help (Closing a loop).
9. Plan mode district before Build all.

### Shots (1920x1080, `Downloads/citybuilder-mockups/curseforge/`, `cf2-*`)

- `cf2-1-hero.png`: the town from the planner camera, HUD cleared.
- `cf2-2-draw-road.png`: drawing a road with the live ghost.
- `cf2-3-tee.png`: snapped T badge ("T . onto the road"), no overlap, no amber gap (0.3.3-test8).
- `cf2-4-wall.png`: the walled town from outside, gate in the south wall.
- `cf2-5-route.png`: auto-route preview with Accept / Try another / Cancel.
- `cf2-6-materials.png`: Materials hover "you 30 . warehouse 60 . builders 24".
- `cf2-7-single.png`: Single piece picker with a flush ghost and a placed single.
- `cf2-8-pieces.png`: Pieces panel with the 3D part picker open ("Straight: pick a piece").
- `cf2-10b-citizen-card.png`: citizen hover card with a real need ("Please build a Hospital").
- `cf2-10-queue-card.png`: builder queue (2 orders) and a citizen hover card.
- `cf2-11-guide.png`: guide page "Roads vs walls".
- `cf2-12-hero-low.png`: second hero, lower angle (grass and houses, no UI).

Not taken: slopes road (hill built, road did not climb it convincingly; removed), route from a hut front (ends inside a hut footprint are refused), plan mode.
