#!/bin/bash
# Smart slopes, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_slopes.sh          (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# Builds a test hill inside the colony (fill commands, a fresh world copy each launch), then per pack (Fortress,
# Caledonia's roads): Follow ground draws plain steps, Follow ground (slopes) swaps slope pieces in, Materials change,
# the S row survives a reload, it builds in Instant mode with a deck that never jumps more than one hill step; Medieval
# Birch's walls refuse the mode. Also: no built road seam steps over 1 block on 3-block terraces (Caledonia, both modes),
# free ends within 1 of the ground past them, Shogun's end cap at a terrace's foot gets a slope beside it, and one-layer
# pieces neither float nor sink (else the segment is flagged). Leaves the hill (tools/smoke_single.sh places its pieces on it).
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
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
# sl_whole <x0> <x1> <z> <y0> <y1>: columns along the row whose top block is the land (grass / dirt: a deck buried) or
# stands over air (a deck floating); prints the count.
sl_whole() {
  B blocks "$1 $4 $3 $2 $5 $3" | awk '/^. minecraft:(grass_block|dirt)$/ { land[substr($0, 1, 1)] = 1; next }
    /^y=/ { y = substr($0, 3) + 0; next }
    /^[.#a-z]+$/ { for (i = 1; i <= length($0); i++) { c = substr($0, i, 1); if (!(i in top) && c != ".") { top[i] = y; tc[i] = c } else if ((i in top) && !(i in under) && y == top[i] - 1) under[i] = c } n = length($0) }
    END { bad = 0; for (i = 1; i <= n; i++) if (!(i in top) || (tc[i] in land) || under[i] == ".") bad++; print bad }'
}
# sl_tops <x0> <x1> <z> <y0> <y1>: the top solid block's y per column along the row (- for none).
sl_tops() {
  B blocks "$1 $4 $3 $2 $5 $3" | awk '/^y=/ { y = substr($0, 3) + 0; next }
    /^[.#a-z]+$/ { for (i = 1; i <= length($0); i++) if (substr($0, i, 1) != "." && !(i in t)) t[i] = y; n = length($0) }
    END { for (i = 1; i <= n; i++) printf "%s ", (i in t ? t[i] : "-") }'
}
# sl_deck <x0> <x1> <z> <y0> <y1> <maxstep>: the built deck's top along the row never jumps more than maxstep between neighbours.
sl_deck() {
  local out; out=$(B blocks "$1 $4 $3 $2 $5 $3")
  echo "$out" | awk -v max="$6" '
    /^y=/ { y = substr($0, 3) + 0; next }
    /^[.#a-z]+$/ { for (i = 1; i <= length($0); i++) if (substr($0, i, 1) != "." && !(i in top)) top[i] = y; n = length($0) }
    END { bad = 0; for (i = 2; i <= n; i++) { d = top[i] - top[i - 1]; if (d < 0) d = -d; if (!(i in top) || d > max) bad++ } print bad }'
}

# sl_settle <x0> <x1> <z> <y0> <y1>: waits until the row's heights stop changing (two equal readings 2 s apart, up to 40 s): "built" is the
# server's yes, the pastes follow. Says so when the first reading was not the settled one.
sl_settle() {
  local a b first i; first=$(sl_tops "$@"); a=$first
  for i in $(seq 20); do sleep 2; b=$(sl_tops "$@"); [ "$a" = "$b" ] && break; a=$b; done
  [ "$first" = "$b" ] || echo "NOTE  the deck was still being pasted at the first reading: $first -> $b"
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
# No road seam steps over one block (a player jumps one): Caledonia on 3-block terraces (no slope rises 3), plain Follow
# and with slopes; Shogun's avenue with its end cap at the foot of a 2-block terrace (the cap's tile takes the slope,
# its low end at the cap's level). Built, the deck along the middle never jumps more than 1 between neighbours.
z=-4600
for spec in "Caledonia|road:infrastructure/roads|3|-3518|-3436|off" "Caledonia|road:infrastructure/roads|3|-3518|-3436|on" "Shogun|road:infrastructure/avenue|2|-3512|-3470|on"; do
  IFS='|' read -r pk fam rise xa xb sl <<< "$spec"
  sl_hill -3530 -4616 -4586 64 19 2 30 $rise
  ans=$(B pack "$pk")
  [[ "$ans" == "$pk of "* ]] || { step "climb $pk: pack not in this instance (skipped)" ok; continue; }
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B slopes "family $fam" >/dev/null; sleep 2
  B clearlines "" >/dev/null; B clearlines "" >/dev/null
  B slopes $sl >/dev/null
  B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 5
  ps=$(sl_pieces)
  if [ "$pk" = Shogun ]; then
    # The first two pieces along the run: the cap, then a slope at its level.
    first=$(sed 's/ \([A-Z]*@\)/\n\1/g' <<< "$ps" | awk 'NR > 1 { split($1, a, "[@,/]"); print a[2], a[1], $2 }' | sort -n | head -2 | tr '\n' ' ')
    [[ "$first" =~ ^-?[0-9]+\ END\ (L[0-9]+)\ -?[0-9]+\ SLOPE\ (L[0-9]+) ]] && [ "${BASH_REMATCH[1]}" = "${BASH_REMATCH[2]}" ] \
      && step "climb $pk: the cap's tile slopes from the cap's level ($first)" ok || step "climb $pk: the cap's tile slopes" fail "$first"
  fi
  sl_build || { step "climb $pk slopes=$sl: Build button" fail "no build anchor"; continue; }
  if sl_built; then
    sl_settle $((xa + 1)) $((xb - 1)) $z 60 80
    bad=$(sl_deck $((xa + 1)) $((xb - 1)) $z 60 80 1)
    [ "$bad" = 0 ] && step "climb $pk slopes=$sl: no seam steps over 1 block" ok || step "climb $pk slopes=$sl: no seam steps over 1 block" fail "$bad bad columns; deck $(sl_tops $((xa + 1)) $((xb - 1)) $z 60 80); $ps"
    # Each free end's deck within 1 of the ground just past it (no lip onto the road).
    lips=$(for e in "$((xa - 1)) $xa" "$((xb + 1)) $xb"; do set -- $e; sl_deck $(( $1 < $2 ? $1 : $2 )) $(( $1 < $2 ? $2 : $1 )) $z 60 80 1; done | paste -sd+ | bc)
    [ "$lips" = 0 ] && step "climb $pk slopes=$sl: free ends within 1 of the ground" ok || step "climb $pk slopes=$sl: free ends within 1 of the ground" fail "$(B blocks "$((xa - 1)) 60 $z $((xa + 1)) 80 $z" | tr '\n' '|' | cut -c1-200)"
  else step "climb $pk slopes=$sl: builds" fail "$(B lineinfo)"; fi
  B removeline "$xa $z $xb $z take" >/dev/null; sleep 8; B clearlines "" >/dev/null
done
# Too steep for its length (Caledonia, plain Follow, 6 up over three pieces): flagged, the panel says why.
ans=$(B pack Caledonia)
if [[ "$ans" == "Caledonia of "* ]]; then
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B slopes "family road:infrastructure/roads" >/dev/null; sleep 2
  sl_hill -3530 -4616 -4586 64 19 2 30 3
  B clearlines "" >/dev/null; B slopes off >/dev/null
  B drawline "road -3518,$z -3462,$z" >/dev/null; sleep 5
  [[ "$(sl_pieces)" == *steep=* ]] && step "climb Caledonia: a road too steep for its length is flagged" ok || step "climb Caledonia: too steep flagged" fail "$(sl_pieces)"
  B clearlines "" >/dev/null
  sl_hill -3530 -4616 -4586 64 19 2 30 2
else step "climb steep: Caledonia not in this instance (skipped)" ok; fi
# One-layer road pieces (Shogun's light road, 12 x 1 x 4): never raised over air or cut under the hill. On 2-block
# terraces two pieces long they climb (each low piece raised 1, resting on the land); on 3-block terraces they can't:
# flagged instead.
ans=$(B pack Shogun)
if [[ "$ans" == "Shogun of "* ]]; then
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B slopes "family road:infrastructure/road/light" >/dev/null; sleep 2
  sl_hill -3530 -4616 -4586 64 19 2 30 3
  B clearlines "" >/dev/null; B slopes off >/dev/null
  B drawline "road -3512,$z -3470,$z" >/dev/null; sleep 5
  [[ "$(sl_pieces)" == *steep=* ]] && step "climb Shogun thin: 3-block terraces flagged" ok || step "climb Shogun thin: 3-block terraces flagged" fail "$(sl_pieces)"
  B clearlines "" >/dev/null
  sl_hill -3530 -4616 -4586 64 24 2 30 2
  xa=-3512; xb=-3452
  B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 5
  ps=$(sl_pieces)
  [[ "$ps" != *steep=* ]] && step "climb Shogun thin: 2-block terraces climb unflagged" ok || step "climb Shogun thin: 2-block terraces climb unflagged" fail "$ps"
  if sl_build && sl_built; then
    sleep 3
    bad=$(sl_whole $((xa + 1)) $((xb - 1)) $z 60 80)
    [ "$bad" = 0 ] && step "climb Shogun thin: no deck over air or under the land" ok || step "climb Shogun thin: no deck over air or under the land" fail "$bad columns; deck $(sl_tops $((xa + 1)) $((xb - 1)) $z 60 80); $ps"
  else step "climb Shogun thin: builds" fail "$(B lineinfo)"; fi
  B removeline "$xa $z $xb $z take" >/dev/null; sleep 8; B clearlines "" >/dev/null
  # A gentle hill (1 up every 10): the rigid thin pieces sit as plain Follow ground puts them, never flagged.
  sl_hill -3530 -4616 -4586 64 10 6 30 1
  B drawline "road -3512,$z -3452,$z" >/dev/null; sleep 5
  [[ "$(sl_pieces)" != *steep=* ]] && step "climb Shogun thin: a gentle hill is not flagged" ok || step "climb Shogun thin: a gentle hill is not flagged" fail "$(sl_pieces)"
  B clearlines "" >/dev/null
  sl_hill -3530 -4616 -4586 64 19 2 30 2
else step "climb Shogun thin: pack not in this instance (skipped)" ok; fi
B slopes off >/dev/null
. "$(dirname "${BASH_SOURCE[0]}")/smoke_buried.sh"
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
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
