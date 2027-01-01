#!/bin/bash
# Stepping, builders' stock, end markers and guide smoke steps, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_tools.sh            (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# D: Shift / Ctrl + wheel steps of a planned segment / piece (+1, one piece, undo restores, a plan reload keeps them, delete + undo brings them back).
# F: builders' stock in Materials: a rack and a citizen add exactly their amounts (a double count of the hut's racks fails), the breakdown text.
# G: end markers' states idle / near / snapped / blocked.  Guide: every topic lays out.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  chain() {
    local px=$1 py=$2 pz=$3 cx cz s g; shift 3
    B camera "$px $pz $((py + 45)) 0 80" >/dev/null; sleep 1
    while [ $# -ge 2 ]; do
      cx=$(echo "$px + $1 + 0.5" | bc); cz=$(echo "$pz + $2 + 0.5" | bc); shift 2
      s=$(B project "$cx $py $cz"); g=$(B pick "$s" | awk -F', ' '{print $2}')
      s=$(B project "$cx $((g + 1)) $cz"); B mouse "move $s" >/dev/null; sleep 0.4; B mouse "click $s" >/dev/null; sleep 0.6
    done
    B key escape >/dev/null; sleep 0.5
  }
  TOOLS_STANDALONE=1
fi

# tat <px py pz> <dx dz>: the mouse over a cell (offset from x z) at its ground; prints the screen point.
tat() {
  local cx cz s g
  cx=$(echo "$1 + $4 + 0.5" | bc); cz=$(echo "$3 + $5 + 0.5" | bc)
  s=$(B project "$cx $2 $cz"); g=$(B pick "$s" | awk -F', ' '{print $2}')
  s=$(B project "$cx $((g + 1)) $cz"); B mouse "move $s" >/dev/null; echo "$s"
}
# tfield <name> <text>: the value of "name=..." in a bridge readout.
tfield() { sed -n "s/.*[ {,]$1=\([^ ,}]*\).*/\1/p" <<< "$2"; }
# cellf <name> <text>: the "x,z" cell of "name=x,z" in a bridge readout.
cellf() { sed -n "s/\(^\|.* \)$1=\(-\?[0-9]*,-\?[0-9]*\).*/\2/p" <<< "$2"; }

