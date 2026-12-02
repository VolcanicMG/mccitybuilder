#!/bin/bash
# Diagnostic probes (LIVE_PROBE=<letters> tools/smoke.sh, under the smoke lock; nothing else runs): numbers for the default-set route checks.
#   A  Sword and Kingdom: the families, the road tool's default family, an L drawn in each family with every piece box and the route check's cells
#   B  Colonial: the same L with the default sets and with the tuning fixture installed (joint / run boxes differ?), the route check on both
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
  rc_use Colonial && rc_spot || pr "B: no road family / spot"
  rc_defaults
  pr "B default sets, sets file: $(ls "$RC_SETS" 2>/dev/null | tr '\n' ' ')"
  pr_l "B[default]"
  rc_tuned
  pr "B tuned fixture installed, sets file: $(ls -la "$RC_SETS/Colonial.txt" 2>/dev/null | cut -c1-80) rows: $(grep -c '^joint\|^align' "$RC_SETS/Colonial.txt")"
  pr_l "B[tuned]"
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
  for i in 1 2 3; do echo "PROBE D run $i"; . "$SELF/tools/smoke_tools.sh"; done
fi
echo "PROBE done"
