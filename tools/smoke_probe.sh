#!/bin/bash
# Diagnostic probes (LIVE_PROBE=<letters> tools/smoke.sh, under the smoke lock; nothing else runs): numbers for the default-set route checks.
#   A  Sword and Kingdom: the families, the road tool's default family, an L drawn in each family with every piece box and the route check's cells
#   B  Colonial: the same L with the default sets and with the tuning fixture installed (joint / run boxes differ?), the route check on both
#   F  the adopt steps alone (tools/smoke_adopt.sh)
#   C  Sword and Kingdom: the set-up screen's "Same as…" list answers over 40 s, per family
# Sourced by smoke.sh (helpers B, step, retry ...); the route check's own helpers come from smoke_routecheck.sh.
. "$SELF/tools/smoke_routecheck.sh"
pr() { echo "PROBE $*"; }
# pr_l <label>: an L (east then south) at the spot; the family, every segment's pieces, the route check in full.
pr_l() {
  local n0 ans i n pts="" p; n0=$(rc_lines)
  for p in ${2:--16,-10 6,-10 6,12}; do pts+=" $((cx + ${p%,*})),$((cz + ${p#*,}))"; done
  ans=$(B drawline "road$pts"); sleep 1.5
  pr "$1 family=$(B rolepanel off | sed -n 's/.*family=//p') draw=$ans"
  n=$(rc_lines)
  for i in $(seq "$n0" $((n - 1))); do pr "$1 segment $i: $(B lineinfo | sed -n "$((i + 1))p" | cut -c1-200)"; B pieces "$i" | sed "s|^|PROBE $1 seg$i piece |"; done
  B routecheck "$n0" | sed "s|^|PROBE $1 routecheck |"
  B clearlines >/dev/null; sleep 1
}
if [[ "$LIVE_PROBE" == *A* ]]; then
  rc_defaults
  rc_use "Sword and Kingdom" && rc_spot || pr "A: no road family / spot"
  pr "A families: $(B family list)"
  pr "A inv info: $(B inv info | tr '\n' ';' | cut -c1-1500)"
  for fam in "road:infrastructure/road" "road:infrastructure/road/3-lane" "road:infrastructure/road/7-lane" "road:infrastructure/road/other"; do
    pr "A set family: $(B family "$fam")"
    pr_l "A[${fam##*/}] L"
    pr_l "A[${fam##*/}] zigzag" "-20,-8 0,-8 0,8 20,8"
  done
fi
if [[ "$LIVE_PROBE" == *B* ]]; then
  # Colonial: default sets vs the tuning fixture, the corner move off and on, over the check's own cases: every corner piece box and the route check.
  rc_use Colonial && rc_spot || pr "B: no road family / spot"
  pb_cases() {
    local tag=$1 nm pts n0 i
    for c in "zigzag E-S-E|-20,-8 0,-8 0,8 20,8" "zigzag E-N-E|-20,8 0,8 0,-8 20,-8" "zigzag S-E-S|-8,-20 -8,0 8,0 8,20" "zigzag S-W-S|8,-20 8,0 -8,0 -8,20" "L east-south|-16,-10 6,-10 6,12" "L east-north|-16,10 6,10 6,-12"; do
      nm=${c%%|*}; pts=${c#*|}; n0=$(rc_lines)
      local pp=""; for p in $pts; do pp+=" $((cx + ${p%,*})),$((cz + ${p#*,}))"; done
      B drawline "road$pp" >/dev/null; sleep 1.5
      local corners=""; for i in $(seq "$n0" $(( $(rc_lines) - 1 ))); do corners+=" $(B pieces "$i" | grep -i corner | sed 's/.*box=//' | tr '\n' ' ')"; done
      local rcr; rcr=$(B routecheck "$n0" | head -1)
      pr "B[$tag] $nm corner boxes:$corners | $(sed 's/ pieces=[0-9]*//; s/ stick=[0-9]*//; s/ incomplete=[0-9]*//' <<< "$rcr")"
      B clearlines >/dev/null; sleep 1
    done
  }
  rc_defaults
  for mv in on off; do
    B nomove $([ $mv = on ] && echo off || echo on) >/dev/null   # mv=on: the corner move is on (nomove off)
    pr "B default sets, corner move $mv"; pb_cases "default,move=$mv"
  done
  rc_tuned
  pr "B tuning fixture installed: $(grep -c '^joint\|^align' "$RC_SETS/Colonial.txt") rows"
  for mv in on off; do
    B nomove $([ $mv = on ] && echo off || echo on) >/dev/null
    pr "B tuned sets, corner move $mv"; pb_cases "tuned,move=$mv"
  done
  B nomove off >/dev/null
  rc_defaults
  rc_restore
fi
if [[ "$LIVE_PROBE" == *C* ]]; then
  B pack "Sword and Kingdom" >/dev/null; sleep 3
  for fam in "" "infrastructure/road/3-lane" "infrastructure/road/5-lane" "infrastructure/road/7-lane" "infrastructure/road/other"; do
    B tool off >/dev/null; B tool road >/dev/null; sleep 1
    [ -n "$fam" ] && pr "C set family: $(B family "$fam")"
    B open setup >/dev/null; sleep 2
    for t in $(seq 12); do pr "C[$fam] t=$((t * 3))s variantpick: $(B variantpick "" | cut -c1-120) screen=$(screen)"; case "$(B variantpick "")" in loading*) ;; *) break ;; esac; sleep 3; done
    B close >/dev/null; sleep 1
  done
