#!/bin/bash
# Route chain / tuned piece sets / route ends smoke steps (Ethan, 0.3.3-test: saved piece-set tuning put a zigzag route's corners one block off,
# route ends missed the road end / hut door). Sourced by tools/smoke.sh (helpers first, then `rc_main` after smoke_route.sh);
# standalone against a running bridge client:  bash tools/smoke_routecheck.sh
#   rc_chain <label> <from> [gaps]   the bridge's `routecheck` over the planned road segments from line index <from>: every straight's box is
#       centred on its line (the layout's own box [l - (w-1)/2, l + w/2] for width w; an even width may sit either side), no straight is wider than the
#       joint box it meets, and the line cells no road piece covers equal the layout's own uncovered count (and the route's reported gaps when given).
#   rc_main  per pack: drawn zigzags / L's and a diagonal auto-route checked on default sets; then Colonial with the user tuning fixture
#       (tools/fixtures/Colonial-tuned.txt, a copy of Ethan's Colonial.txt) installed: the check MUST fail there (reported as PASS "detects"); then the
#       route-end checks (an existing road's open end, near it on its body, inside a hut: the end cell is exactly the road end / the hut's door cell).
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  RC_STANDALONE=1
fi
RC_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
RC_SETS=${GAME:-$HOME/mcdev/testing-claude}/mccitybuilder/piecesets
RC_PACKS=("Byzantine_for_1.20" "Sword and Kingdom" "Colonial" "Minecolonies Original")
# Default-set failures the checks found that are not fixed yet ("<pack>|<case>"): reported as KNOWN (neither pass nor fail), so they stay visible.
RC_KNOWN=()  # default-set failures the checks found that are not fixed yet ("<pack>|<case>" or "<pack>|*"): none

