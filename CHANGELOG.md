# Changelog

## 1.3.0

- **First-person camera**: the camera button at the bottom right (or F5) flies you through the colony at eye level. Blocks stop
  it, so it never shows what you couldn't see by being there. Caves always use it, with a soft light so you can see where you
  build (with shaders too). A short how-to shows the first time; Help in the controls guide opens it again.
- **Roads and walls work in caves**: a road or wall drawn in a cave follows the cave floor and turns, branches and joins there. It
  only joins roads at its own level: one on the surface above stays as it is. Plans keep the level; older plans open as before.
- **Raise**: set how far above or below the ground a road or wall goes before you place it, with Shift + scroll, PgUp / PgDn or
  the new Raise row in the panel. The preview moves with it, so a road flush with the ground can be put on top of it. It is
  remembered for roads and walls separately; while you draw, it changes only that one. Roads now start 1 block up, on top of the
  ground; one started on a road you already have keeps that road's height. Walls start level with the ground as before.
- A road or wall removed from a cave leaves the cave open instead of filling it with dirt.
- Auto-route works on the surface only and says so in a cave.
- Fill gaps works for sets you made yourself in Set up pieces (a tunnel used as a road, for example). The server refused
  the cut pieces before, so on a server it needs this version there too.
- A set keeps its Turn direction and its piece choices when you change which pieces or folders belong to it.

## 1.2.2

- Tunnels set up as a road are laid the right way round: the planner now reads a tunnel piece's direction from its way
  through. It took the longer side before, which put pieces wider than they are long (Byzantine's avenue tunnels)
  sideways. Bridges and open roads keep their direction.
- Set up pieces has a **Turn direction** button for sets the planner still lays the wrong way. It turns the whole set;
  click again to go back to automatic. Planned roads and walls follow after you save; built ones stay as they are.
- Fill gaps pieces are built for roads and walls that run across their pieces' longer side; the server refused them before.
- Auto-route no longer loops back over its own start, and routes with roads that have no corner piece (Sword and Kingdom's
  5- and 7-lane roads) are the right length for their pieces. They left whole stretches empty before.
- Fix joints works with the mouse: drag either road or wall, or the centre piece itself, in the 3D view or on the small map.
  Right-drag moves the view, the wheel zooms where you point, and the view no longer turns by itself.
- Sword and Kingdom's road corner is turned the right way and the 3- and 5-lane roads meet its tips. They ran into the bend
  before. Its coastal road uses its own corner piece.
- Byzantine: palisade corners curve with the wall instead of against it, palisade towers stand level with their walls, and
  the retaining wall's arches and parapet stay on one side along the wall and round its corners. Planned palisades
  and retaining walls turn their other side out; flip one if you want it the way it was. Built ones stay as they are.
- Shogun's palisades are the same pieces and get the same fix.
- Every style's roads and walls were checked joint by joint, and the ones that came out wrong are fixed:
  - Nordic Spruce's log walls, Dark Oak Treehouse's walls, both Desert Oasis walls and Ancient Athens' fortress walls had
    their straight pieces back to front against their corners. Planned walls of these sets turn their other side out.
  - Space Wars' inner and outer wall corners were swapped.
  - Pieces that stood too high or too low against their walls are level now: Nile's wall corners and T-junctions (5 blocks),
    Desert Oasis' inner corners, fancy gatehouse and fancy tower, Fortress' corners, crossing and gates, the gates of Nordic
    Spruce and Space Wars, Space Wars' wooden road crossing, Urban Savanna's gates, corners and one of its straights, and an
    Ancient Athens corner. Walls planned on from ones you built earlier still line up with them.
  - Corners that were turned or placed wrong: Shogun's avenue, Nile's avenue, Fortress' walls, Desert Oasis' inner corners and
    the inner corner of Minecolonies Original's original wall.
- If you raised or lowered one of these pieces by hand to make up for it, set it back: the planner now does it for you.
- Sword and Kingdom's walls no longer end in stairs that climb into the air on flat ground: its stair pieces were read as
  plain wall. They are under Single piece now, to place by hand. Incan's stepped wall pieces and Byzantine's wall adapters
  were misread the same way.
- "How roads and walls work" always shows the same clear style instead of the one you build with.
- Fix joints no longer warns about a corner whose walls or roads run on along the outside of its bend.
- Click a style's name to pick it from a list with every style's picture, authors and description, with a search. Categories,
  road and wall sets, hut designs and builders open as a list the same way. The arrows still work.
- Set up pieces fits small windows and large GUI scales: its Save button was squeezed away there, and some lines were cut off.
  Text that doesn't fit now ends in "…" and shows in full when you hover it.

## 1.2.1

- Fixed the game freezing in singleplayer when a hut, road or wall preview appears while the world's server is busy (big
  colonies, heavy modpacks), with "Loading the blueprint…" still on screen. Previews no longer wait for the server.
- Previews show the ground a blueprint leaves to the terrain as the land it stands on (grass, sand, stone...), now in
  multiplayer too, where it was always dirt.

## 1.2.0

- Works with MineColonies 1.1.1285 and newer (was 1.1.1368+), the older version Pathfinding Edition for MineColonies
  recommends. Structurize 1.0.832+ as before.
- More map on a large GUI scale: **Hide** in the builder queue's header clears the menu away (the gold **Show Menu**
  button brings it back), and **City Builder GUI scale** in the mod's config gives City Builder's screens (planner,
  Fix joints, piece sets, guide) their own GUI scale, independent of the game's.
- The menu hides on its own while you draw a road or wall (until right-click or Esc) and while a hut or
  decoration follows the cursor (it comes back once the hut is dropped, with its level and design pickers); Show Menu
  brings it back sooner. On by default; "Hide panels while placing" in the mod's config turns it off.
- Every setting in the mod's config screen (Mods → City Builder → Config) has a readable name; some showed their raw key.

## 1.1.0

- Fix joints: each wall or road meeting a joint can now also be moved up or down (Up / Down buttons, PgUp / PgDn; the
  numbers view has an "Up / down" row). Only the piece touching the joint moves, measured from the joint's height.
- Fix joints lets you overlap a wall or road with the joint piece on purpose. Saving asks first ("Save with overlap"
  or "Save the others"; Esc saves nothing), since its blocks then replace the joint's where they meet; with builders either piece may be built first.
  A saved overlap shows orange (not red) and the joint check lists it as a deliberate overlap, not a problem.
- Instant builds place every joint piece of a build before the walls and roads, so a chosen overlap always ends up on top.

## 1.0.1

- Works with MineColonies 1.1.1368 and newer (was 1.1.1403+), for packs that stay on an older MineColonies, such as
  those using Pathfinding Edition for MineColonies. Structurize 1.0.832+ as before.

## 1.0.0

- The road / wall guide shows walls on its wall pages (it showed roads when the road tool was used last); Gaps and
  Building show a road. Edit mode and Joints use a wall with tower pieces (the stone wall) when the style has one. "Walls and roads" now shows a
  road drawn alike, walls facing out of a loop, a gate (G) and R. Auto-route runs between two real huts, door to door.
  Edit mode is a walkthrough: the cursor drags an end and a middle handle (the cyan strip follows, the pieces move on
  release), selects a joint and makes it a tower, picks the whole wall, removes a segment.

- Fix joints shows each joint the way the planner builds it: an inner corner was laid out like an outer one. Sets
  whose walls have a front and a back also list the other ways a joint gets built (a corner on an inward bend when the
  set has no inner corner, a T with its branch inside or facing the other way, a wall's other end, a tower at each kind
  of joint), each tuned on its own; Advanced adds "Flip this wall". A wall corner is one entry per bend (turning left
  and right were the same corner, and tuning the right-hand one rarely reached the world). Stake walls (palisades) that line up are no longer called a gap or
  off-centre.
