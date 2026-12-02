#!/bin/bash
# New road / wall onto the free end of a BUILT one, sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_endjoin.sh          (the planner open; prints PASS / FAIL, exits non-zero on a failure)
# Steps (road, then wall): build a short segment in Instant mode, draw a new one onto its free end (an L), then the live
# preview isn't flagged, the dropped segment's state is SEND (not OUTSIDE), it builds, and the first one's pieces are unchanged.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  ENDJOIN_STANDALONE=1
fi

# ej_click <px py pz> <dx dz> <hover|click>: hovers a cell (offset from x z) at its ground, then clicks it for "click".
ej_click() {
  local cx cz s g
  cx=$(echo "$1 + $4 + 0.5" | bc); cz=$(echo "$3 + $5 + 0.5" | bc)
  s=$(B project "$cx $2 $cz"); g=$(B pick "$s" | awk -F', ' '{print $2}')
  s=$(B project "$cx $((g + 1)) $cz"); B mouse "move $s" >/dev/null; sleep 0.6
  [ "$6" = click ] && { B mouse "click $s" >/dev/null; sleep 0.6; }
}
# ej_field <line index> <name>: a field of that line in the lineinfo readout.
ej_field() { B lineinfo | sed -n "s/^$1 .* $2=\([^ ]*\).*/\1/p"; }
# ej_wait_built <index>: up to 300 s for that segment to become a built record; Build is pressed again every 10 s (a "busy" refusal keeps the segment in the plan).
ej_wait_built() { for i in $(seq 300); do [ "$(ej_field "$1" built)" = true ] && return 0; [ $((i % 10)) = 0 ] && ej_build; sleep 1; done; return 1; }
ej_build() { local c; c=$(B anchor build); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }

# endjoin <road|wall> <px py pz>: tries open-ground sites around the player until the first segment is drawn and not red.
endjoin() {
  local tool=$1 px=$2 py=$3 pz=$4 pcs info n0 off cx cz ok= cands
  B tool off >/dev/null; B tool "$tool" >/dev/null; sleep 1
  B clearlines >/dev/null; B clearlines >/dev/null; sleep 0.5
  n0=$(B plan | sed -n "s/.*lines=\([0-9]*\).*/\1/p")
  # Open-ground sites around the player (the wall starts clear of the road built first).
  if [ "$tool" = wall ]; then cands="56,20 30,-6 56,0 30,50 0,45 -30,30 -40,-10 15,12 -15,12 0,-20"; else cands="30,20 30,50 0,45 -30,30 -40,-10 15,12 -15,12 0,-20"; fi
  for off in $cands; do
    off=${off/,/ }
    set -- $off; cx=$((px + $1)); cz=$((pz + $2))
    B camera "$cx $cz $((py + 40)) 0 70" >/dev/null; sleep 1
    ej_click $cx $py $cz -12 0 click; ej_click $cx $py $cz 0 0 click; B key escape >/dev/null; sleep 1
    if [ "$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')" = $((n0 + 1)) ] && [ "$(ej_field $n0 bad)" = false ]; then ok=1; break; fi
    B clearlines >/dev/null; B clearlines >/dev/null; sleep 0.7
  done
  [ -n "$ok" ] || { step "end join $tool: first segment drawn" fail "no open site; $(B lineinfo)"; return; }
  px=$cx; pz=$cz
  ej_build || { step "end join $tool: Build button" fail "no build anchor"; return; }
  if ! ej_wait_built $n0; then step "end join $tool: first segment builds" fail "$(B lineinfo)"; return; fi
  step "end join $tool: first segment built" ok
  sleep 2; pcs=$(ej_field $n0 pieces)
  # The L: click the free end, hover down the z axis (preview), then drop.
  ej_click $px $py $pz 0 0 click
  ej_click $px $py $pz 0 12 hover; sleep 1; info=$(B lineinfo)
  [[ "$info" == "liveClash=false"* ]] && step "end join $tool: live preview not flagged red" ok || step "end join $tool: live preview not flagged red" fail "$(head -1 <<< "$info")"
  ej_click $px $py $pz 0 12 click; B key escape >/dev/null; sleep 1.5
  info=$(B lineinfo)
  [ "$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')" = $((n0 + 2)) ] && step "end join $tool: second segment dropped" ok || { step "end join $tool: second segment dropped" fail "$info"; return; }
  [ "$(ej_field $((n0 + 1)) decision)" = SEND ] && [ "$(ej_field $((n0 + 1)) bad)" = false ] && step "end join $tool: new segment's state is SEND" ok || step "end join $tool: new segment's state is SEND" fail "$info"
  ej_build || { step "end join $tool: Build button (2nd)" fail "no build anchor"; return; }
  ej_wait_built $((n0 + 1)) && step "end join $tool: new segment builds" ok || step "end join $tool: new segment builds" fail "$(B lineinfo)"
  [ "$(ej_field $n0 pieces)" = "$pcs" ] && [ "$(ej_field $n0 built)" = true ] && step "end join $tool: the built segment's pieces intact ($pcs)" ok || step "end join $tool: the built segment's pieces intact" fail "was $pcs; $(B lineinfo)"
}

echo "== End join (new road / wall onto a built end)"
B pack "Minecolonies Original" >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; sleep 1
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ]; then step "end join: no player position (skipped)" ok
else
  set -- $pos; ex=$1; ey=$2; ez=$3
  for tool in road wall; do
    B tool off >/dev/null; B tool "$tool" >/dev/null; sleep 1
    if [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "end join $tool: no family in this pack (skipped)" ok; continue; fi
    endjoin $tool $ex $ey $ez
  done
  B tool off >/dev/null
fi
if [ -n "$ENDJOIN_STANDALONE" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
