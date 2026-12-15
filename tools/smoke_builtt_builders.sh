#!/bin/bash
# The built T / cross in Builders mode, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_builtt_builders.sh   (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# No builder citizen is driven: the bridge's /orderrun stands in for one (clear = its CLEAR stage, full = the whole
# order, cancel = the queue's cancel). Steps: a straight road ordered and built; a T into its middle orders the new
# pieces ("... (replaces road)"), the deck unchanged while they wait; the T's order stopped after its clear and
# cancelled is ordered again; the orders built one at a time with the deck probed after each (no hole); then the cross,
# one of its orders cancelled before it started (not ordered again, no hole). Screenshots builtT-builder-queue /
# -after / -cross / -unbuilt-queue / -unbuilt-after (bridge screenshots dir). Then a T into a road placed but not yet
# built: refused while its orders are started (/orderrun start), else its orders swapped for the replacement. Cleanup in Instant mode.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  BB_STANDALONE=1
fi

bb_field() { B lineinfo | sed -n "s/^$1 .* $2=\([^ ]*\).*/\1/p"; }
bb_index() { B lineinfo | sed -n "s/^\([0-9]*\) $1 $2>$3 .*/\1/p" | head -1; }
bb_build() { local c; c=$(B anchor build); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }
bb_wait() { local i k; for i in $(seq 60); do k=$(bb_index "$1" "$2" "$3"); [ -n "$k" ] && [ "$(bb_field "$k" built)" = true ] && return 0; [ $((i % 10)) = 0 ] && bb_build; sleep 1; done; return 1; }
bb_tops() {
  B blocks "$1 $4 $3 $2 $5 $3" | awk -v n=$(($2 - $1 + 1)) '
    /^y=/ { y = substr($0, 3); next }
    length($0) == n { for (i = 1; i <= n; i++) if (substr($0, i, 1) != "." && !(i in top)) top[i] = y }
    END { for (i = 1; i <= n; i++) printf "%s ", (i in top ? top[i] : "-"); print "" }'
}
bb_holes() { awk -v a="$1" -v b="$2" 'BEGIN { n = split(a, x, " "); split(b, y, " "); h = 0; for (i = 1; i <= n; i++) if (x[i] != "-" && (y[i] == "-" || y[i] + 0 < x[i] + 0)) h++; print h }'; }
# bb_orders <x0> <z0> <x1> <z1> [name grep]: "id x z name" of the open BUILD orders anchored in the box.
bb_orders() {
  B orders | awk -v x0="$1" -v z0="$2" -v x1="$3" -v z1="$4" '$2 == "BUILD" { x = $3 + 0; z = $5 + 0; n = ""; for (i = 1; i <= NF; i++) if ($i ~ /^name=/) n = substr($i, 6)
    if (x >= x0 && x <= x1 && z >= z0 && z <= z1) print $1, x, z, n }' | grep -- "${5:-}"
}
bb_probe() { bb_holes "$tops0" "$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))"; }

