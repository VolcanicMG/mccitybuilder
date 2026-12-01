# Joint audit

Every bundled (built-in) road / wall pack x family x level x joint case, laid out by the planner's own code
(`JointCases`, the harness the self-check uses) and run through every joint check. Regenerate with
`./gradlew jointAudit -Pout=<file>` (`JointAudit`); `SelfCheck` ratchets the per-pack counts against
`src/test/resources/joint-audit.tsv`. Packs are the MineColonies jar's styles (20 packs). The third-party packs (Byzantine,
Nile, Shogun, Sword and Kingdom...) have no blueprints in the unit test, so they are covered only by the tuned-joint ratchet
(`src/test/resources/joint-tuned.txt`, `tools/smoke.sh`, bridge `inv count`) and are not part of this audit.

Checks (issue names):

- `overlap`, `opening`, `towergap`, `nofit`, `offcentre`, `througharms`: the editor's check list (`JointTuning.issues`) on the harness
  layout. `overlap` and `opening` are the badge's real problems, the rest minor. Two refinements: `nofit` is a run that touches the
  joint with under 0.3 match, or one that touches nothing AND leaves a hole (a run that simply abuts the joint with its trim
  between, darkoak's decks, is continuous and is not a finding); `offcentre` is only a finding when the arm also fits poorly (an
  arm off its joint box's centre that meets the joint well is the piece's design, a corner flush with its outer edge: `offcentre-ok`).
- `wallCornerTurns`, `noOverhang`: the self-check ratchets (`SelfCheck.jointChecks`).
- `cornerFacing`: a road corner left with a closed side toward a run although another turn has none (`JointCases.CLOSED`).
- `offAxis`: an arm whose visible end profile centre is more than half a block off the drawn line's axis AND would sit on
  the axis just as well (the same blocks measured with the box moved onto the axis, within 0.05). Arms off the axis because the
  joint's own arm is off-centre, or the piece's profile is lopsided in its box, are `offAxis-ok` (the 1726 of 11186 that were
  a worry: most are this). Runs that touch nothing are not judged (no match to trade).
- `zigzagOffset` / `zigzagOutside`: corner, straight, corner of the opposite turn (the straight is one line between two
  corner cells): the two corners' arms put the run on different lateral bands (`Offset`, the straight sits inside both boxes
  but the second corner's arm is a cell or two off it), or a band leaves the other corner's box (`Outside`, the straight can't
  sit inside both boxes).

Counts are case x level findings (the same geometry at several levels counts per level).

## Totals, before -> after (defect findings per pack: case x level)

