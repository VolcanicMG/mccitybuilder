#!/bin/bash
# Route (the road tool's auto-route) smoke steps, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_route.sh            (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# Steps: a route between two points (preview, Try another differs, Cancel leaves the plan, Accept adds its segments,
# Undo removes them), then around a planned wall. Screenshots route-preview / -accepted / -detour (bridge screenshots dir).
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  ROUTE_STANDALONE=1
fi
# The route-chain check (rc_chain, tools/smoke_routecheck.sh), when smoke.sh didn't source it already.
declare -f rc_chain >/dev/null || . "$(dirname "${BASH_SOURCE[0]}")/smoke_routecheck.sh"

# route_wait: the route's state once the search settled (preview / failed), up to 30 s; in $rs.
route_wait() { for _ in $(seq 60); do rs=$(B route); [[ "$rs" == preview* || "$rs" == failed* ]] && return; sleep 0.5; done; }
# route_pts: the shown route's points ("x,z x,z ...").
route_pts() { sed -n 's/.* pts=//p' <<< "$rs"; }
route_count() { local l; l=$(B route lines); [ -z "$l" ] && echo 0 || wc -w <<< "$l"; }

# route_hut: a route from the front step of the nearest placed hut with a known door (route huts) to open ground 24 blocks out.
route_hut() {
  local best="" bd=999999 x0 z0 x1 z1 f door d sx sz ex ez pts first fx fz inside=0 c
  while read -r x0 z0 x1 z1 f door; do
    [ "${f:--1}" -ge 0 ] 2>/dev/null || continue
    d=$(( ( (x0 + x1) / 2 - px ) ** 2 + ( (z0 + z1) / 2 - pz ) ** 2 ))
    [ $d -lt $bd ] && { bd=$d; best="$x0 $z0 $x1 $z1 $f $door"; }
  done <<< "$(B route huts)"
  if [ -z "$best" ]; then step "route: from a hut's door (no placed hut with a door: skipped)" ok; return; fi
  set -- $best; x0=$1; z0=$2; x1=$3; z1=$4; f=$5; door=$6
  # The step: one cell off the front side at the door; the end 24 out, 6 aside.
  case $f in
    0) sx=$((x1 + 1)); sz=$door; ex=$((x1 + 24)); ez=$((door + 6)) ;;
    1) sx=$door; sz=$((z1 + 1)); ex=$((door + 6)); ez=$((z1 + 24)) ;;
    2) sx=$((x0 - 1)); sz=$door; ex=$((x0 - 24)); ez=$((door + 6)) ;;
    *) sx=$door; sz=$((z0 - 1)); ex=$((door + 6)); ez=$((z0 - 24)) ;;
  esac
  B camera "$sx $sz $((py + 50)) 0 80" >/dev/null; sleep 1
  B route cancel >/dev/null; B route cancel >/dev/null
  B route "at $sx $sz" >/dev/null; B route "at $ex $ez" >/dev/null; route_wait; sleep 2
  B screenshot route-hut-door >/dev/null
  pts=$(route_pts); first=${pts%% *}; fx=${first%,*}; fz=${first#*,}
  # Every centreline cell along the route, none inside the footprint.
  set -- $pts; local prev=""
  for c in "$@"; do
    if [ -n "$prev" ]; then
      local ax=${prev%,*} az=${prev#*,} bx=${c%,*} bz=${c#*,} x z
      for x in $(seq $((ax < bx ? ax : bx)) $((ax < bx ? bx : ax))); do for z in $(seq $((az < bz ? az : bz)) $((az < bz ? bz : az))); do
        [ $x -ge $x0 ] && [ $x -le $x1 ] && [ $z -ge $z0 ] && [ $z -le $z1 ] && inside=1
      done; done
    fi
    prev=$c
  done
  # In front of the entrance: past the front side (within the road's width and a free end's trim), near the door's line.
  local front=0
  if [[ "$fx" =~ ^-?[0-9]+$ && "$fz" =~ ^-?[0-9]+$ ]]; then
    case $f in
      0) [ $fx -gt $x1 ] && [ $fx -le $((x1 + 12)) ] && [ $((fz - door)) -ge -4 ] && [ $((fz - door)) -le 4 ] && front=1 ;;
      1) [ $fz -gt $z1 ] && [ $fz -le $((z1 + 12)) ] && [ $((fx - door)) -ge -4 ] && [ $((fx - door)) -le 4 ] && front=1 ;;
      2) [ $fx -lt $x0 ] && [ $fx -ge $((x0 - 12)) ] && [ $((fz - door)) -ge -4 ] && [ $((fz - door)) -le 4 ] && front=1 ;;
      *) [ $fz -lt $z0 ] && [ $fz -ge $((z0 - 12)) ] && [ $((fx - door)) -ge -4 ] && [ $((fx - door)) -le 4 ] && front=1 ;;
    esac
  fi
  [[ "$rs" == preview* ]] && [ $front = 1 ] && [ $inside = 0 ] && step "route: from a hut's front step, starts at its door ($best: $first)" ok \
    || step "route: from a hut's front step" fail "hut $best, step $sx,$sz: $rs (front=$front inside=$inside)"
  # The road reaches the door: its first point is the door cell the start was moved to (not trimmed away), no gap, and
  # once accepted a planned road piece covers it (or the cell next to it).
  local dc; dc=$(sed -n 's/.* from=\(-\?[0-9]*,-\?[0-9]*\).*/\1/p' <<< "$rs")
  if [[ "$rs" == preview* ]]; then
    local rg rl0; rg=$(sed -n 's/.* gaps=\([0-9]*\).*/\1/p' <<< "$rs"); rl0=$(rc_lines)
    B route accept >/dev/null; sleep 2
    rc_chain "route: from a hut's door, laid pieces on the line, corners met, uncovered = reported" "$rl0" "${rg:-0}"
    local cov; cov=$(B route "covered ${dc%,*} ${dc#*,}")
    [ "$first" = "$dc" ] && [[ "$rs" == *gaps=0* ]] && [ "$cov" = true ] && step "route: the road reaches the door cell ($dc), planned over it" ok \
      || step "route: the road reaches the door cell" fail "door $dc, first $first, covered=$cov: $rs"
    B route undo >/dev/null; sleep 1
  fi
  B route cancel >/dev/null; B route cancel >/dev/null
  route_hut_street "$x0" "$z0" "$x1" "$z1" "$f" "$door" "$sx" "$sz"
}

