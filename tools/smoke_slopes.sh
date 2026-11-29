#!/bin/bash
# Smart slopes, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_slopes.sh          (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# Builds a test hill inside the colony (fill commands, a fresh world copy each launch), then per pack (Fortress,
# Caledonia's roads): Follow ground draws plain steps, Follow ground (slopes) swaps slope pieces in, Materials change,
# the S row survives a reload, it builds in Instant mode with a deck that never jumps more than one hill step; Medieval
# Birch's walls refuse the mode. Leaves the hill (tools/smoke_single.sh places its pieces on it).
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; failed=()
  step() {
    if [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  SLOPES_STANDALONE=1
fi

# sl_hill <x0> <z0> <z1> <base> <seg> <n> <flat> <rise>: grass from base, n steps of seg blocks each rise higher, air above (6-wide fills).
sl_hill() {
  local x0=$1 z0=$2 z1=$3 base=$4 seg=$5 n=$6 flat=$7 rise=$8 z w xe x k
  xe=$((x0 + 2 * flat + n * seg - 1))
  for ((z=z0; z<=z1; z+=6)); do
    w=$(( z1 - z + 1 < 6 ? z1 - z + 1 : 6 ))
    B cmd "fill $x0 $((base - 4)) $z $xe $((base + n * rise + 14)) $((z + w - 1)) air" >/dev/null
    B cmd "fill $x0 $((base - 4)) $z $xe $base $((z + w - 1)) grass_block" >/dev/null
    x=$((x0 + flat))
    for ((k=1; k<=n; k++)); do B cmd "fill $x $((base + 1)) $z $xe $((base + k * rise)) $((z + w - 1)) grass_block" >/dev/null; x=$((x + seg)); done
  done
}
# The newest planned segment (earlier steps may leave built ones before it).
sl_pieces() { B slopes info | grep "^[0-9]* slopes=" | tail -1; }
sl_built() { for _ in $(seq 60); do B lineinfo | grep -q " $xa,$z>$xb,$z built=true" && return 0; sleep 1; done; return 1; }
sl_build() { local c; c=$(B anchor build); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }
# sl_deck <x0> <x1> <z> <y0> <y1> <maxstep>: the built deck's top along the row never jumps more than maxstep between neighbours.
sl_deck() {
  local out; out=$(B blocks "$1 $4 $3 $2 $5 $3")
  echo "$out" | awk -v max="$6" '
    /^y=/ { y = substr($0, 3) + 0; next }
    /^[.#a-z]+$/ { for (i = 1; i <= length($0); i++) if (substr($0, i, 1) != "." && !(i in top)) top[i] = y; n = length($0) }
    END { bad = 0; for (i = 2; i <= n; i++) { d = top[i] - top[i - 1]; if (d < 0) d = -d; if (!(i in top) || d > max) bad++ } print bad }'
}

echo "== Smart slopes"
B planentry clear >/dev/null; B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; B cmd "time set day" >/dev/null
# The hill: flat at 64, then three steps of one block every 16 (Fortress) / two steps of two every 19 (Caledonia).
for spec in "Fortress|road:infrastructure/roads|16|3|34|1|-4600|-3518|-3436|1" "Caledonia|road:infrastructure/roads|19|2|30|2|-4600|-3518|-3436|2"; do
  IFS='|' read -r pk fam seg n flat rise z xa xb maxstep <<< "$spec"
  sl_hill -3530 -4616 -4586 64 $seg $n $flat $rise
  ans=$(B pack "$pk")
  [[ "$ans" == "$pk of "* ]] || { step "slopes $pk: pack not in this instance (skipped)" ok; continue; }
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B slopes "family $fam" >/dev/null; sleep 2
  B clearlines "" >/dev/null; B clearlines "" >/dev/null
  # Mode off: plain Follow ground, no slope piece.
  B slopes off >/dev/null
  B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 5
  off=$(sl_pieces)
  B materials refresh >/dev/null; sleep 3; needOff=$(B materials "" | sed -n 's/.* need=\([0-9]*\).*/\1/p' | head -1)
  [[ -n "$off" && "$off" != *SLOPE@* ]] && step "slopes $pk: mode off = plain Follow (no slope piece)" ok || step "slopes $pk: mode off = plain Follow" fail "$off"
  B clearlines "" >/dev/null
  # Mode on: slopes where steps were.
  why=$(B slopes on)
  [ "$why" = "slopes=true" ] || { step "slopes $pk: mode available" fail "$why"; continue; }
  B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 5
  on=$(sl_pieces)
  [[ "$on" == *SLOPE@* ]] && step "slopes $pk: slope pieces swapped in ($(grep -o 'SLOPE@' <<< "$on" | wc -l))" ok || step "slopes $pk: slope pieces swapped in" fail "$on"
  B materials refresh >/dev/null; sleep 3; needOn=$(B materials "" | sed -n 's/.* need=\([0-9]*\).*/\1/p' | head -1)
  [[ -n "$needOn" && "$needOn" != "$needOff" ]] && step "slopes $pk: Materials change ($needOff -> $needOn)" ok || step "slopes $pk: Materials change" fail "off=$needOff on=$needOn"
  [ "$(B badpieces "")" = none ] && step "slopes $pk: no red pieces" ok || step "slopes $pk: no red pieces" fail "$(B badpieces "")"
  # Saved as an S row: a reload keeps it.
  B planreload "" >/dev/null; sleep 4
  [[ "$(sl_pieces)" == *"slopes=true"*SLOPE@* ]] && step "slopes $pk: kept over a plan reload" ok || step "slopes $pk: kept over a plan reload" fail "$(sl_pieces)"
  # Built in Instant: the deck has no air gap or buried step between pieces.
  sl_build || { step "slopes $pk: Build button" fail "no build anchor"; continue; }
  if sl_built; then
    step "slopes $pk: builds" ok
    sleep 3
    bad=$(sl_deck $((xa + 8)) $((xb - 8)) $z 60 76 $maxstep)
    [ "$bad" = 0 ] && step "slopes $pk: built deck continuous (steps <= $maxstep)" ok || step "slopes $pk: built deck continuous" fail "$bad bad columns; $(B blocks "$xa 62 $z $xb 72 $z" | tr '\n' '|' | cut -c1-300)"
  else step "slopes $pk: builds" fail "$(B lineinfo)"; fi
  B removeline "$xa $z $xb $z take" >/dev/null; sleep 8; B clearlines "" >/dev/null
done
B slopes off >/dev/null
# A set without usable slopes: the mode is refused, the picker has no Slopes group.
ans=$(B pack "Medieval Birch")
if [[ "$ans" == "Medieval Birch of "* ]]; then
  sleep 4; B tool off >/dev/null; B tool wall >/dev/null; sleep 6
  r=$(B slopes on)
  [[ "$r" == refused* ]] && step "slopes birch walls: mode refused ($r)" ok || step "slopes birch walls: mode refused" fail "$r"
  [[ "$(B single list)" == *$'\nslopes=\n'* ]] && step "slopes birch walls: no Slopes group in the picker" ok || step "slopes birch walls: no Slopes group" fail "$(B single list)"
  B tool off >/dev/null
else step "slopes birch: pack not in this instance (skipped)" ok; fi

if [ -n "$SLOPES_STANDALONE" ]; then
  echo "== $passes passed, $fails failed"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
