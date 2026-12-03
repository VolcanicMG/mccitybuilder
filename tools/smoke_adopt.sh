#!/bin/bash
# A built road the plan lost comes back from the server's records, sourced by tools/smoke.sh; standalone against a running
# bridge client:  bash tools/smoke_adopt.sh   (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# Steps (Instant): build a straight road; drop every built segment from the plan (records and blocks stay); reopen the
# planner: the road is a built segment again with the same pieces; a new road joins its end (a corner) and a T goes into
# its body, both build. Also notes how many segments the copied world's own records gave back.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  AD_STANDALONE=1
fi

ad_field() { B lineinfo | sed -n "s/^$1 .* $2=\([^ ]*\).*/\1/p"; }
ad_index() { B lineinfo | sed -n "s/^\([0-9]*\) $1 $2>$3 .*/\1/p" | head -1; }
ad_build() { local c; c=$(B anchor build); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }
# ad_wait <tool> <a> <b>: up to 120 s for the segment a>b to be a built record (Build pressed again every 10 s).
ad_wait() { local i k; for i in $(seq 120); do k=$(ad_index "$1" "$2" "$3"); [ -n "$k" ] && [ "$(ad_field "$k" built)" = true ] && return 0; [ $((i % 10)) = 0 ] && ad_build; sleep 1; done; return 1; }
# ad_built_on <z> <x0> <x1>: "index x0 x1" of the built road along row z inside x0..x1 (either drawing direction).
ad_built_on() {
  B lineinfo | awk -v z="$1" -v lo="$2" -v hi="$3" '$2 == "road" && $4 == "built=true" {
    split($3, e, ">"); split(e[1], a, ","); split(e[2], b, ",");
    if (a[2] == z && b[2] == z && a[1] >= lo && a[1] <= hi && b[1] >= lo && b[1] <= hi) { print $1, (a[1] < b[1] ? a[1] : b[1]), (a[1] < b[1] ? b[1] : a[1]); exit } }'
}

