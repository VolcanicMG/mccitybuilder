#!/bin/bash
# Land left over a road's deck, sourced by tools/smoke_slopes.sh (its helpers): a gentle hill with a 3-wide ridge 2 higher
# across it. A piece stood on its centre's ground and the ridge stayed as a roof over the deck (Shogun's avenue, found
# in the Showcase world). Per set, plain Follow ground and with slopes where the set has them: after Build no column of the
# road's middle row has land as its top block.
# sl_roofs <x0> <x1> <z> <y0> <y1>: the columns whose top block is the land, as "x:y" (a deck buried, or a roof over it).
sl_roofs() {
  B blocks "$1 $4 $3 $2 $5 $3" | awk -v x0="$1" '/^. minecraft:(grass_block|dirt)$/ { land[substr($0, 1, 1)] = 1; next }
    /^y=/ { y = substr($0, 3) + 0; next }
    /^[.#a-zA-Z0-9]+$/ { for (i = 1; i <= length($0); i++) { c = substr($0, i, 1); if (!(i in top) && c != ".") { top[i] = y; tc[i] = c } } n = length($0) }
    END { if (n != want) printf "read %d of %d columns ", n, want; for (i = 1; i <= n; i++) if (!(i in top)) printf "%d:none ", x0 + i - 1; else if (tc[i] in land) printf "%d:%d ", x0 + i - 1, top[i] }' want=$(($2 - $1 + 1)) -
}
echo "== Land over a road's deck (a ridge across a gentle hill)"
z=-4600
for spec in "Shogun|road:infrastructure/avenue|on" "Shogun|road:infrastructure/avenue|off" "Shogun|road:infrastructure/road/light|off" "Colonial|road:infrastructure/roads|off" \
    "Caledonia|road:infrastructure/roads|on" "Caledonia|road:infrastructure/roads|off"; do
  IFS='|' read -r pk fam sl <<< "$spec"
  ans=$(B pack "$pk")
  [[ "$ans" == "$pk of "* ]] || { step "ridge $pk: pack not in this instance (skipped)" ok; continue; }
  sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
  B slopes "family $fam" >/dev/null; sleep 2
  sl_hill -3530 -4616 -4586 64 10 3 30 1
  B cmd "fill -3492 65 -4616 -3490 68 -4586 grass_block" >/dev/null; sleep 1
  B clearlines "" >/dev/null; B clearlines "" >/dev/null
  B slopes $sl >/dev/null
  xa=-3514; xb=-3452
  B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 5; B fillgaps >/dev/null; sleep 2
  ps=$(sl_pieces)
  sl_build || { step "ridge $pk ${fam##*/} slopes=$sl: Build button" fail "no build anchor"; continue; }
  if sl_built; then
    sl_settle $((xa + 1)) $((xb - 1)) $z 60 80
    # Cells no piece covers (a gap at an end) are land rightly.
    bad=$(sl_roofs $((xa + 4)) $((xb - 4)) $z 60 80)
    # A one-layer piece (Shogun's light road, Colonial's, Caledonia's) can't climb the ridge walkably: flagged, and only the ridge itself may stay over it.
    [ "${fam##*/}" != avenue ] && grep -q "steep=" <<< "$ps" && bad=$(tr ' ' '\n' <<< "$bad" | grep -v -e "^-349[0-2]:" -e "^$" | tr '\n' ' ') && bad=${bad% }
    [ -z "$bad" ] && step "ridge $pk ${fam##*/} slopes=$sl: no land over the deck" ok || step "ridge $pk ${fam##*/} slopes=$sl: no land over the deck" fail "$bad; deck $(sl_tops $((xa + 1)) $((xb - 1)) $z 60 80); $ps"
    echo "NOTE  ridge $pk ${fam##*/} slopes=$sl: $(sl_tops $((xa + 1)) $((xb - 1)) $z 60 80) $(grep -o 'steep=[^ ]*' <<< "$ps")"
  else step "ridge $pk ${fam##*/} slopes=$sl: builds" fail "$(B lineinfo)"; fi
  B removeline "$xa $z $xb $z take" >/dev/null; sleep 8; B clearlines "" >/dev/null
done
B slopes off >/dev/null

# A stone wall across the way (higher than the piece's own air, so it would have to rise) isn't land: the road keeps its level under / through it (it climbed over walls and gatehouses).
echo "== A wall across a road's way is not land"
sl_hill -3530 -4616 -4586 64 1 0 40 0
B pack Colonial >/dev/null; sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
B slopes "family road:infrastructure/roads" >/dev/null; sleep 2; B clearlines "" >/dev/null; B clearlines "" >/dev/null
B cmd "fill -3487 65 -4616 -3486 71 -4586 stone_bricks" >/dev/null; B cmd "fill -3470 65 -4601 -3469 71 -4598 oak_log" >/dev/null; sleep 1
B drawline "road -3520,-4600 -3456,-4600" >/dev/null; sleep 5; B fillgaps >/dev/null; sleep 2
n=$(B lineinfo | grep " -3520,-4600>-3456,-4600 " | cut -d' ' -f1)
ys=$(B pieces "$n" | awk 'NF > 4 { print $3 }' | sort -n | uniq | tr '\n' ' '); cnt=$(B pieces "$n" | awk 'NF > 4' | wc -l)
off=$(B pieces "$n" | awk 'NF > 4 { print $3 }' | sort -n | awk 'NR == 1 { lo = $1 } $1 > lo { n++ } END { print n + 0 }')
[ "$cnt" -ge 5 ] && [ "$off" = 0 ] && step "wall across the way: the road keeps its level ($ys)" ok || step "wall across the way: the road keeps its level" fail "$cnt pieces, $off raised: $ys"
B clearlines "" >/dev/null; B clearlines "" >/dev/null

# A T built over the end of an older road, then the older road removed: the T stays whole. (Grass came back inside it, in
# the cells where the T's block had been the old road's already.) Then again with the old road's snapshots gone, as a
# builder's pieces have none.
echo "== Removing a road under a newer joint"
SNAPS=$(ls -d "${G:-$HOME/mcdev/testing-claude}/saves/New World/data/mccitybuilder/snapshots" 2>/dev/null)
# Last, the other order: a piece without a snapshot pasted across an older instant road goes completely.
# One "y row col block" per cell of a blocks answer that isn't natural ground or air.
worked() { awk '/^origin=/ { next } /^. [a-z_0-9]+:/ { id[substr($0, 1, 1)] = $2; next } /^y=/ { y = $0; row = 0; next }
  { row++; for (i = 1; i <= length($0); i++) { b = id[substr($0, i, 1)]; if (b != "" && b !~ /^minecraft:(grass_block|dirt|short_grass)$/) print y, row, i, b } }' <<< "$1" | sort; }
for nosnap in 0 1 2; do
tag=""; [ $nosnap = 1 ] && tag=" (no snapshot)"; [ $nosnap = 2 ] && tag=" (older road)"
sl_hill -3530 -4616 -4586 64 1 0 40 0
ans=$(B pack Colonial); sleep 4; B tool off >/dev/null; B tool road >/dev/null; sleep 6
B slopes "family road:infrastructure/roads" >/dev/null; sleep 2; B clearlines "" >/dev/null; B clearlines "" >/dev/null
z=-4597; zb=
for xa in -3500 -3484 -3468 -3516 -3452; do
  B clearlines "" >/dev/null; B clearlines "" >/dev/null
  B drawline "road $xa,$((z - 10)) $xa,$((z + 10))" >/dev/null; sleep 3
  B lineinfo | grep -q " $xa,$((z - 10))>$xa,$((z + 10)) built=false bad=false.*decision=SEND" && zb=1 && break
done
B clearlines "" >/dev/null; B clearlines "" >/dev/null
[ -n "$zb" ] || step "under a joint: a place for the crossing" fail "$(B lineinfo | tail -3)"
xb=$((xa + 15))
snap0=$(find "$SNAPS" -type f 2>/dev/null | sort)
B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 4; B fillgaps >/dev/null; sleep 2; sl_build; sleep 12
snapA=$(comm -13 <(echo "$snap0") <(find "$SNAPS" -type f 2>/dev/null | sort))
[ "$(B lineinfo | grep -c " $xa,$z>$xb,$z built=true")" = 1 ] || step "under a joint: the first road builds" fail "$(B lineinfo)"
if [ $nosnap = 2 ]; then
  ln=$(B lineinfo | grep " $xa,$z>$xb,$z built=true" | cut -d' ' -f1)
  read -r pp ax ay az pr pb <<< "$(B pieces "$ln" | awk 'NF > 4' | head -1)"
  box="$((ax - 12)) 60 $((az - 12)) $((ax + 12)) 74 $((az + 12))"; rot2=$(((pr % 4 + 1) % 4))
  B cmd "gamerule randomTickSpeed 0" >/dev/null; sleep 1
  w0=$(worked "$(B blocks "$box")"); s1=$(find "$SNAPS" -type f | sort)
  B deco "3 Colonial $pp $ax $ay $az $rot2" >/dev/null; sleep 8
  w1=$(worked "$(B blocks "$box")"); f2=$(comm -13 <(echo "$s1") <(find "$SNAPS" -type f | sort))
  while read -r f; do [ -n "$f" ] && rm -f "$f"; done <<< "$f2"
  B deco "7 Colonial $pp $ax $ay $az $rot2" >/dev/null; sleep 8
  w2=$(worked "$(B blocks "$box")"); own=$(comm -13 <(echo "$w0") <(echo "$w1")); left=$(comm -12 <(echo "$own") <(echo "$w2") | grep -c .)
  echo "NOTE  under a joint$tag: $pp $ax $ay $az $pr; $(grep -c . <<< "$w0") cells -> $(grep -c . <<< "$w1") -> $(grep -c . <<< "$w2"), $(grep -c . <<< "$own") its own"
  [ -n "$f2" ] && [ "$(grep -c . <<< "$own")" -gt 10 ] && [ "$left" = 0 ] && step "under a joint$tag: a piece without a snapshot across it goes completely" ok || step "under a joint$tag: a piece without a snapshot across it goes completely" fail "$left left: $(comm -12 <(echo "$own") <(echo "$w2") | head -5 | tr '\n' ' ')"
  B removeline "$xa $z $xb $z take" >/dev/null; sleep 8; B cmd "gamerule randomTickSpeed 3" >/dev/null; B clearlines "" >/dev/null; B clearlines "" >/dev/null
  continue
fi
r=$(B drawline "road $xa,$((z - 10)) $xa,$((z + 10))"); sleep 4; B fillgaps >/dev/null; sleep 2; li=$(B lineinfo | grep "built=false"); sl_build; sleep 15
if [ $nosnap = 1 ]; then
  [ -n "$snapA" ] || step "under a joint$tag: the old road's snapshots found" fail "in $SNAPS"
  while read -r f; do [ -n "$f" ] && rm -f "$f"; done <<< "$snapA"
fi
# The T's whole box (the road removed ends under it).
tb=$(for i in $(seq 0 $(($(B lineinfo | grep -c '^[0-9]') - 1))); do B pieces "$i"; done | grep -i junction | sed -n 's/.*box=\[\(.*\)\]/\1/p' | awk -F, -v x="$xa" -v z="$z" '$1 <= x && $3 >= x && $2 <= z && $4 >= z' | head -1)
IFS=, read -r tx0 tz0 tx1 tz1 <<< "$tb"
box="${tx0:-$((xa - 4))} 62 ${tz0:-$((z - 4))} ${tx1:-$xa} 72 ${tz1:-$((z + 4))}"
[ -n "$tb" ] || step "under a joint$tag: the T's box" fail "no junction piece at $xa,$z"
# (Grass spreading on its own would read as a change.)
B cmd "gamerule randomTickSpeed 0" >/dev/null; sleep 1
tee0=$(B blocks "$box"); ov=$(B overlaps | head -1)
B removeline "$xa $z $xb $z take" >/dev/null; sleep 12
tee1=$(B blocks "$box"); left=$(B lineinfo | grep -c " $xa,$z>$xb,$z built=true")
echo "NOTE  under a joint$tag: $r; $li; box $box; overlaps $ov; still there $left"
[ -n "$li" ] && [ "$left" = 0 ] && [ "$(wc -l <<< "$tee0")" -gt 20 ] && [ "$tee0" = "$tee1" ] && step "under a joint$tag: removing the older road leaves the T whole" ok || step "under a joint$tag: removing the older road leaves the T whole" fail "$r $(head -12 <<< "$tee0" | grep minecraft; diff <(echo "$tee0") <(echo "$tee1") | head -20 | tr '\n' ' ')"
B removeline "$xa $((z - 10)) $xa $z take" >/dev/null; B removeline "$xa $z $xa $((z + 10)) take" >/dev/null; sleep 10
tee2=$(B blocks "$box")
n2=$(worked "$tee2" | grep -c .)
[ -n "$tee2" ] && [ "$n2" = 0 ] && step "under a joint$tag: then the T removed, nothing of either road is left" ok || step "under a joint$tag: then the T removed, nothing of either road is left" fail "$n2 left: $(worked "$tee2" | head -5 | tr '\n' ' ')"
B cmd "gamerule randomTickSpeed 3" >/dev/null; B clearlines "" >/dev/null
done
sl_hill -3530 -4616 -4586 64 19 2 30 2
