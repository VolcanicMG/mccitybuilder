#!/bin/bash
# Single piece placement, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_single.sh          (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# On a flat pad inside the colony (fill commands): the picker lists the set's pieces, a picked straight's ghost plans a
# single per click, the next one snaps flush to it, Undo removes one, the plan reload keeps them, Build (Instant) builds them.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; failed=()
  step() {
    if [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  SINGLE_STANDALONE=1
fi

si_count() { B plan "" | sed -n 's/.*singles=\([0-9]*\).*/\1/p'; }
# si_hover <x> <z>: the mouse on that cell's ground in the current camera.
si_hover() { local s; s=$(B project "$1.5 $(B ground "$1 $2").02 $2.5"); B mouse "move $s" >/dev/null; sleep 0.8; echo "$s"; }
si_anchor() { B single info | sed -n 's/.* anchor=\([^ ]*\) .*/\1/p' | head -1; }

echo "== Single piece"
B planentry clear >/dev/null; B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; B cmd "time set day" >/dev/null
# A flat pad inside the colony (6-wide fills stay under the block limit).
for ((z=-4610; z<=-4590; z+=6)); do
  B cmd "fill -3510 60 $z -3450 80 $((z + 5)) air" >/dev/null; B cmd "fill -3510 60 $z -3450 64 $((z + 5)) grass_block" >/dev/null
done
ans=$(B pack "Minecolonies Original")
if [[ "$ans" != "Minecolonies Original of "* ]]; then step "single: pack not in this instance (skipped)" ok
else
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B single open >/dev/null; sleep 1
  list=$(B single list)
  path=$(sed -n 's/^straights=\([^,]*\),.*/\1/p' <<< "$list")
  [ -n "$path" ] && step "single: picker lists the set's straights ($path)" ok || step "single: picker lists pieces" fail "$list"
  B single "pick $path" >/dev/null
  # The picker closed (the piece stays picked): it opens over the screen centre where the pad is clicked.
  B single close >/dev/null
  B camera "-3480 -4600 110 180 89" >/dev/null; sleep 2
  n0=$(si_count)
  at=$(si_hover -3480 -4600); sleep 1; a1=$(si_anchor)
  B mouse "click $at" >/dev/null; sleep 1
  [ "$(si_count)" = $((n0 + 1)) ] && step "single: a click plans one, the piece stays picked ($a1)" ok || step "single: a click plans one" fail "$(B single info)"
  [[ "$(B single info)" == picked=$path* ]] && step "single: still picked after the click" ok || step "single: still picked" fail "$(B single info)"
  # The next one beside it: within two blocks of a face it snaps flush.
  flush=
  for dx in 5 6 7 8 9 10 11 12 13 14; do
    at=$(si_hover $((-3480 + dx)) -4600)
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
  echo "== $passes passed, $fails failed"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
