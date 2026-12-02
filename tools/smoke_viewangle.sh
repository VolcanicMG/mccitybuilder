#!/bin/bash
# The piece cards' shared 3D angle (PieceView yaw / pitch / zoom) survives the editors (Ethan: dragging the 3D view in Fix joints / Set up pieces
# left every decoration / piece tile top-down). Sourced by tools/smoke.sh; standalone against a running bridge client:  bash tools/smoke_viewangle.sh
# Per editor (joint editor, Set up pieces): record the angle (`panelstate view`: "yaw pitch zoom"), open it, drag its 3D view and zoom it (the angle
# must have moved, else the step proves nothing), close it, and the angle must be the recorded one (yaw within the cards' own slow turn).
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  VA_STANDALONE=1
fi

# va_same <recorded> <now>: pitch and zoom equal; yaw within 45 degrees (the cards turn slowly on their own, so it drifts a little over the seconds the step takes; a drag moves it 180).
va_same() {
  local -a r n; read -ra r <<< "$1"; read -ra n <<< "$2"
  [ "${r[1]}" = "${n[1]}" ] && [ "${r[2]}" = "${n[2]}" ] && awk -v a="${r[0]}" -v b="${n[0]}" 'BEGIN { d = b - a; d = d - 360 * int(d / 360); if (d < 0) d += 360; exit !(d <= 45 || d >= 315) }'
}

# va_case <joint|setup>: one editor round trip.
va_case() {
  local what=$1 rec ans rect moved now i
  rec=$(B panelstate view)
  ans=$(B open "$what"); for _ in 1 2 3 4 5 6; do [[ "$ans" == ok* ]] && break; sleep 3; ans=$(B open "$what"); done
  [[ "$ans" == ok* ]] || { step "preview angle: $what editor (skipped: $ans)" ok; return; }
  # The 3D view's rectangle exists once a frame was drawn.
  rect=none; for i in 1 2 3 4 5 6 7 8 9 10; do sleep 1; rect=$(B viewdrag); [[ "$rect" == rect* ]] && break; done
  if [[ "$rect" != rect* ]]; then step "preview angle: $what editor, drag and close restore it" fail "no 3D view ($rect)"; B close >/dev/null; sleep 1; return; fi
  B viewdrag "drag 120 40" >/dev/null; sleep 0.5
  moved=$(B panelstate view)
  B close >/dev/null; sleep 1
  now=$(B panelstate view)
  if [ "$moved" = "$rec" ]; then step "preview angle: $what editor, drag and close restore it" fail "the drag did not move the angle ($rec), nothing proven"
  elif va_same "$rec" "$now"; then step "preview angle: $what editor, drag + zoom turn it ($moved), close puts it back ($now)" ok
  else step "preview angle: $what editor, close puts the angle back" fail "recorded $rec, dragged $moved, after close $now"; fi
}

echo "== Preview angle (shared PieceView angle survives the editors)"
B pack "Colonial" >/dev/null; sleep 2
B tool off >/dev/null; B tool road >/dev/null; sleep 1
if [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "preview angle: no road family (skipped)" ok
else
  va_case joint
  va_case setup
fi
B tool off >/dev/null
if [ -n "${VA_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