echo "== Tools: step, builders' stock, end markers, guide"
B pack "Colonial" >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; B tool off >/dev/null; B tool road >/dev/null; sleep 1
tpos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$tpos" ]; then step "tools: no player position (skipped)" ok
else
  set -- $tpos; px=$1; py=$2; pz=$3
  # An open spot: the first offset where a segment can be drawn.
  bx=; bz=
  for off in "30 20" "-30 20" "30 -30" "-40 -10" "0 0"; do
    set -- $off; bx=$((px + $1)); bz=$((pz + $2))
    B clearlines >/dev/null; B clearlines >/dev/null; sleep 0.5
    chain $bx $py $bz -10 0 10 0
    [ "$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')" -ge 1 ] && break
  done
  B camera "$bx $bz $((py + 28)) 0 62" >/dev/null; sleep 2

  # --- D: stepping (a step shows in the layout a frame later: the readout waits)
  tat $bx $py $bz -4 0 >/dev/null; sleep 1; st0=$(B stepstate)
  dy0=$(tfield dy "$st0"); lv0=$(tfield level "$st0")
  if [ -z "$dy0" ] || [ -z "$lv0" ] || [ "$(tfield hoverLine "$st0")" -lt 0 ] 2>/dev/null; then step "step: a planned segment is hovered" fail "$st0"
  else
    B step "whole 1" >/dev/null; sleep 0.8; a=$(B stepstate)
    [ "$(tfield dy "$a")" = $((${dy0:-0} + 1)) ] && [ "$(tfield level "$a")" = $((${lv0:-0} + 1)) ] && step "step: Shift+wheel raises the segment one block (dy $dy0 -> $((${dy0:-0} + 1)), Y $lv0 -> $((${lv0:-0} + 1)))" ok || step "step: Shift+wheel raises the segment one block" fail "$st0 -> $a"
    sleep 1.8; tat $bx $py $bz -4 0 >/dev/null; sleep 0.5
    B step "piece 1" >/dev/null; sleep 0.8; b=$(B stepstate)
    [ "$(tfield level "$b")" = $((${lv0:-0} + 2)) ] && [ "$(grep -o '=[0-9-]*[,}]' <<< "$(sed -n 's/.*pieceDy=\({[^}]*}\).*/\1/p' <<< "$b")" | wc -l)" = 1 ] && step "step: Ctrl+wheel raises just that piece (Y $((${lv0:-0} + 1)) -> $((${lv0:-0} + 2)), one piece step)" ok || step "step: Ctrl+wheel raises just that piece" fail "$a -> $b"
    # Undo: one step per gesture (the whole step, then the piece step).
    B key key.keyboard.backspace >/dev/null; sleep 0.7; B key key.keyboard.backspace >/dev/null; sleep 0.7
    tat $bx $py $bz -4 0 >/dev/null; sleep 0.6; u=$(B stepstate)
    [ "$(tfield dy "$u")" = "$dy0" ] && [ "$(tfield level "$u")" = "$lv0" ] && [[ "$u" == *"pieceDy={}"* ]] && step "step: Undo takes every step back (dy $dy0, Y $lv0, no piece steps)" ok || step "step: Undo takes every step back" fail "$u"
    # Delete the segment, undo: dy and the piece step come back.
    sleep 1.8; tat $bx $py $bz -4 0 >/dev/null; sleep 0.5; B step "whole 1" >/dev/null; sleep 1.8; tat $bx $py $bz -4 0 >/dev/null; sleep 0.5; B step "piece 1" >/dev/null; sleep 0.8
    # (built segments the world's records gave back stay through Clear: the count drops by one, not to 0)
    nb=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
    B key key.keyboard.delete >/dev/null; sleep 1; gone=$(B plan)
    B key key.keyboard.backspace >/dev/null; sleep 1; tat $bx $py $bz -4 0 >/dev/null; sleep 0.8; back=$(B stepstate)
    [[ "$gone" == *"lines=$((${nb:-0} - 1))"* ]] && [ "$(tfield dy "$back")" = $((${dy0:-0} + 1)) ] && [[ "$back" == *"pieceDy={"*"=1}"* ]] && step "step: delete the segment, Undo: dy and the piece step come back" ok || step "step: delete the segment, Undo: dy and the piece step come back" fail "$gone; $back"
    # A branch start cancelled (a click mid-segment splits it, Esc joins it again) keeps the piece step.
    sleep 1.8; s=$(tat $bx $py $bz 3 0); B mouse "click $s" >/dev/null; sleep 1; B key escape >/dev/null; sleep 1.5
    tat $bx $py $bz -4 0 >/dev/null; sleep 0.8; sp=$(B stepstate)
    [[ "$sp" == *"pieceDy={"*"=1}"* ]] && [[ "$(B plan)" == *"lines=$nb"* ]] && step "step: a branch start cancelled (click mid-segment, Esc) keeps the piece step" ok || step "step: a branch start cancelled keeps the piece step" fail "$sp; $(B plan)"
    # Saved and read back (what a restart sees; the file is written once a gesture pauses; a reload forgets Undo).
    sleep 1.5; rl=$(B planreload); tat $bx $py $bz -4 0 >/dev/null; sleep 0.8; r2=$(B stepstate)
    [ "$(tfield dy "$r2")" = $((${dy0:-0} + 1)) ] && [[ "$r2" == *"pieceDy={"*"=1}"* ]] && step "step: a plan reload keeps dy and the piece step ($rl)" ok || step "step: a plan reload keeps dy and the piece step" fail "$rl; $r2"
  fi
  B clearlines >/dev/null; B clearlines >/dev/null; sleep 0.5
  # Undo brings a piece step AND a joint type back (a save before the restore used to prune both): an L, a piece step, a tower at the corner, delete, Undo.
  chain $bx $py $bz -10 0 0 0 0 10
  B camera "$bx $bz $((py + 28)) 0 62" >/dev/null; sleep 2
  tat $bx $py $bz -6 0 >/dev/null; sleep 1
  if [ "$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')" -ge 2 ]; then
    B step "piece 1" >/dev/null; sleep 0.8
    nl=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
    jt=$(B setjoint 1); sleep 0.5
    sleep 1.8; tat $bx $py $bz -6 0 >/dev/null; sleep 0.6
    B key key.keyboard.delete >/dev/null; sleep 1; g1=$(B plan)
    B key key.keyboard.backspace >/dev/null; sleep 1; tat $bx $py $bz -6 0 >/dev/null; sleep 0.8; j2=$(B stepstate)
    grep -qE 'joints=\{[^}]*=1[,}]' <<< "$jt" && [[ "$g1" == *"lines=$((nl - 1))"* ]] && [[ "$j2" == *"pieceDy={"*"=1}"* ]] && grep -qE 'joints=\{[^}]*=1[,}]' <<< "$j2" && step "step: delete a segment, Undo: the piece step and the joint type both come back" ok || step "step: delete a segment, Undo: the piece step and the joint type both come back" fail "set: $jt; deleted: $g1; back: $j2"
  else step "step: delete a segment, Undo: the piece step and the joint type both come back" fail "no L drawn: $(B plan)"; fi
  B clearlines >/dev/null; B clearlines >/dev/null; sleep 0.5

  # --- D2: Shift / Ctrl + wheel while drawing raises the segment being drawn; the next chain starts on its ground again.
  B camera "$bx $bz $((py + 28)) 0 62" >/dev/null; sleep 2
  # Before the first click, over nothing: a height set there goes with the tool.
  tat $bx $py $bz -10 8 >/dev/null; sleep 0.8; du=$(B step "whole 1"); sleep 0.5; d7=$(B stepstate)
  B tool off >/dev/null; sleep 0.5; B tool road >/dev/null; sleep 1.5; d8=$(B stepstate)
  [ "$(tfield drawDy "$d7")" = 1 ] && [ "$(tfield drawDy "$d8")" = 1 ] && step "draw: a height set before the first click is kept for the tool (1)" ok || step "draw: a height set before the first click is kept for the tool" fail "$du; $d7; $d8"
  # The panel's Raise arrow back down: the rest of the steps start on the ground.
  c=$(B anchor raise_down); set -- $c; B mouse "click $5 $6" >/dev/null; sleep 0.5; d9=$(B stepstate)
  [ "$(tfield drawDy "$d9")" = 0 ] && step "draw: the Raise row's arrow lowers the start height (0)" ok || step "draw: the Raise row's arrow lowers the start height" fail "$c; $d9"
  s=$(tat $bx $py $bz -10 0); sleep 0.5; B mouse "click $s" >/dev/null; sleep 0.8
  tat $bx $py $bz 0 0 >/dev/null; sleep 1; d0=$(B step "whole 0"); B step "whole 1" >/dev/null; sleep 0.5; d1=$(B stepstate)
  y1=$(sed -n 's/.*text=Y \(-\?[0-9]*\) (+1).*/\1/p' <<< "$d1")
  B step "whole 1" >/dev/null; sleep 0.5; B step "piece 1" >/dev/null; sleep 0.8; d3=$(B stepstate)
  y3=$(sed -n 's/.*text=Y \(-\?[0-9]*\) (+3).*/\1/p' <<< "$d3")
  [ -n "$y1" ] && [ "$y3" = $((y1 + 2)) ] && step "draw: Shift / Ctrl + wheel raises the segment being drawn (Y $y1 (+1) -> Y $y3 (+3))" ok || step "draw: Shift / Ctrl + wheel raises the segment being drawn" fail "$d0; $d1; $d3"
  B screenshot draw-raised >/dev/null
  s=$(tat $bx $py $bz 0 0); sleep 0.5; B mouse "click $s" >/dev/null; sleep 1
  # Straight on with one more step: the segment grown by the next click takes it.
  tat $bx $py $bz 10 0 >/dev/null; sleep 0.8; B step "whole 1" >/dev/null; sleep 0.8; s=$(tat $bx $py $bz 10 0); sleep 0.5; B mouse "click $s" >/dev/null; sleep 1
  B key escape >/dev/null; sleep 1.5; tat $bx $py $bz -4 0 >/dev/null; sleep 1; d4=$(B stepstate)
  [ "$(tfield dy "$d4")" = 4 ] && [ "$(tfield level "$d4")" = $((y3 + 1)) ] && step "draw: the dropped segment stands there, going straight on keeps the height (+4, Y $((y3 + 1)))" ok || step "draw: the dropped segment stands at the drawn height" fail "$d4"
  [ "$(tfield drawDy "$d4")" = 0 ] && step "draw: the next chain starts on its ground again" ok || step "draw: the next chain starts on its ground again" fail "$d4"
  # Undo after the chain ended goes on at the drawn height; undo past the start click is back on the ground.
  B key key.keyboard.backspace >/dev/null; sleep 1; d5=$(B stepstate)
  [ "$(tfield drawDy "$d5")" = 4 ] || [ "$(tfield drawDy "$d5")" = 3 ] && step "draw: Undo after Esc goes on at the drawn height" ok || step "draw: Undo after Esc goes on at the drawn height" fail "$d5"
  for _ in 1 2 3; do B key key.keyboard.backspace >/dev/null; sleep 0.6; done; d6=$(B stepstate)
  [ "$(tfield drawDy "$d6")" = 0 ] && step "draw: Undo past the start is back on the ground" ok || step "draw: Undo past the start is back on the ground" fail "$d6"
  B tool off >/dev/null; sleep 0.5; B tool road >/dev/null; sleep 1.5
  B clearlines >/dev/null; B clearlines >/dev/null; sleep 0.5

  # --- G: end markers
  chain $bx $py $bz -10 0 10 0
  B camera "$bx $bz $((py + 28)) 0 62" >/dev/null; sleep 2
  em=$(B endmarks)
  ne=$(grep -c ' dir=' <<< "$em")
  [ "$ne" -ge 2 ] && [ "$(grep -c ' faint' <<< "$em")" = "$ne" ] && step "end markers: idle, every open end faint ($ne ends)" ok || step "end markers: idle, every open end faint" fail "$em"
  # The chain's own ends (the world's built roads, once adopted, have open ends too: not the first in the list).
  rcell=$(awk -v bx=$bx -v bz=$bz '/ dir=1,0/ { split($1, c, ","); if (c[1] - bx <= 12 && c[1] - bx >= 8 && c[2] - bz <= 3 && bz - c[2] <= 3) { print $1; exit } }' <<< "$em")
  lcell=$(awk -v bx=$bx -v bz=$bz '/ dir=-1,0/ { split($1, c, ","); if (bx - c[1] <= 12 && bx - c[1] >= 8 && c[2] - bz <= 3 && bz - c[2] <= 3) { print $1; exit } }' <<< "$em")
  rx=${rcell%,*}; rz=${rcell#*,}; lx=${lcell%,*}; lz=${lcell#*,}
  # Before a start click, the cursor a cell off an open end: the white box already sits on the end (the cell a click would start on).
  tat $bx $py $bz $((rx - bx + 1)) $((rz - bz + 1)) >/dev/null; sleep 1.2; sc=$(B snapcell)
  [[ "$sc" == "box=$rcell "* ]] && step "snap outline: hovering near an open end, the white box is on the end ($rcell)" ok || step "snap outline: the white box is on the snapped end" fail "$sc (end $rcell)"
  # Anywhere over the end's piece (centre, both side edges): snaps to the end, its result shown green after a short hold; a drag out continues in line, nothing red.
  for off in 0 2.4 -2.4; do
    s=$(tat $bx $py $bz $((rx - bx - 1)) "$(echo "$rz - $bz + $off" | bc)"); sleep 1.2; sc=$(B snapcell)
    B mouse "click $s" >/dev/null; sleep 0.8
    tat $bx $py $bz $((rx - bx + 14)) "$(echo "$rz - $bz + $off" | bc)" >/dev/null; sleep 1.2; sc2=$(B snapcell); li=$(B lineinfo | head -1)
    # Red only where the site itself refuses it (a building or the border past the end: why=probe_outside), never a clash with the end.
    why=$(tfield why "$sc")
    [ "$(cellf hover "$sc")" = "$rcell" ] && [ "$(tfield probe "$sc")" = true ] && { [ "$why" = null ] || [ "$why" = probe_outside ]; } && [ "$(cellf box "$sc2")" = "$rcell" ] \
      && [ "$(cellf end "$sc2" | cut -d, -f2)" = "$rz" ] && [[ "$li" == liveClash=false* ]] \
      && step "snap: over the end's piece ($off off its centre) starts on the end and continues in line, no clash (why=$why)" ok || step "snap: over the end's piece ($off off its centre)" fail "hover: $sc / drag: $sc2 / $li"
    B key escape >/dev/null; sleep 0.6
  done
  # A T aimed into the road's last piece past the snap radius (inside it a free end may move onto the line by design):
  # a T there, never the end moved to the cursor (the road keeps its length).
  # (The radius goes with the cursor's distance: read where the T is aimed.)
  k=5
  for _ in 1 2; do
    tat $bx $py $bz $((rx - bx - k)) $((rz - bz)) >/dev/null; sleep 1.2
    sr=$(B endmarks | tail -1 | sed -n 's/.* r=\([0-9]*\).*/\1/p'); k=$(( ${sr:-3} + 2 ))
  done
  # (And once more while drawing: the radius at the aim then is the one that counts.)
  for _ in 1 2 3; do
    s=$(tat $bx $py $bz $((rx - bx - k)) $((rz - bz - 12))); B mouse "click $s" >/dev/null; sleep 0.8
    s=$(tat $bx $py $bz $((rx - bx - k)) $((rz - bz))); sleep 1.2; sc=$(B snapcell)
    sr=$(B endmarks | tail -1 | sed -n 's/.* r=\([0-9]*\).*/\1/p'); [ "$k" -gt $((${sr:-3} + 1)) ] && break
    k=$((sr + 2)); B key escape >/dev/null; sleep 0.8
  done
  B mouse "click $s" >/dev/null; sleep 0.8; B key escape >/dev/null; sleep 1
  # The old road's cells on its row still reach its right end (split by the T or not).
  far=-999999; for l in $(B route lines); do a=${l%>*}; b=${l#*>}; [ "${a#*,}" = "$rz" ] && [ "${b#*,}" = "$rz" ] && { [ ${a%,*} -gt $far ] && far=${a%,*}; [ ${b%,*} -gt $far ] && far=${b%,*}; }; done
  [ "$(tfield snap "$sc")" != join_moved ] && [ "$far" = "$rx" ] && step "snap: a T into the road's last piece stays a T, the road keeps its length (snap=$(tfield snap "$sc"))" ok \
    || step "snap: a T into the road's last piece" fail "k=$k $(B endmarks | tail -1 | grep -o " r=.*") $sc / right end now $far, was $rx; $(B route lines)"
  B route undo >/dev/null; sleep 1
  # A real overlap still shows red: a run alongside the segment, 3 off its centreline.
  s=$(tat $bx $py $bz $((rx - bx + 16)) $((rz - bz + 3))); B mouse "click $s" >/dev/null; sleep 0.8
  tat $bx $py $bz $((lx - bx + 4)) $((rz - bz + 3)) >/dev/null; sleep 1.5; sc=$(B snapcell); li=$(B lineinfo | head -1)
  [ "$(tfield red "$sc")" = true ] && [[ "$li" == liveClash=true* ]] && step "snap: a run overlapping the segment's side still shows red" ok || step "snap: a run overlapping the segment's side shows red" fail "$sc / $li"
  B key escape >/dev/null; sleep 0.6
  # A raised start height doesn't step the join: starting on a road takes that road's height.
  c=$(B anchor raise_up); set -- $c; B mouse "click $5 $6" >/dev/null; sleep 0.4; h1=$(B stepstate)
  s=$(tat $bx $py $bz $((rx - bx)) $((rz - bz))); sleep 0.5; B mouse "click $s" >/dev/null; sleep 0.8; h2=$(B stepstate)
  B key escape >/dev/null; sleep 0.8; h3=$(B stepstate); c=$(B anchor raise_down); set -- $c; B mouse "click $5 $6" >/dev/null; sleep 0.4
  [ "$(tfield drawDy "$h1")" = 1 ] && [ "$(tfield drawDy "$h2")" = 0 ] && [ "$(tfield drawDy "$h3")" = 1 ] && step "draw: starting on a road takes its height (start height 1, there 0, after 1)" ok || step "draw: starting on a road takes its height" fail "$h1; $h2; $h3"
  # Start off the right end, aim near, then onto it.
  s=$(tat $bx $py $bz $((rx - bx)) $((rz - bz + 16))); B mouse "click $s" >/dev/null; sleep 1
  # (aimed past the snap radius, a little further each try: the cursor lands a cell or two short of the aim)
  for d in 10 12 14; do tat $bx $py $bz $((rx - bx)) $((rz - bz + d)) >/dev/null; sleep 1.2; em=$(B endmarks); grep -q "^$rcell .* near" <<< "$em" && break; done
  grep -q "^$rcell .* near" <<< "$em" && step "end markers: the cursor coming to an end: near ($rcell)" ok || step "end markers: near" fail "$em"
  tat $bx $py $bz $((rx - bx)) $((rz - bz)) >/dev/null; sleep 1.2; em=$(B endmarks)
  grep -q "^$rcell .* snapped" <<< "$em" && step "end markers: on the end: snapped, joint named ($(grep "^$rcell" <<< "$em" | cut -c1-80))" ok || step "end markers: snapped" fail "$em"
  sc=$(B snapcell)
  [[ "$sc" == *"end=$(sed -n 's/.*end=\([-0-9,]*\) .*/\1/p' <<< "$sc") "* && "$sc" == *"endbox="* && "$(tfield endbox "$sc")" = "$(tfield end "$sc")" && "$(tfield endbox "$sc")" != "-" ]] && step "snap outline: drawing onto an end, the white box and the live end sit on the snapped cell ($(tfield endbox "$sc"))" ok || step "snap outline: drawing onto an end, the white box is on the snapped cell" fail "$sc"
  B screenshot smoke-endmarks-snapped >/dev/null
  B key escape >/dev/null; sleep 1
  s=$(tat $bx $py $bz $((lx - bx)) $((lz - bz))); B mouse "click $s" >/dev/null; sleep 1
  tat $bx $py $bz $((rx - bx)) $((rz - bz)) >/dev/null; sleep 1.2; em=$(B endmarks)
  grep -q "^$rcell .* blocked" <<< "$em" && step "end markers: along the segment's own arm: blocked, with the reason" ok || step "end markers: blocked" fail "$em"
  B key escape >/dev/null; sleep 0.5; B clearlines >/dev/null; B clearlines >/dev/null
  # A chain corner: the second segment turns off the first, which may grow for the corner; the white end box sits where the click lands (end + growth).
  s=$(tat $bx $py $bz -12 0); B mouse "click $s" >/dev/null; sleep 0.8; s=$(tat $bx $py $bz 4 0); B mouse "click $s" >/dev/null; sleep 0.8
  tat $bx $py $bz 4 -9 >/dev/null; sleep 1.2; sc=$(B snapcell)
  e=$(sed -n 's/.* end=\(-\?[0-9]*,-\?[0-9]*\) .*/\1/p' <<< "$sc"); gr=$(sed -n 's/.* grow=\(-\?[0-9]*,-\?[0-9]*\|-\)$/\1/p' <<< "$sc"); eb=$(sed -n 's/.*endbox=\(-\?[0-9]*,-\?[0-9]*\|-\) .*/\1/p' <<< "$sc")
  if [ -n "$e" ] && [ "$eb" != "-" ]; then
    ex=${e%,*}; ez=${e#*,}; if [ "$gr" = "-" ]; then want="$ex,$ez"; else want="$((ex + ${gr%,*})),$((ez + ${gr#*,}))"; fi
    [ "$eb" = "$want" ] && step "snap outline: a chain corner's white end box sits where the click lands (end $e, growth $gr, box $eb)" ok || step "snap outline: a chain corner's white end box" fail "$sc (want $want)"
  else step "snap outline: a chain corner's white end box" fail "$sc"; fi
  B key escape >/dev/null; sleep 0.5; B clearlines >/dev/null; B clearlines >/dev/null; B tool off >/dev/null

  # --- F: builders' stock
  B materials "mode INSTANT" >/dev/null
  bh=$(B buildings | grep ':builder ' | head -1 | sed -n 's/^\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\) .*/\1 \2 \3/p')
  if [ -z "$bh" ]; then
    for off in "-14 14" "14 14" "-14 -16"; do
      set -- $off
      B ghost "minecolonies:blockhutbuilder $((px + $1)) $py $((pz + $2))" >/dev/null; sleep 3; B key key.keyboard.enter >/dev/null
      for _ in $(seq 12); do bh=$(B buildings | grep ':builder ' | head -1 | sed -n 's/^\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\) .*/\1 \2 \3/p'); [ -n "$bh" ] && break; sleep 2; done
      [ -n "$bh" ] && break
    done
    B ghost off >/dev/null; sleep 8
  fi
  if [ -z "$bh" ]; then step "builders' stock: no builder hut could be placed" fail "none"
  else
    B hire "$bh" >/dev/null
    B materials "mode BUILDERS" >/dev/null; B tool road >/dev/null; sleep 1
    chain $bx $py $bz -10 0 10 0
    for _ in $(seq 30); do nn=$(B materials | head -1 | sed -n 's/.* need=\([0-9]*\).*/\1/p'); [ "${nn:-0}" -gt 0 ] && break; sleep 1; done
    B materials open >/dev/null; B materials all >/dev/null; sleep 1.5
    item=$(B materials | sed -n '2p' | cut -d' ' -f1)
    row() { B materials refresh >/dev/null; sleep 3; B materials | grep "^$item "; }
    srv() { B buildercount "$bh $item" | sed -n 's/^counted=//p'; }
    r0=$(row); bu0=$(tfield bu "$r0"); s0=$(srv)
    B stock "$bh $item 37" >/dev/null; sleep 2.5; r1=$(row); s1=$(srv)
    [ "$(tfield bu "$r1")" = $((${bu0:-0} + 37)) ] && [ "$s1" = $((${s0:-0} + 37)) ] && step "builders' stock: 37 put in a hut rack add exactly 37 (server $s0 -> $s1, panel $bu0 -> $(tfield bu "$r1"))" ok || step "builders' stock: a rack adds exactly its amount (no double count)" fail "server $s0 -> $s1; $r0 -> $r1; $(B buildercount "$bh $item" | head -8 | tr '\n' '|')"
    B put "$bh $item 5" >/dev/null; sleep 2.5; r1b=$(row); s1b=$(srv)
    [ "$(tfield bu "$r1b")" = $((${bu0:-0} + 42)) ] && [ "$s1b" = $((${s0:-0} + 42)) ] && step "builders' stock: 5 put in the hut block itself count once (server $s1 -> $s1b)" ok || step "builders' stock: the hut block's own inventory counts once" fail "server $s1 -> $s1b; $r1 -> $r1b; $(B buildercount "$bh $item" | head -8 | tr '\n' '|')"
    B citizenstock "$bh $item 23" >/dev/null; sleep 2.5; r2=$(row)
    [ "$(tfield bu "$r2")" = $((${bu0:-0} + 65)) ] && step "builders' stock: 23 in the builder's inventory add exactly 23" ok || step "builders' stock: a citizen adds exactly its amount" fail "$r1 -> $r2"
    [[ "$r2" == *"bd=[you "*" · warehouse "*" · builders $((${bu0:-0} + 65))]"* ]] && step "builders' stock: the breakdown reads you · warehouse · builders ($(sed -n 's/.*bd=\[\(.*\)\]/\1/p' <<< "$r2"))" ok || step "builders' stock: breakdown text" fail "$r2"
    B materials close >/dev/null; B clearlines >/dev/null; B clearlines >/dev/null; B tool off >/dev/null; B materials "mode INSTANT" >/dev/null
  fi

  # --- Guide: every topic lays out
  gok=1; gbad=""
  for t in $(seq 0 8); do
    B ponder "$t 2 0.5" >/dev/null; sleep 3; d=$(B ponder dump)
    [[ "$d" == *"part "* ]] || { gok=0; gbad="$gbad $t:${d:0:40}"; }
  done
  B close >/dev/null; sleep 1
  [ $gok = 1 ] && step "guide: every topic lays out its first step" ok || step "guide: every topic lays out its first step" fail "$gbad"
fi

if [ -n "${TOOLS_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  if [ "$fails" -gt 0 ]; then printf 'FAILED: %s\n' "${failed[@]}"; exit 1; fi
fi
