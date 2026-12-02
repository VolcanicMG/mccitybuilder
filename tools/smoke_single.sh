#!/bin/bash
# Single piece placement, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_single.sh          (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# On a flat pad inside the colony (an open spot found with /openarea, then fill commands): the picker lists the set's pieces, a picked straight's ghost plans a
# single per click, the next one snaps flush to it, Undo removes one, the plan reload keeps them; in Edit it is selected,
# moved (arrows, drag), turned, raised, deleted, each undone, onto a road it shows red; a hand step works in Edit; the
# Pieces panel's Straight picker sets the part; Build (Instant) builds them.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  SINGLE_STANDALONE=1
fi

si_count() { B plan "" | sed -n 's/.*singles=\([0-9]*\).*/\1/p'; }
# si_hover <x> <z>: the mouse on that cell's ground in the current camera.
si_hover() { local s; s=$(B project "$1.5 $(B ground "$1 $2").02 $2.5"); B mouse "move $s" >/dev/null; sleep 0.8; echo "$s"; }
si_anchor() { B single info | sed -n 's/.* anchor=\([^ ]*\) .*/\1/p' | head -1; }
# si_planned: the first planned single's "x,y,z rot=N[ sel][ bad]".
si_planned() { B single info | sed -n '2p' | cut -d' ' -f2-; }
declare -f aclick >/dev/null || aclick() { local c; c=$(B anchor "$1"); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }

echo "== Single piece"
B planentry clear >/dev/null; B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; B cmd "time set day" >/dev/null
# A 41 x 26 pad inside the claims, clear of buildings, plan entries and planned / built pieces (earlier steps' roads,
# the world's own builds): the old fixed spot first, then a grid around the player. SX / SZ: its north-west corner.
SX=""; SZ=""
echo "NOTE  single: the old fixed pad -3500,-4610: $(B openarea "-3500 -4610 -3460 -4585")"
ppos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \3/p')
set -- ${ppos:-0 0}; sppx=$1; sppz=$2
cands="-3500 -4610"
for dz in 40 -70 80 -110 0 120 -150; do for dx in -20 -70 30 -120 80; do cands="$cands|$((sppx + dx)) $((sppz + dz))"; done; done
IFS='|' read -ra clist <<< "$cands"
for cand in "${clist[@]}"; do
  set -- $cand
  [ "$(B openarea "$1 $2 $(($1 + 40)) $(($2 + 25))")" = open ] && { SX=$1; SZ=$2; break; }