fi
if [[ "$LIVE_PROBE" == *D* ]]; then
  # The Tools section (stepping, builders' stock, end markers incl. the snap outline) three times in this client: flake or regression.
  # Which code the client runs (the checkout smoke-run.sh was given: its build/classes in the JVM's modFolders) and which commit that is.
  cp_=$(ps -o args= -p "$(pgrep -f 'fml.modFolders=mccitybuilder' | head -1)" 2>/dev/null | grep -o 'modFolders=[^ ]*' | head -1)
  pr "D client: $cp_"
  co=$(sed -n 's|.*modFolders=mccitybuilder%%\([^:]*\)/build/classes.*|\1|p' <<< "$cp_"); [ -n "$co" ] && pr "D client commit: $(git -C "$co" rev-parse --short HEAD 2>/dev/null)"
  for i in 1 2 3; do echo "PROBE D run $i"; . "$SELF/tools/smoke_tools.sh"; done
fi
if [[ "$LIVE_PROBE" == *E* ]]; then
  # E: the route check's cases with the full numbers, per pack (LIVE_PACKS, default Colonial|Sword and Kingdom) and family (LIVE_FAM: a substring).
  IFS='|' read -r -a ep <<< "${LIVE_PACKS:-Colonial|Sword and Kingdom}"
  for pk in "${ep[@]}"; do
    rc_use "$pk" && rc_spot || { pr "E[$pk]: no road family / spot"; continue; }
    fams=$(B family list | sed 's/ (current.*//'); IFS='|' read -r -a ef <<< "$fams"
    for fam in "${ef[@]}"; do
      fam=${fam# }; fam=${fam% }
      [ -n "${LIVE_FAM:-}" ] && [[ "$fam" != *$LIVE_FAM* ]] && continue
      B family "$fam" >/dev/null
      pr_l "E[$pk $fam] L"
      pr_l "E[$pk $fam] zigzag E-N-E" "-20,8 0,8 0,-8 20,-8"
      pr_l "E[$pk $fam] zigzag S-E-S" "-8,-20 -8,0 8,0 8,20"
    done
  done
fi
if [[ "$LIVE_PROBE" == *F* ]]; then
  # AD_TUNED=1: with the user tuning fixture installed (roads built with it only reproduce with it).
  if [ -n "${AD_TUNED:-}" ]; then rc_tuned; else rc_defaults; fi
  # AD_FAMS="road:a|road:b": the adopt steps once per road family of Minecolonies Original (default: its first road).
  IFS='|' read -r -a adf <<< "${AD_FAMS:-}"; [ ${#adf[@]} = 0 ] && adf=("")
  for AD_FAM in "${adf[@]}"; do
    pr "F family=${AD_FAM:-default}"
    AD_STANDALONE=""; . "$SELF/tools/smoke_adopt.sh"
  done
  AD_FAM=""
fi
if [[ "$LIVE_PROBE" == *G* ]]; then
  # G: Fix joints vs the planner's joint turns, every route-check pack, default sets; a screenshot of Colonial's left corner.
  rc_defaults
  for pk in "${RC_PACKS[@]}"; do rc_editor "$pk"; done
  rc_use Colonial; B open joint >/dev/null; sleep 4; B screenshot editor-colonial-left >/dev/null; sleep 2; B close >/dev/null
fi
if [[ "$LIVE_PROBE" == *S* ]]; then
  # S: the slopes / climb section three times over in one client.
  for run in 1 2 3; do pr "S run $run"; . "$SELF/tools/smoke_slopes.sh"; done
fi
if [[ "$LIVE_PROBE" == *U* ]]; then
  # U: the ridge checks alone (smoke_slopes.sh's helpers, not its steps).
  eval "$(sed '/^echo "== Smart slopes"/,$d' "$SELF/tools/smoke_slopes.sh")"
  B planentry clear >/dev/null; B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; B cmd "time set day" >/dev/null
  . "$SELF/tools/smoke_buried.sh"
fi
if [[ "$LIVE_PROBE" == *W* ]]; then . "$SELF/tools/smoke_slopes.sh"; fi
if [[ "$LIVE_PROBE" == *V* ]]; then . "$SELF/tools/smoke_tools.sh"; fi
if [[ "$LIVE_PROBE" == *J* ]]; then
  # J: Fix joints' cases with the walls facing each way the planner lays them out: the list, each case's issues, a screenshot of each.
  jshot() { # pack family label shot-name
    local a i
    B pack "$1" >/dev/null; for i in $(seq 60); do [ "$(B inv info)" != loading ] && break; sleep 1; done
    B close >/dev/null; sleep 1
    for i in $(seq 40); do a=$(B inv "open|$2|1|$3"); [ "$a" = ok ] && break; sleep 1; done
    sleep 5; pr "J $1 $2 '$3': $a; $(B jointcases)"
    B screenshot "faces-$4" >/dev/null; sleep 1; B close >/dev/null; sleep 1
  }
  jshot Shogun wall:walls/palisades "Inner corner (turning left)" pal-inner-left
  jshot Shogun wall:walls/palisades "Corner (turning left)" pal-corner-left
  jshot Shogun wall:walls/palisades "T-junction, branch" pal-tee-inside
  jshot Shogun wall:walls/palisades "End cap, other" pal-end-other
  jshot Shogun wall:walls/palisades "Tower at an inner" pal-tower-inner
  pr "J Shogun palisades issues: $(B inv "issues|wall:walls/palisades|1|n" | tr '\n' ';')"
  jshot "Medieval Oak" wall:walls "Corner on an inner bend (turning left)" oak-corner-inward
  jshot "Medieval Oak" wall:walls "T-junction, branch" oak-tee-inside
  pr "J Medieval Oak issues: $(B inv "issues|wall:walls|1|n" | tr '\n' ';')"
  jshot Colonial road:infrastructure/roads "End cap" colonial-road-end
fi
if [[ "$LIVE_PROBE" == *K* ]]; then
  # K: close-ups of a joint case from several angles: KPACK, KFAM, KCASE (label), shots kview-<n>.
  B pack "${KPACK:-Shogun}" >/dev/null; for i in $(seq 60); do [ "$(B inv info)" != loading ] && break; sleep 1; done
  B close >/dev/null; sleep 1
  for i in $(seq 40); do a=$(B inv "open|${KFAM:-wall:walls/palisades}|1|${KCASE:-Corner (turning left)}"); [ "$a" = ok ] && break; sleep 1; done
  sleep 5; pr "K $a"; [ -n "${KDUMP:-}" ] && { B inv "issues|${KFAM:-wall:walls/palisades}|1|n" | sed 's/^/PROBE K /'; B close >/dev/null; exit 0; }
  n=0; for v in "30 25 2.2" "120 25 2.2" "210 25 2.2" "300 25 2.2" "0 89 2"; do n=$((n + 1)); B view "$v" >/dev/null; sleep 2; B screenshot "kview-$n" >/dev/null; sleep 1; done
  B view free >/dev/null; B close >/dev/null
fi
echo "PROBE done"