- Roads following the ground are not left under the land: a piece stood on its centre's ground, so a ridge under the
  rest of it stayed as a roof over the deck (Shogun's avenue on a gentle hill). One spot too steep for its pieces no
  longer buries the rest of the road. Joints and one-piece roads too. A tree
  trunk on the way doesn't raise the road.
- Taking down a road, wall or decoration no longer puts grass into a newer one built over part of it (a block both had).
- An instant-built road or wall no longer misses a piece now and then (the next piece could start before the last one freed
  its chunk, and was refused).
- The citizen card grows with its text: long skill names were cut off ("Adaptabilit"), and it never runs off the bottom
  of a small window (an ellipsis instead).
- Roads no longer climb over worked walls, roofs and tree trunks their pieces only touch at the edge (one under a piece's
  centre, or of natural stone, still lifts it); a run's first piece at a joint clears the land under it too.
- Undo restores the height set while drawing; a height set before the first click goes when the tool is turned off.
- Taking down a builder-built road under a newer instant one leaves the newer one whole too, and taking that one down
  later doesn't bring the old road's blocks back.
- Shift + wheel (or Ctrl + wheel) while drawing a road or wall raises / lowers it, like a hut's ghost, with its level at
  the cursor; the next road starts on the ground again.
- Roads: corners move onto their lines, so a chain of turns (and an auto-route) lines up, also with a saved corner
  nudge. A set with no piece for a joint keeps both lines straight and says so; the uncovered count is the real one.
  Built-in sets cleaned up (docs/joint-audit.md): no holes at joints, Jungle's diagonals and Lost Cities' bridge pieces
  are no straights / crosses, Sword and Kingdom has one road per lane count. A joint that barely fits shows a hint.
- Buttons read as enabled: their labels were darker than a disabled button's (toolbar, Plan, dialogs, queue). Hut labels
  move clear of the markers' icons, and nothing in the world draws over a panel. "1 turn" / "1 cell" in the route text.
- Fix joints shows the corner the planner builds: it left out the planner's road-corner turn, so Colonial's default corners
  were shown with a closed side across the road and still called "Fits".
- Fix joints: "Reset to default" in Simple mode; the check flags a road whose two arms don't line up across a T / cross.
  Closing Fix joints / Set up pieces puts the preview angle of every tile back.
- Built roads the plan lost come back even when they were built before corners moved (their old corner position is
  tried too).
- Fill gaps says why a gap stays open instead of always "still loading": no piece fits ("No piece can fill a 1-block
  gap here: move the end by 1 or use Single piece"), a piece of the set failed to load (named), or pieces really still
  loading (and after 10 s, that they haven't loaded). "1 segment" / "N segments" read properly.

- Roads and walls: the T into a built road, and a built T made a cross, now work in Builders and Builders (free) mode
  (and survival) too. The new T / cross piece and its refill become ordinary builder orders that build over the old
  road ("Decoration: T junction (replaces road)" in the queue); there is no removal order, so whichever order a builder
  takes first the road stays walkable. Builders (free) funds them like any piece order. An order cancelled after the
  builder started (or dropped by it) is ordered again (up to 3 times, the colony's managers are told), so the road is
  never left with a hole; one cancelled before the builder touched it just goes (the old road still stands). The watch
  survives a server restart. It also works on a road placed but not built yet: its waiting
  orders are cancelled and the T / cross ordered in their place. Refused while a builder is already building that road
  ("That road is being built right now: add the branch once it is done"), or when a new piece's box holds a hut or
  storage with items. Queue rows cut short now end in "…" and show the full name on hover.
- Joint alignment editor: Simple mode lists the set's joint cases (both corner turns, T, crossing, ...) with their
  check marks, and a corner opens on its left turn (it used to open on the right turn with no way to the left one
  short of More). Both modes redrawn in the planner's panel style: CASE / ALIGNMENT / ALL JOINTS captions, readable
  white button labels, Save in green, the run tabs as one tab row, the case list as rows with the shown case
  highlighted, "Copy to <other turn>" on its own row; the panel fits its content and scrolls (wheel) when the window
  is short, with Save / Cancel pinned at the bottom. Every cut text shows in full on hover. "More..." reads "Advanced".
- Single piece: picking a piece while a road or wall chain is being drawn ends the chain as Done does (the dropped
  segments stay planned) and drops the live preview, so the last segment no longer shows half its pieces.
- Roads and walls City Builder built but the plan no longer holds (a lost or emptied plan file, pieces built by an older
  version) come back as built segments when the planner opens: new roads join their ends and T / cross into them again.
  Only your own pieces, and only where laying the segments out again gives exactly the pieces that stand there; the
  rest stay as they are. Nothing in the world changes.
- Roads and walls: a new road can T into the middle of a BUILT road. The live preview shows the T in place, green; on
  Build (Instant mode) the built pieces under the T are replaced by the T piece and the cells beside it refilled with
  shorter straights or a Fill gaps crop, so the road stays continuous at the same level. Branching later from the other
  side of that built T makes it a cross. Only pieces City Builder recorded as built for the colony are taken down, after
  the new ones are in place. Builder modes refuse it for now ("Replacing built road needs Instant mode for now"). Undo
  before building puts the road back whole; removing the branch later leaves the through road whole (the T stays).
- Route: two points a few blocks apart whose only route is a long way round (over 4x their distance, under 10 blocks
  apart) are refused with "Too close to route: draw it by hand or use Single piece" instead of showing a 60-block
  detour.
- Materials panel: the "Have = ..." footer wraps onto two lines instead of being cut, and every cut text in the panel
  (summary, item names, tabs) shows in full on hover. Route: a hut's door cell already on the street it is beside is
  refused as "Already joined" instead of looping ~60 blocks round the hut.
- Cursor labels stack instead of overlapping: the length readout, the snap badge, the single piece's ghost label and
  the wheel-step hint each move clear of the others. The single piece key bar wraps onto two rows. Route: an end
  clicked inside a hut moves out to its door even when a street end is in snap reach (it used to be taken as the
  route's start again and ignored); the badge for a T onto a road's body reads "T · onto the road".
- End badges wrap onto two rows instead of being cut. "Already joined" only refuses ends with no straight between
  them (a short in-line spur still routes); a road end inside a box is still snapped to.
- Single pieces can be edited: with the road / wall tool's Edit on, hover one (it lights up) and click to select it; drag
  it (it snaps flush like placing; Alt = free), arrows nudge it, PgUp / PgDn or Shift + wheel raise and lower it, R
  turns, M mirrors, Del removes, Esc deselects. Each change is one Undo step. A piece on its way to being built can't
  change. The keys show in a bar under the toolbar and in the controls guide.
- Shift + wheel (segment) and Ctrl + wheel (piece) height steps now work in Edit too; whatever is under the cursor
  takes the wheel. Hovering a planned segment for a moment shows "Shift+wheel raise segment · Ctrl+wheel raise piece".
- Pieces panel: click a part's icon or name to pick its piece from 3D tiles (the same choices as the < > arrows, which
  stay); the current one is framed white.
- Snapping onto roads and walls: anywhere over an open end's piece, across its whole width, snaps to that end, so a
  new segment continues in line instead of starting beside it (it used to snap "axis" at the end's side edge and run
  parallel, half a road off). Held on a snap target for a moment, the result shows in the world: the new piece and the
  joint it makes, replacing the piece there, green; where it can't be built the label says why instead. The plain
  hover piece no longer sits red on top of the snapped end. The snap label is a badge with the Pieces panel's icon of
  the joint (end, T, corner, cross, straight) and a short name ("End · continue or turn", "T · middle of piece",
  "In line"), coloured by its state; the cyan snap-point boxes and the cursor guide line are gone. Hold Shift to start
  a road beside another without snapping to it.
- Route: a road can start or end at a hut's door. A click on a hut's front step or inside a building, planned hut or
  decoration moves the end just outside it, in front of the hut's door (read from its blueprint) or else at the nearest
  open side, clear of the road's width; the cyan end box shows where the road will meet. Nothing open nearby, or an end
  outside the colony border, is still refused. The road reaches the door cell: the leftover of its piece lengths is
  trimmed off the far end, or closed with Fill gaps. A refused end now says which end and why ("Start is inside Guard
  Tower: click just outside it", "End is outside the colony border", "End is on a planned segment"), on two lines in
  the panel.
- Roads never leave a step a player can't climb: in Follow ground (with or without slopes) no two neighbouring road
  pieces differ by more than 1 block where no slope covers it. A taller climb is spread over the pieces before it, half
  raised as an embankment and half cut into the hill (ties raised); joints, caps and pieces next to another segment keep
  their level and the climb spreads away from them; a road's free ends stay within 1 block of the ground (no lip onto
  the road). With slopes, the climb is first shaped into steps the set's slopes can cover. A road too steep for its
  length even so gets an amber box where the step stays and the panel says "Too steep to walk here (amber): lengthen,
  add a turn, or use slopes" (on two lines). Pieces are never raised past their own foundation or cut past the air
  they carry: a one-layer road piece rises at most 1 block onto the land and never sinks into the hill (else the
  segment is flagged). Pieces you stepped by hand keep your step. The tile next to
  an end cap can now take a slope (its end meets the cap's deck); gates still keep theirs. Walls are unchanged.
- New: smart slopes. Height "Follow ground (slopes)" (off by default) swaps the set's slope pieces in where a step is
  as high as one: the slope replaces the straight on the step's low side (or shares its tile with a shorter straight),
  up to 3 in a row for a bigger step, and a steady grade becomes one continuous climb. Joints, gates, caps, Fill-gap
  crops, built pieces and pieces stepped by hand keep their steps, and so does a one-tile bump. Only slopes whose blocks
  fit the set's straights are used (same width, matching ends, whole-block rise; half-block lips stay picker-only); a set
  without such slopes greys the option and says why. The live preview shows the slopes while you drag. Ctrl + wheel on a
  slope says to step the straights beside it. Saved as its own plan row: older builds load plain Follow ground. Names
  with "cline" (quartercline, incline) now count as slopes.
- Fixed: a road drawn before its set had loaded could disconnect the game when the plan was shared.
- Single pieces over a planned, built or another player's road / wall piece (or into a building) show red and stay in
  the plan when you press Build. A single snapped against a slope's high end stands at that end's deck.
- Known mixed-version quirk: teammates on an older build see a shared "Follow ground (slopes)" segment's ghost with
  Fill gaps on (they read the new flag byte as their fill flag); same-version teammates see the slopes.
- New: Single piece, beside Edit on the road / wall panel (Edit is now just "Edit"). A picker beside the panel shows the
  set's pieces as small 3D views in groups (Straights, Joints, Slopes, Ends & more; every slope piece, or a "No slopes in
  this set · Set up pieces" hint); pick one and its ghost follows the cursor, snapping flush against planned and built
  pieces' faces (a cyan face; Alt = free). R turns, M mirrors, PgUp / PgDn or Shift + wheel set the height; each click plans
  one and the piece stays picked; Esc is done. Singles never join anything, show in Materials (roads and walls), build
  with Build, and Undo removes them one at a time. Saved as their own plan rows, which older builds skip.
- Fixed: snapping a new road or wall onto the free end of a built one showed "Crosses a segment without a joint" and the dropped segment
  would not build (Build said outside). The new joint replaces the built segment's plain end piece by design, and that
  overlap was counted as destructive. It no longer is; a joint over a built joint piece, or a straight over built pieces,
  still is, and says "Overlaps a built piece" (a real crossing keeps the old hint).
- How-to guide fixes. Drawing page: the pieces of the step before no longer sit buried in the new step's grass (they showed
  as dashes poking through until they sank): they stand in holes of the plate until they have sunk. Closing a loop (and
  every page): the cursor is one continuous motion, a pure function of the step and its time, so a step starts exactly
  where the last left off (no jumps when the camera moves), it clicks where a player would (the last corner, along the
  straight preview, onto the open end with the "connect: L" cursor label, one click), with a visible press and ripple.
  Drawing a second segment now shows its start click first. Text that doesn't fit (the topic list's "Auto-route a road"
  summary, the title bar, a long caption) ends in "..." with the whole text on hover; the same for the planner's panels
  (joint menu, line / Pieces / Materials / hut panels, queue, banners, tips) and for long numbers in the Materials table.
- Step roads and walls by hand: hover a planned segment and Shift + wheel raises or lowers it, Ctrl + wheel just the piece
  under the cursor, one block per notch (a notch has to gather, so a trackpad doesn't skip; at most one step per 120 ms;
  at most 16 blocks). "Y 72 (+3)" shows at the cursor, amber air under raised pieces as before, one Undo per scroll
  gesture. Joints stand level with the pieces next to them (raise those); built pieces never move. Saved with the plan
  (older plans load unchanged). On the Height guide page and in the controls list. A piece's own step stays through edits,
  branches and set-up changes, but is dropped when its segment is split by a new branch (its pieces are laid out again).
- Materials: Have now also counts the builders' stock (every builder hut's own racks and chests and each builder's
  inventory), kept apart from the warehouse and your inventory: hover a row's Have for "you 120 · warehouse 900 · builders
  340". An older server (or client) just lacks the new channel: the numbers fall back to inventory + warehouse.
- The Materials panel's refresh button has a clean circular arrow with a solid head.
- Narrow windows (GUI scale 3-4): the road / wall and plan panels stay wholly on screen, and the side panels (Pieces, Materials)
  draw over the palette instead of letting its icons and text show through; cut-off picker texts end in "..." with the whole text on hover.
- Open ends the road / wall tool can join are marked: the end face of the segment's last piece glows faint cyan, corner brackets
  frame it and two solid chevrons point the way a new segment continues. While drawing, the face near the cursor pulses, the
  chevrons march and a dashed line pulls to it; snapped, the face goes green and a badge names the joint with the joint check's
  verdict ("L · fits", "T · gap"); an end that can't take the segment turns amber with an X and says why. Shift (any length) keeps
  the markers without the pull. Only what is drawn changed, not the snapping.

- Tested joint settings now ship with the mod, so you don't redo what we already did. Sword and Kingdom (English and
  Chinese), Shogun and Minecolonies Original have their fixed corners built in (their road corners / basic wall corners
  and inner corners now fit, where "Fix joints" listed 2 each), and Incan's fancy road gets its T piece set. Your own
  saved settings still win. The built-in `align|` settings are now read too (only joint turns were before).
- Settings files of packs with non-Latin names (such as 剑与王国风格) get a hash in their name so two such packs no
  longer share one; an older saved file is still read until you save again.

- Materials check: the road / wall panel shows "Needs 2,140 items · short 340" above its footer (amber when short, green
  when covered). Click it for the Materials panel beside the panel: tabs All / Roads & walls / Huts, a row per item with
  icon, need, have and short (red), scrolling, and a refresh button. Needs cover everything planned and not built yet (huts,
  decorations, road / wall pieces), worked out like the palette's material list; have is your inventory plus the colony's
  warehouse racks and the builders' stock (the server checks you may see the colony and answers at most once per 2 s).
  Hidden where nothing is consumed (creative Instant, Builders (free)). A new client and an
  old server (or the other way round) just don't share the stock request, so the numbers use the inventory only.
- Route (road panel, beside Flip and Fill gaps): click a start (a road's end or side, a hut, or any point), then an end,
  and the planner lays a road between them over the land: straight runs with L turns of the current set, lengths the
  pieces fill, few turns, gentle slopes, round buildings, planned huts and decorations, walls and water, never along
  another road; it joins a road it starts or ends on with the usual L / T. "Routing…" shows while it works (the
  terrain is read a few thousand columns per frame, the search runs off the game thread). The route shows as ghosts
  with Accept (Enter), Try another (a different way) and Cancel (Esc: the plan stays as it was); Accept is one Undo
  step and leaves ordinary planned roads. A route is at most 256 blocks (`routeMaxLength` in the client config, with
  `routeTurnCost` for how much it avoids turns). New help page "Auto-route a road" and a first-use tip. Water is gone
  round, not bridged: no installed style has bridge pieces the road tool can lay yet (see DESIGN.md).
- The road / wall panel is rebuilt in three sections. PIECES: the set picker, a level / variant picker only when the
  set has more than one, a 3D preview and a row of piece-type tiles (road: straight, corner, T, cross, end; wall: its
  parts, with a Gate toggle). The preview's arrows browse the pieces of the selected part; the tiles pick which part it
  shows (parts the set lacks are dimmed). SHAPE: Height and Joints with labels, then Flip and Fill gaps side by side.
  BUILD: mode, builder and the footer (Undo icon, Remove, Clear, Done, Build with a hammer). Buttons carry pixel icons.
- Hovering a piece-type tile, or the preview's arrows, shows that piece in 3D in a tooltip beside the panel.
- The Pieces button (replacing the gear) opens the Pieces panel: one row per part with its icon and a green check when
  the set has a piece for it, the piece and arrows (hover them to see the piece they would switch to, in 3D), and
  Set up pieces... / Fix joints.
- Edit mode: the "Picks: Segment / Whole road (wall)" row shows only while editing, with the hint "Tab switches.
  Double-click: whole road."; the Edit button is full width and green while on. Gate is on the wall panel only.
- The Pieces panel's Fix joints shows how many of the set's joints have a real problem, "Fix joints (2)", with a small amber
  badge on the Pieces button (nothing when there are none). A real problem is what a player would notice: the joint
  breaks or overlaps blocks of a wall or road, or leaves a hole straight through a wall (air from base to top across its
  thickness) or a break in a road's surface. Everything else (a gap in trim, a berm, a kerb or a parapet only, a tower's
  narrow slit beside a wall end, a partial mismatch, off-centre) is minor: no badge, a grey "(2 minor)" instead. Hover lists the real ones under an amber heading and
  the minor ones under a grey "Minor (looks fine in game):"; a click opens the first real one, else the first minor one.
  It uses the joint check's own layout, worked out a joint per frame in the background of the panel and again when the
  set-up, an alignment or the level changes. The joint check list still names every case, with the hole / break wording.
- Panels drawn over others (the Pieces panel, the edit-mode joint menu, the coach tip, the large preview) now take the
  clicks, wheel and tooltips over them; the Pieces panel's rows shrink a little on very short screens.
- Set up pieces is redesigned. Left: the folder's pieces under captions by their role now (Straight (8), Corner, Tower,
  Gate, Not used ...), each with a role icon, its real name, its size in grey and a compact < role > picker; click a row
  to preview it, and the list scrolls. Right: "This set has" as a grid of role tiles with a green check or an amber "!"
  and the chosen piece or "Not set" (hover a tile for what the part is for, and for a missing one what it costs and how
  to fix it), a larger 3D preview with < > stepping through the pieces, and a footer of More..., Cancel and a green
  "Looks good: save". Everything it did before is kept.
