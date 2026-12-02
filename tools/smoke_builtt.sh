#!/bin/bash
# A T into the middle of a BUILT road, then the other side made a cross, sourced by tools/smoke.sh; standalone against a
# running bridge client:  bash tools/smoke_builtt.sh   (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# Steps (Instant): build a straight road; draw a T into its middle: the preview isn't red, it builds, the deck along the
# old road has no hole (each column's top as before or higher), no two pieces overlap, the T piece is there; then the
# other side: the cross replaced the T; both branches removed, the through road stays continuous. Refusals: a wall T onto the built road replaces nothing (no split), a road
# straight across it is refused. Screenshots builtT-before / -after / -cross (bridge screenshots dir).
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  BT_STANDALONE=1
fi

bt_field() { B lineinfo | sed -n "s/^$1 .* $2=\([^ ]*\).*/\1/p"; }
bt_index() { B lineinfo | sed -n "s/^\([0-9]*\) $1 $2>$3 .*/\1/p" | head -1; }
bt_build() { local c; c=$(B anchor build); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }
# bt_wait <tool> <a> <b>: up to 120 s for the segment a>b to be a built record (Build pressed again every 10 s).
bt_wait() { local i k; for i in $(seq 120); do k=$(bt_index "$1" "$2" "$3"); [ -n "$k" ] && [ "$(bt_field "$k" built)" = true ] && return 0; [ $((i % 10)) = 0 ] && bt_build; sleep 1; done; return 1; }
# bt_tops <x0> <x1> <z> <y0> <y1>: per column along x, the highest non-air y in y0..y1 ("-" = none).
bt_tops() {
  B blocks "$1 $4 $3 $2 $5 $3" | awk -v n=$(($2 - $1 + 1)) '
    /^y=/ { y = substr($0, 3); next }
    length($0) == n { for (i = 1; i <= n; i++) if (substr($0, i, 1) != "." && !(i in top)) top[i] = y }
    END { for (i = 1; i <= n; i++) printf "%s ", (i in top ? top[i] : "-"); print "" }'
}
# bt_voids <before tops> <x0> <x1> <z> <y0> <y1>: air cells in each column between its old top and its new top (a void
# under a joint standing a block above the old deck).
bt_voids() {
  B blocks "$2 $5 $4 $3 $6 $4" | awk -v n=$(($3 - $2 + 1)) -v t="$1" '
    BEGIN { split(t, old, " ") }
    /^y=/ { y = substr($0, 3) + 0; next }
    length($0) == n { for (i = 1; i <= n; i++) { c = substr($0, i, 1); if (c != "." && !(i in top)) top[i] = y; if (c == ".") air[i, y] = 1 } }
    END { v = 0; for (i = 1; i <= n; i++) if (old[i] != "-" && (i in top)) for (y = old[i]; y < top[i]; y++) if ((i, y) in air) v++; print v }'
}
# bt_holes <before> <after>: columns whose top dropped (a hole) or went missing.
bt_holes() { awk -v a="$1" -v b="$2" 'BEGIN { n = split(a, x, " "); split(b, y, " "); h = 0; for (i = 1; i <= n; i++) if (x[i] != "-" && (y[i] == "-" || y[i] + 0 < x[i] + 0)) h++; print h }'; }
# bt_settle: until the road row's tops stop changing (two reads 2 s apart alike, up to ~40 s). A segment counts as built
# once its batch is accepted, but the server pastes piece after piece after that (slowly on a headless client).
bt_settle() {
  local a b i
  a=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
  for i in $(seq 20); do sleep 2; b=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6))); [ "$a" = "$b" ] && return; a=$b; done
}