rc_lines() { B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p'; }
# rc_wait: the route's state once the search settled (preview / failed), up to 30 s; in $rs.
rc_wait() { for _ in $(seq 60); do rs=$(B route); [[ "$rs" == preview* || "$rs" == failed* ]] && return; sleep 0.5; done; }
# rc_family: up to 20 s for the road tool's family to load; 1 when it has none.
rc_family() { local i; for i in $(seq 40); do [ "$(B rolepanel off)" != "rolepanel=off family=null" ] && return 0; sleep 0.5; done; return 1; }
# rc_use <pack>: that pack, the road tool on, route mode off; 1 when it has no road family.
rc_use() {
  B route cancel >/dev/null; B route cancel >/dev/null; B route off >/dev/null
  B pack "$1" >/dev/null; sleep 2
  B tool off >/dev/null; B tool road >/dev/null; sleep 1
  rc_family
}
# rc_spot: an open 50x50 square near the player a route crosses diagonally (the colony's buildings, plan and the terrain block some places): cx cz py set; 1 when none.
rc_spot() {
  local pos off x y z fb=""
  pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p'); [ -z "$pos" ] && return 1
  set -- $pos; x=$1; y=$2; z=$3
  for off in "0 0" "30 20" "-30 20" "30 -30" "-40 -10" "50 40" "-50 -40" "60 0" "0 60" "-60 0" "0 -60"; do
    set -- $off; cx=$((x + $1)); cz=$((z + $2)); py=$y
    [ "$(B openarea "$((cx - 25)) $((cz - 25)) $((cx + 25)) $((cz + 25))")" = open ] || continue
    [ -z "$fb" ] && fb="$cx $cz $py"
    # A trial route across the square (water / steep ground / the border can still block it).
    B camera "$cx $cz $((py + 60)) 0 80" >/dev/null; sleep 1
    B route on >/dev/null; B route "at $((cx - 18)) $((cz - 14))" >/dev/null; B route "at $((cx + 18)) $((cz + 14))" >/dev/null; rc_wait
    B route cancel >/dev/null; B route cancel >/dev/null; B route off >/dev/null; sleep 0.5
    [[ "$rs" == preview* ]] && return 0
  done
  # No trial route found a way (wide roads): the first open square, where the route steps then skip.
  [ -z "$fb" ] && return 1
  set -- $fb; cx=$1; cz=$2; py=$3; B camera "$cx $cz $((py + 60)) 0 80" >/dev/null; sleep 1
  return 0
}

# rc_eval <from> [route gaps]: RC_TXT = the bridge's answer; RC_BAD = 1 when a straight is off its line / sticks out of a joint / the cells no piece covers differ
# from the layout's own count (reported), or from the route's reported gaps when given.
rc_eval() {
  RC_TXT=$(B routecheck "$1"); RC_BAD=0; RC_INC=0
  local off stick unc rep
  off=$(sed -n '1s/.* offline=\([0-9]*\).*/\1/p' <<< "$RC_TXT"); stick=$(sed -n '1s/.* stick=\([0-9]*\).*/\1/p' <<< "$RC_TXT")
  unc=$(sed -n '1s/.* uncovered=\([0-9]*\).*/\1/p' <<< "$RC_TXT"); rep=$(sed -n '1s/.* reported=\([0-9]*\).*/\1/p' <<< "$RC_TXT")
  [[ "$off" =~ ^[0-9]+$ && "$stick" =~ ^[0-9]+$ && "$unc" =~ ^[0-9]+$ && "$rep" =~ ^[0-9]+$ ]] || { RC_BAD=1; return; }
  # A segment the layout could not complete (legs too short for the pack's pieces) has no pieces to check.
  RC_INC=$(sed -n '1s/.* incomplete=\([0-9]*\).*/\1/p' <<< "$RC_TXT"); RC_INC=${RC_INC:-0}
  [ "$RC_INC" -gt 0 ] && { RC_TXT=$(head -1 <<< "$RC_TXT"); return; }
  # The planner's gap count (reported) sits between the cells no piece covers (unc) and the cells no piece of the segment itself / no joint covers (uncown: a
  # wide neighbour's box may cover a gap the segment still counts); thin = a segment with pieces that is mostly uncovered (shown, not failed: an honest count the player sees is fine; a silently empty road fails the bound above).
  own=$(sed -n '1s/.* uncown=\([0-9]*\).*/\1/p' <<< "$RC_TXT"); thin=$(sed -n '1s/.* thin=\([0-9]*\).*/\1/p' <<< "$RC_TXT")
  { [ "$off" -gt 0 ] || [ "$stick" -gt 0 ] || [ "$rep" -lt "$unc" ] || [ "$rep" -gt "${own:-$rep}" ] || { [ -n "${2:-}" ] && [ "$rep" != "$2" ]; }; } && RC_BAD=1
  RC_TXT="$(head -1 <<< "$RC_TXT")${2:+ (route reported gaps=$2)}$(tail -n +2 <<< "$RC_TXT" | head -6 | sed 's/^/ | /' | tr -d '\n')"
}
# rc_chain <label> <from> [gaps]: the check as one step.
rc_chain() {
  rc_eval "$2" "${3:-}"
  if [ "$RC_INC" -gt 0 ]; then step "$1 (layout incomplete: skipped)" ok
  elif [ $RC_BAD = 0 ]; then step "$1 ($(head -c 90 <<< "$RC_TXT"))" ok; else step "$1" fail "$RC_TXT"; fi
}

# rc_case <pack> <name> <chain points "dx,dz ...">: draws the chain at the spot, checks, clears; a failure is added to RC_FAILS.
rc_draw() {
  local pts="" p n0 ans; n0=$(rc_lines)
  for p in $3; do pts+=" $((cx + ${p%,*})),$((cz + ${p#*,}))"; done
  ans=$(B drawline "road$pts"); RC_RAN=$((RC_RAN + 1))
  if [[ "$ans" != ok* ]]; then RC_FAILS+=("$2|refused: $ans")
  else sleep 1; rc_eval "$n0"
    if [ "$RC_INC" -gt 0 ]; then RC_SKIPPED+=("$2|layout incomplete, legs too short for this pack's pieces ($RC_TXT)"); elif [ $RC_BAD = 1 ]; then RC_FAILS+=("$2|$RC_TXT"); fi; fi
  B clearlines >/dev/null; sleep 1
}
# rc_auto <name>: an auto-route across the spot's diagonal, accepted, checked against its reported gaps, undone.
rc_auto() {
  local n0 g; n0=$(rc_lines); RC_RAN=$((RC_RAN + 1))
  B route on >/dev/null; B route "at $((cx - 18)) $((cz - 14))" >/dev/null; B route "at $((cx + 18)) $((cz + 14))" >/dev/null; rc_wait
  if [[ "$rs" != preview* ]]; then RC_SKIPPED+=("$1|no route: $rs"); else
    g=$(sed -n 's/.* gaps=\([0-9]*\).*/\1/p' <<< "$rs"); B route accept >/dev/null; sleep 2
    rc_eval "$n0" "${g:-0}"
    if [ "$RC_INC" -gt 0 ]; then RC_SKIPPED+=("$1|layout incomplete ($RC_TXT)"); elif [ $RC_BAD = 1 ]; then RC_FAILS+=("$1|$RC_TXT (route: $(sed -n 's/.* pts=//p' <<< "$rs"))"); fi
    B route undo >/dev/null; sleep 1; B clearlines >/dev/null; sleep 1   # (clearlines too: a route left planned would sit in the later steps' test spots)
  fi
  B route cancel >/dev/null; B route off >/dev/null
}
# rc_cases <pack>: every case on that pack; RC_FAILS (name|numbers), RC_RAN, RC_SKIP (why none ran).
rc_cases() {
  RC_FAILS=(); RC_SKIPPED=(); RC_RAN=0; RC_SKIP=""
  rc_use "$1" || { RC_SKIP="no road family"; return; }
  rc_spot || { RC_SKIP="no open ground near the player"; return; }
  # Every road family the pack has (Sword and Kingdom: a road per lane count), each with the cases; the name carries the family when there are several.
  # (The family the tool was on is put back afterwards: LineView keeps it, and every later step draws with it. RC_ONLY limits the cases to one family.)
  local fams fam n=0 nf fam0; fams=$(B family list); fam0=$(sed -n 's/.*(current \(.*\))$/\1/p' <<< "$fams"); fams=$(sed 's/ (current.*//' <<< "$fams"); nf=$(grep -o '|' <<< "$fams" | wc -l); nf=$((nf + 1))
  IFS='|' read -r -a RC_FAMS <<< "$fams"
  for fam in "${RC_FAMS[@]}"; do
    fam=${fam# }; fam=${fam% }; [ -n "${RC_ONLY:-}" ] && [ "$fam" != "$RC_ONLY" ] && continue
    [ "$nf" -gt 1 ] && B family "$fam" >/dev/null && RC_TAG=" [${fam#road:}]" || RC_TAG=""
    # Zigzags (two corners of opposite turn) in the four orientations, then an L each way, then the diagonal route.
    rc_draw "$1" "zigzag E-S-E$RC_TAG" "-20,-8 0,-8 0,8 20,8"
    rc_draw "$1" "zigzag E-N-E$RC_TAG" "-20,8 0,8 0,-8 20,-8"
    rc_draw "$1" "zigzag S-E-S$RC_TAG" "-8,-20 -8,0 8,0 8,20"
    rc_draw "$1" "zigzag S-W-S$RC_TAG" "8,-20 8,0 -8,0 -8,20"
    rc_draw "$1" "L east-south$RC_TAG" "-16,-10 6,-10 6,12"
    rc_draw "$1" "L east-north$RC_TAG" "-16,10 6,10 6,-12"
    rc_auto "diagonal route$RC_TAG"
  done
  RC_TAG=""
  [ -n "$fam0" ] && B family "$fam0" >/dev/null
}
# rc_editor <pack>: the joint editor's auto piece + turn of both corners and the T against a drawn chain's (Colonial's corner: the
# editor skipped the planner's road corner pick and called a corner with a closed side toward its road "Fits").
rc_editor() {
  local k pts ans n0 i live ed bad="" ok="" other=""
  rc_use "$1" && rc_spot || { echo "SKIP  $1: joint editor vs planner: no road set or open ground"; skips=$((skips + 1)); return; }
  for k in 0 1 2; do
    n0=$(rc_lines)
    case $k in 0) pts="-20,0 0,0 0,-16";; 1) pts="-20,0 0,0 0,16";; 2) pts="-20,0 0,0 20,0";; esac
    ans=""; for p in $pts; do ans+=" $((cx + ${p%,*})),$((cz + ${p#*,}))"; done
    B drawline "road$ans" >/dev/null
    [ $k = 2 ] && B drawline "road $cx,$cz $cx,$((cz + 16))" >/dev/null
    sleep 1.5; live=""
    for i in $(seq "$n0" $(($(rc_lines) - 1))); do live+=$(B pieces "$i")$'\n'; done
    B clearlines >/dev/null; sleep 1
    ans=$(B open joint); for i in 1 2 3 4 5 6; do [[ "$ans" == ok* ]] && break; sleep 2; ans=$(B open joint); done
    [[ "$ans" == ok* ]] || { bad+=" editor:$ans"; break; }
    sleep 1; ed=loading; for i in $(seq 20); do ed=$(B jointturn $k); [ "$ed" = loading ] || break; sleep 0.5; done
    B close >/dev/null; sleep 1; B modal discard >/dev/null
    [ "$ed" = "no such case" ] && continue
    # The same piece, the same rotation (columns: path x y z rotation box).
    if awk -v e="$ed" 'BEGIN { split(e, t, " ") } $1 == t[1] { f = 1; if ($5 == t[2]) m = 1 } END { exit !(f && m) }' <<< "$live"; then ok+=" $k:$ed"
    elif [ -z "${live//[$'\n ']/}" ]; then bad+=" case$k nothing drawn"
    elif ! grep -qF "${ed% *} " <<< "$live"; then other+=" $k:other-piece"
    else bad+=" case$k editor=$ed planner=$(awk -v e="${ed% *}" '$1 == e { printf "%s ", $5 }' <<< "$live")"; fi
  done
  [ -z "$bad" ] && [ -z "$ok" ] && bad="nothing compared:$other"
  [ -z "$bad" ] && step "$1: Fix joints shows the planner's joint turn ($ok$other )" ok || step "$1: Fix joints shows the planner's joint turn" fail "$bad"
}
# rc_known <pack> <case>: 0 when that default-set failure is on the known list.
rc_known() { local k; for k in "${RC_KNOWN[@]}"; do [ "$k" = "$1|$2" -o "$k" = "$1|*" ] && return 0; done; return 1; }