| pack | cases | cornerFacing | nofit | offAxis | offcentre | opening | througharms | towergap | wallCornerTurns | zigzagOffset | zigzagOutside | all |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| acacia | 392 | . | 63 -> 63 | 196 -> 0 | 35 -> 35 | . | . | . | . | 12 -> 12 | 44 -> 16 | **350 -> 126** |
| ancientathens | 1036 | . | 38 -> 38 | 19 -> 18 | . | . | . | . | . | 16 -> 16 | 96 -> 96 | **169 -> 168** |
| birch | 812 | . | 14 -> 0 | 14 -> 0 | . | . | . | . | 7 -> 0 | . | 112 -> 112 | **147 -> 112** |
| caledonia | 364 | . | . | . | . | . | . | . | . | . | . | **0 -> 0** |
| colonial | 378 | . | 20 -> 11 | 23 -> 18 | 20 -> 11 | . | . | . | . | 14 -> 12 | 34 -> 36 | **111 -> 88** |
| darkoak | 392 | . | 189 -> 0 | 63 -> 0 | 14 -> 0 | 154 -> 0 | . | . | . | . | 56 -> 56 | **476 -> 56** |
| fortress | 308 | 15 -> 15 | 120 -> 120 | 33 -> 33 | 70 -> 70 | . | 4 -> 4 | . | . | 28 -> 28 | 28 -> 28 | **298 -> 298** |
| incan | 770 | . | . | 42 -> 0 | . | . | 14 -> 0 | . | . | 14 -> 14 | 98 -> 98 | **168 -> 112** |
| jungle | 182 | 0 -> 48 | . | . | . | . | 52 -> 0 | . | . | . | 28 -> 28 | **80 -> 76** |
| lostcity | 1414 | 14 -> 0 | 112 -> 0 | . | . | 56 -> 0 | . | . | . | . | 140 -> 140 | **322 -> 140** |
| medievalbirch | 238 | . | 9 -> 6 | . | 5 -> 2 | 1 -> 0 | . | 8 -> 6 | . | 22 -> 22 | 6 -> 6 | **51 -> 42** |
| medievaldarkoak | 238 | . | 9 -> 6 | . | 5 -> 2 | 1 -> 0 | . | 8 -> 6 | . | 22 -> 22 | 6 -> 6 | **51 -> 42** |
| medievaloak | 238 | . | 9 -> 6 | . | 5 -> 2 | 1 -> 0 | . | 8 -> 6 | . | 22 -> 22 | 6 -> 6 | **51 -> 42** |
| medievalspruce | 238 | . | 9 -> 6 | . | 5 -> 2 | 1 -> 0 | . | 8 -> 6 | . | 22 -> 22 | 6 -> 6 | **51 -> 42** |
| nordic | 728 | 14 -> 0 | . | . | . | . | . | . | . | 49 -> 56 | 14 -> 14 | **77 -> 70** |
| original | 1778 | . | 112 -> 112 | 238 -> 140 | 56 -> 56 | . | 7 -> 0 | . | . | 42 -> 42 | 114 -> 102 | **569 -> 452** |
| pagoda | 266 | . | . | . | . | . | . | . | . | . | . | **0 -> 0** |
| sandstone | 672 | 98 -> 98 | 112 -> 98 | 56 -> 35 | 91 -> 77 | . | . | . | . | . | 84 -> 84 | **441 -> 392** |
| shire | 308 | . | . | . | . | . | . | . | . | 28 -> 28 | 28 -> 28 | **56 -> 56** |
| spacewars | 280 | . | 21 -> 21 | . | . | . | . | . | . | . | . | **21 -> 21** |
| warped | 56 | . | . | . | . | . | . | . | . | . | . | **0 -> 0** |
| **all** | | 141 -> 161 | 837 -> 487 | 684 -> 244 | 306 -> 257 | 214 -> 0 | 77 -> 4 | 32 -> 24 | 7 -> 0 | 291 -> 296 | 900 -> 862 | **3489 -> 2335** |

## What changed

Code (one root cause, many packs):

- `PieceLayoutAlign.surfaceLift` / `opening`: a raised walkway's deck, not its stilts, is the road surface the opening check reads
  (dark oak's treehouse roads: 154 false "holes" and the 189 `nofit` that came with them).
- `PieceSets.role`: a name with "bridge" is no set piece (lostcity's `fancy_bridge_cross_pillars` was the cross, `_segment` a
  straight, `_pillars` the tower: every lostcity road cross had a dark void in its middle, 210 `nofit`, 56 `opening`).
- `PieceSets.notInSet`: diagonal walks and jogs are no straights (jungle's primary straight was `longdiagonalwalk`, so every
  jungle joint was laid with a diagonal piece; the self-check exempted the whole family as a "known class", now dropped).
- Built-in rows (`alignments/<pack name>.txt`, `joint|`, tuned offline by `jointTune`, each clean for every case that shares its
  configuration): see `git log` for the count per pack. Fixed by rows: the fortress / incan / original through-arms baselines,
  birch's wall corner turn, lostcity and nordic road corners facing their runs, arms back on their lines in acacia / darkoak /
  incan / colonial / nordic / ancient athens.

Ratchets: `joint-baseline.txt` throughArmsAligned 7 -> 4 and wallCornerTurns 1 -> 0, `no-contact.tsv` shrunk, "road corners
facing their runs" 141 -> 161 in the count's own terms but 141 -> 113 without jungle (jungle's 48 corners were hidden by the
known-class exemption and are counted now), `joint-audit.tsv` new (the per-pack numbers above, down only).

## What is left, and why

- **zigzagOffset / zigzagOutside** (the biggest class). A line takes one lateral band from its start joint; the end joint's own
  arm sits on another band when the two corners turn opposite ways (outer-flush arms in even-width boxes, e.g. acacia road corner
  arms at z -2..0 on one side and 0..2 on the other). Built-in rows are per joint and cannot fix a pair. The code fix is to move
  the joint box (not the cell) so the arm lies on the line's axis, as `PieceLayoutJoints.jointMove` already does for turned road
  corners; it changes every road corner's line-end offsets, which `road-layouts.tsv` guards on purpose (line-length snapping).
  Needs Ethan's call (see the report's Questions).