# route_hut_street <hut box, front, door, step>: a street laid in the open 14..28 out in front of the hut, 16 aside, then a
# route from the hut's front step to its near end: found, and no longer than twice the straight-line distance (it used
# to loop round the hut).
route_hut_street() {
  local x0=$1 z0=$2 x1=$3 z1=$4 f=$5 door=$6 sx=$7 sz=$8 ox oz ax=0 az=0 bx bz near len ans
  case $f in 0) ox=1; oz=0; az=1; bx=$x1; bz=$door ;; 1) ox=0; oz=1; ax=1; bx=$door; bz=$z1 ;;
    2) ox=-1; oz=0; az=1; bx=$x0; bz=$door ;; *) ox=0; oz=-1; ax=1; bx=$door; bz=$z0 ;; esac
  # A street 14..28 out, 16 to either side (room for an L of whole pieces); the first side whose ground is open.
  local s1x s1z s2x s2z lx lz hx hz side found=0
  for side in 16 -16; do
    s1x=$((bx + 14 * ox + side * ax)); s1z=$((bz + 14 * oz + side * az)); s2x=$((bx + 28 * ox + side * ax)); s2z=$((bz + 28 * oz + side * az))
    lx=$(( (sx < s2x ? sx : s2x) - 3 )); lz=$(( (sz < s2z ? sz : s2z) - 3 )); hx=$(( (sx > s2x ? sx : s2x) + 3 )); hz=$(( (sz > s2z ? sz : s2z) + 3 ))
    case $f in 0) lx=$((x1 + 2)) ;; 1) lz=$((z1 + 2)) ;; 2) hx=$((x0 - 2)) ;; *) hz=$((z0 - 2)) ;; esac
    [ "$(B openarea "$lx $lz $hx $hz")" = open ] && { found=1; break; }
  done
  if [ $found = 0 ]; then skips=$((skips + 1)); echo "SKIP  route: hut step to a nearby street (no open ground in front of the hut)"; return; fi
  B route cancel >/dev/null; B route cancel >/dev/null
  B route "at $s1x $s1z" >/dev/null; B route "at $s2x $s2z" >/dev/null; route_wait
  [[ "$rs" == preview* ]] || { step "route: hut step to a nearby street" fail "street $s1x,$s1z>$s2x,$s2z: $rs"; return; }
  local spts; spts=$(route_pts); near=${spts%% *}
  B route accept >/dev/null; sleep 2
  B route "at $sx $sz" >/dev/null; B route "at ${near%,*} ${near#*,}" >/dev/null; route_wait; sleep 1
  B screenshot route-hut-street >/dev/null
  len=$(sed -n 's/.* len=\([0-9]*\).*/\1/p' <<< "$rs")
  ans=$(awk -v a="$sx" -v b="$sz" -v c="${near%,*}" -v d="${near#*,}" -v l="${len:-999999}" 'BEGIN { s = sqrt((a - c) ^ 2 + (b - d) ^ 2); print (l <= 2 * s ? "ok" : "long") " " int(s) }')
  # Steep ground (a step over 1 block) along either L between them is gone round on purpose: then only "found" is asserted.
  local steep=0 ex=${near%,*} ez=${near#*,} c prev k
  for k in x z; do
    prev=""
    for c in $(if [ $k = x ]; then seq $((sx < ex ? sx : ex)) $((sx < ex ? ex : sx)) | sed "s/$/ $sz/"; seq $((sz < ez ? sz : ez)) $((sz < ez ? ez : sz)) | sed "s/^/$ex /";
               else seq $((sz < ez ? sz : ez)) $((sz < ez ? ez : sz)) | sed "s/^/$sx /"; seq $((sx < ex ? sx : ex)) $((sx < ex ? ex : sx)) | sed "s/$/ $ez/"; fi | tr ' ' ','); do
      local gy; gy=$(B ground "${c%,*} ${c#*,}"); [[ "$gy" =~ ^-?[0-9]+$ ]] || continue
      [ -n "$prev" ] && [ $(( gy > prev ? gy - prev : prev - gy )) -gt 1 ] && steep=1
      prev=$gy
    done
  done
  if [[ "$rs" == preview* ]] && [ $steep = 1 ] && [[ "$ans" != ok* ]]; then
    echo "NOTE  route: hut step to a nearby street: steep ground between, $len blocks for straight ${ans#* } (not asserted)"
    step "route: hut step to a nearby street (found; steep ground, length not asserted)" ok
  else
    [[ "$rs" == preview* && "$ans" == ok* ]] && step "route: hut step to a nearby street ($sx,$sz -> $near: $len blocks, straight ${ans#* })" ok \
      || step "route: hut step to a nearby street" fail "$sx,$sz -> $near (street $spts), straight ${ans#* }, steep=$steep: $rs"
  fi
  # The other way round: the street's end first, then a click in the hut's middle (within the street end's snap reach
  # once it was beside it): the end moves out of the hut, it isn't taken as the street end again and ignored.
  B route cancel >/dev/null; B route cancel >/dev/null
  B route "at ${near%,*} ${near#*,}" >/dev/null; ans=$(B route "at $(( (x0 + x1) / 2 )) $(( (z0 + z1) / 2 ))")
  local tc; tc=$(sed -n 's/.* to=\(-\?[0-9]*\),\(-\?[0-9]*\).*/\1 \2/p' <<< "$ans")
  local tin=1; if [ -n "$tc" ]; then set -- $tc; { [ $1 -lt $x0 ] || [ $1 -gt $x1 ] || [ $2 -lt $z0 ] || [ $2 -gt $z1 ]; } && tin=0; fi
  [[ "$ans" != ignored* ]] && [ -n "$tc" ] && [ $tin = 0 ] && step "route: an end clicked inside a hut moves out of it ($tc)" ok \
    || step "route: an end clicked inside a hut moves out of it" fail "$ans"
  # A road end inside a box (a plan entry over the street's end, as a single piece or a hut's yard would be): a click
  # there still snaps to the road end, not out to the box's side.
  B route cancel >/dev/null; B route cancel >/dev/null
  B planentry "- Colonial smoke/marker.blueprint 0 ${near%,*} $(B ground "${near%,*} ${near#*,}") ${near#*,}" >/dev/null; sleep 1
  ans=$(B route "at ${near%,*} ${near#*,}")
  [[ "$ans" == *"from=$near"* ]] && step "route: a road end inside a box is still snapped to ($near)" ok \
    || step "route: a road end inside a box is still snapped to" fail "end $near: $ans"
  B planentry pop >/dev/null; sleep 1
  B route cancel >/dev/null; B route cancel >/dev/null
  B route undo >/dev/null; sleep 1
}

# route_border: start inside the claims, end just past the border (east of the test spot): refused, the message names the border.
route_border() {
  local x=$px e="" ans
  for _ in $(seq 40); do x=$((x + 8)); [ "$(B route "claimed $x $pz")" = false ] && { e=$x; break; }; done
  if [ -z "$e" ]; then step "route: an end past the border (none within 320 blocks: skipped)" ok; return; fi
  # The border itself (a chunk edge, so the 16 cells before it are claimed).
  while [ "$(B route "claimed $((e - 1)) $pz")" = false ]; do e=$((e - 1)); done
  B route cancel >/dev/null; B route cancel >/dev/null
  B route "at $((e - 10)) $pz" >/dev/null; B route "at $((e + 4)) $pz" >/dev/null; route_wait
  [[ "$rs" == failed* && "$rs" == *msg=End_is_outside_the_colony_border* ]] && step "route: an end past the border is refused, saying so" ok \
    || step "route: an end past the border is refused" fail "$rs"
  B route cancel >/dev/null; B route cancel >/dev/null
}

echo "== Route (road tool)"
B pack "Minecolonies Original" >/dev/null; sleep 2
B tool off >/dev/null; B tool road >/dev/null; sleep 1
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ] || [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "route (no road set or player: skipped)" ok
else
  set -- $pos; px=$1; py=$2; pz=$3
  B camera "$px $pz $((py + 60)) 0 80" >/dev/null; sleep 1
  # Open ground: the first spot around the player where a trial route across the test box is found (the colony's own plan, buildings and
  # claims block routes in places), then every step below runs there.
  p0x=$px; p0z=$pz; tries=0; spot=none
  for off in "0 0" "30 20" "-30 20" "30 -30" "-40 -10" "50 40" "-50 -40" "60 0" "0 60" "-60 0" "0 -60"; do
    set -- $off; cx=$((p0x + $1)); cz=$((p0z + $2))
    # Clear of buildings, entries and planned pieces (the route's box and the wall south-east of it), inside the claims.
    [ "$(B openarea "$((cx - 22)) $((cz - 18)) $((cx + 22)) $((cz + 18))")" = open ] || continue
    B camera "$cx $cz $((py + 60)) 0 80" >/dev/null; sleep 1
    B route on >/dev/null; B route "at $((cx - 18)) $((cz - 14))" >/dev/null; B route "at $((cx + 18)) $((cz + 14))" >/dev/null; route_wait
    ok_spot=0; [[ "$rs" == preview*gaps=0* ]] && ok_spot=1
    B route cancel >/dev/null; B route off >/dev/null; sleep 0.5
    tries=$((tries + 1))
    if [ $ok_spot = 1 ]; then px=$cx; pz=$cz; spot="$off"; break; fi
  done
  # Visible, so a router that fails in most places doesn't hide behind the search.
  echo "NOTE  route: test spot offset ($spot) after $tries tries"
  if [ "$spot" = none ]; then skips=$((skips + 1)); echo "SKIP  route: no open spot near the player (the world's buildings)"; ROUTE_SKIP=1; fi
  ROUTE_SKIP=${ROUTE_SKIP:-}
  if [ -z "$ROUTE_SKIP" ]; then
  B tool off >/dev/null; B tool road >/dev/null; sleep 1
  B camera "$px $pz $((py + 60)) 0 80" >/dev/null; sleep 1
  before=$(route_count)
  ans=$(B route on)
  [ "$ans" = start ] && step "route: Route on waits for a start ($ans)" ok || step "route: Route on" fail "$ans"
  ax=$((px - 18)); az=$((pz - 14)); bx=$((px + 18)); bz=$((pz + 14))
  B route "at $ax $az" >/dev/null; ans=$(B route "at $bx $bz")
  [[ "$ans" == sampling* || "$ans" == routing* || "$ans" == preview* || "$ans" == failed* ]] && step "route: two clicks start the search ($ans)" ok || step "route: two clicks start the search" fail "$ans"
  route_wait; sleep 2
  B screenshot route-preview >/dev/null
  p1=$(route_pts)
  if [[ "$rs" == preview*gaps=0* ]] && [ -n "$p1" ]; then step "route: a route is shown, no uncovered cells ($rs)" ok
  else step "route: a route is shown" fail "$rs"; fi
  # Try another: the same ends, a different way (or "no other").
  B route another >/dev/null; route_wait; p2=$(route_pts)
  if [[ "$rs" == preview* ]] && [ -n "$p2" ] && [ "$p2" != "$p1" ]; then step "route: Try another gives a different path ($p2)" ok
  else step "route: Try another gives a different path" fail "$p1 -> $rs"; fi
  # Cancel: the plan is as it was.
  B route cancel >/dev/null; sleep 1
  [ "$(route_count)" = "$before" ] && [ "$(B route)" = start ] && step "route: Cancel leaves the plan unchanged ($before roads)" ok || step "route: Cancel leaves the plan unchanged" fail "$(route_count) roads, $(B route)"
  # Accept: its segments are planned roads, one per leg, joined end to end.
  B route "at $ax $az" >/dev/null; B route "at $bx $bz" >/dev/null; route_wait; pa=$(route_pts)
  legs=$(( $(wc -w <<< "$pa") - 1 ))
  rg=$(sed -n 's/.* gaps=\([0-9]*\).*/\1/p' <<< "$rs"); rl0=$(rc_lines)
  ans=$(B route accept); sleep 2
  rc_chain "route: accepted route, laid pieces on the line, corners met, uncovered = reported" "$rl0" "${rg:-0}"
  after=$(route_count); lines=$(B route lines)
  ok=1; set -- $pa
  while [ $# -ge 2 ]; do grep -q -- "$1>$2" <<< "$lines" || ok=0; shift; done
  [ "$after" -ge $((before + legs)) ] && [ $ok = 1 ] && step "route: Accept adds its $legs segment(s) ($before -> $after roads)" ok || step "route: Accept adds its segments" fail "$ans; $pa; $lines"
  B screenshot route-accepted >/dev/null
  # Undo: one step takes the whole route back.
  B route undo >/dev/null; sleep 1
  [ "$(route_count)" = "$before" ] && step "route: one Undo removes the route" ok || step "route: one Undo removes the route" fail "$(route_count) roads, wanted $before"
  # Flat chain height: the accepted roads stand where the preview showed them (one shared level, not a stale one).
  B route height 2 >/dev/null
  B route "at $ax $az" >/dev/null; B route "at $bx $bz" >/dev/null; route_wait; sleep 2
  pys=$(B route ys); rg=$(sed -n 's/.* gaps=\([0-9]*\).*/\1/p' <<< "$rs"); rl0=$(rc_lines)
  B route accept >/dev/null; sleep 2; ays=$(B route planys)
  rc_chain "route: Flat chain route, laid pieces on the line, corners met, uncovered = reported" "$rl0" "${rg:-0}"
  [ -n "$pys" ] && [ "$pys" = "$ays" ] && step "route: Flat chain levels as previewed ($(wc -w <<< "$ays") pieces)" ok || step "route: Flat chain levels as previewed" fail "preview $pys / accepted $ays"
  B route undo >/dev/null; B route height 0 >/dev/null; sleep 1
  # From a placed hut's front step: the start moves in front of its door, and no road cell lies in its footprint.
  route_hut
  # Past the colony border: refused, and the message says the end is outside it.
  route_border
  # Around an obstacle: a planned wall across the straight way between two points; the route goes round it.
  B route off >/dev/null
  B tool off >/dev/null; B tool wall >/dev/null; sleep 1
  if [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "route around a wall (no wall set: skipped)" ok
  else
    walls0=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
    B camera "$px $pz $((py + 60)) 0 80" >/dev/null; sleep 1
    # A wall north-south, 20 long, in open ground south-east of the player (clear of the colony's buildings there).
    wx=$((px + 2))
    for pt in "$wx $((pz - 9))" "$wx $((pz + 9))"; do
      set -- $pt; s=$(B project "$1.5 $py $2.5"); g=$(B pick "$s" | awk -F', ' '{print $2}')
      s=$(B project "$1.5 $((g + 1)) $2.5"); B mouse "move $s" >/dev/null; sleep 0.4; B mouse "click $s" >/dev/null; sleep 0.6
    done
    B key escape >/dev/null; sleep 2
    # The wall's pieces laid out (the route marks the wall from them; a slow layout used to leave it unmarked): up to 20 s.
    for _ in $(seq 20); do [[ "$(B lineturns)" == *dir=* ]] && break; sleep 1; done
    walls1=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
    # Where the wall actually landed (the clicks can snap it several blocks off), so the route is asked across its middle.
    wl=$(B route walls | head -c 200); wseg=${wl%% *}; wa=${wseg%>*}; wb=${wseg#*>}
    wx0=${wa%,*}; wz0=${wa#*,}; wx1=${wb%,*}; wz1=${wb#*,}
    wok=0; [[ "$wx0" =~ ^-?[0-9]+$ && "$wz0" =~ ^-?[0-9]+$ && "$wx1" =~ ^-?[0-9]+$ && "$wz1" =~ ^-?[0-9]+$ ]] && wok=1
    if [ $wok = 1 ]; then rx=$(( (wx0 + wx1) / 2 )); rz=$(( (wz0 + wz1) / 2 )); else rx=$wx; rz=$((pz - 12)); fi
    B tool off >/dev/null; B tool road >/dev/null; sleep 1; B route on >/dev/null
    B route "at $((rx - 12)) $rz" >/dev/null; B route "at $((rx + 12)) $rz" >/dev/null; route_wait; pd=$(route_pts)
    sleep 2; B screenshot route-detour >/dev/null
    n=$(wc -w <<< "$pd")
    # The detour never crosses the wall (with the walls' width as margin): no horizontal leg through its x span inside its z span (and vice versa).
    cross=0
    if [ $wok = 1 ]; then
      xlo=$((wx0 < wx1 ? wx0 : wx1)); xhi=$((wx0 < wx1 ? wx1 : wx0)); zlo=$((wz0 < wz1 ? wz0 : wz1)); zhi=$((wz0 < wz1 ? wz1 : wz0))
      set -- $pd; prev=""
      for p in "$@"; do
        if [ -n "$prev" ]; then
          x0=${prev%,*}; z0=${prev#*,}; x1=${p%,*}; z1=${p#*,}
          # a horizontal leg (same z) spanning the wall's x range inside its z range; a vertical leg (same x) the other way round
          if [ "$z0" = "$z1" ] && [ $(( (x0 - xlo) * (x1 - xhi) )) -le 0 ] && [ "$z0" -ge $((zlo - 4)) ] && [ "$z0" -le $((zhi + 4)) ]; then cross=1; fi
          if [ "$x0" = "$x1" ] && [ $(( (z0 - zlo) * (z1 - zhi) )) -le 0 ] && [ "$x0" -ge $((xlo - 4)) ] && [ "$x0" -le $((xhi + 4)) ]; then cross=1; fi
        fi
        prev=$p
      done
    else cross=9; fi
    [ "${walls1:-0}" -gt "${walls0:-0}" ] && [[ "$rs" == preview* ]] && [ "$n" -ge 3 ] && [ $cross = 0 ] && step "route: around a planned wall ($pd)" ok || step "route: around a planned wall" fail "walls $walls0 -> $walls1 ($wl, crossing=$cross); $rs"
    B route cancel >/dev/null
    B route off >/dev/null; B tool off >/dev/null; B tool wall >/dev/null; B clearlines >/dev/null; sleep 1
  fi
  fi
  B route off >/dev/null; B tool off >/dev/null
fi

if [ -n "${ROUTE_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  if [ "$fails" -gt 0 ]; then printf 'FAILED: %s\n' "${failed[@]}"; exit 1; fi
fi
