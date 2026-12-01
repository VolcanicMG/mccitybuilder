# Joint audit

Every bundled (built-in) road / wall pack x family x level x joint case, laid out by the planner's own code
(`JointCases`, the harness the self-check uses) and run through every joint check. Regenerate with
`./gradlew jointAudit -Pout=<file>` (`JointAudit`). Packs are the MineColonies jar's styles; the third-party packs
(Byzantine, Nile, Shogun, Sword and Kingdom...) have no blueprints in the unit test and are covered only by the tuned-joint
ratchet (`src/test/resources/joint-tuned.txt`, `tools/smoke.sh`, bridge `inv count`).

Checks (issue names):

- `overlap`, `opening`, `towergap`, `nofit`, `offcentre`, `througharms`: the editor's check list (`JointTuning.issues`) on the harness layout.
  `overlap` and `opening` are the badge's real problems; the rest are minor.
- `wallCornerTurns`, `noOverhang`: the self-check ratchets (`SelfCheck.jointChecks`).
- `cornerFacing`: a road corner left with a closed side toward a run although another turn has none (`JointCases.CLOSED`).
- `offAxis`: an arm whose visible end profile centre is more than half a block off the drawn line's axis AND would sit on
  the axis just as well (same blocks measured with the box moved onto the axis, within 0.05). Arms off the axis because the
  joint's own arm is off-centre (or the piece's profile is lopsided in its box) are `offAxis-ok` (counted, not listed).
- `zigzagOffset` / `zigzagOutside`: corner, straight, corner of the opposite turn (the straight is one line between two
  corner cells): the two corners' arms put the run on different lateral bands (`Offset`), or a band leaves the other
  corner's box (`Outside`, the straight can't sit inside both boxes).

Counts are case x level findings (the same geometry at several levels counts per level).

# Before (start of the audit task)

### Counts per pack (case x level findings; offAxis-ok is informational)

| pack | cases | cornerFacing | nofit | offAxis | offAxis-ok | offcentre | opening | througharms | towergap | wallCornerTurns | zigzagOffset | zigzagOutside |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| acacia | 392 | 0 | 84 | 196 | 446 | 238 | 0 | 0 | 0 | 0 | 12 | 44 |
| ancientathens | 1036 | 0 | 169 | 21 | 690 | 394 | 0 | 0 | 0 | 0 | 16 | 96 |
| birch | 812 | 0 | 14 | 14 | 308 | 84 | 0 | 0 | 0 | 7 | 0 | 112 |
| caledonia | 364 | 0 | 0 | 0 | 56 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| colonial | 378 | 0 | 64 | 97 | 421 | 176 | 0 | 0 | 0 | 0 | 14 | 34 |
| darkoak | 392 | 0 | 189 | 259 | 35 | 14 | 154 | 0 | 0 | 0 | 0 | 56 |
| fortress | 308 | 15 | 120 | 42 | 229 | 126 | 0 | 4 | 0 | 0 | 28 | 28 |
| incan | 770 | 0 | 0 | 42 | 560 | 98 | 0 | 14 | 0 | 0 | 14 | 98 |
| jungle | 182 | 0 | 66 | 4 | 223 | 182 | 0 | 52 | 0 | 0 | 0 | 28 |
| lostcity | 1414 | 14 | 210 | 0 | 700 | 168 | 56 | 0 | 0 | 0 | 0 | 140 |
| medievalbirch | 238 | 0 | 33 | 0 | 100 | 56 | 1 | 0 | 8 | 0 | 22 | 6 |
| medievaldarkoak | 238 | 0 | 33 | 0 | 100 | 56 | 1 | 0 | 8 | 0 | 22 | 6 |
| medievaloak | 238 | 0 | 33 | 0 | 100 | 56 | 1 | 0 | 8 | 0 | 22 | 6 |
| medievalspruce | 238 | 0 | 33 | 0 | 100 | 56 | 1 | 0 | 8 | 0 | 22 | 6 |
| nordic | 728 | 14 | 210 | 7 | 511 | 70 | 98 | 0 | 0 | 0 | 49 | 14 |
| original | 1778 | 0 | 239 | 238 | 572 | 163 | 98 | 7 | 0 | 0 | 42 | 114 |
| pagoda | 266 | 0 | 84 | 0 | 104 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| sandstone | 672 | 98 | 238 | 56 | 651 | 406 | 0 | 0 | 0 | 0 | 0 | 84 |
| shire | 308 | 0 | 0 | 0 | 217 | 0 | 0 | 0 | 0 | 0 | 28 | 28 |
| spacewars | 280 | 0 | 56 | 0 | 168 | 84 | 0 | 0 | 0 | 0 | 0 | 0 |
| warped | 56 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |

### Findings (one row per pack / family / issue; cases deduplicated over levels)

| pack | family | issue | cases | levels | example |
|---|---|---|---|---|---|
| acacia | infrastructure/roads | nofit | 4: T, T-flipped, T-split, T-split-flipped | 0, 1, 2, 3, 4, 5, 8 | T: W:nofit  match 0.19 depth 0 shift 0; E:nofit  match 0.19 depth 0 shift 0; S:nofit  match 0.15 depth 0 shift 0;  |
| acacia | infrastructure/roads | offAxis | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W arm centre 1.0 (box 1.0), on axis match 0.38 vs 0.38 |
| acacia | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 0..2 in box -1..2; B run z -2..0 in box -2..1 |
| acacia | walls | nofit | 8: L-left-tower, L-right-tower, T, T-flipped, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0; N:off 1.5  match 0.48 depth 0 shift -2;  |
| acacia | walls | offcentre | 34: L-left, L-left-arrive, L-left-arrive-inner, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner +28 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 0.73 depth 0 shift 1;  |
| acacia | walls | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 2, 3, 4, 5, 8 | zigzag right-left: A run z -4..1 in box -4..4; B run z -1..4 in box -4..4 |
| acacia | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..4 in box -3..4; B run z -4..1 in box -4..3 |
| ancientathens | infrastructure/roads/grand_processional | nofit | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit  match 0.00 depth -1 shift 0; N:nofit  match 0.00 depth -1 shift 0;  |
| ancientathens | infrastructure/roads/rural | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| ancientathens | walls/city | nofit | 7: L-left-tower, T, T-flipped, T-split, T-split-flipped, cross +1 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 1;  |
| ancientathens | walls/city | offAxis | 5: L-left-tower, T, T-split, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N arm centre 1.0 (box 1.0), on axis match 0.00 vs 0.00 |
| ancientathens | walls/city | offcentre | 24: L-left, L-left-arrive, L-left-arrive-inner, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner +18 | 0, 1, 2, 3, 4, 5, 8 | L-left: N:off 1.5  match 1.00 depth 0 shift 2;  |
| ancientathens | walls/city | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 1 | zigzag right-left: A run z -2..0 in box -2..2; B run z 0..2 in box -2..2 |
| ancientathens | walls/city | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -4..-2 in box -3..2 |
| ancientathens | walls/fortress | nofit | 2: L-left-inner, L-right-flipped-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: W:nofit  match 0.27 depth 0 shift 0;  |
| ancientathens | walls/fortress | offcentre | 24: L-left, L-left-arrive, L-left-arrive-inner, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner +18 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 0.87 depth 0 shift 1; N:off 2.0  match 0.87 depth 0 shift 2;  |
| ancientathens | walls/fortress | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -3..0 in box -3..3; B run z 0..3 in box -3..3 |
| ancientathens | walls/fortress | zigzagOutside | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..4 in box -3..4; B run z -4..-1 in box -4..3 |
| ancientathens | walls/tall | offcentre | 10: L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-inner, L-left-leave, L-left-leave-inner, L-right-flipped-arrive +4 | 0, 1, 2, 3, 4, 5, 8 | L-left-flipped-arrive: W:off 2.5  match 0.73 depth 0 shift 2;  |
| ancientathens | walls/tall | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..3 |
| birch | infrastructure/roads/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | infrastructure/roads/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | infrastructure/roads/poor | nofit | 2: T, T-split | 0, 1, 2, 3, 4, 5, 8 | T: S:nofit  match 0.25 depth 0 shift 0;  |
| birch | infrastructure/roads/simple | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| birch | walls | offAxis | 2: L-left-inner, L-right-flipped-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: N arm centre 4.0 (box 4.0), on axis match 0.29 vs 0.31 |
| birch | walls | offcentre | 12: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-inner, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: W:off 3.5  match 0.62 depth 0 shift 4; N:off 2.5  match 0.81 depth 0 shift 3;  |
| birch | walls | wallCornerTurns | 1: L-left-inner | 0, 1, 2, 3, 4, 5, 8 | L-left-inner: arm 0.21 closed 0.51 runs 0.31-0.81 |
| birch | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..2 in box -2..2; B run z -1..3 in box -2..2 |
| colonial | infrastructure/roads | nofit | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 3, 4 | L-left: W:nofit  match 0.00 depth -1 shift 1; N:nofit  match 0.00 depth -1 shift 1;  |
| colonial | infrastructure/roads | offAxis | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 3, 4 | L-left: W arm centre 1.0 (box 1.0), on axis match 0.00 vs 0.00 |
| colonial | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 3, 4, 5, 8 | zigzag left-right: A run z -1..3 in box -2..3; B run z -3..1 in box -3..2 |
| colonial | walls | nofit | 20: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-inner +14 | 1 | L-left: W:off 2.0  match 0.50 depth 0 shift 2; N:nofit off 1.5  match 0.00 depth 0 shift 2;  |
| colonial | walls | offAxis | 16: L-left, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-leave +10 | 1 | L-left: N arm centre 2.0 (box 2.0), on axis match 0.00 vs 0.00 |
| colonial | walls | offcentre | 26: L-left, L-left-arrive, L-left-arrive-inner, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner +20 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 1.00 depth 0 shift 2; N:off 1.5  match 1.00 depth 0 shift 2;  |
| colonial | walls | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -3..-1 in box -3..3; B run z 1..3 in box -3..3 |
| colonial | walls | zigzagOutside | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -3..-1 in box -3..2 |
| darkoak | infrastructure/roads | nofit | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:opening nofit  match 0.00 depth -1 shift 1; N:opening nofit  match 0.00 depth -1 shift 1;  |
| darkoak | infrastructure/roads | offAxis | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W arm centre 1.5 (box 1.5), on axis match 0.00 vs 0.00 |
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
| fortress | walls | offcentre | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 4.5  match 0.46 depth 0 shift 5; N:off 5.5  match 0.72 depth 0 shift 5;  |
| fortress | walls | througharms | 2: T-cross, T-flipped-cross | 1, 3 | T-cross: E/W centres 1.0 vs -0.5 |
| fortress | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 3..7 in box -8..7; B run z -7..-3 in box -7..8 |
| incan | infrastructure/roads/path | offAxis | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W arm centre 1.0 (box 1.0), on axis match 0.50 vs 0.50 |
| incan | infrastructure/roads/path | offcentre | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.5  match 0.75 depth 0 shift 3; N:off 2.0  match 0.75 depth 0 shift 2;  |
| incan | infrastructure/roads/path | througharms | 2: T-cross, T-flipped-cross | 0, 1, 2, 3, 4, 5, 8 | T-cross: E/W centres 0.0 vs 1.0 |
| incan | infrastructure/roads/path | zigzagOffset | 2: zigzag left-right, zigzag left-right-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -3..3; B run z -3..-1 in box -3..3 |
| incan | infrastructure/roads/path | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -4..-2 in box -4..3; B run z 2..4 in box -3..4 |
| incan | walls/brick | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| incan | walls/clay | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| incan | walls/cobble | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -2..2; B run z -2..3 in box -2..2 |
| jungle | infrastructure/roads | nofit | 20: L-left, L-left-arrive, L-left-flipped, L-left-flipped-leave, L-left-tower, L-right +14 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit off 4.0  match 0.00 depth -1 shift 4; N:off 4.0  match 0.80 depth 0 shift -4;  |
| jungle | infrastructure/roads | offAxis | 2: T-flipped, end-flipped | 1, 2, 3 | T-flipped: E arm centre 1.5 (box -2.5), on axis match 0.00 vs 0.00 |
| jungle | infrastructure/roads | offcentre | 26: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +20 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 3.0  match 0.56 depth 0 shift 3; N:off 3.0  match 0.60 depth 0 shift -3;  |
| jungle | infrastructure/roads | througharms | 8: T, T-cross, T-flipped, T-flipped-cross, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | T: E/W centres 1.0 vs -1.5 |
| jungle | infrastructure/roads | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -8..3 in box -1..2; B run z -4..7 in box -2..1 |
| lostcity | infrastructure/roads/fancy | nofit | 8: L-left-tower, L-right-tower, T-cross, T-flipped-cross, cross, cross-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0; N:nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/fancy | opening | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W:opening nofit  match 0.00 depth -1 shift 0; E:opening nofit  match 0.00 depth -1 shift 0; S:nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/nice | nofit | 6: L-left-tower, L-right-tower, T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/nice | opening | 4: T-cross, T-flipped-cross, cross, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | T-cross: W:opening nofit  match 0.00 depth -1 shift 0; E:opening nofit  match 0.00 depth -1 shift 0; S:nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | infrastructure/roads/plain | nofit | 8: L-left-tower, L-right-tower, T-cross, T-flipped-cross, cross, cross-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0; N:nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/poor | cornerFacing | 2: L-right, L-right-tower | 0, 1, 2, 3, 4, 5, 8 | L-right: a closed side faces a run, another turn has none |
| lostcity | infrastructure/roads/simple | nofit | 8: L-left-tower, L-right-tower, T-cross, T-flipped-cross, cross, cross-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.20 depth 0 shift 0; N:nofit  match 0.00 depth -1 shift 0;  |
| lostcity | infrastructure/roads/simple | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| lostcity | walls/fancy | offcentre | 12: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-inner, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: W:off 2.0  match 0.87 depth 0 shift 2; N:off 2.0  match 0.71 depth 0 shift 2;  |
| lostcity | walls/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| lostcity | walls/nice | offcentre | 12: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-inner, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: W:off 2.0  match 0.86 depth 0 shift 2; N:off 2.0  match 0.80 depth 0 shift 2;  |
| lostcity | walls/nice | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -2..3; B run z -3..2 in box -3..2 |
| lostcity | walls/plain | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..4 in box -3..4; B run z -4..1 in box -4..3 |
| medievalbirch | walls | nofit | 7: L-left-tower, L-right-tower, T-split, cross, cross-flipped, end-flipped-tower +1 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0;  |
| medievalbirch | walls | offcentre | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 1.00 depth 0 shift 1;  |
| medievalbirch | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievalbirch | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalbirch | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievalbirch | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievaldarkoak | walls | nofit | 7: L-left-tower, L-right-tower, T-split, cross, cross-flipped, end-flipped-tower +1 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0;  |
| medievaldarkoak | walls | offcentre | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 1.00 depth 0 shift 1;  |
| medievaldarkoak | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievaldarkoak | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaldarkoak | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievaldarkoak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievaloak | walls | nofit | 7: L-left-tower, L-right-tower, T-split, cross, cross-flipped, end-flipped-tower +1 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0;  |
| medievaloak | walls | offcentre | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 1.00 depth 0 shift 1;  |
| medievaloak | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievaloak | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievaloak | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievaloak | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| medievalspruce | walls | nofit | 7: L-left-tower, L-right-tower, T-split, cross, cross-flipped, end-flipped-tower +1 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0;  |
| medievalspruce | walls | offcentre | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 1.00 depth 0 shift 1;  |
| medievalspruce | walls | opening | 1: T-split | 3 | T-split: W:off 1.5  match 1.00 depth 0 shift 1; E:off 1.5  match 1.00 depth 0 shift 1; S:opening nofit  match 0.00 depth -1 shift 0;  |
| medievalspruce | walls | towergap | 4: L-left-tower, L-right-tower, cross, cross-flipped | 1, 2 | L-left-tower: W:off 1.5  match 0.80 depth 1 shift 1; N:opening nofit  match 0.00 depth -1 shift -1;  |
| medievalspruce | walls | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 3, 4, 5, 8 | zigzag left-right: A run z -3..2 in box -3..3; B run z -2..3 in box -3..3 |
| medievalspruce | walls | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 1, 2 | zigzag left-right: A run z -4..1 in box -3..3; B run z -2..3 in box -3..3 |
| nordic | infrastructure/roads/inland | nofit | 22: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:nofit  match 0.00 depth -1 shift 0; N:nofit  match 0.00 depth -1 shift 0;  |
| nordic | infrastructure/roads/inland | offAxis | 1: cross-flipped | 0, 1, 2, 3, 4, 5, 8 | cross-flipped: N arm centre 2.0 (box 1.0), on axis match 0.00 vs 0.00 |
| nordic | infrastructure/roads/waterfront | cornerFacing | 2: L-right, L-right-tower | 0, 1, 2, 3, 4, 5, 8 | L-right: a closed side faces a run, another turn has none |
| nordic | infrastructure/roads/waterfront | zigzagOffset | 3: zigzag left-right, zigzag left-right-flipped, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..3 in box -3..3; B run z -3..2 in box -3..3 |
| nordic | walls | offcentre | 10: L-left-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave, L-left-inner, L-left-leave-inner, L-right-arrive +4 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive: W:off 2.5  match 0.42 depth 0 shift 3;  |
| nordic | walls | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -2..0 in box -2..1; B run z -1..1 in box -1..1 |
| nordic | walls/fancy | nofit | 8: L-left-tower, L-right-tower, T, T-flipped, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 0;  |
| nordic | walls/fancy | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -6..5 in box -6..6; B run z -5..6 in box -6..6 |
| nordic | walls/palisade | opening | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:opening  match 0.97 depth 0 shift 0; N:opening  match 0.97 depth 0 shift 0;  |
| original | infrastructure/roads/nice | offAxis | 4: T, T-flipped, T-split, T-split-flipped | 0, 1, 2, 3, 4, 5, 8 | T: W arm centre 1.0 (box 1.0), on axis match 0.56 vs 0.56 |
| original | infrastructure/roads/poor | througharms | 1: T-cross | 0, 1, 2, 3, 4, 5, 8 | T-cross: E/W centres 0.5 vs -0.5 |
| original | infrastructure/roads/poor | zigzagOffset | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -2..1 in box -2..2; B run z -1..2 in box -2..2 |
| original | infrastructure/roads/streets | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -1..2; B run z -2..1 in box -2..1 |
| original | walls/basic | nofit | 16: L-left-arrive, L-left-arrive-inner, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave, L-left-flipped-leave-inner +10 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive: W:nofit  match 0.25 depth 0 shift 0;  |
| original | walls/basic | offAxis | 12: L-left-arrive-inner, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave-inner, L-left-leave, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N arm centre -1.0 (box -1.0), on axis match 0.25 vs 0.25 |
| original | walls/basic | offcentre | 8: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-leave-inner, L-left-leave-inner, L-right-arrive-inner, L-right-flipped-arrive-inner +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N:nofit off 1.5  match 0.25 depth 0 shift -1;  |
| original | walls/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -2..4 in box -3..4; B run z -4..2 in box -4..4 |
| original | walls/cobble | nofit | 8: L-left-tower, L-right-tower, T, T-flipped, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 0;  |
| original | walls/cobble | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..5 in box -4..5; B run z -5..3 in box -5..4 |
| original | walls/fancy | nofit | 8: L-left-tower, L-right-tower, T, T-flipped, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 0;  |
| original | walls/fancy | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -6..5 in box -6..6; B run z -5..6 in box -6..6 |
| original | walls/oak | nofit | 3: L-left-flipped, L-right, L-right-tower | 0, 3, 4, 5, 8 | L-left-flipped: W:nofit  match 0.00 depth -1 shift -1;  |
| original | walls/oak | offcentre | 19: L-left-arrive, L-left-arrive-inner, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave +13 | 0, 2, 3, 4, 5, 8 | L-left-arrive: N:off 1.5  match 0.49 depth 0 shift -2;  |
| original | walls/oak | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..4 in box -4..4; B run z -4..3 in box -4..3 |
| original | walls/original | offAxis | 7: L-left, L-left-arrive, L-left-flipped-leave, L-left-tower, L-right-arrive, L-right-flipped +1 | 0, 2, 3, 4, 5, 8 | L-left: W arm centre 1.0 (box 1.0), on axis match 0.48 vs 0.48 |
| original | walls/original | offcentre | 12: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-inner, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N:off 1.5  match 0.60 depth 0 shift 2;  |
| original | walls/original | zigzagOutside | 2: zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag right-left: A run z -1..1 in box -1..1; B run z 0..2 in box -1..2 |
| original | walls/palisade | opening | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:opening  match 0.97 depth 0 shift 0; N:opening  match 0.97 depth 0 shift 0;  |
| pagoda | walls/big_walls | nofit | 4: L-left-tower, L-right-tower, end-flipped-tower, end-tower | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: W:nofit  match 0.00 depth -1 shift 0; N:nofit  match 0.00 depth -1 shift 0;  |
| pagoda | walls/walls | nofit | 8: L-left-tower, L-right-tower, T, T-flipped, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 0;  |
| sandstone | infrastructure/roads/basic | cornerFacing | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: a closed side faces a run, another turn has none |
| sandstone | infrastructure/roads/basic | offcentre | 14: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +8 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 1.5  match 0.57 depth 0 shift 2; N:off 1.5  match 0.57 depth 0 shift 2;  |
| sandstone | infrastructure/roads/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z 1..3 in box -2..3; B run z -3..-1 in box -3..2 |
| sandstone | walls/basic | nofit | 22: L-left, L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-inner +16 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 0.86 depth 0 shift -2; N:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| sandstone | walls/basic | offAxis | 3: T, T-split-flipped, cross | 0, 1, 2, 3, 4, 5, 8 | T: S arm centre 1.5 (box 1.5), on axis match 0.24 vs 0.27 |
| sandstone | walls/basic | offcentre | 18: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-leave, L-left-leave +12 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 2.0  match 0.86 depth 0 shift -2; N:nofit off 2.0  match 0.29 depth 0 shift -2;  |
| sandstone | walls/basic | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -3..0 in box -3..4; B run z -4..-1 in box -4..3 |
| sandstone | walls/fancy | nofit | 12: L-left-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-tower, L-right-arrive-inner, L-right-flipped-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: N:nofit  match 0.00 depth -1 shift -1;  |
| sandstone | walls/fancy | offAxis | 4: L-right-flipped-arrive-inner, L-right-flipped-inner, L-right-leave-inner, cross-flipped | 0, 1, 2, 3, 4, 5, 8 | L-right-flipped-arrive-inner: W arm centre 1.5 (box 1.5), on axis match 0.26 vs 0.31 |
| sandstone | walls/fancy | offcentre | 26: L-left, L-left-arrive, L-left-flipped, L-left-flipped-arrive, L-left-flipped-arrive-inner, L-left-flipped-leave +20 | 0, 1, 2, 3, 4, 5, 8 | L-left: W:off 3.0  match 0.71 depth 0 shift 3;  |
| sandstone | walls/fancy | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -2..3; B run z -3..0 in box -3..2 |
| shire | infrastructure/roads/narrow | zigzagOffset | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..2 in box -2..2; B run z -2..1 in box -2..2 |
| shire | infrastructure/roads/wide | zigzagOutside | 4: zigzag left-right, zigzag left-right-flipped, zigzag right-left, zigzag right-left-flipped | 0, 1, 2, 3, 4, 5, 8 | zigzag left-right: A run z -1..3 in box -2..3; B run z -3..1 in box -3..2 |
| spacewars | walls | nofit | 8: L-left-tower, L-right-tower, T, T-flipped, T-split, T-split-flipped +2 | 0, 1, 2, 3, 4, 5, 8 | L-left-tower: N:nofit  match 0.00 depth -1 shift 0;  |
| spacewars | walls | offcentre | 12: L-left-arrive-inner, L-left-flipped-arrive-inner, L-left-flipped-inner, L-left-flipped-leave-inner, L-left-inner, L-left-leave-inner +6 | 0, 1, 2, 3, 4, 5, 8 | L-left-arrive-inner: W:off 1.5  match 0.58 depth 0 shift 1; N:off 2.5  match 0.46 depth 0 shift 2;  |