- **nofit, offcentre, towergap: no alignment is better.** `jointTune` tries all 8 orientations x every safe shift / contact layer for
  every run: nothing reaches 0.3 match on every arm. By piece: the fortress and acacia road T / cross pieces are plazas whose edge
  is nothing like the road (best 0.24 / 0.19); fortress wall corners are towers far taller than the wall (0.05 - 0.21);
  colonial walls L1 are sparse fence posts (match 0.00 at the one layer that touches); medieval walls' tower caps ring (0.00 - 0.25,
  `towergap`); original `walls/basic`, sandstone walls, spacewars and acacia wall towers: the joint piece's arm profile differs from
  the straight's (0.15 - 0.29). The joints are continuous (no hole: `opening` is 0 everywhere) - the blueprints just
  don't share a cross-section. The editor's Joint check already lists each as "need attention" with its reason.
- **cornerFacing** (fortress 15, jungle 48, sandstone 98): another turn of the corner has an open side toward the run but meets
  the runs worse. Taking it costs match (fortress 0.71 -> 0.50) and shows a one-cell jog in the contact sheets, so it is left to
  the existing pick (`PieceLayoutJoints.pickRoadCorner`). Ethan's taste.
- **througharms** (4, fortress walls T-cross L1 / L3): the blueprint's own east and west arms sit 1.5 cells apart (centres 1.0 vs
  -0.5); no row puts both on one line and touching. A broken blueprint, kept baselined.
- **offAxis** (ancient athens city cross 12, colonial walls L1 18, fortress walls 33, original walls/basic 140, sandstone 35): the arm
  would sit on the axis at about the same match, but every such candidate is for a joint whose other defects have no clean
  alternative (above), so the row is not written.
- Third-party packs: not auditable offline (no blueprints in the unit test); `inv count` through `tools/smoke.sh` still guards them.

# Inventory before (start of the audit task, one row per pack / family / issue)

### Findings (one row per pack / family / issue; cases deduplicated over levels)