# rc_defaults / rc_tuned: Colonial's saved piece-set file removed / the fixture put in, the sets read again.
# (the first call keeps Colonial's existing file aside: splaunch copies Ethan's tuned one into the test client and the later steps were written against it)
rc_defaults() {
  if [ -z "${RC_BAK:-}" ]; then RC_BAK=$(mktemp); [ -f "$RC_SETS/Colonial.txt" ] && cp "$RC_SETS/Colonial.txt" "$RC_BAK" || RC_BAK_NONE=1; fi
  rm -f "$RC_SETS/Colonial.txt"; B reloadsets >/dev/null; sleep 2
}
# rc_restore: the file kept by the first rc_defaults put back (or none, if there was none), the sets read again.
rc_restore() { if [ -n "${RC_BAK_NONE:-}" ]; then rm -f "$RC_SETS/Colonial.txt"; else cp "$RC_BAK" "$RC_SETS/Colonial.txt"; fi; B reloadsets >/dev/null; sleep 2; }
rc_tuned() { mkdir -p "$RC_SETS"; cp "$RC_DIR/fixtures/Colonial-tuned.txt" "$RC_SETS/Colonial.txt"; B reloadsets >/dev/null; sleep 2; }

# rc_end <pack> <label> <click x z> <expected x z> <start x z>: a route from the start to a click; its end cell (to= and the last point) must be the expected cell.
rc_end() {
  local want="$4,$5" got last half
  B route cancel >/dev/null; B route cancel >/dev/null; B route on >/dev/null
  B route "at $6 $7" >/dev/null; B route "at $2 $3" >/dev/null; rc_wait
  got=$(sed -n 's/.* to=\(-\?[0-9]*,-\?[0-9]*\).*/\1/p' <<< "$rs"); last=$(sed -n 's/.* pts=//p' <<< "$rs"); last=${last##* }
  [ -z "$last" ] && last=$(sed -n 's/.* pts=.* \(-\?[0-9]*,-\?[0-9]*\) *$/\1/p' <<< "$rs")
  if [[ "$rs" == failed*fail=no_route* ]]; then skips=$((skips + 1)); echo "SKIP  $1 route end: no route to the click ($rs)" | cut -c1-260
  else [[ "$rs" == preview* && "$got" = "$want" && "$last" = "$want" ]] && step "$1 route end: expected $want, got $got (last point $last)" ok \
    || step "$1 route end" fail "expected $want, got $got, last point ${last:-none}: $rs"; fi
  B route cancel >/dev/null; B route cancel >/dev/null; B route off >/dev/null
}
# rc_ends <pack>: ends clicked on a road's open end, on its body near the end, and inside a hut.
rc_ends() {
  local pack=$1 ex ez
  rc_use "$pack" || { step "route ends ($pack): no road family (skipped)" ok; return; }
  rc_spot || { skips=$((skips + 1)); echo "SKIP  route ends ($pack): no open ground near the player"; return; }
  B drawline "road $((cx - 10)),$cz $((cx + 10)),$cz" >/dev/null; sleep 1
  rc_end "$pack: open end of a road:" $((cx + 10)) $cz $((cx + 10)) $cz $((cx + 18)) $((cz + 14))
  rc_end "$pack: body of a road, 2 cells from its end:" $((cx + 8)) $cz $((cx + 10)) $cz $((cx + 18)) $((cz + 14))
  rc_end "$pack: the other open end of a road:" $((cx - 10)) $cz $((cx - 10)) $cz $((cx - 18)) $((cz - 14))
  B clearlines >/dev/null; sleep 1
  rc_hut_end "$pack"
}
# rc_hut_end <pack>: the nearest placed hut with a known door; a click in its middle must put the route's end on the cell in front of the door (half width + 1 off its front side).
rc_hut_end() {
  local pack=$1 best="" bd=999999 x0 z0 x1 z1 f door d sx sz stx stz half pos px pz
  pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p'); set -- $pos; px=$1; pz=$3
  while read -r x0 z0 x1 z1 f door; do
    [ "${f:--1}" -ge 0 ] 2>/dev/null || continue
    d=$(( ( (x0 + x1) / 2 - px ) ** 2 + ( (z0 + z1) / 2 - pz ) ** 2 ))
    [ $d -lt $bd ] && { bd=$d; best="$x0 $z0 $x1 $z1 $f $door"; }
  done <<< "$(B route huts)"
  [ -z "$best" ] && { skips=$((skips + 1)); echo "SKIP  route ends ($pack): inside a hut (no placed hut with a door)"; return; }
  set -- $best; x0=$1; z0=$2; x1=$3; z1=$4; f=$5; door=$6
  # The start 24 out in front of the door, 6 aside.
  case $f in
    0) stx=$((x1 + 24)); stz=$((door + 6)) ;; 1) stx=$((door + 6)); stz=$((z1 + 24)) ;;
    2) stx=$((x0 - 24)); stz=$((door + 6)) ;; *) stx=$((door + 6)); stz=$((z0 - 24)) ;;
  esac
  B camera "$(( (x0 + x1) / 2 )) $(( (z0 + z1) / 2 )) $((py + 60)) 0 80" >/dev/null; sleep 1
  # The road's half width is read off a first search (the pull-out keeps half + 1 clear of the front side).
  B route on >/dev/null; B route "at $stx $stz" >/dev/null; B route "at $(( (x0 + x1) / 2 )) $(( (z0 + z1) / 2 ))" >/dev/null; rc_wait
  half=$(B route half)
  if ! [[ "$half" =~ ^[0-9]+$ ]]; then skips=$((skips + 1)); echo "SKIP  route ends ($pack): inside a hut ($rs)"; B route cancel >/dev/null; B route cancel >/dev/null; B route off >/dev/null; return; fi
  case $f in
    0) sx=$((x1 + half + 1)); sz=$door ;; 1) sx=$door; sz=$((z1 + half + 1)) ;;
    2) sx=$((x0 - half - 1)); sz=$door ;; *) sx=$door; sz=$((z0 - half - 1)) ;;
  esac
  # A door front that is built over / planned over / outside the claims legitimately sends the end to the hut's side: only a free door front is asserted.
  local fo; fo=$(B openarea "$((sx - half)) $((sz - half)) $((sx + half)) $((sz + half))")
  if [ "$fo" != open ]; then skips=$((skips + 1)); echo "SKIP  $pack: inside the hut $x0,$z0..$x1,$z1: the door front $sx,$sz is not free ($fo)"; return; fi
  rc_end "$pack: inside the hut $x0,$z0..$x1,$z1 (door $door, front $f, half $half), the door cell:" $(( (x0 + x1) / 2 )) $(( (z0 + z1) / 2 )) $sx $sz $stx $stz
}