- A short screen shrinks the preview first (down to a minimum), then drops it, instead of running off the screen.
- Walls face out on their own. A chain closed on itself faces out of what it encloses whichever way it was drawn
  (as before, now also checked on every click); an open chain faces away from the colony's town hall; a chain started
  (or ended) on another wall carries that wall's outside on through the joint (a T branch continues the half it
  leaves). Before, a wall's outside was the right of its drawing direction until you pressed Flip. Flip (or R) while
  drawing turns the chain so far to the other side and keeps it there; Flip on before drawing, or a flip in edit mode
  afterwards, is never changed. Saved plans keep their flips. Roads are unchanged. A ring of several chains, or a
  chain closed onto its own earlier wall (a lasso, a chain crossing itself), faces out of what it encloses too; walls
  you flipped, built ones and walls planned before this version stay as they are (plans save which walls the planner
  faced, as `A` rows).
- An L of walls gets the inner corner where the walls' outside is inside the bend (an L-shaped colony's reflex
  corner), the outer corner otherwise; families without an inner corner use the corner as before. A joint type you
  picked still wins. Old plans' L's whose walls face into the bend now get the inner corner, except where a built
  wall meets or the joint was turned / mirrored by hand.
- Minecolonies Original's (and Nordic Spruce's) palisade walls were laid 90° off: their straights are a 6-long log
  wall on a 7-deep berm, and the run was taken from the longer side, so each piece stood across the line and no
  corner turn could meet both runs (the "posts inward" corner). A wall set whose straights' shapes all run across
  their longer side now runs that way (the palisade's gate follows); every other bundled set is unchanged. Palisade
  runs touching nothing at a joint: 16 per family -> 1. Palisade plans already drawn lay out differently: re-draw them.
- S-jogs are no corners: a piece named like a corner whose shape runs in one side and out the opposite one, moved
  sideways (Shogun's and Nile's road `bend` / `bend_short`, Shogun's dark `curve`), was taken for a corner, so an L
  could get one and its far run met it 3 cells off. They go to the Other tab now; a curved L stays a corner, whatever
  its name.

## 0.3.2

- Joint pieces can be mirrored as well as turned. Joint editor: "Mirror (M)" next to "Turn (R)" (both with hover
  tips); the turn picker shows "2, mirrored"; Save keeps it for that kind of joint in the style (the `joint|` value
  takes an `m`: `2m`; old values read as before, alignments of a mirrored joint have their own keys).
- Edit mode joint menu: "Turn ⟳" / "Mirror ⇋" turn or mirror that one joint's piece from how it stands now; saved with
  the plan in the joint's row (old plans load unchanged), undoable, and picking a type in the menu goes back to
  automatic. Ghosts, build (creative paste and survival orders), built records and removal carry the mirror.
- Roads whose straights are shorter than they are wide run the right way: Byzantine's avenue and avenue_early were
  laid 90° off (curbs across the road, not along it); also Ancient Athens' grand processional, Caledonia's avenues and
  Original's cobble walls. A set with a square straight (and a square joint piece at least as wide) takes its width
  from it. Plans and built lines of those sets already drawn lay out differently now: re-draw them.
- Plans saved with a joint turned or mirrored by hand: opened in 0.3.1 or older, those joints go back to automatic
  (the rest of the plan loads). Built pieces now write a mirrored turn as e.g. `2m`; older plans load as before.
- The automatic turn is unchanged (every bundled joint lays out exactly as before: 1,584 pictures identical).

## 0.3.1

- Joint editor: the joint piece is outlined in yellow in the 3D view (as on the map). Sword and Kingdom's
  `city wall[■]` tower was drawn all along, but as tall as its walls and of the same stone it read as the walls
  running into each other ("the tower doesn't draw").
- Planned lines keep their set when it is renamed (a set-up save, new name rules): a line's saved key stays as it is
  and is looked up as the one set of the same folder and tool (never the other tool: a road line doesn't turn into a
  wall). A line no set fits stays in the plan, outlined amber and labelled "Set missing" in the line panel. Saving a
  set-up that would leave planned lines without a set asks first.
- Set up pieces: "Same as…" opens a list (rows that are variants themselves left out; sub-folder shown when names
  repeat; chains of variants join the last one); a change after saving brings Save back; Esc / Cancel with unsaved
  changes asks first; the Save button says Done when nothing changed; on short screens the missing parts'
  explanations are hover tips; a pack's root folder works. Question boxes scroll when long, Cancel pinned.
- Joint editor: Esc / Cancel and switching set, joint, case or turn with unsaved adjustments ask first; road sets'
  joint check says "road".
- Palette: Other says "No pieces here" (not "loading" forever for a pack without road / wall folders); decoration and
  Other rows tell about right-click; a folder header click shows that folder; decoration lists are worked out once per
  set-up / load change, not every frame. "Family" reads "set" in the player's text.

## 0.3.0

- Road / wall sets from style packs that don't follow MineColonies' folders and names. Folders: a road under
  `infrastructure/` named road(s), street(s), avenue* (avenue_early, avenueodd...), boulevard(s), highway(s), path(s)
  (also 道路); a wall folder named walls, rampart(s), fortification(s), palisade(s), retainingwall(s) (also 城墙), or a
  bare `wall` outside `infrastructure/`. Bridges, tunnels, aqueducts, railings, streetlights, lamps, sewers and piers
  in those folders stay decorations. Names: crossthree / three-way = T, crossfour / four-way = crossing, bend = corner,
  the word tee = T, cornerin / insideturn = inner corner, diag* / offset* / ess / shim = not used, up / upone... /
  *oneup / ramp = slope,
  bracket tags (【long】, 【curve】, [━], [╲], [gate], 【↑】; and the Chinese words) read as roles; style suffixes
  (Byzantine's ...dio, ...bevel) split a folder into families like style prefixes do. Bundled packs: new
  families from the folders the synonyms now find (caledonia `infrastructure/avenues`, `avenues/down`,
  `avenues/trans`; colonial `infrastructure/streets`), and the `tee` pieces of caledonia (roads, walls, avenues) and
  pagoda (big walls) are now T-junctions (caledonia's T joints used a butt joint before); everything else as before.
  An auto T now takes the tower stand-in only when it also leaves no more of the runs uncovered.
- Shape detection (`PieceSets.body / openSides`): which sides a piece's road surface or wall mass leaves its box
  through. It names pieces whose name has nothing readable (Sword and Kingdom's `city wall[∩]`); for named pieces it
  is only a hint (it disagrees with ~50 good names in the bundled packs).
- Set up pieces screen: every blueprint of a folder with the part it plays and a 3D view of the hovered one (one click for the next
  part), the set's parts with ✓ or what happens without one, "Looks good: save", then a Check joints suggestion. More...
  makes a piece a variant of another or changes what the folder is used for. Open it from the road / wall panel's
  piece editor ("Set up pieces...") or right-click a decoration or folder on the palette's Decorations tab. Saved in
  the pack's `mccitybuilder/piecesets/<pack>.txt` as `tool|<folder or blueprint>` (road / wall / none) and
  `piece|<blueprint>` (a role, `variant:<base>` or `excluded`); the mod's built-in files use the same keys. The server
  takes a piece batch's blueprints from anywhere in the pack (hut anchors still refused, permissions and caps as
  before; it was `walls/` / `infrastructure/roads/` only), and counts what a batch ordered against the colony's open
  road / wall order cap. A decoration standing on its own in a folder that is now a set stays a decoration.
- Joint check: lists every joint case of a style's wall / road family (corner, T, cross, tower, end cap) laid out as
  the planner does, with a tick or the problem (overlap, no fit, off-centre) and a Fix button into the joint editor.
- Joint editor: case list with verdicts and Prev / Next, Auto-align (drop saved alignments, rerun the search), Try next
  best (the search's next-ranked candidate), arrow keys nudge shift / depth, R turns the joint piece, Copy to mirrored
  case for L corners.
- Joint fixing mode (the editor's default; the controls above sit behind More...): the joint in plain words, a big 3D
  close-up with the wall being adjusted outlined (click a wall in 3D or on the map to pick it), Fits / Gap / Breaks
  blocks for the joint and each wall, Auto-fix (every joint turn and the search's ranked fits per wall; when nothing
  makes them all touch it says the pieces weren't made to join and keeps the safe automatic layout), ← Left / Right →,
  Closer / Further (arrow keys too), Turn joint piece (R), Save / Cancel. The joint check reads in plain words too
  ("Tower where walls meet: The walls don't reach the joint piece (gap)", "Fits") and names the set by its folder.
  Saving keeps a joint turn chosen there (Auto-fix, Turn joint piece) as the joint's setting, so the planner uses it.
- Caledonia's road T-junctions now use its tee piece, so T-junctions in plans drawn with 0.2.x lay out differently.
- Palette tab Other (Huts | Decor | Other): the blueprints of road / wall folders that the road / wall tools don't
  place (slopes, diagonals, offsets, shims, excluded pieces, sets without a straight), by folder, placed one at a
  time like decorations. A set-up change moves pieces between Other and the tools at once; right-click an entry to
  set its folder up.
- Quarries (MineColonies' simple / medium / large quarry blocks, not named blockhut*) are on the Huts tab under
  Production and placed like any hut; the postbox and stash stay hidden (no blueprints).

## 0.2.0

- Creative build mode ("Build: Instant / Builders (free) / Builders", < >) in the hut placing panel, the selected
  hut's panel, the road / wall panel and the plan panel, saved in the client config (`creativeBuildMode`, default
  Instant). Instant pastes as before. The builder modes run the survival flows from creative: huts placed at level 1
  (no hut item needed) and built up level by level, Upgrade opens MineColonies' window, Repair, road / wall piece
  orders and Build all make work orders, and the builder picker shows. Builders (free) also has the server fill those
  orders' builder material and tool requests for free (MineColonies' own "fulfil", every 2 s, only while you are online, in
  creative and allowed to manage huts). Free materials need City Builder on the server (protocol 11: older builds
  don't share City Builder's channels); without it the mode reads "Builders (not free)". Move, Remove, Clean and
  decoration Move / Repair / Delete stay instant.
- MineColonies 1.1.1420+ ignores building actions (build / upgrade / repair / remove requests, builder picks, hut
  window buttons) from more than 15 blocks away. City Builder on the server now lets them through while you have the
  planner open over that colony (MineColonies' permission checks still apply); a server without City Builder drops
  them on 1.1.1420+. Build-up orders wait for the open planner there instead of being lost. 1.1.1403 is unaffected.

- Road / wall tool hardening (#2): an auto-connect leg that would be zero-length or reversed is refused while
  aiming as well as on the click, a crossing at a run's own end no longer makes a zero-length piece, and the live
  preview only re-lays the plan when the set of segments it touches changes (much less work while dragging).
- Builds against MineColonies 1.1.1420, Structurize 1.0.840 and Domum Ornamentum 1.0.237 (1.1.1403 still works).

## 0.1.0

First public release.

- Overhead planner view for MineColonies colonies (J), with a camera that follows the terrain and keeps to the colony.
- Place huts and decorations with style-pack previews, alternate designs, a level picker and a builder picker;
  creative instant place, upgrade, repair, move and remove; survival Build, Upgrade, Repair and Pick up.
- Wall and road tools with automatic joints, loop closing, Fill gaps, and shared or single-builder orders.
- Builder queue with reordering and assignment.
- Hut names and worker counts, citizen markers with hover cards (blockers, status, needs, happiness, skills) and
  hut-to-worker lines, all visible past your render distance.
- Plan mode for whole districts (no hut items needed), shared live with colony members.
- 3D step-by-step help and context-aware controls.
- Server-checked multiplayer with settings for survival inventory access.

## Development builds (before 0.1.0)

- Camera: no more jitter low over terrain or when turning at the colony edge (terrain under and around the camera
  is weighed by distance instead of whole-block windows, the climb eases in, turning against the edge keeps its
  distance to the centre), and panning no longer slows down when the view looks at a hill.
- Survival: pick which builder takes the work ("Builder: Any" or a builder by name, < >) in the hut placing panel,
  the road / wall panel and the plan panel (Build all). It is used for the placed hut's build order, every level of
  "build up to level N" (saved with the plan), Build / Repair / Remove from the hut panel, decoration Repair, plan
  decorations and every road / wall piece order of a Build. Road / wall "Any (shared)" leaves the orders unclaimed,
  so free builders take one each and work in parallel. One pick per colony for the session; it falls back to Any if
  that builder hut goes. Needs City Builder on the server for roads / walls (protocol 10: older and newer builds
  don't share City Builder's channels).
- Planner view beyond your render distance (where Distant Horizons shows only LOD terrain): each building there gets
  its outline, and the nearest 16 show their blocks at their current level as a preview (client config
  `showUnloadedBuildings`, default on). Citizens without a loaded entity show as hollow dots at their last known
  spot (else their workplace), so a hut's link lines reach them; their card says "Out of range".
- Huts with alternative designs in the style pack (e.g. builder / altbuilder) get a Design picker in the placing
  panel; a moved building keeps its own design.
- Unbuilt huts (placed by hand, or their order cancelled) show Build instead of Upgrade. In survival, Pick up
  replaces Remove for them and puts the hut straight back in your inventory (needs City Builder on the server);
  creative keeps Remove.
- Plan mode no longer needs the hut in your inventory (Build all still does, and skips huts you don't have).
- Each hut's name shows above its worker count in the planner view; the placing panel's materials heading names
  the level picked (it always said level 1).
- Fixed: opening the planner mid-jump got the player kicked for flying (the player's last input stayed applied and
  no position was sent while the planner camera was out).
- Fixed: after a reconnect (e.g. a kick), plan mode broke the planner on every open ("World mismatch") until a
  restart. A planner that fails to open now says so and logs why every time.
- Survival: pick a hut's level before placing (live and in plan mode). The ghost shows that level; the hut is placed
  at level 1 as MineColonies requires, then your builder is ordered up one level at a time until it gets there
  ("Building up to level N" in the hut's panel, x to stop). Cancelling an order, picking up or removing the hut ends
  it; targets are saved with the plan and resume when the planner opens again.
- Multiplayer: colony mates see each other's planner (protocol 9). The ghost someone has out (a hut, decoration, a
  move, or the road / wall segment being drawn) shows as an outline in their colour with their name; their plan's
  entries and planned segments show the same way in plan mode, and stay visible after they log off (kept by the
  server per colony and player). Others' plans are read-only: never selected, cleared or built by you. The server
  checks everything it passes on (membership with hut access, sizes, paths in the pack, positions near the colony,
  a rate limit); without City Builder on the server nothing is shared. Mates' ghosts and planned huts /
  decorations also show their real blocks (the nearest 24 at a time); their road / wall segments stay outlines.
- Huts: Remove (not the town hall or parent / child buildings), confirmed with a second click. Creative removes
  it at once (its containers' items to you, overflow at your feet; the site cleared and its ground restored; needs
  MineColonies' break-huts permission); survival makes MineColonies' own deconstruct order for a builder.
- Items handed to a full creative inventory now drop at your feet instead of vanishing (move, delete, remove).
- Plan Clear keeps built segments; a walking citizen's card stays up while its marker stays within 20 px of the cursor (moving away drops it at once).
- Citizen hover card: name, job and workplace; why they can't work (MineColonies' own requests, unemployed,
  homeless, sick, hungry, unhappy); status; health, food and happiness bars with happiness factors; the job's
  skills (Shift: every skill and factor). In survival without remote inventories, the hut Open button is hidden
  and clicking a citizen does nothing.
- Survival: Upgrade opens MineColonies' own build window for the hut (materials, builder pick). Server config
  `plannerRemoteInventories` (default false): the aerial planner doesn't open hut / citizen windows or inventories in
  survival. Server config `strictInventoryReach` (default false): closes every hut, rack, grave or citizen inventory
  opened from beyond reach in survival, MineColonies' own remote windows included (e.g. the town hall citizen list).
- Citizen markers find their live entity by citizen id (a reloaded entity's new id no longer hides its dot); a hint
  says when citizens there are beyond your tracking range.
- Multiplayer performance: record pages are built once per change (at most every 2 s per colony) and shared by
  every watcher; clash checks only compare nearby pieces; others' outlines draw from one cached GPU buffer.
- Records keep who placed them (protocol 8): only other players' pieces draw grey, your own untracked ones are
  adopted, and records whose blocks are gone are pruned. Plans are keyed by world seed plus the typed address.
- Multiplayer: built roads / walls sync to colony mates (locked grey outlines; plans over them turn red; Remove by
  record); a hut Move takes only its own containers; requests hold their chunks loaded while they run (near a
  colony you may change); a dropped paste's locks free on logout; plans are keyed by the world, not the typed
  address (old files still read); the protocol is in every payload id (protocol 7), so mismatched builds connect
  without City Builder's channels instead of being disconnected.
- A selected or hovered hut draws dashed lines to its workers / residents outside and rings their markers.
- Move: the old site is cleared against an untouched copy of the blueprint (no building-shaped dirt left).
- Fill gaps: crop files keep their block entities' own coordinates (some crops failed to load for builders);
  a crop file written wrong by an older build is rewritten the next time it is sent.
- Creative Move clears the old site of every level an upgraded hut was built through (snapshot terrain and
  neighbours kept; citizens no longer pin blocks); cleared ground gets the surrounding surface back instead of dirt
  (decoration delete too). The move message says how many old blocks were cleared.
- Decorations: Repair. Creative re-pastes the blueprint in place (storage with items kept, the original-ground
  snapshot untouched); survival asks MineColonies for a builder repair order (needs a decoration controller).
- Wall loops face out (battlements outside) whichever way they were drawn, as soon as the loop closes; a loop
  flipped on purpose stays as drawn.
- "Closing a loop" help redone: fitted loop with no gaps, live / open end markers, an outline preview that snaps
  to the connect L, and pieces that drop at the click; help scenes' walls face one way along each chain.
- Clear shows "Sure?" with a draining bar after the first click; the plan panel title shortens to fit; bigger
  Plan / Road / Wall toolbar buttons with icons (icons only on narrow screens).
- Help scenes, piece cards and the joint editor draw blocks the way the world does (ambient occlusion, face shading,
  world culling, biome tints, fences / walls / panes connected); one broken modded block drops out alone.
- Help scenes, piece cards and the joint editor draw Domum Ornamentum blocks (their textures come from the
  blueprint's block data) instead of leaving them out; help scenes leave no pits beside walls; drag steps show the
  arrow with a move badge; new Edit mode help icon.
- Huts and decorations sit where the build tool puts them (one higher over grass); the gap box stands at its
  neighbouring piece's height.

- Road / wall tool: Fill gaps (F, opt-in per segment) closes the cells whole pieces leave uncovered with a straight
  cropped to exactly those cells, cut where its edges carry on the neighbours' pattern; nothing overlaps. The server
  crops it itself and writes it into its own structure pack, "City Builder Crops" (`blueprints/mccitybuilder_crops/`),
  so survival builders can load the order. Protocol 6. Known limits: on a dedicated server, players get crops made
  after they joined only when they rejoin (their client previews of those orders can't load until then; building is
  unaffected); plans with cropped pieces don't load in builds older than this one. A crop's file name carries a hash
  of its straight, so after a style pack updates a straight, new fills get new files and a crop built from the old one
  is still removed as it was built (from its own file). Crops are only made from a road / wall folder's straights
  (as City Builder sorts them, without a player's own role overrides). Admins: the crop folder is capped at 2000
  files / 64 MB; files no open work order or built record names can be deleted while the server is stopped.
- Controls guide: two aligned columns, one short action per row, an even rhythm; compact by default with an
  All / Less button (remembered).
- Road / wall tool: "How roads and walls work" (? on the line panel: pages on pieces, joints, height, gaps, edit mode,
  building and colours), first-use coach tips (Replay tips in the help), and warnings that say how to fix them.
- Road / wall tool: hovering an existing end off the live segment's axes connects to it ("connect: L"): two segments
  through an elbow that crosses and overlaps nothing (R: the other elbow), dropped in one click and one undo step;
  the chain ends there.
- Built roads / walls: right-click no longer removes them (Del / Remove still do), and edit mode shows no nodes or
  handles on them (a joint shared with a built segment included); a click still selects one.
- Citizen icons show what they hold (sword, bow, tool) with an armour badge; builders show their tool; tooltips say
  "Holding" / "Armour".
- Joint menu rows show the alignment percentage and flip walls when that aligns better; the 1-block gap at
  towers whose ring is air is explained in the joint label; drawing past a
  wall's free end makes a T there; Clear asks once and reports what it kept.
- Server: deleting / moving / ordering the removal of decorations is limited to what City Builder itself built
  (recorded per world); a move's footprints may not overlap; built segments freeze the pieces they actually sent.
- Creative + server part: Move a building (rebuilt at the new spot at its level; inventories copied container by
  container, citizens and name carried over, the old one taken down; module settings aren't kept). Removing a built
  road / wall record also removes its blocks (creative: those still as the blueprint had them; survival: a builder
  removal order, which clears whatever stands there). Protocol 4.
- A wall's free end can be set (click its node in edit mode): auto, end cap, a tower at the end, or none; the menu no
  longer offers corner types there, and the panel says "This end".
- Joint alignment editor: line walls up with a style's corner / T / cross / tower / end cap by hand in a 3D view
  (sideways shift, depth, joint turn, match readout, destructive overlaps refused), saved per style and used before
  the automatic alignment; from the Pieces editor or "Adjust alignment…" on a joint in Edit mode.

- Joints: Auto gives every L the plain corner (inner corner and tower only when picked); a family without a T piece
  gets a tower, else a plain butt joint (no more corner piece at a T); a branch drawn onto a wall meets its body; a
  ring closing on its own start gets a corner there. Edit mode: a click on a joint opens a menu of the types that fit
  it (thumbnail, name, fits / won't fit; hover previews). Edit nodes are amber diamonds.
- Palette: Huts | Decorations tabs; decorations by folder or all at once, searchable (road / wall pieces stay with the
  line tools). Workers show their hut's icon on the overlay; builders keep the hammer.
- Fix: placing on tall grass or flowers no longer raises the hut by a block. Panel button labels never overflow.
- Fix: joints (corners, inner corners, T's, crosses, towers, end caps) line up with the walls and roads they join.
  Continuity is now measured on the placed blocks from the ground layer up (the old rule lined up the buried
  foundations and stepped the visible wall by a block); end caps follow the run. The self-check covers every bundled
  road / wall family's joints, both turn directions and flips, and prints which can't be continuous and why.
- Walls meet their corners, T's and crosses continuously: runs butt flush on the joint piece, the joint turns the
  right way for left and right turns (the arriving wall was scored the wrong way round), no sideways step.
- Auto joints depend only on the shape (corner / inner corner, T, cross); towers only when chosen. A chain's
  corner grows the previous wall so its pieces stay whole; edits never silently drop a piece (drags snap to fitting
  positions, joint types that don't fit are refused with the blocks they need).
- Edit mode: visible nodes and handles, hover / selected / dragging colours, segment or whole-wall selection (Tab,
  Alt, double-click), live status, Esc cancels, a result flash; a big Edit button. Road / wall Clear in their panel.

- Fix: walls no longer lose pieces when a third wall joins a corner (the T piece was bigger; auto now uses a tower
  there when that keeps the walls whole). Starting on a wall's free end grows it so its pieces still fit.
- Joint choice: auto (corner or inner corner by turn and side, T, cross), tower, corner, inner corner, T, cross or
  none, as the default for new joints or per joint in edit mode.
- Edit mode (X): select a segment or joint, drag ends, segments and joints (attached walls follow), R / Del / C.
- Snapping: ending near another wall's end from any side forms a joint there (a free end off the line moves onto
  it); crossing without a joint shows red; the snap radius follows the zoom (about 24 pixels). Chains keep room for
  their next joint, Done trims what's left, gaps are filled with shorter pieces where the style has them.

- Road / wall tools: walls meet towers and corners on their real faces (overhangs skipped, centred on the face);
  the joint with the last segment shows while you drag; remove a segment by hovering it (Del, right-click or Remove;
  Undo brings it back); R flips a segment's side; heights: follow the ground, flat, flat for the whole chain, or smooth,
  with PgUp / PgDn and a "Y 72 (+3)" readout (air under raised pieces shows amber; builders don't fill it).
- Snapping: to joints and towers (snap points shown), onto a segment (a T at a piece's middle), onto the axes and
  seam grid of other segments, and to lengths the pieces cover exactly (Shift: any length); the cursor says what
  snapped. Built segments stay in the plan as faint records, so new walls connect to them.
- The piece card is a 3D preview you can turn and zoom, browsing every piece the family uses; a gear opens the piece
  editor; a larger preview opens from the card.
- Fix: Build all built only one of two planned huts (the next request went out while the first paste still ran and
  was refused). Entries now stay in the plan until the server confirms them, wait when it is busy, and the run ends
  with "Built n / m" and why anything stayed. Network protocol 3 (client and server must be the same build).

- Fix: citizen markers and builder badges no longer appear where nobody is; they're drawn only at citizens actually
  there (the old fallback used MineColonies' stale last-known position).
- Road / wall drawing shows what you lay: a ghost of the current piece under the cursor before you click, then the
  live segment as real ghost pieces (joints, end caps, gates) with an outline per piece (green, red outside the
  colony or into a building, amber for uncovered cells), a "24 blocks · 3 pieces" label at its middle, and the gap
  or "too short" hint at the cursor. A segment too short for any piece isn't dropped (a hint flashes).
- Line panel: family, level / variant, Towers / Gate / Pieces, a card with the piece being laid (top-down picture,
  name, size, role) and Done / Undo / Build. The per-role overrides moved into the Pieces popup. Gate also applies to
  the next wall segment you draw.
- Fix: corners and junctions no longer overlap. The joint piece's footprint is reserved first and each run ends at its
  face; without a corner piece one run covers the joint square and the others stop at it (straight chains no longer
  share a row). Corner pieces turn the right way for left and right turns (faces matched by block, not only shape).
- Fix: Build all did nothing for a plan of roads / walls (disabled, and its panel sat under the line panel taking its
  clicks). Every Build now says what it builds and why anything stays; panels show "Building i / n".
- Build waits for segments whose pieces are still loading (they could miss pieces or get a butt joint instead of a
  corner); a piece that fails to load is skipped instead of keeping the style "loading" forever.
- Camera: V, zoom-to-cursor or an orbit step next to a tall building no longer snaps the camera up; it glides.
- Camera: turning in place no longer lifts the camera for tall things the view sweeps over; only the ground under it
  and ahead of where it moves count, and the lift holds briefly instead of flickering.
- City Builder opens only while you stand inside a colony you belong to (with hut access); otherwise the action bar
  says why (or that colony data is still loading). Leaving the colony (teleport, pushed onto unclaimed land) closes it (opening from outside used to glitch the camera).
- The palette and road / wall tools start with the colony's own style each time (unless you picked another for that
  colony this session); a missing style falls back with a hint.

- Roads and walls are built from the style pack's own road and wall pieces (no vanilla blocks): straights tiled along
  each segment, corners / T / cross / towers at joints (turned and lined up by matching the pieces' faces), end
  caps, gates; family, level or variant (mixed variants for natural walls), and a piece-set editor per style for
  overrides. Survival: one builder work order per piece; creative: pasted at once. The generated blueprints are gone.
- One combined overlay, always on (the overlay switcher and L are gone): staffing labels and boxes, citizens as
  job-coloured markers, builders as hammer badges with their site, a faint line and what they wait for. Config
  `showCitizens` / `showStaffing` hide parts of it.
- Survival plan Build all queues decorations too: each becomes a builder work order (with City Builder on the server).
- Roads and walls are their own tools now (N / B or the buttons), drawn city-builder style: click a start, a live
  segment follows the cursor (45° snap, Shift = free, snaps to segment ends or onto a segment to branch), each click
  drops a segment and starts the next. Every segment goes into the plan (editable, deletable, conflicts red).
- Renamed: ColonyPlanner is now **City Builder for MineColonies** (mod id `mccitybuilder`, package
  `com.volcanicmg.mccitybuilder`, jar `mccitybuilder-*.jar`, network channels `mccitybuilder:instant_build` /
  `mccitybuilder:instant_road`, config `mccitybuilder-client.toml`, plans under `mccitybuilder/plans/`). The old
  client config and saved plans are picked up automatically; remove the old colonyplanner jar.
- Plan mode (K or the Plan button): drop huts and decorations as a plan, see them as ghosts with their footprints
  and conflicts (overlaps, outside the colony), edit (move, raise, rotate, mirror, level, delete), keep them across
  sessions per world and colony, then Build all / Build selected (creative: pasted one after another; survival:
  huts you have items for, with build requests) or Clear.
- Overlays (picker under the banner, L cycles): Builders shows each builder's site, a line from its hut, a hammer
  badge where the builder is and what it is waiting for; Workers shows staffing per hut (a/b, red / amber boxes)
  and every citizen as a job-coloured marker (hover for name / job / status, click for the citizen window).
- Decorations: the palette lists the style pack's decoration folders ("Deco: ..."), with search; place them like huts.
  Creative pastes them at once; survival opens MineColonies' decoration build window (a builder work order).
- Creative Clean button on a building: leftover placeholder and waypoint blocks become what they stand for.
- Instant creative upgrade / repair cancel the building's queued work order, and work even while one is queued.
- Creative pastes never remove or undermine entities holding items (item frames, armour stands, chest carts).
- The colony border fades into the fog like the terrain.
- Camera: things coming into view ahead lift it smoothly (eased clearance); only the ground right under it can
  snap it up. Instant builds replace beds, signs, banners and other non-storage block entities again (only storage
  and huts are left in place); backslash paths, op-only block data, placements into claimed air and overlapping
  pastes are handled.
- Fix (the real cause of "can't zoom out / zoom into the ground"): the camera's ground came from a heightmap the
  server never sends to clients, so it read about -64. Ground is now the motion-blocking surface minus leaves.
- Camera: no height feedback while orbiting (Q/E, right-drag), the colony and loaded-area bounds apply inside the
  camera (turns and the pivot respect them), the entry height uses the same baseline as the limits, no NaN when
  nothing is loaded yet, the zoom-in limit uses only the ground under the camera, climbs toward obstacles no longer
  stall.
- Instant creative builds: every footprint chunk must belong to the colony; claim and protection mods can refuse
  (a break event per replaced block); block entities and huts are never replaced (empty or not); blocks are only
  skipped when their state matches; place needs PLACE_HUTS and a safe pack path; one paste at a time per player and
  position; command, structure and jigsaw blocks are never pasted.
- The camera never goes into the ground: a hard floor over the camera, just ahead of the view and ahead of its
  movement (leaves count) raises it at once, and zooming in stops 10 above the higher of the land baseline and
  the local surface (hills, towers, cliffs).
- Colony border: about 2.5 screen pixels wide at any distance (at most 0.75 blocks), drawn after the rest of the
  world so it shows while moving too.
- Instant creative builds through a small server part (singleplayer always; a dedicated server needs City Builder
  installed, otherwise the old behaviour stays): Upgrade and Repair paste at once on built huts, and Place pastes the
  chosen level and records that level. The hut block, blocks that already match and any block holding items are
  left alone ("Kept N storage blocks" when one is in the way); placeholders are resolved and waypoints registered.
- Camera height has one reference: a broad, slowly eased terrain baseline under the camera (median over 28 blocks,
  4.5-block deadband, ~1.2 s glide). Zoom limits, the ceiling, the remembered height and terrain follow all use it,
  so full zoom-out is always 160 above the land below, not swinging with where the screen centre lands (ocean,
  mountain). Terrain follow is on by default and smooth (the camera rises over plateaus, trees and buildings don't
  move it). Fixes the endless bobbing, the "can't zoom out as far" regression and the zoom-out swings.
- No more camera jumps: the drawn camera position follows at capped vertical and horizontal speeds (never below the
  intended pan speed), a far or missing turn pivot turns in place, zoom-to-cursor shifts at most twice the height
  change, terrain samples at the edge of the loaded area are ignored, clearance ignores leaves and eases slower.
- Shift + WASD / edge pan moves faster (`fastPanMultiplier`, default 3), easing in and out.
- New crisp 16x16 pixel icons for the placement buttons (place, rotate, mirror, raise, lower, cancel).
- Select a building by clicking or hovering any part of it, not just the hut block (the smallest building wins when
  they nest); its whole outline is drawn, subtle on hover and full when selected. Open works however buried the hut.
- Creative paste is now the build tool's "pretty" placement: placeholder blocks become proper fill or air and
  waypoints are registered instead of placed, and the hut is registered as a colony building (the old paste left an
  unregistered hut block). MineColonies records any pasted hut as level 1.
- Creative Upgrade pastes level 1 only on an unbuilt hut; built huts get a normal work order (pasting over them would
  reset their level and spill the hut's inventory).
- Hover stays steady while the camera moves: it is re-picked every frame, survives a few missed frames, and the pick
  reaches 1024 blocks.
- Zooming out no longer hides buildings and outlines: terrain fog is pushed out by the camera's height, and the
  zoom ceiling is held under what vanilla still renders below the camera (160 blocks, less at render distances
  under 11).
- The camera height is remembered between planner sessions (until you quit the game).
- Turning moved from middle-drag to right-drag; a right-click without dragging still backs out / deselects.
- Creative palette: "All huts" is the default category, so every hut shows at once.
- Creative palette: every hut, with no item or research gate (huts the style pack lacks are greyed), and a level
  picker for the paste. Survival is unchanged.
- WASD and Q/E (and edge pan with middle-drag) work together: the turn pivot moves with the pan.
- Placing is now two-step, like the build tool: click drops the ghost, then adjust it with the arrow keys (Shift = 5),
  by dragging, Shift+scroll / PgUp/PgDn / ▲▼ for height (shown as +2 / ground / -1; G back to ground), R/M, and
  place with Enter or the ✓ button on a floating action bar under the ghost. Esc / right-click go back one step.
- Camera is now an RTS "drone": you set the height (scroll moves only up/down, at least 10 blocks above the ground),
  WASD moves at a speed that scales with height and stops at once, Q/E and middle-drag turn around the point at
  the screen centre, V toggles straight down; terrain only pushes the camera up while it would be too close.
  Options: `minHeight`, `turnSpeed`, `zoomToCursor`, `followTerrain` (now off by default).
- Palette: search box, recently placed row, research-locked huts greyed with their requirements, the selected
  hut's level-1 material list against your inventory (green / yellow / red).
- Placement: the whole footprint is checked against the colony's claims (the server's rule); invalid spots show a
  red box over the footprint and the reason at the cursor, valid ones a green outline.
- Colony border drawn on the ground; the camera stays within the claims (+32 blocks) and the loaded area.
- Queue: icons per work-order type (incl. decorations), a stage progress bar, the builder's name.
- Buildings: hover highlight, workers count, Upgrade/Repair disabled (with the reason) at max level or while a work
  order is queued.
- "Planner · colony" banner, sounds on place and actions, right-click cancels and deselects, Esc clears the search
  first.
- Fix: crash when a hut blueprint loaded (the preview's ground offset was set before it had a position). The ghost
  is only shown once the blueprint is loaded and the cursor is on the ground; any planner error now closes planner
  view cleanly instead of crashing.
- Smooth camera height: follows a terrain average sampled a few times a second (trees and towers ignored) with
  eased height and zoom; option `followTerrain` keeps the entry height instead.
- Planner view: overhead camera over the colony (WASD / edge pan, wheel zoom, Q/E and middle-drag turn), exits on
  J / Esc, death, damage, dimension change and disconnect.
- Hut palette with style pack and category pickers and inventory counts; Structurize ghost preview following the
  cursor with rotate / mirror / height; placement through Structurize's build tool message and MineColonies'
  survival handler, followed by a build request.
- Builder queue with drag-to-reorder priorities, assign to builder, cancel.
- Building selection with Upgrade / Repair / Open hut window.
- Controls guide.
