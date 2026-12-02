#!/bin/bash
# A planned (unbuilt) Colonial road T line up across its junction (Ethan, 0.3.3-test10: "the through road's arms are
# offset one block from the T"): sourced by tools/smoke.sh; standalone against a running bridge client:  bash tools/smoke_tarms.sh
# For the stem pointing south and north, with the lines drawn west / east / stem and stem first: the junction piece, the
# through road's two arms (identical lateral box, inside the junction's) and the stem (centred on the joint) are read from
# the planned pieces' boxes (`pieces`: "... box=[x0,z0,x1,z1]"). The lines are removed again.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  TA_STANDALONE=1
fi

# ta_boxes <line index>: "path x0 z0 x1 z1" per piece of that planned line.
ta_boxes() { B pieces "$1" | sed -n 's/^\([^ ]*\) .* box=\[\(-\?[0-9]*\),\(-\?[0-9]*\),\(-\?[0-9]*\),\(-\?[0-9]*\)\]/\1 \2 \3 \4 \5/p'; }

# ta_check <label> <cx> <cz> <sz> <chain>...: draws the chains (points relative to the joint at cx cz; sz = 1 stem south, -1 north), checks, removes.
ta_check() {
  local label=$1 cx=$2 cz=$3 sz=$4 gy=70 n0 n c i all j lo hi jz0 jz1 jx0 jx1 ok=1 why=""; shift 4
  n0=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
  for c in "$@"; do B drawline "road $c" >/dev/null; done
  n=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
  [ "$n" = $((n0 + 3)) ] || { step "colonial T $label: three lines drawn" fail "lines $n0 -> $n"; return; }
  all=""
  for i in $(seq "$n0" $((n - 1))); do all+="$(ta_boxes "$i")"$'\n'; done
  read -r _ jx0 jz0 jx1 jz1 <<< "$(grep '^[^ ]*junction' <<< "$all" | head -1)"
  [ -n "$jx0" ] || { step "colonial T $label: junction piece laid out" fail "$all"; B clearlines >/dev/null; return; }
  # Through arms: pieces whose z range is 5 wide beside the junction (x outside its x range); stem: x range inside it.
  local arms stems
  arms=$(awk -v jx0="$jx0" -v jx1="$jx1" 'NF && $1 !~ /junction/ && ($4 < jx0 || $2 > jx1) { print $3, $5 }' <<< "$all" | sort -u)
  stems=$(awk -v jx0="$jx0" -v jx1="$jx1" 'NF && $1 !~ /junction/ && !($4 < jx0 || $2 > jx1) { print $2, $4 }' <<< "$all" | sort -u)
  [ "$(wc -l <<< "$arms")" = 1 ] || { ok=0; why+=" arms' lateral boxes differ: $(tr '\n' ';' <<< "$arms")"; }
  [ "$(wc -l <<< "$stems")" = 1 ] || { ok=0; why+=" stem boxes differ: $(tr '\n' ';' <<< "$stems")"; }
  read -r lo hi <<< "$(head -1 <<< "$arms")"
  [ "$lo" -ge "$jz0" ] && [ "$hi" -le "$jz1" ] || { ok=0; why+=" arms z $lo..$hi outside the junction's $jz0..$jz1"; }
  read -r lo hi <<< "$(head -1 <<< "$stems")"
  [ "$lo" = $((cx - 2)) ] && [ "$hi" = $((cx + 2)) ] || { ok=0; why+=" stem x $lo..$hi not centred on $cx"; }
  [ "$label" = "stem south, west-east-stem" ] && { B camera "$cx $cz $((gy + 30)) 0 60" >/dev/null; sleep 4; B screenshot tarms-T >/dev/null; }
  [ "$ok" = 1 ] && step "colonial T $label: arms and stem line up with the junction" ok || step "colonial T $label: arms and stem line up with the junction" fail "$why | junction $jx0,$jz0..$jx1,$jz1"
  B clearlines >/dev/null; sleep 0.5
}

echo "== Planned Colonial T (arms line up across the junction)"
B pack "Colonial" >/dev/null; sleep 2
B tool off >/dev/null; B tool road >/dev/null; sleep 1
if [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "colonial T: no road family (skipped)" ok
else
  # Ethan's spot (the world's colony claims it); any other claimed ground works the same.
  cx=-3366; cz=-4552
  ta_check "stem south, west-east-stem" $cx $cz 1 "$((cx - 23)),$cz $cx,$cz" "$cx,$cz $((cx + 15)),$cz" "$cx,$cz $cx,$((cz + 23))"
  ta_check "stem south, stem first" $cx $cz 1 "$cx,$cz $cx,$((cz + 23))" "$((cx - 23)),$cz $cx,$cz" "$cx,$cz $((cx + 15)),$cz"
  ta_check "stem north, west-east-stem" $cx $cz -1 "$((cx - 23)),$cz $cx,$cz" "$cx,$cz $((cx + 15)),$cz" "$cx,$cz $cx,$((cz - 23))"
  B tool off >/dev/null
fi
if [ -n "${TA_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