| pack | family | issue | cases | levels | example |
|---|---|---|---|---|---|
| acacia | infrastructure/roads | nofit | 4: T, T-flipped, T-split, T-split-flipped | 0, 1, 2, 3, 4, 5, 8 | T: W:nofit  match 0.19 depth 0 shift 0; E:nofit  match 0.19 depth 0 shift 0; S:nofit  match 0.15 depth 0 shift 0;  |
| acacia | infrastructure/roads | offAxis | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W arm centre 1.0 (box 1.0), on axis match 0.38 vs 0.38 |
| acacia | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 0..2 in box -1..2; B run z -2..0 in box -2..1 |
| acacia | walls | nofit | 5: L-left-tower, L-right-tower, T-flipped, T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0; N:off 1.5  match 0.48 depth 0 shift -2;  |
| acacia | walls | offcentre | 5: L-left-tower, L-right-tower, T-flipped, T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0; N:off 1.5  match 0.48 depth 0 shift -2;  |
| acacia | walls | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 2, 3, 4, 5, 8 | zigzag right-left: A run z -4..1 in box -4..4; B run z -1..4 in box -4..4 |
| acacia | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..4 in box -3..4; B run z -4..1 in box -4..3 |
| ancientathens | infrastructure/roads/rural | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| ancientathens | walls/city | nofit | 4: T, T-split, cross, cross-flipped | 0, 2, 3, 4, 5, 8 | T: S:nofit  match 0.28 depth 0 shift 1;  |
| ancientathens | walls/city | offAxis | 4: T, T-split, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T: S arm centre 1.0 (box 1.0), on axis match 0.25 vs 0.28 |
| ancientathens | walls/city | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 1 | zigzag right-left: A run z -2..0 in box -2..2; B run z 0..2 in box -2..2 |
| ancientathens | walls/city | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -4..-2 in box -3..2 |
| ancientathens | walls/fortress | nofit | 2: L-left-inner, L-right-flipped-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: W:nofit  match 0.27 depth 0 shift 0;  |
| ancientathens | walls/fortress | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -3..0 in box -3..3; B run z 0..3 in box -3..3 |
| ancientathens | walls/fortress | zigzagOutside | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..4 in box -3..4; B run z -4..-1 in box -4..3 |
| ancientathens | walls/tall | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..3 |
| birch | infrastructure/roads/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | infrastructure/roads/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | infrastructure/roads/poor | nofit | 2: T, T-split | 0, 1, 2, 3, 4, 5, 8 | T: S:nofit  match 0.25 depth 0 shift 0;  |
| birch | infrastructure/roads/simple | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | walls | offAxis | 2: L-left-inner, L-right-flipped-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: N arm centre 4.0 (box 4.0), on axis match 0.29 vs 0.31 |
| birch | walls | wallCornerTurns | 1: L-left-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: arm 0.21 closed 0.51 runs 0.31-0.81 |
| birch | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..2 in box -2..2; B run z -1..3 in box -2..2 |
| colonial | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 3, 4, 5, 8 | zigzag left-right: A run z -1..3 in box -2..3; B run z -3..1 in box -3..2 |
| colonial | walls | nofit | 20: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-inner +14 | 1 | L-left: W:off 2.0  match 0.50 depth 0 shift 2; N:nofit off 1.5  match 0.00 depth 0 shift 2;  |
| colonial | walls | offAxis | 16: L-left, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-leave +10 | 1 | L-left: N arm centre 2.0 (box 2.0), on axis match 0.00 vs 0.00 |
| colonial | walls | offcentre | 20: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-inner +14 | 1 | L-left: W:off 2.0  match 0.50 depth 0 shift 2; N:nofit off 1.5  match 0.00 depth 0 shift 2;  |
| colonial | walls | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -3..-1 in box -3..3; B run z 1..3 in box -3..3 |
| colonial | walls | zigzagOutside | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -3..-1 in box -3..2 |
| darkoak | infrastructure/roads | nofit | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:opening nofit  match 0.00 depth -1 shift 1; N:opening nofit  match 0.00 depth -1 shift 1;  |
| darkoak | infrastructure/roads | opening | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:opening nofit  match 0.00 depth -1 shift 1; N:opening nofit  match 0.00 depth -1 shift 1;  |
| darkoak | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 0..3 in box -2..3; B run z -3..0 in box -3..2 |
| darkoak | walls | nofit | 5: L-right-tower, T, T-split, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-right-tower: S:nofit  match 0.28 depth 0 shift 1;  |
| darkoak | walls | offAxis | 9: L-left-arrive, L-left-flipped-leave, L-right-arrive, L-right-flipped-leave, L-right-tower, T +3 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive: W arm centre 1.5 (box 1.5), on axis match 0.33 vs 0.37 |
| darkoak | walls | offcentre | 2: T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-split: S:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| darkoak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| fortress | infrastructure/roads | cornerFacing | 3: L-left-flipped, L-right, L-right-tower | 0, 3, 4, 5, 8 | L-left-flipped: a closed side faces a run, another turn has none |
| fortress | infrastructure/roads | nofit | 10: T, T-cross, T-flipped, T-flipped-cross, T-split, T-split-flipped +4 | 0, 3, 4, 5, 8 | T: W:nofit  match 0.24 depth 0 shift 0; E:nofit  match 0.24 depth 0 shift 0; S:nofit  match 0.24 depth 0 shift 0;  |
| fortress | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| fortress | walls | nofit | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit off 3.5  match 0.11 depth 0 shift 4; N:nofit  match 0.05 depth 0 shift 0;  |
| fortress | walls | offAxis | 11: L-left-flipped, L-left-flipped-arrive, L-left-leave, L-right, L-right-flipped-arrive, L-right-leave +5 | 0, 1, 2, 3, 4, 5, 8 | L-left-flipped: W arm centre 2.0 (box 4.0), on axis match 0.06 vs 0.06 |
| fortress | walls | offcentre | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit off 3.5  match 0.11 depth 0 shift 4; N:nofit  match 0.05 depth 0 shift 0;  |
| fortress | walls | througharms | 2: T-cross, T-flipped-cross | 1, 3 | T-cross: E/W centres 1.0 vs -0.5 |
| fortress | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 3..7 in box -8..7; B run z -7..-3 in box -7..8 |
| incan | infrastructure/roads/path | offAxis | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W arm centre 1.0 (box 1.0), on axis match 0.50 vs 0.50 |
| incan | infrastructure/roads/path | througharms | 2: T-cross, T-flipped-cross | 0, 1, 2, 3, 4, 5, 8 | T-cross: E/W centres 0.0 vs 1.0 |
| incan | infrastructure/roads/path | zigzagOffset | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -3..3; B run z -3..-1 in box -3..3 |
| incan | infrastructure/roads/path | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -4..-2 in box -4..3; B run z 2..4 in box -3..4 |
| incan | walls/brick | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| incan | walls/clay | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| incan | walls/cobble | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| jungle | infrastructure/roads | througharms | 8: T, T-cross, T-flipped, T-flipped-cross, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | T: E/W centres 1.0 vs -1.5 |
| jungle | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -8..3 in box -1..2; B run z -4..7 in box -2..1 |
| lostcity | infrastructure/roads/fancy | nofit | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W:opening nofit  match 0.00 depth -1 shift 0; E:opening nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/fancy | opening | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W:opening nofit  match 0.00 depth -1 shift 0; E:opening nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/nice | nofit | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W:opening nofit  match 0.00 depth -1 shift 0; E:opening nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/nice | opening | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W:opening nofit  match 0.00 depth -1 shift 0; E:opening nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | infrastructure/roads/poor | cornerFacing | 2: L-right, L-right-tower | 0, 1, 2, 3, 4, 5, 8 | L-right: a closed side faces a run, another turn has none |
| lostcity | infrastructure/roads/simple | nofit | 8: L-left-tower, L-right-tower, T-cross, T-flipped-cross, cross, cross-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0;  |
| lostcity | infrastructure/roads/simple | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | walls/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| lostcity | walls/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| lostcity | walls/plain | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..4 in box -3..4; B run z -4..1 in box -4..3 |
| medievalbirch | walls | nofit | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 2, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalbirch | walls | offcentre | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalbirch | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievalbirch | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalbirch | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievalbirch | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievaldarkoak | walls | nofit | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 2, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaldarkoak | walls | offcentre | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaldarkoak | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievaldarkoak | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaldarkoak | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievaldarkoak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievaloak | walls | nofit | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 2, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaloak | walls | offcentre | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaloak | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievaloak | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaloak | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievaloak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievalspruce | walls | nofit | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 2, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalspruce | walls | offcentre | 5: L-left-tower, L-right-tower, T-split, cross, cross-flipped | 1, 3 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalspruce | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievalspruce | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalspruce | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievalspruce | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| nordic | infrastructure/roads/waterfront | cornerFacing | 2: L-right, L-right-tower | 0, 1, 2, 3, 4, 5, 8 | L-right: a closed side faces a run, another turn has none |
| nordic | infrastructure/roads/waterfront | zigzagOffset | 3: zigzag left-right, zigzag left-right-flipped, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -3..3; B run z -3..2 in box -3..3 |
| nordic | walls | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -2..0 in box -2..1; B run z -1..1 in box -1..1 |
| nordic | walls/fancy | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -6..5 in box -6..6; B run z -5..6 in box -6..6 |
| original | infrastructure/roads/nice | offAxis | 4: T, T-flipped, T-split, T-split-flipped | 0, 1, 2, 3, 4, 5, 8 | T: W arm centre 1.0 (box 1.0), on axis match 0.56 vs 0.56 |
| original | infrastructure/roads/poor | througharms | 1: T-cross | 0, 1, 2, 3, 4, 5, 8 | T-cross: E/W centres 0.5 vs -0.5 |
| original | infrastructure/roads/poor | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -2..1 in box -2..2; B run z -1..2 in box -2..2 |
| original | infrastructure/roads/streets | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| original | walls/basic | nofit | 16: L-left-arrive, L-left-arrive-inner, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave, L-left-flipped-leave-inner +10 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive: W:nofit  match 0.25 depth 0 shift 0;  |
| original | walls/basic | offAxis | 12: L-left-arrive-inner, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave-inner, L-left-leave, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N arm centre -1.0 (box -1.0), on axis match 0.25 vs 0.25 |
| original | walls/basic | offcentre | 8: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-leave-inner, L-left-leave-inner, L-right-arrive-inner, L-right-flipped-arrive-inner +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N:nofit off 1.5  match 0.25 depth 0 shift -1;  |
| original | walls/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..4 in box -3..4; B run z -4..2 in box -4..4 |
| original | walls/cobble | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..5 in box -4..5; B run z -5..3 in box -5..4 |
| original | walls/fancy | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -6..5 in box -6..6; B run z -5..6 in box -6..6 |
| original | walls/oak | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..4 in box -4..4; B run z -4..3 in box -4..3 |
| original | walls/original | offAxis | 7: L-left, L-left-arrive, L-left-flipped-leave, L-left-tower, L-right-arrive, L-right-flipped +1 | 0, 2, 3, 4, 5, 8 | L-left: W arm centre 1.0 (box 1.0), on axis match 0.48 vs 0.48 |
| original | walls/original | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -1..1 in box -1..1; B run z 0..2 in box -1..2 |
| sandstone | infrastructure/roads/basic | cornerFacing | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: a closed side faces a run, another turn has none |
| sandstone | infrastructure/roads/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -3..-1 in box -3..2 |
| sandstone | walls/basic | nofit | 10: L-left, L-left-tower, L-right-flipped, L-right-tower, T, T-flipped +4 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 0.86 depth 0 shift -2; N:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| sandstone | walls/basic | offAxis | 3: T, T-split-flipped, cross | 0, 1, 2, 3, 4, 5, 8 | T: S arm centre 1.5 (box 1.5), on axis match 0.24 vs 0.27 |
| sandstone | walls/basic | offcentre | 7: L-left, L-right-flipped, L-right-tower, T-split, T-split-flipped, cross +1 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 0.86 depth 0 shift -2; N:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| sandstone | walls/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..0 in box -3..4; B run z -4..-1 in box -4..3 |
| sandstone | walls/fancy | nofit | 6: L-left-tower, T, T-flipped, T-split-flipped, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit off 2.0  match 0.20 depth 0 shift 2;  |
| sandstone | walls/fancy | offAxis | 4: L-right-flipped-arrive-inner, L-right-flipped-inner, L-right-leave-inner, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-right-flipped-arrive-inner: W arm centre 1.5 (box 1.5), on axis match 0.26 vs 0.31 |
| sandstone | walls/fancy | offcentre | 6: L-left-tower, T, T-flipped, T-split-flipped, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit off 2.0  match 0.20 depth 0 shift 2;  |
| sandstone | walls/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -2..3; B run z -3..0 in box -3..2 |
| shire | infrastructure/roads/narrow | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -2..2; B run z -2..1 in box -2..2 |
| shire | infrastructure/roads/wide | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..3 in box -2..3; B run z -3..1 in box -3..2 |
| spacewars | walls | nofit | 3: L-right-tower, T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-right-tower: W:nofit  match 0.15 depth 0 shift 0;  |