echo "== Adopt (a built road the plan lost)"
B pack "Minecolonies Original" >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; sleep 1
B tool off >/dev/null; B tool road >/dev/null; sleep 1
# AD_FAM="road:<key>": the steps on that road family (diagnosis; the default is the pack's own first road).
[ -n "${AD_FAM:-}" ] && B family "$AD_FAM" >/dev/null && sleep 1
# What the copied world's records gave back on planner entry (Ethan's own roads / walls).
own=$(grep -o "adopted [0-9]* built segments ([0-9]* of [0-9]* recorded pieces[^)]*)" ~/mcdev/testing-claude/logs/latest.log 2>/dev/null | head -1)
echo "NOTE  adopt: world records on entry: ${own:-none adopted}"
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ] || [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "adopt: no player or road set (skipped)" ok
else
  set -- $pos; px=$1; py=$2; pz=$3
  # Open ground (also clear of recorded pieces: the road isn't flagged once drawn).
  site=""
  # (a grid out to 160 blocks: the suite's earlier steps take the spots near the player)
  offs="0 -70|60 -70|-60 -70|70 0|-70 0|0 70|60 70|-60 70"
  for dx in -160 -120 -80 -40 0 40 80 120 160; do for dz in -160 -120 -80 -40 0 40 80 120 160; do offs="$offs|$dx $dz"; done; done
  IFS='|' read -ra offl <<< "$offs"
  for off in "${offl[@]}"; do
    set -- $off; cx=$((px + $1)); cz=$((pz + $2))
    [ "$(B openarea "$((cx - 22)) $((cz - 22)) $((cx + 22)) $((cz + 22))")" = open ] || continue
    a="$((cx - 18)),$cz"; b="$((cx + 18)),$cz"
    # The road, and (planned only, then taken off again) the corner off its east end and the T's branch (a stub short
    # of the road, so it isn't split): none flagged.
    ans=$(B drawline "road $a $b"); B drawline "road $b $((cx + 18)),$((cz + 16))" >/dev/null; B drawline "road $cx,$((cz - 16)) $cx,$((cz - 7))" >/dev/null; sleep 2
    clear=1
    for seg in "$a $b" "$b $((cx + 18)),$((cz + 16))" "$cx,$((cz - 16)) $cx,$((cz - 7))"; do
      set -- $seg; ks=$(ad_index road "$1" "$2"); [ -n "$ks" ] && [ "$(ad_field "$ks" bad)" = false ] || clear=0
    done
    for seg in "$((cx + 18)) $cz $((cx + 18)) $((cz + 16))" "$cx $((cz - 16)) $cx $((cz - 7))"; do B removeline "$seg" >/dev/null; done
    [ $clear = 1 ] && { site="$cx $cz"; break; }
    B removeline "$((cx - 18)) $cz $((cx + 18)) $cz" >/dev/null; sleep 0.5
  done
  if [ -z "$site" ]; then skips=$((skips + 1)); echo "SKIP  adopt: no open ground near the player"
  else
    set -- $site; cx=$1; cz=$2
    B camera "$cx $cz $(($(B ground "$cx $cz" | grep -E '^-?[0-9]+$' || echo "$py") + 38)) 0 75" >/dev/null; sleep 1
    if ! ad_build || ! ad_wait road "$a" "$b"; then step "adopt: the straight road builds" fail "$ans; $(B lineinfo | tail -3)"
    else
      step "adopt: the straight road builds" ok
      sleep 3
      k=$(ad_index road "$a" "$b"); pcs0=$(B pieces "$k" | sort)
      ans=$(B forgetbuilt); B planner off >/dev/null; sleep 2; B planner on >/dev/null; sleep 2
      B tool off >/dev/null; B tool road >/dev/null
      got=""; for _ in $(seq 45); do got=$(ad_built_on "$cz" $((cx - 20)) $((cx + 20))); [ -n "$got" ] && break; sleep 1; done
      if [ -z "$got" ]; then step "adopt: the road is a built segment again after the plan lost it" fail "$ans; $(B lineinfo)"
      else
        set -- $got; k=$1; x0=$2; x1=$3
        pcs1=$(B pieces "$k" | sort)
        [ "$pcs1" = "$pcs0" ] && step "adopt: the road is built again, same $(wc -l <<< "$pcs0") pieces ($x0..$x1)" ok \
          || step "adopt: the road is built again with the same pieces" fail "before [$pcs0] after [$pcs1]; $(B lineinfo | grep " road " | tail -3 | cut -c1-200); $(B family list | cut -c1-200); $(grep 'adopted\|kept as they are' ~/mcdev/testing-claude/logs/latest.log 2>/dev/null | tail -3 | cut -c1-300)"
        # Again (a reopen): nothing added twice.
        n1=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p'); B planner off >/dev/null; sleep 1; B planner on >/dev/null; sleep 3
        n2=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
        [ "$n1" = "$n2" ] && step "adopt: a reopen adds nothing ($n2 segments)" ok || step "adopt: a reopen adds nothing" fail "$n1 -> $n2"
        B tool off >/dev/null; B tool road >/dev/null; sleep 0.5
        # Its end: a corner south from the east end.
        ans=$(B drawline "road $x1,$cz $x1,$((cz + 16))"); sleep 2
        kj=$(ad_index road "$x1,$cz" "$x1,$((cz + 16))")
        [ -n "$kj" ] && [ "$(ad_field "$kj" decision)" = SEND ] && [ "$(ad_field "$kj" bad)" = false ] && [[ "$(ad_field "$kj" joints)" == *CORNER* ]] \
          && step "adopt: a road joins its end with a corner (SEND)" ok || step "adopt: a road joins its end with a corner" fail "$ans; $(B lineinfo)"
        if ad_build && ad_wait road "$x1,$cz" "$x1,$((cz + 16))"; then step "adopt: the end join builds" ok; else step "adopt: the end join builds" fail "$(B lineinfo)"; fi
        sleep 2
        [ "$(B pieces "$k" | sort)" = "$pcs0" ] && step "adopt: the adopted road's pieces intact after the end join" ok \
          || step "adopt: the adopted road's pieces intact after the end join" fail "before [$pcs0] after [$(B pieces "$k" | sort)]"
        # Its body: a T from the north into the middle.
        ans=$(B drawline "road $cx,$((cz - 16)) $cx,$cz"); sleep 2
        kt=$(ad_index road "$cx,$((cz - 16))" "$cx,$cz")
        [ -n "$kt" ] && [ "$(ad_field "$kt" decision)" = SEND ] && [ "$(ad_field "$kt" bad)" = false ] && [ "$(ad_field "$kt" replaced)" -gt 0 ] && [[ "$(ad_field "$kt" joints)" == *TEE* ]] \
          && step "adopt: a T goes into its body (replaces $(ad_field "$kt" replaced) built pieces)" ok || step "adopt: a T goes into its body" fail "$ans; $(B lineinfo)"
        if ad_build && ad_wait road "$cx,$((cz - 16))" "$cx,$cz"; then step "adopt: the T builds" ok; else step "adopt: the T builds" fail "$(B lineinfo)"; fi
        B screenshot adopt-joined >/dev/null
        # Taken down again (removing still works on adopted segments), so later steps find the ground free.
        # (the adopted road's halves in either drawing direction; a removeline that matches nothing changes nothing)
        for seg in "$cx $((cz - 16)) $cx $cz" "$x1 $cz $x1 $((cz + 16))" "$x0 $cz $cx $cz" "$cx $cz $x0 $cz" "$cx $cz $x1 $cz" "$x1 $cz $cx $cz"; do
          set -- $seg; [ -n "$(ad_index road "$1,$2" "$3,$4")" ] && { B removeline "$seg take" >/dev/null; sleep 4; }
        done
        left=$(ad_built_on "$cz" $((cx - 20)) $((cx + 20)))
        [ -z "$left" ] && step "adopt: the adopted road and its joins are removed again" ok || step "adopt: the adopted road and its joins are removed again" fail "$left; $(B lineinfo | tail -4)"
        # A removal the server refuses (a built segment of a pack it doesn't have: not_piece): the segment stays in the plan, built, and the player is told.
        fz=$((cz + 30)); fa="$cx,$fz"; fb="$((cx + 6)),$fz"
        B fakebuilt "$cx $fz $((cx + 6)) $fz" >/dev/null; sleep 1
        B removeline "$cx $fz $((cx + 6)) $fz take" >/dev/null; sleep 5
        kf=$(ad_index road "$fa" "$fb")
        told=$(grep -c "wasn't removed (not_piece)" ~/mcdev/testing-claude/logs/latest.log 2>/dev/null)
        [ -n "$kf" ] && [ "$(ad_field "$kf" built)" = true ] && [ "${told:-0}" -ge 1 ] && step "adopt: a refused removal leaves the segment built in the plan (and says so)" ok \
          || step "adopt: a refused removal leaves the segment built in the plan" fail "index '$kf', told $told; $(B lineinfo | tail -3)"
        B fakebuilt clear >/dev/null
      fi
    fi
  fi
  B tool off >/dev/null
fi
if [ -n "${AD_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
  exit 0
fi