echo "== Built T in Builders mode (orders, no hole)"
B pack "Minecolonies Original" >/dev/null; sleep 2
# BB_MODE=INSTANT runs the same steps in Instant (no orders: tells a site problem from a mode one).
B cmd "gamemode creative" >/dev/null; B materials "mode ${BB_MODE:-BUILDERS}" >/dev/null; sleep 1
B tool off >/dev/null; B tool road >/dev/null; sleep 1
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ] || [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "builder T: no player or road set (skipped)" ok
else
  set -- $pos; px=$1; py=$2; pz=$3
  site=""
  for off in "-60 70" "60 70" "0 70" "-70 0" "70 0" "100 -40" "-100 40" "0 -70" "60 -70" "-60 -70"; do
    set -- $off; cx=$((px + $1)); cz=$((pz + $2))
    [ "$(B openarea "$((cx - 22)) $((cz - 22)) $((cx + 22)) $((cz + 16))")" = open ] && { site="$cx $cz"; break; }
  done
  if [ -z "$site" ]; then skips=$((skips + 1)); echo "SKIP  builder T: no open ground near the player"
  else
    set -- $site; cx=$1; cz=$2
    box="$((cx - 24)) $((cz - 24)) $((cx + 24)) $((cz + 24))"
    gy=$(B ground "$cx $cz"); [[ "$gy" =~ ^-?[0-9]+$ ]] || gy=$py
    B camera "$cx $cz $((gy + 38)) 0 75" >/dev/null; sleep 1
    a="$((cx - 18)),$cz"; b="$((cx + 18)),$cz"
    # The land as it is, kept deep underground (vanilla clone; above it the planner would take the copy for the ground):
    # taking down what builders built leaves the land they cut away (their pieces have no snapshot, only match-and-refill),
    # so the second part gets it back to build on the same land. The test world is a fresh copy per launch.
    land="$((cx - 24)) $((gy - 6)) $((cz - 22)) $((cx + 24)) $((gy + 8)) $((cz + 16))"; set -- $land; deep=$((-50 - $2))
    B cmd "clone $land $1 $(($2 + deep)) $3" >/dev/null; landPre=$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 6)) $((gy + 8)))
    B drawline "road $a $b" >/dev/null; sleep 1.5
    if ! bb_build || ! bb_wait road "$a" "$b"; then step "builder T: the straight road is ordered" fail "$(B lineinfo | tail -3)"
    else
      sleep 2
      n=0; for id in $(bb_orders $box | cut -d' ' -f1); do B orderrun "$id full" >/dev/null; n=$((n + 1)); done
      [ "$n" -gt 0 ] && step "builder T: the straight road ordered ($n orders) and built by the stand-in builder" ok || step "builder T: the straight road ordered" fail "no orders: $(B orders | tail -3)"
      sleep 2
      tops0=$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
      ov0=$(B overlaps | cut -d' ' -f1)
      B drawline "road $cx,$((cz + 14)) $cx,$cz" >/dev/null; sleep 2
      k=$(bb_index road "$cx,$((cz + 14))" "$cx,$cz")
      [ -n "$k" ] && [ "$(bb_field "$k" decision)" = SEND ] && [ "$(bb_field "$k" replaced)" -gt 0 ] \
        && step "builder T: a T into the built road is SEND in Builders mode (replaces $(bb_field "$k" replaced))" ok || step "builder T: the T is SEND in Builders mode" fail "$(B lineinfo)"
      if bb_build && bb_wait road "$cx,$((cz + 14))" "$cx,$cz"; then
        sleep 2
        rep=$(bb_orders $box "replaces_road")
        [ -n "$rep" ] && step "builder T: replacement orders queued: $(echo "$rep" | awk '{print $4}' | sort | uniq -c | tr -s ' \n' ' ')" ok \
          || step "builder T: replacement orders queued" fail "$(B orders | tail -5)"
        [ "$(bb_probe)" = 0 ] && step "builder T: the deck is unchanged while the orders wait" ok || step "builder T: the deck is unchanged while the orders wait" fail "$(bb_probe) holes"
        B screenshot builtT-builder-queue >/dev/null
        # The T's order stopped after its clear stage and cancelled: ordered again (the watch runs every 2 s).
        tj=$(echo "$rep" | grep -i 'T_junction' | head -1); set -- $tj; tid=$1; tx=$2; tz=$3
        if [ -n "$tid" ]; then
          B orderrun "$tid clear" >/dev/null; B orderrun "$tid cancel" >/dev/null; sleep 5
          again=$(bb_orders $box "replaces_road" | awk -v x="$tx" -v z="$tz" -v id="$tid" '$2 == x && $3 == z && $1 != id')
          [ -n "$again" ] && step "builder T: the T's order cancelled partway is ordered again" ok || step "builder T: the T's order cancelled partway is ordered again" fail "$(B orders | tail -5)"
        else step "builder T: a T junction order to cancel" fail "$rep"; fi
        # The rest one at a time, the deck probed after each.
        worst=0; built=0
        for id in $(bb_orders $box "replaces_road" | cut -d' ' -f1); do
          B orderrun "$id full" >/dev/null; built=$((built + 1)); sleep 0.5; h=$(bb_probe); [ "$h" -gt "$worst" ] && worst=$h
        done
        [ "$built" -gt 0 ] && [ "$worst" = 0 ] && step "builder T: $built orders built one by one, no hole after any" ok || step "builder T: no hole between orders" fail "built $built, worst $worst holes"
        sleep 3
        [ -z "$(bb_orders $box "replaces_road")" ] && step "builder T: no replacement order left (none ordered again once built)" ok || step "builder T: no replacement order left" fail "$(bb_orders $box)"
        # The branch's own straights (plain orders) too.
        for id in $(bb_orders $box | cut -d' ' -f1); do B orderrun "$id full" >/dev/null; done; sleep 1
        k=$(bb_index road "$cx,$((cz + 14))" "$cx,$cz")
        [[ "$(bb_field "$k" joints)" == *TEE* ]] && [ "$(bb_probe)" = 0 ] && [ "$(B overlaps | cut -d' ' -f1)" = "$ov0" ] \
          && step "builder T: the T stands, deck continuous, no duplicated pieces" ok || step "builder T: the T stands, deck continuous" fail "holes $(bb_probe), overlaps $(B overlaps) vs $ov0; $(B lineinfo)"
        B screenshot builtT-builder-after >/dev/null
        # The T as built here: the same T on the once-unbuilt road below must stand exactly as high.
        topsT=$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
        # The cross: one of its orders cancelled before the builder touched it: not ordered again, no hole.
        B drawline "road $cx,$((cz - 20)) $cx,$cz" >/dev/null; sleep 2
        k2=$(bb_index road "$cx,$((cz - 20))" "$cx,$cz")
        [ -n "$k2" ] && [ "$(bb_field "$k2" decision)" = SEND ] && step "builder T: the cross onto the built T is SEND" ok \
          || step "builder T: the cross onto the built T is SEND" fail "$(B badpieces | head -5 | tr '\n' '|') $(B overlaps) $(B lineinfo | tail -2 | tr '\n' '|')"
        if bb_build && bb_wait road "$cx,$((cz - 20))" "$cx,$cz"; then
          sleep 2
          rep=$(bb_orders $box "replaces_road")
          other=$(echo "$rep" | grep -v 'Crossroads' | head -1)
          if [ -n "$other" ]; then
            set -- $other; B orderrun "$1 cancel" >/dev/null; sleep 5
            [ -z "$(bb_orders $box | awk -v x="$2" -v z="$3" -v n="$4" '$2 == x && $3 == z && $4 == n')" ] && [ "$(bb_probe)" = 0 ] \
              && step "builder T: an order cancelled before it started isn't ordered again, no hole" ok || step "builder T: an untouched cancel" fail "cancelled [$other] holes $(bb_probe) tops [$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))] vs [$tops0]; orders [$(bb_orders $box | tr "\n" "|")]"
          else skips=$((skips + 1)); echo "SKIP  builder T: the cross had no refill order to cancel ($rep)"; fi
          worst=0
          for id in $(bb_orders $box "replaces_road" | cut -d' ' -f1); do B orderrun "$id full" >/dev/null; sleep 0.5; h=$(bb_probe); [ "$h" -gt "$worst" ] && worst=$h; done
          sleep 3
          k2=$(bb_index road "$cx,$((cz - 20))" "$cx,$cz")
          [[ "$(bb_field "$k2" joints)" == *CROSS* ]] && [ "$worst" = 0 ] && [ "$(bb_probe)" = 0 ] \
            && step "builder T: the cross built order by order, no hole" ok || step "builder T: the cross built order by order" fail "worst $worst; $(B lineinfo)"
          for id in $(bb_orders $box | cut -d' ' -f1); do B orderrun "$id full" >/dev/null; done
          B screenshot builtT-builder-cross >/dev/null
        else step "builder T: the cross is ordered" fail "$(B lineinfo)"; fi
      else step "builder T: the T is ordered" fail "$(B lineinfo)"; fi
      # Cleanup (Instant): every segment there taken down.
      B materials "mode INSTANT" >/dev/null; sleep 1
      for seg in "$cx $((cz - 20)) $cx $cz" "$cx $((cz + 14)) $cx $cz" "$((cx - 18)) $cz $cx $cz" "$cx $cz $((cx + 18)) $cz" "$((cx - 18)) $cz $((cx + 18)) $cz"; do
        B removeline "$seg take" >/dev/null; sleep 4
      done
      # The land back as it was before the first part (the builders' cuts stay after their pieces are taken down).
      set -- $land; sleep 4
      B cmd "clone $1 $(($2 + deep)) $3 $4 $(($5 + deep)) $6 $1 $2 $3" >/dev/null; sleep 1
      landNow=$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 6)) $((gy + 8)))
      [ "$landNow" = "$landPre" ] && step "builder T: the land put back for the second part" ok || step "builder T: the land put back for the second part" fail "[$landNow] vs [$landPre]"
      # A T into a road placed but not built yet (its orders still open). Started orders: refused, nothing changes.
      # Unstarted: their orders go, the replacement is ordered in their place, and building everything gives the T.
      B materials "mode ${BB_MODE:-BUILDERS}" >/dev/null; sleep 1
      B drawline "road $a $b" >/dev/null; sleep 1.5
      if bb_build && bb_wait road "$a" "$b"; then
        sleep 2
        ids0=$(bb_orders $box | cut -d' ' -f1 | sort)
        for id in $ids0; do B orderrun "$id start" >/dev/null; done
        B drawline "road $cx,$((cz + 14)) $cx,$cz" >/dev/null; sleep 2; bb_build; sleep 6
        k=$(bb_index road "$cx,$((cz + 14))" "$cx,$cz")
        [ -n "$k" ] && [ "$(bb_field "$k" built)" = false ] && [ "$(bb_orders $box | cut -d' ' -f1 | sort)" = "$ids0" ] \
          && step "builder T: a T into a road whose orders a builder started is refused, its orders untouched" ok \
          || step "builder T: a T into a road being built is refused" fail "built=$(bb_field "$k" built); orders [$(bb_orders $box | tr '\n' '|')] vs [$ids0]"
        B removeline "$cx $((cz + 14)) $cx $cz" >/dev/null; sleep 1
        for id in $ids0; do B orderrun "$id unstart" >/dev/null; done
        B drawline "road $cx,$((cz + 14)) $cx,$cz" >/dev/null; sleep 2
        if bb_build && bb_wait road "$cx,$((cz + 14))" "$cx,$cz"; then
          sleep 2
          now=$(bb_orders $box)
          gone=$(comm -23 <(echo "$ids0") <(echo "$now" | cut -d' ' -f1 | sort) | wc -l)
          [ "$gone" -gt 0 ] && echo "$now" | grep -q 'replaces_road' \
            && step "builder T: into an unbuilt road: $gone of its orders cancelled, replacement orders queued in their place" ok \
            || step "builder T: into an unbuilt road: orders swapped" fail "gone $gone; [$(echo "$now" | tr '\n' '|')]"
          B screenshot builtT-builder-unbuilt-queue >/dev/null
          for id in $(bb_orders $box | cut -d' ' -f1); do B orderrun "$id full" >/dev/null; done; sleep 3
          k=$(bb_index road "$cx,$((cz + 14))" "$cx,$cz")
          [[ "$(bb_field "$k" joints)" == *TEE* ]] && [ "$(bb_holes "${topsT:-}" "$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))")" = 0 ] \
            && [ -z "$(bb_orders $box)" ] && step "builder T: built, the T stands, its deck as high as the T built from a finished road" ok \
            || step "builder T: the T on the once-unbuilt road" fail "$(bb_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6))) vs [${topsT:-}]; $(bb_orders $box | tr '\n' '|')"
          B screenshot builtT-builder-unbuilt-after >/dev/null
        else step "builder T: the T into an unbuilt road is ordered" fail "$(B lineinfo | tail -3)"; fi
      else step "builder T: the unbuilt straight is ordered" fail "$(B lineinfo | tail -3)"; fi
      B materials "mode INSTANT" >/dev/null; sleep 1
      for seg in "$cx $((cz + 14)) $cx $cz" "$((cx - 18)) $cz $cx $cz" "$cx $cz $((cx + 18)) $cz" "$((cx - 18)) $cz $((cx + 18)) $cz"; do
        B removeline "$seg take" >/dev/null; sleep 4
      done
      # The land as found, and its copy gone.
      set -- $land; B cmd "clone $1 $(($2 + deep)) $3 $4 $(($5 + deep)) $6 $1 $2 $3" >/dev/null; B cmd "fill $1 $(($2 + deep)) $3 $4 $(($5 + deep)) $6 stone" >/dev/null
    fi
  fi
  B materials "mode INSTANT" >/dev/null
  B tool off >/dev/null
fi
if [ -n "${BB_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