done
if [ -n "$SX" ]; then echo "NOTE  single: pad at $SX,$SZ"; fi
ans=$(B pack "Minecolonies Original")
if [ -z "$SX" ]; then skips=$((skips + 1)); echo "SKIP  single: no open 41 x 26 pad inside the claims near the player"
elif [[ "$ans" != "Minecolonies Original of "* ]]; then step "single: pack not in this instance (skipped)" ok
else
  # A flat pad (6-wide fills stay under the block limit).
  for ((z=SZ; z<=SZ+20; z+=6)); do
    B cmd "fill $SX 60 $z $((SX + 40)) 80 $((z + 5)) air" >/dev/null; B cmd "fill $SX 60 $z $((SX + 40)) 64 $((z + 5)) grass_block" >/dev/null
  done
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B single open >/dev/null; sleep 1
  list=$(B single list)
  path=$(sed -n 's/^straights=\([^,]*\),.*/\1/p' <<< "$list")
  [ -n "$path" ] && step "single: picker lists the set's straights ($path)" ok || step "single: picker lists pieces" fail "$list"
  B single "pick $path" >/dev/null
  # The picker closed (the piece stays picked): it opens over the screen centre where the pad is clicked.
  B single close >/dev/null
  B camera "$((SX + 20)) $((SZ + 10)) 110 180 89" >/dev/null; sleep 2
  n0=$(si_count)
  at=$(si_hover $((SX + 20)) $((SZ + 10))); sleep 1; a1=$(si_anchor)
  B mouse "click $at" >/dev/null; sleep 1
  [ "$(si_count)" = $((n0 + 1)) ] && step "single: a click plans one, the piece stays picked ($a1)" ok || step "single: a click plans one" fail "$(B single info)"
  [[ "$(B single info)" == picked=$path* ]] && step "single: still picked after the click" ok || step "single: still picked" fail "$(B single info)"
  # The next one beside it: within two blocks of a face it snaps flush.
  flush=
  for dx in 5 6 7 8 9 10 11 12 13 14; do
    at=$(si_hover $((SX + 20 + dx)) $((SZ + 10)))
    if [[ "$(B single info)" == *flush=true* && "$(si_anchor)" != "$a1" ]]; then flush=1; break; fi
  done
  [ -n "$flush" ] && step "single: the ghost snaps flush to the planned one ($(si_anchor))" ok || step "single: the ghost snaps flush" fail "$(B single info)"
  B mouse "click $at" >/dev/null; sleep 1
  [ "$(si_count)" = $((n0 + 2)) ] && step "single: a second one planned" ok || step "single: a second one planned" fail "$(B plan "")"
  B route undo >/dev/null; sleep 1
  [ "$(si_count)" = $((n0 + 1)) ] && step "single: Undo removes one" ok || step "single: Undo removes one" fail "$(B plan "")"
  B planreload "" >/dev/null; sleep 2
  [ "$(si_count)" = $((n0 + 1)) ] && step "single: saved (kept over a plan reload)" ok || step "single: saved" fail "$(B plan "")"
  B key escape >/dev/null; sleep 0.5
  [[ "$(B single info)" == picked=-* ]] && step "single: Esc puts the piece away" ok || step "single: Esc puts the piece away" fail "$(B single info)"
  # Edit: a click selects the planned single; arrows move it, R turns it, PgUp raises it, Del removes it; each one undo
  # step; a drag lifts it and plans it where it is let go; the move survives a reload; moved onto a road it shows red.
  B key x >/dev/null; sleep 0.5
  IFS=, read -r ax ay az <<< "$a1"
  at=$(si_hover $ax $az); B mouse "click $at" >/dev/null; sleep 0.5
  p0=$(si_planned)
  [[ "$p0" == *" sel"* ]] && step "single edit: a click in Edit selects it ($p0)" ok || step "single edit: a click in Edit selects it" fail "$(B single info)"
  B key right >/dev/null; sleep 0.5; p1=$(si_planned)
  B route undo >/dev/null; sleep 0.5; p2=$(si_planned)
  [[ "${p1%% *}" != "${p0%% *}" && "${p2%% *}" == "${p0%% *}" ]] && step "single edit: an arrow moves it, Undo puts it back (${p0%% *} -> ${p1%% *})" ok || step "single edit: arrow move + undo" fail "$p0 / $p1 / $p2"
  at=$(si_hover $ax $az); B mouse "click $at" >/dev/null; sleep 0.5
  B key r >/dev/null; sleep 0.5; p1=$(si_planned); B route undo >/dev/null; sleep 0.5; p2=$(si_planned)
  [[ "$p1" != "$p0" && "${p2% sel}" == "${p0% sel}" ]] && step "single edit: R turns it, Undo turns it back ($p1)" ok || step "single edit: R + undo" fail "$p0 / $p1 / $p2"
  at=$(si_hover $ax $az); B mouse "click $at" >/dev/null; sleep 0.5
  B key key.keyboard.page.up >/dev/null; sleep 0.5; p1=$(si_planned); B route undo >/dev/null; sleep 0.5; p2=$(si_planned)
  IFS=, read -r _ y1 _ <<< "${p1%% *}"
  [[ "$y1" == $((ay + 1)) && "${p2%% *}" == "${p0%% *}" ]] && step "single edit: PgUp raises it, Undo lowers it ($y1)" ok || step "single edit: PgUp + undo" fail "$p0 / $p1 / $p2"
  at=$(si_hover $ax $az); B mouse "click $at" >/dev/null; sleep 0.5
  n1=$(si_count); B key delete >/dev/null; sleep 0.5; n2=$(si_count); B route undo >/dev/null; sleep 0.5; n3=$(si_count)
  [[ "$n2" == $((n1 - 1)) && "$n3" == "$n1" ]] && step "single edit: Del removes it, Undo brings it back" ok || step "single edit: Del + undo" fail "$n1 / $n2 / $n3"
  # A drag: pressed on it, let go 8 cells along x.
  at=$(si_hover $ax $az); to=$(si_hover $((ax + 8)) $az)
  si_drag() { B mouse "press $at" >/dev/null; sleep 0.3; B mouse "drag $to" >/dev/null; sleep 1; B mouse "drag $to" >/dev/null; sleep 1; B mouse "release $to" >/dev/null; sleep 1; }
  si_drag
  p1=$(si_planned); IFS=, read -r x1 _ _ <<< "${p1%% *}"
  [[ -n "$x1" && "$x1" != "$ax" ]] && step "single edit: a drag moves it (${p0%% *} -> ${p1%% *})" ok || step "single edit: a drag moves it" fail "$p0 / $p1 / $(B single info)"
  B route undo >/dev/null; sleep 0.5
  [[ "$(si_planned)" == "${p0%% *}"* ]] && step "single edit: Undo puts the dragged one back" ok || step "single edit: undo the drag" fail "$p0 / $(si_planned)"
  # Mid-drag: Backspace (Undo) is ignored, so the release can't plan a second copy; the planner closing puts it back.
  n1=$(si_count)
  B mouse "press $at" >/dev/null; sleep 0.3; B mouse "drag $to" >/dev/null; sleep 1; B mouse "drag $to" >/dev/null; sleep 1
  B key backspace >/dev/null; sleep 0.5; B mouse "release $to" >/dev/null; sleep 1
  [ "$(si_count)" = "$n1" ] && step "single edit: Undo mid-drag makes no duplicate ($n1)" ok || step "single edit: Undo mid-drag makes no duplicate" fail "$n1 -> $(si_count)"
  B route undo >/dev/null; sleep 0.5
  at=$(si_hover $ax $az); to=$(si_hover $((ax + 8)) $az)
  B mouse "press $at" >/dev/null; sleep 0.3; B mouse "drag $to" >/dev/null; sleep 1; B mouse "drag $to" >/dev/null; sleep 1
  B planner off >/dev/null; sleep 1; B planner on >/dev/null; sleep 2; B mouse "release $to" >/dev/null; sleep 0.5
  [ "$(si_count)" = "$n1" ] && [[ "$(si_planned)" == "${p0%% *}"* ]] && step "single edit: closing the planner mid-drag keeps it where it was" ok || step "single edit: planner closed mid-drag" fail "$n1 -> $(si_count); $(si_planned)"
  B tool off >/dev/null; B tool road >/dev/null; sleep 1; B camera "$((SX + 20)) $((SZ + 10)) 110 180 89" >/dev/null; sleep 1; [ "$(B panelstate picks)" = true ] || { B key x >/dev/null; sleep 0.3; }
  # Dragged again, then the plan read back from its file (a reload also starts a fresh undo history).
  si_drag; p1=$(si_planned)
  B planreload "" >/dev/null; sleep 2
  [[ "$(si_planned)" == "${p1%% *}"* ]] && step "single edit: the moved one is saved (kept over a reload)" ok || step "single edit: moved one saved" fail "${p1} / $(si_planned)"
  IFS=, read -r ax ay az <<< "$(si_planned | cut -d' ' -f1)"; p0=$(si_planned)
  # Onto a road: a segment beside it, then the single moved over it with the arrows (whichever moves it toward the road).
  B key x >/dev/null; sleep 0.3
  B drawline "road $((ax - 12)),$((az + 6)) $((ax + 12)),$((az + 6))" >/dev/null; sleep 4
  B key x >/dev/null; sleep 0.3
  at=$(si_hover $ax $az); B mouse "click $at" >/dev/null; sleep 0.5
  dirk=down; B key $dirk >/dev/null; sleep 0.3; IFS=, read -r _ _ zz <<< "$(si_planned | cut -d' ' -f1)"
  if [ "$zz" -lt "$az" ]; then B route undo >/dev/null; sleep 0.3; at=$(si_hover $ax $az); B mouse "click $at" >/dev/null; sleep 0.3; dirk=up; fi
  for _ in $(seq 10); do [[ "$(si_planned)" == *bad* ]] && break; B key $dirk >/dev/null; sleep 0.6; done
  [[ "$(si_planned)" == *bad* ]] && step "single edit: moved onto a road it shows red" ok || step "single edit: moved onto a road it shows red" fail "$(si_planned)"
  # Back off the road (the moves were one undo step each; the road stays).
  for _ in $(seq 12); do [[ "$(si_planned)" == "${p0%% *}"* ]] && break; B route undo >/dev/null; sleep 0.3; done
  B key x >/dev/null; sleep 0.3; B key x >/dev/null; sleep 0.3
  # Hand steps in Edit: Shift + wheel on the hovered road steps it; Undo restores it.
  rx=$((ax + 4)); rz=$((az + 6)); B mouse "move $(B project "$rx.5 $(B ground "$rx $rz").02 $rz.5")" >/dev/null; sleep 0.8
  s0=$(B stepstate | sed -n 's/.* dy=\([^ ]*\) .*/\1/p'); s1=$(B step "whole 1" | sed -n 's/.* dy=\([^ ]*\) .*/\1/p')
  B route undo >/dev/null; sleep 0.5; s2=$(B stepstate | sed -n 's/.* dy=\([^ ]*\) .*/\1/p')
  [[ "$s0" == 0 && "$s1" == 1 && "$s2" == 0 ]] && step "edit: Shift + wheel steps the hovered road in Edit, Undo restores it" ok || step "edit: hand step in Edit" fail "$s0 / $s1 / $s2"
  # The Pieces panel: a row opens its part picker; a tile sets the part like the arrows (the layout follows); put back.
  aclick pieces; sleep 1
  if aclick role_pick_STRAIGHT; then
    sleep 1
    li=$(B plan "" | sed -n 's/.*lines=\([0-9]*\).*/\1/p'); li=$(( ${li:-1} - 1 ))
    r0=$(B panelstate "role STRAIGHT"); orig=${r0##*pick=}; lay0=$(B pieces $li | cut -d' ' -f1 | sort -u | tr '\n' ' ')
    picked=; for k in 2 3 4 5 6 7; do aclick role_choice_$k || break; sleep 2; r1=$(B panelstate "role STRAIGHT"); lay1=$(B pieces $li | cut -d' ' -f1 | sort -u | tr '\n' ' '); [ "$lay1" != "$lay0" ] && { picked=$k; break; }; done
    [[ -n "$picked" && "$r1" != "$r0" ]] && step "pieces: the Straight picker sets the part, the road lays out again ($r0 -> $r1)" ok || step "pieces: the Straight picker sets the part" fail "$r0 / $r1 / $lay0 / $lay1"
    B panelstate "setrole STRAIGHT $orig" >/dev/null; sleep 2
    [ "$(B panelstate "role STRAIGHT")" = "$r0" ] && [ "$(B pieces $li | cut -d' ' -f1 | sort -u | tr '\n' ' ')" = "$lay0" ] && step "pieces: put back, the road lays out as before" ok || step "pieces: put back" fail "$(B panelstate "role STRAIGHT")"
    B key escape >/dev/null; sleep 0.3
    [ "$(B anchor role_choice_0)" = none ] && step "pieces: Esc closes the picker" ok || step "pieces: Esc closes the picker" fail "still drawn"
  else step "pieces: Straight row opens the picker" fail "no role_pick_STRAIGHT anchor"; fi
  B rolepanel off >/dev/null; sleep 0.5
  B removeline "$((ax - 12)) $((az + 6)) $((ax + 12)) $((az + 6))" >/dev/null; sleep 1
  B key x >/dev/null; sleep 0.3
  c=$(B anchor build)
  if [[ -n "$c" && "$c" != none && "$c" != usage* ]]; then
    set -- $c; B mouse "click $5 $6" >/dev/null
    for _ in $(seq 90); do [ "$(si_count)" = 0 ] && break; sleep 1; done
    IFS=, read -r ax ay az <<< "$a1"
    blk=$(B blocks "$((ax - 2)) $((ay - 2)) $az $((ax + 2)) $((ay + 2)) $az" | grep -v '^origin\|^y=\|^# \|^[a-z] ' | tr -d '.\n')
    [ "$(si_count)" = 0 ] && [ -n "$blk" ] && step "single: Build builds it (blocks at $a1)" ok || step "single: Build builds it" fail "singles=$(si_count) blocks='$blk'"
  else step "single: Build button" fail "no build anchor"; fi
  B single close >/dev/null; B tool off >/dev/null
fi

if [ -n "$SINGLE_STANDALONE" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
