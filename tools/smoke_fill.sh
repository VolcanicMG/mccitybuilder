#!/bin/bash
# Fill gaps on wall rings (Colonial walls, Builders mode), sourced by tools/smoke.sh; standalone against a running bridge
# client: bash tools/smoke_fill.sh. Rings of several widths leave 1-2 block gaps at their corners; Fill gaps must fill
# them or name the real reason (no piece fits / a piece failed), never a "still loading" that is still there 12 s later.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  FG_STANDALONE=1
fi

echo "== Fill gaps on wall rings"
B pack "Colonial" >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B materials "mode BUILDERS" >/dev/null
B tool off >/dev/null; B tool wall >/dev/null; sleep 2
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ] || [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "fill: no player or wall set (skipped)" ok
else
  set -- $pos; px=$1; pz=$3; site=""
  for off in "0 -70" "60 -70" "-60 70" "60 70" "70 0" "-70 0"; do
    set -- $off; cx=$((px + $1)); cz=$((pz + $2))
    [ "$(B openarea "$((cx - 20)) $((cz - 16)) $((cx + 20)) $((cz + 16))")" = open ] && { site=1; break; }
  done
  if [ -z "$site" ]; then skips=$((skips + 1)); echo "SKIP  fill: no open ground near the player"
  else
    tried=0; filled=0; told=0; bad=""
    for w in 9 10 11 12 13 14 15 16; do
      B clearlines >/dev/null; sleep 0.5
      x0=$((cx - w)); x1=$((cx + w)); z0=$((cz - 13)); z1=$((cz + 13))
      B drawline "wall $x0,$z0 $x1,$z0" >/dev/null; B drawline "wall $x1,$z0 $x1,$z1" >/dev/null
      B drawline "wall $x1,$z1 $x0,$z1" >/dev/null; B drawline "wall $x0,$z1 $x0,$z0" >/dev/null
      for i in $(seq 20); do B lineinfo | grep -q 'complete=false' || break; sleep 0.5; done
      r=$(B fillgaps)
      case "$r" in
        *any=false*) continue ;;
        *line.filled*) tried=$((tried + 1)); filled=$((filled + 1)) ;;
        *fill_none*|*fill_failed*) tried=$((tried + 1)); told=$((told + 1)) ;;
        *fill_stuck*) tried=$((tried + 1)); sleep 12; r2=$(B fillgaps)
          case "$r2" in *fill_stuck*) bad="$bad w$w: [$r2]" ;; *) told=$((told + 1)) ;; esac ;;
        *) tried=$((tried + 1)); bad="$bad w$w: [$r]" ;;
      esac
    done
    [ -z "$bad" ] && step "fill: $tried rings with gaps: $filled filled, $told told the reason; no lasting 'still loading'" ok \
      || step "fill: every gap filled or its reason told" fail "$bad"
    B clearlines >/dev/null
  fi
  B tool off >/dev/null
fi
B materials "mode INSTANT" >/dev/null
if [ -n "${FG_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