echo "== Built T (a T into a built road, then a cross)"
B pack "Minecolonies Original" >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; sleep 1
B tool off >/dev/null; B tool road >/dev/null; sleep 1
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ] || [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "built T: no player or road set (skipped)" ok
else
  set -- $pos; px=$1; py=$2; pz=$3
  # Open ground for a 41 x 31 box (the road east-west, the branches north and south).
  site=""
  for off in "0 -70" "60 -70" "-60 -70" "70 0" "-70 0" "0 70" "60 70" "-60 70" "100 -40" "-100 40"; do
    set -- $off; cx=$((px + $1)); cz=$((pz + $2))
    [ "$(B openarea "$((cx - 22)) $((cz - 22)) $((cx + 22)) $((cz + 16))")" = open ] && { site="$cx $cz"; break; }
  done
  if [ -z "$site" ]; then skips=$((skips + 1)); echo "SKIP  built T: no open ground near the player"
  else
    set -- $site; cx=$1; cz=$2; crossed=""
    gy=$(B ground "$cx $cz"); [[ "$gy" =~ ^-?[0-9]+$ ]] || gy=$py
    B camera "$cx $cz $((gy + 38)) 0 75" >/dev/null; sleep 1
    a="$((cx - 18)),$cz"; b="$((cx + 18)),$cz"
    topsPre=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
    ans=$(B drawline "road $a $b"); sleep 1.5
    if ! bt_build || ! bt_wait road "$a" "$b"; then step "built T: the straight road builds" fail "$ans; $(B lineinfo | tail -3)"
    else
      step "built T: the straight road builds" ok
      bt_settle
      tops0=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
      ov0=$(B overlaps | cut -d' ' -f1)
      B screenshot builtT-before >/dev/null
      # The preview: start south of the road, hover its middle (the T snap).
      B tool off >/dev/null; B tool road >/dev/null; sleep 0.5
      for c in "$cx $((cz + 14)) click" "$cx $cz hover"; do
        set -- $c; s=$(B project "$1.5 $gy $2.5"); g=$(B pick "$s" | awk -F', ' '{print $2}'); s=$(B project "$1.5 $((g + 1)) $2.5")
        B mouse "move $s" >/dev/null; sleep 0.8; [ "$3" = click ] && { B mouse "click $s" >/dev/null; sleep 0.8; }
      done
      sleep 1.5; info=$(B lineinfo)
      B screenshot builtT-preview >/dev/null
      [[ "$info" == "liveClash=false"* ]] && step "built T: the live T over the built road isn't red" ok || step "built T: the live T over the built road isn't red" fail "$(head -1 <<< "$info")"
      B key escape >/dev/null; B key escape >/dev/null; sleep 1
      # Drop it: the branch ends on the road's body, which splits into two built halves.
      ans=$(B drawline "road $cx,$((cz + 14)) $cx,$cz"); sleep 2
      k=$(bt_index road "$cx,$((cz + 14))" "$cx,$cz")
      [ -n "$k" ] && [ "$(bt_field "$k" decision)" = SEND ] && [ "$(bt_field "$k" bad)" = false ] && [ "$(bt_field "$k" replaced)" -gt 0 ] && [[ "$(bt_field "$k" joints)" == *TEE* ]] \
        && step "built T: dropped, SEND, replaces $(bt_field "$k" replaced) built piece(s)" ok || step "built T: dropped T replaces built pieces" fail "$ans; $(B lineinfo)"
      [ -n "$(bt_index road "$a" "$cx,$cz")" ] && [ -n "$(bt_index road "$cx,$cz" "$b")" ] && step "built T: the built road split at the T, both halves built" ok \
        || step "built T: the built road split at the T" fail "$(B lineinfo)"
      if bt_build && bt_wait road "$cx,$((cz + 14))" "$cx,$cz"; then
        step "built T: the T builds" ok
        bt_settle
        tops1=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
        holes=$(bt_holes "$tops0" "$tops1")
        [ "$holes" = 0 ] && step "built T: the deck is continuous across the old road" ok || step "built T: the deck is continuous across the old road" fail "$holes holes: before [$tops0] after [$tops1]"
        voids=$(bt_voids "$tops0" $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
        [ "$voids" = 0 ] && step "built T: no air under the T or its refill (old top to new top)" ok || step "built T: no air under the T or its refill" fail "$voids air cells; before [$tops0] after [$tops1]"
        ov1=$(B overlaps)
        [ "${ov1%% *}" = "$ov0" ] && step "built T: no duplicated pieces (overlapping boxes $ov0)" ok || step "built T: no duplicated pieces" fail "before $ov0, after $ov1"
        k=$(bt_index road "$cx,$((cz + 14))" "$cx,$cz")
        [[ "$(bt_field "$k" joints)" == *TEE* ]] && step "built T: the T piece is there" ok || step "built T: the T piece is there" fail "$(B lineinfo)"
        B screenshot builtT-after >/dev/null
        # The other side: a branch from the north onto the built T makes it a cross.
        ans=$(B drawline "road $cx,$((cz - 20)) $cx,$cz"); sleep 2
        k2=$(bt_index road "$cx,$((cz - 20))" "$cx,$cz")
        [ -n "$k2" ] && [ "$(bt_field "$k2" bad)" = false ] && [[ "$(bt_field "$k2" joints)" == *CROSS* ]] && step "built T: a branch on its open side plans a cross" ok \
          || step "built T: a branch on its open side plans a cross" fail "$ans; $(B lineinfo)"
        if bt_build && bt_wait road "$cx,$((cz - 20))" "$cx,$cz"; then
          bt_settle
          k=$(bt_index road "$cx,$((cz + 14))" "$cx,$cz"); k2=$(bt_index road "$cx,$((cz - 20))" "$cx,$cz")
          [[ "$(bt_field "$k2" joints)" == *CROSS* && "$(bt_field "$k" joints)" != *TEE* ]] && step "built T: the cross replaced the T" ok \
            || step "built T: the cross replaced the T" fail "$(B lineinfo)"
          tops2=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
          [ "$(bt_holes "$tops0" "$tops2")" = 0 ] && [ "$(bt_voids "$tops0" $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))" = 0 ] \
            && step "built T: the deck is continuous under the cross, no air under it" ok || step "built T: the deck is continuous under the cross" fail "before [$tops0] after [$tops2]"
          ov2=$(B overlaps)
          [ "${ov2%% *}" = "$ov0" ] && step "built T: no duplicated pieces after the cross" ok || step "built T: no duplicated pieces after the cross" fail "before $ov0, after $ov2"
          B screenshot builtT-cross >/dev/null
          # Removing the branches (Del on a built segment): the joint stays with the through road, its refill too: no hole.
          B removeline "$cx $((cz - 20)) $cx $cz take" >/dev/null; sleep 6
          B removeline "$cx $((cz + 14)) $cx $cz take" >/dev/null; sleep 6; bt_settle
          tops3=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
          [ -z "$(bt_index road "$cx,$((cz + 14))" "$cx,$cz")" ] && [ "$(bt_holes "$tops0" "$tops3")" = 0 ] \
            && step "built T: branches removed, the through road stays continuous" ok || step "built T: branches removed, the through road stays continuous" fail "before [$tops0] after [$tops3]; $(B lineinfo)"
          B screenshot builtT-removed >/dev/null
          crossed=1
        else step "built T: the cross builds" fail "$(B lineinfo)"; fi
      else step "built T: the T builds" fail "$(B lineinfo)"; fi
      # Refusals: a wall T onto the built road replaces nothing; a road straight across it is refused.
      B tool off >/dev/null; B tool wall >/dev/null; sleep 1
      if [ "$(B rolepanel off)" != "rolepanel=off family=null" ]; then
        B drawline "wall $((cx + 9)),$((cz + 14)) $((cx + 9)),$cz" >/dev/null; sleep 2
        kw=$(bt_index wall "$((cx + 9)),$((cz + 14))" "$((cx + 9)),$cz")
        # Another tool never replaces: no split of the road there, nothing replaced (red only where its blocks clash).
        [ -n "$kw" ] && [ "$(bt_field "$kw" replaced)" = 0 ] && ! B lineinfo | grep -q " road [^ ]*>$((cx + 9)),$cz \| road $((cx + 9)),$cz>" \
          && step "built T: a wall T onto the built road replaces nothing (bad=$(bt_field "$kw" bad))" ok || step "built T: a wall T onto the built road replaces nothing" fail "$(B lineinfo)"
        B removeline "$((cx + 9)) $((cz + 14)) $((cx + 9)) $cz" >/dev/null; sleep 1
      fi
      B tool off >/dev/null; B tool road >/dev/null; sleep 1
      ans=$(B drawline "road $((cx + 10)),$((cz + 12)) $((cx + 10)),$((cz - 12))")
      [[ "$ans" == refused* ]] && step "built T: a straight across the built road is refused ($ans)" ok || step "built T: a straight across the built road is refused" fail "$ans; $(B lineinfo)"
      if [ -n "${crossed:-}" ]; then
        # The through road taken down (the kept T / cross with it once no branch is left): the land as before.
        B removeline "$((cx - 18)) $cz $cx $cz take" >/dev/null; sleep 6
        B removeline "$cx $cz $((cx + 18)) $cz take" >/dev/null; sleep 6; bt_settle
        tops4=$(bt_tops $((cx - 18)) $((cx + 18)) "$cz" $((gy - 4)) $((gy + 6)))
        [ "$tops4" = "$topsPre" ] && step "built T: deleting the through road removes everything (land as before)" ok \
          || step "built T: deleting the through road removes everything" fail "before [$topsPre] after [$tops4]"
      fi
    fi
  fi
  B tool off >/dev/null
fi
if [ -n "${BT_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