# rc_main: the sections above, in order; ends with the original Colonial piece-set file put back.
rc_main() {
  local pack c name k nfail l0; l0=$(rc_lines)
  echo "== Route chain check (default sets, every pack)"
  rc_defaults
  for pack in "${RC_PACKS[@]}"; do
    rc_cases "$pack"
    if [ -n "$RC_SKIP" ]; then skips=$((skips + 1)); echo "SKIP  route chain $pack: $RC_SKIP"; continue; fi
    nfail=0
    for c in "${RC_SKIPPED[@]}"; do skips=$((skips + 1)); echo "SKIP  $pack route chain, ${c%%|*}: ${c#*|}" | cut -c1-260; done
    for c in "${RC_FAILS[@]}"; do
      name=${c%%|*}
      if rc_known "$pack" "$name"; then echo "KNOWN $pack route chain, $name -- ${c#*|}"
      else step "$pack route chain, $name: on the line, corners met, uncovered = reported" fail "${c#*|}"; fi
      nfail=$((nfail + 1))
    done
    [ $nfail = 0 ] && step "$pack route chain: $((RC_RAN - ${#RC_SKIPPED[@]})) of $RC_RAN cases (4 zigzags, 2 L's, a diagonal route) on the line, corners met, uncovered = reported" ok
  done
  B clearlines >/dev/null
  echo "== Route chain check (Colonial with user piece-set tuning, with and without the corner move)"
  if rc_use Colonial; then
    # Control: the tuning's shifted arms put corners off their lines unless the planner moves the corner onto them (cornerMove). The bridge's
    # `nomove on` switches that move off, so the check can fail: default sets are clean either way, the tuning fixture is flagged without the move
    # (the rows are read and matter), and clean with it.
    # (only the family the fixture's rows belong to: another family's failures must not leak into the control)
    RC_ONLY="road:infrastructure/roads"
    B nomove off >/dev/null; rc_defaults; B nomove on >/dev/null
    rc_cases Colonial; d0=${#RC_FAILS[@]}; r0=$RC_RAN
    rc_tuned; rc_cases Colonial; t0=${#RC_FAILS[@]}; first=${RC_FAILS[0]%%|*}; firstn=${RC_FAILS[0]#*|}
    B nomove off >/dev/null
    rc_cases Colonial; t1=${#RC_FAILS[@]}; r1=$RC_RAN; t1first=${RC_FAILS[0]:-}
    RC_ONLY=""
    # (default sets, the corner move off: also checked on, so the control isn't relying on the move to be clean)
    B nomove off >/dev/null; rc_defaults; RC_ONLY="road:infrastructure/roads"; rc_cases Colonial; d1=${#RC_FAILS[@]}; RC_ONLY=""
    [ "$d0" = 0 ] && [ "$d1" = 0 ] && [ "$t0" -gt 0 ] && step "Colonial route chain: the tuning fixture is read and matters ($t0 of $r0 cases off the line without the corner move, default sets $d0: $first: ${firstn:0:120})" ok \
      || step "Colonial route chain: the tuning fixture is read and matters" fail "default sets without / with the move: $d0 / $d1 of $r0 flagged, tuned without the move: $t0 flagged ($RC_SKIP)"
    [ "$t1" = 0 ] && [ "$r1" -gt 0 ] && step "Colonial route chain: tuned sets stay on the line with the corner move ($r1 cases)" ok \
      || step "Colonial route chain: tuned sets stay on the line with the corner move" fail "$t1 of $r1 flagged: $t1first ($RC_SKIP)"
    # The Fix joints count of the road family now drawn (info).
    echo "NOTE  Colonial tuned: joints $(B inv "count|$(B rolepanel off | sed -n 's/.*family=\([^ ]*\).*/\1/p')|1" 2>/dev/null | head -c 80)"
    B clearlines >/dev/null
  else step "Colonial route chain with tuning: no road family (skipped)" ok; fi
  B nomove off >/dev/null
  rc_defaults
  echo "== Fix joints shows what the planner builds (default sets: joint piece and turn)"
  for pack in "${RC_PACKS[@]}"; do rc_editor "$pack"; done
  echo "== Route ends (open end, road body, hut door)"
  for pack in "${RC_PACKS[@]}"; do rc_ends "$pack"; done
  rc_restore
  B route off >/dev/null; B tool off >/dev/null
  echo "NOTE  plan lines before / after the route checks: $l0 -> $(rc_lines)"
}

if [ -n "${RC_STANDALONE:-}" ]; then
  rc_main
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
