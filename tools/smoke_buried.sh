#!/bin/bash
# Land left over a road's deck, sourced by tools/smoke_slopes.sh (its helpers): a gentle hill with a 3-wide ridge 2 higher
# across it. A piece stood on its centre's ground and the ridge stayed as a roof over the deck (Shogun's avenue, found
# in the Showcase world). Per set, plain Follow ground and with slopes where the set has them: after Build no column of the
# road's middle row has land as its top block.
# sl_roofs <x0> <x1> <z> <y0> <y1>: the columns whose top block is the land, as "x:y" (a deck buried, or a roof over it).
sl_roofs() {
  B blocks "$1 $4 $3 $2 $5 $3" | awk -v x0="$1" '/^. minecraft:(grass_block|dirt)$/ { land[substr($0, 1, 1)] = 1; next }
    /^y=/ { y = substr($0, 3) + 0; next }
    /^[.#a-z]+$/ { for (i = 1; i <= length($0); i++) { c = substr($0, i, 1); if (!(i in top) && c != ".") { top[i] = y; tc[i] = c } } n = length($0) }
    END { for (i = 1; i <= n; i++) if (tc[i] in land) printf "%d:%d ", x0 + i - 1, top[i] }'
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
    # A one-layer piece can't climb the ridge walkably: flagged, and only the ridge itself may stay over it.
    grep -q "steep=" <<< "$ps" && bad=$(tr ' ' '\n' <<< "$bad" | grep -v -e "^-349[0-2]:" -e "^$" | tr '\n' ' ') && bad=${bad% }
    [ -z "$bad" ] && step "ridge $pk ${fam##*/} slopes=$sl: no land over the deck" ok || step "ridge $pk ${fam##*/} slopes=$sl: no land over the deck" fail "$bad; deck $(sl_tops $((xa + 1)) $((xb - 1)) $z 60 80); $ps"
    echo "NOTE  ridge $pk ${fam##*/} slopes=$sl: $(sl_tops $((xa + 1)) $((xb - 1)) $z 60 80) $(grep -o 'steep=[^ ]*' <<< "$ps")"
  else step "ridge $pk ${fam##*/} slopes=$sl: builds" fail "$(B lineinfo)"; fi
  B removeline "$xa $z $xb $z take" >/dev/null; sleep 8; B clearlines "" >/dev/null
done
B slopes off >/dev/null

# A T built over the end of an older road, then the older road removed: the T stays whole. (Grass came back inside it, in
# the cells where the T's block had been the old road's already.)
echo "== Removing a road under a newer joint"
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
B drawline "road $xa,$z $xb,$z" >/dev/null; sleep 4; B fillgaps >/dev/null; sleep 2; sl_build; sleep 12
[ "$(B lineinfo | grep -c " $xa,$z>$xb,$z built=true")" = 1 ] || step "under a joint: the first road builds" fail "$(B lineinfo)"
r=$(B drawline "road $xa,$((z - 10)) $xa,$((z + 10))"); sleep 4; B fillgaps >/dev/null; sleep 2; li=$(B lineinfo | grep "built=false"); sl_build; sleep 15
# The T's own cells on the side away from the removed road, up to its middle column.
box="$((xa - 4)) 62 $((z - 4)) $xa 72 $((z + 4))"
# (Grass spreading on its own would read as a change.)
B cmd "gamerule randomTickSpeed 0" >/dev/null; sleep 1
tee0=$(B blocks "$box"); ov=$(B overlaps | head -1)
B removeline "$xa $z $xb $z take" >/dev/null; sleep 12
tee1=$(B blocks "$box"); left=$(B lineinfo | grep -c " $xa,$z>$xb,$z built=true")
echo "NOTE  under a joint: $r; $li; overlaps $ov; still there $left"
[ -n "$li" ] && [ "$left" = 0 ] && [ "$tee0" = "$tee1" ] && step "under a joint: removing the older road leaves the T whole" ok || step "under a joint: removing the older road leaves the T whole" fail "$r $(head -12 <<< "$tee0" | grep minecraft; diff <(echo "$tee0") <(echo "$tee1") | head -20 | tr '\n' ' ')"
B cmd "gamerule randomTickSpeed 3" >/dev/null
B removeline "$xa $((z - 10)) $xa $z take" >/dev/null; B removeline "$xa $z $xa $((z + 10)) take" >/dev/null; sleep 10; B clearlines "" >/dev/null
sl_hill -3530 -4616 -4586 64 19 2 30 2