# Inventory after (what is left)

### Findings (one row per pack / family / issue; cases deduplicated over levels)

| pack | family | issue | cases | levels | example |
|---|---|---|---|---|---|
| acacia | infrastructure/roads | nofit | 4: T, T-flipped, T-split, T-split-flipped | 0, 1, 2, 3, 4, 5, 8 | T: W:nofit  match 0.19 depth 0 shift 0; E:nofit  match 0.19 depth 0 shift 0; S:nofit  match 0.15 depth 0 shift 0;  |
| acacia | walls | nofit | 5: L-left-tower, L-right-tower, T-flipped, T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0; N:off 1.5  match 0.48 depth 0 shift -2;  |
| acacia | walls | offcentre | 5: L-left-tower, L-right-tower, T-flipped, T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0; N:off 1.5  match 0.48 depth 0 shift -2;  |
| acacia | walls | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 2, 3, 4, 5, 8 | zigzag right-left: A run z -4..1 in box -4..4; B run z -1..4 in box -4..4 |
| acacia | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..4 in box -3..4; B run z -4..1 in box -4..3 |
| ancientathens | infrastructure/roads/rural | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| ancientathens | walls/city | nofit | 4: T, T-split, cross, cross-flipped | 0, 2, 3, 4, 5, 8 | T: S:nofit  match 0.28 depth 0 shift 1;  |
| ancientathens | walls/city | offAxis | 3: T, cross, cross-flipped | 0, 2, 3, 4, 5, 8 | T: S arm centre 1.0 (box 1.0), on axis match 0.25 vs 0.28 |
| ancientathens | walls/city | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 1 | zigzag right-left: A run z -2..0 in box -2..2; B run z 0..2 in box -2..2 |
| ancientathens | walls/city | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -4..-2 in box -3..2 |
| ancientathens | walls/fortress | nofit | 2: L-left-inner, L-right-flipped-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: W:nofit  match 0.27 depth 0 shift 0;  |
| ancientathens | walls/fortress | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -3..0 in box -3..3; B run z 0..3 in box -3..3 |
| ancientathens | walls/fortress | zigzagOutside | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..4 in box -3..4; B run z -4..-1 in box -4..3 |
| ancientathens | walls/tall | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..3 |
| birch | infrastructure/roads/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | infrastructure/roads/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | infrastructure/roads/simple | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..2 in box -2..2; B run z -1..3 in box -2..2 |
| colonial | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 3, 4, 5, 8 | zigzag left-right: A run z -1..3 in box -2..3; B run z -3..1 in box -3..2 |
| colonial | walls | nofit | 11: L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-leave, L-left-leave-inner, L-right +5 | 1 | L-left-flipped: W:nofit off 2.0  match 0.00 depth 0 shift 2; N:nofit off 1.5  match 0.00 depth 0 shift 2;  |
| colonial | walls | offAxis | 11: L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-leave, L-left-leave-inner, L-right +5 | 1 | L-left-flipped: W arm centre 2.0 (box 2.0), on axis match 0.00 vs 0.00 |
| colonial | walls | offcentre | 11: L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-leave, L-left-leave-inner, L-right +5 | 1 | L-left-flipped: W:nofit off 2.0  match 0.00 depth 0 shift 2; N:nofit off 1.5  match 0.00 depth 0 shift 2;  |
| colonial | walls | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 2, 3, 4, 5, 8 | zigzag right-left: A run z -3..-1 in box -3..3; B run z 1..3 in box -3..3 |
| colonial | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -3..-1 in box -3..2 |
| darkoak | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 0..3 in box -2..3; B run z -3..0 in box -3..2 |
| darkoak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| fortress | infrastructure/roads | cornerFacing | 3: L-left-flipped, L-right, L-right-tower | 0, 3, 4, 5, 8 | L-left-flipped: a closed side faces a run, another turn has none |
| fortress | infrastructure/roads | nofit | 10: T, T-cross, T-flipped, T-flipped-cross, T-split, T-split-flipped +4 | 0, 3, 4, 5, 8 | T: W:nofit  match 0.24 depth 0 shift 0; E:nofit  match 0.24 depth 0 shift 0; S:nofit  match 0.24 depth 0 shift 0;  |
| fortress | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| fortress | walls | nofit | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit off 3.5  match 0.11 depth 0 shift 4; N:nofit  match 0.05 depth 0 shift 0;  |
| fortress | walls | offAxis | 11: L-left-flipped, L-left-flipped-arrive, L-left-leave, L-right, L-right-flipped-arrive, L-right-leave +5 | 0, 1, 2, 3, 4, 5, 8 | L-left-flipped: W arm centre 2.0 (box 4.0), on axis match 0.06 vs 0.06 |
| fortress | walls | offcentre | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit off 3.5  match 0.11 depth 0 shift 4; N:nofit  match 0.05 depth 0 shift 0;  |
| fortress | walls | througharms | 2: T-cross, T-flipped-cross | 1, 3 | T-cross: E/W centres 1.0 vs -0.5 |
| fortress | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 3..7 in box -8..7; B run z -7..-3 in box -7..8 |
| incan | infrastructure/roads/path | zigzagOffset | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -3..3; B run z -3..-1 in box -3..3 |
| incan | infrastructure/roads/path | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -4..-2 in box -4..3; B run z 2..4 in box -3..4 |
| incan | walls/brick | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| incan | walls/clay | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| incan | walls/cobble | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| jungle | infrastructure/roads | cornerFacing | 12: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +6 | 0, 4, 5, 8 | L-left: a closed side faces a run, another turn has none |
| jungle | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | infrastructure/roads/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | infrastructure/roads/simple | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | walls/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| lostcity | walls/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| lostcity | walls/plain | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..4 in box -3..4; B run z -4..1 in box -4..3 |
| medievalbirch | walls | nofit | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalbirch | walls | offcentre | 2: cross, cross-flipped | 1 | cross: W:opening nofit  match 0.00 depth -1 shift 0; S:off 1.5  match 0.80 depth 1 shift 1;  |
| medievalbirch | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalbirch | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievalbirch | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievaldarkoak | walls | nofit | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaldarkoak | walls | offcentre | 2: cross, cross-flipped | 1 | cross: W:opening nofit  match 0.00 depth -1 shift 0; S:off 1.5  match 0.80 depth 1 shift 1;  |
| medievaldarkoak | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaldarkoak | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievaldarkoak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievaloak | walls | nofit | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaloak | walls | offcentre | 2: cross, cross-flipped | 1 | cross: W:opening nofit  match 0.00 depth -1 shift 0; S:off 1.5  match 0.80 depth 1 shift 1;  |
| medievaloak | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaloak | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievaloak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievalspruce | walls | nofit | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalspruce | walls | offcentre | 2: cross, cross-flipped | 1 | cross: W:opening nofit  match 0.00 depth -1 shift 0; S:off 1.5  match 0.80 depth 1 shift 1;  |
| medievalspruce | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalspruce | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievalspruce | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| nordic | infrastructure/roads/waterfront | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -3..3; B run z -3..2 in box -3..3 |
| nordic | walls | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -2..0 in box -2..1; B run z -1..1 in box -1..1 |
| nordic | walls/fancy | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -6..5 in box -6..6; B run z -5..6 in box -6..6 |
| original | infrastructure/roads/poor | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -2..1 in box -2..2; B run z -1..2 in box -2..2 |
| original | infrastructure/roads/streets | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| original | walls/basic | nofit | 16: L-left-arrive, L-left-arrive-inner, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave, L-left-flipped-leave-inner +10 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive: W:nofit  match 0.25 depth 0 shift 0;  |
| original | walls/basic | offAxis | 12: L-left-arrive-inner, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave-inner, L-left-leave, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N arm centre -1.0 (box -1.0), on axis match 0.25 vs 0.25 |
| original | walls/basic | offcentre | 8: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-leave-inner, L-left-leave-inner, L-right-arrive-inner, L-right-flipped-arrive-inner +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N:nofit off 1.5  match 0.25 depth 0 shift -1;  |
| original | walls/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..4 in box -3..4; B run z -4..2 in box -4..4 |
| original | walls/cobble | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..5 in box -4..5; B run z -5..3 in box -5..4 |
| original | walls/fancy | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -6..5 in box -6..6; B run z -5..6 in box -6..6 |
| original | walls/oak | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..4 in box -4..4; B run z -4..3 in box -4..3 |
| original | walls/original | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 1 | zigzag right-left: A run z -2..0 in box -2..1; B run z 0..2 in box -1..2 |
| sandstone | infrastructure/roads/basic | cornerFacing | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: a closed side faces a run, another turn has none |
| sandstone | infrastructure/roads/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -3..-1 in box -3..2 |
| sandstone | walls/basic | nofit | 10: L-left, L-left-tower, L-right-flipped, L-right-tower, T, T-flipped +4 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 0.86 depth 0 shift -2; N:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| sandstone | walls/basic | offAxis | 3: T, T-split-flipped, cross | 0, 1, 2, 3, 4, 5, 8 | T: S arm centre 1.5 (box 1.5), on axis match 0.24 vs 0.27 |
| sandstone | walls/basic | offcentre | 7: L-left, L-right-flipped, L-right-tower, T-split, T-split-flipped, cross +1 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 0.86 depth 0 shift -2; N:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| sandstone | walls/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..0 in box -3..4; B run z -4..-1 in box -4..3 |
| sandstone | walls/fancy | nofit | 4: T, T-split-flipped, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T: S:nofit off 2.0  match 0.20 depth 0 shift -2;  |
| sandstone | walls/fancy | offAxis | 1: cross-flipped | 0, 1, 2, 3, 4, 5, 8 | cross-flipped: W arm centre 2.5 (box 2.5), on axis match 0.18 vs 0.14 |
| sandstone | walls/fancy | offcentre | 4: T, T-split-flipped, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T: S:nofit off 2.0  match 0.20 depth 0 shift -2;  |
| sandstone | walls/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -2..3; B run z -3..0 in box -3..2 |
| shire | infrastructure/roads/narrow | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -2..2; B run z -2..1 in box -2..2 |
| shire | infrastructure/roads/wide | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..3 in box -2..3; B run z -3..1 in box -3..2 |
| spacewars | walls | nofit | 3: L-right-tower, T-split, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-right-tower: W:nofit  match 0.15 depth 0 shift 0;  |

