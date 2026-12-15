#!/bin/bash
# Fix joints in the world (1.1.0), sourced by tools/smoke.sh; standalone against a running bridge client:
#   bash tools/smoke_jointdy.sh   (the planner open; prints PASS / FAIL / SKIP, exits non-zero on a failure)
# Colonial roads (its corner lays out cleanly against the straight, both turn hands; no wall set): Fix joints saves the
# L corner's west arm 2 up and its north arm 1 down and a block sideways; an L drawn with the road tool takes them
# (end pieces at joint level +2 / -1, the arm moved one block, not red), builds in Instant with every block of the end
# pieces and the joint in place; the same on a slope. Then a deliberate overlap: a run pushed into the joint and saved
# with "Save with overlap" is not red, builds, and its blocks win in the joint's cells; the same value without its o
# isn't applied (the run stays where the automatic layout puts it). Cleans up its settings, lines and builds.
if ! declare -f step >/dev/null; then
  B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
  fails=0; passes=0; skips=0; failed=()
  step() {
    if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
    else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
  }
  JD_STANDALONE=1
fi
JD_PS=~/mcdev/testing-claude/mccitybuilder/piecesets
JD_ARM=20

jd_screen() { B state | sed -n 's/.*screen=\([^ ]*\).*/\1/p'; }
# jd_line <a> <b>: the plan index of the road segment a>b (either way round).
jd_line() { B lineinfo | awk -v a="$1" -v b="$2" '$2 == "road" && ($3 == a ">" b || $3 == b ">" a) { print $1; exit }'; }
jd_field() { B lineinfo | sed -n "s/^$1 .* $2=\([^ ]*\).*/\1/p"; }
jd_build() { local c; c=$(B anchor build); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }
# jd_wait_built <a> <b>...: up to 120 s for every listed segment to be built (Build pressed again every 10 s).
jd_wait_built() {
  local i k all
  for i in $(seq 120); do
    all=1
    for s in "$@"; do k=$(jd_line "${s%>*}" "${s#*>}"); [ -n "$k" ] && [ "$(jd_field "$k" built)" = true ] || all=0; done
    [ $all = 1 ] && return 0; [ $((i % 10)) = 0 ] && jd_build; sleep 1
  done
  return 1
}
# jd_joint <line>...: "level box" of the corner piece in those segments' layouts.
jd_joint() { local l; for l in "$@"; do B pieceinfo "$l" | awk '$2 ~ /^(CORNER|INNER|TEE|CROSS|TOWER)$/ { sub("level=", "", $3); sub("box=", "", $5); print $3, $5; exit }'; done | head -1; }
# jd_end <line> <x> <z>: "index level box" of the segment's run piece nearest the cell (the end touching the joint).
jd_end() {
  B pieceinfo "$1" | awk -v x="$2" -v z="$3" '$2 !~ /^(CORNER|INNER|TEE|CROSS|TOWER)$/ {
      b = $5; sub("box=", "", b); split(b, v, ","); dx = v[1] - x; if (x - v[3] > dx) dx = x - v[3]; dz = v[2] - z; if (z - v[4] > dz) dz = z - v[4]
      d = dx > dz ? dx : dz; if (d < 0) d = 0; lv = $3; sub("level=", "", lv)
      if (best == "" || d < bd) { bd = d; best = $1 " " lv " " b } }
    END { print best }'
}
# jd_index_of <line> <box>: the piece index with that box.
jd_index_of() { B pieceinfo "$1" | awk -v b="box=$2" '$5 == b { print $1; exit }'; }
# jd_nudge <args>: the open editor's jointnudge, waited out while it loads; answer in $ans.
jd_nudge() { for _ in $(seq 20); do ans=$(B jointnudge "$1"); [[ "$ans" == loading* || -z "$ans" ]] || return; sleep 1; done; }
jd_open() { local _i; for _i in $(seq 10); do [[ "$(B open joint)" == ok* ]] && break; sleep 2; done; sleep 2; jd_nudge ""; }
# jd_draw: the L (west arm into the corner at cx cz, north arm out of it); sets jw / jn, the two segments' indices.
jd_draw() {
  B tool off >/dev/null; B tool road >/dev/null; sleep 0.5
  draw=$(B drawline "road $((cx - JD_ARM)),$cz $cx,$cz $cx,$((cz - JD_ARM))"); sleep 2.5
  jw=$(jd_line "$((cx - JD_ARM)),$cz" "$cx,$cz"); jn=$(jd_line "$cx,$cz" "$cx,$((cz - JD_ARM))")
}
# jd_layout: the joint and both end pieces as laid out now: jl (joint level), jb, w_* / n_* (index, level, box).
jd_layout() {
  read -r jl jb <<< "$(jd_joint "$jw" "$jn")"
  read -r w_i w_l w_b <<< "$(jd_end "$jw" "$cx" "$cz")"
  read -r n_i n_l n_b <<< "$(jd_end "$jn" "$cx" "$cz")"
}
# jd_remove [take]: both segments out of the plan (taken down when built), waited until gone.
jd_remove() {
  B removeline "$((cx - JD_ARM)) $cz $cx $cz $1" >/dev/null; B removeline "$cx $cz $cx $((cz - JD_ARM)) $1" >/dev/null
  for _ in $(seq 30); do [ -z "$(jd_line "$((cx - JD_ARM)),$cz" "$cx,$cz")$(jd_line "$cx,$cz" "$cx,$((cz - JD_ARM))")" ] && return; sleep 1; done
}
# jd_rel <box> <joint box>: the box relative to the joint box's corner (road corners move to keep their runs on their lines).
jd_rel() { local v j; IFS=, read -ra v <<< "$1"; IFS=, read -ra j <<< "$2"; echo "$((v[0] - j[0])),$((v[1] - j[1])),$((v[2] - j[0])),$((v[3] - j[1]))"; }
# jd_lat <relative box> <x|z>: its low lateral edge.
jd_lat() { local v; IFS=, read -ra v <<< "$1"; [ "$2" = z ] && echo "${v[1]}" || echo "${v[0]}"; }
jd_settings() { rm -f "$JD_PS"/*.txt; B reloadsets >/dev/null; sleep 1; }
# jd_check <label> <piece line> <piece index> [box]: every real block of the piece (within the box) is in the world.
jd_check() {
  local r; for _ in $(seq 10); do r=$(B piececheck "$2 $3 ${4//,/ }"); [[ "$r" == cells=* ]] && break; sleep 1; done
  local n=${r#cells=}; n=${n%% *}; local m=${r##*match=}
  [ "${n:-0}" -gt 0 ] && [ "$m" = "$n" ] && step "$1 ($r)" ok || step "$1" fail "$r"
}

echo "== Joint up / down and deliberate overlap in the world (Colonial roads)"
B pack Colonial >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B materials "mode INSTANT" >/dev/null; sleep 1
B tool off >/dev/null; B tool road >/dev/null; sleep 1
jd_settings
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ] || [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "joint dy: no player or Colonial road set (skipped)" ok
else
  set -- $pos; px=$1; py=$2; pz=$3; site=""; site2=""
  for off in "0 -70" "60 -70" "-60 -70" "70 0" "-70 0" "0 70" "60 70" "-60 70" "100 -40" "-100 40" "110 40" "-110 -40"; do
    set -- $off; x=$((px + $1)); z=$((pz + $2))
    if [ "$(B openarea "$((x - JD_ARM - 6)) $((z - JD_ARM - 6)) $((x + 8)) $((z + 8))")" = open ]; then
      [ -z "$site" ] && site="$x $z" || { site2="$x $z"; break; }
    fi
  done
  if [ -z "$site" ]; then step "joint dy: no open ground near the player (skipped)" ok
  else
    set -- $site; cx=$1; cz=$2; gy=$(B ground "$cx $cz"); [[ "$gy" =~ ^-?[0-9]+$ ]] || gy=$py
    B camera "$cx $((cz - 10)) $((gy + 40)) 0 75" >/dev/null; sleep 1
    # 0. The automatic layout, for the sideways comparison.
    jd_draw; jd_layout; base_w=$(jd_rel "$w_b" "$jb"); base_n=$(jd_rel "$n_b" "$jb")
    echo "  auto: joint level $jl box $jb; west end $w_l [$w_b]; north end $n_l [$n_b]"
    jd_remove
    # 1. Fix joints: run 0 (west) 2 up and a block sideways, run 1 (north) 1 down; saved without a question.
    jd_open; echo "  editor: $ans"
    jd_nudge "0 0 0 2"; jd_nudge "0 1 0 0"; jd_nudge "1 0 0 -1"; edited=$ans
    if [[ "$edited" == *bad* ]]; then step "joint dy: the nudges keep clear of the joint's blocks (skipped: $edited)" ok; B modal discard >/dev/null; B close >/dev/null; sleep 1; B modal discard >/dev/null
    else
      B jointsave "" >/dev/null; sleep 2; [[ "$(B modal)" == open:* ]] && { step "joint dy: Save asks nothing without an overlap" fail "$(B modal)"; B modal discard >/dev/null; sleep 1; }
      vals=$(grep -h '^align|' "$JD_PS"/*.txt 2>/dev/null | cut -f2 | sort | tr '\n' ' ')
      [ "$(jd_screen)" = PlannerScreen ] && [[ " $vals" == *",2 "* && " $vals" == *",-1 "* ]] && step "joint dy: saved ($edited -> stored $vals)" ok || step "joint dy: saved with dy 2 and -1" fail "screen $(jd_screen); listing $edited; stored $vals"
      # 2. The L drawn with the road tool: its end pieces at the joint's level +2 / -1, the west arm one block sideways, nothing red.
      jd_draw; jd_layout
      echo "  tuned: $draw; joint level $jl box $jb; west end $w_l [$w_b]; north end $n_l [$n_b]"
      rw=$(jd_rel "$w_b" "$jb"); rn=$(jd_rel "$n_b" "$jb")
      sw=$(($(jd_lat "$rw" z) - $(jd_lat "$base_w" z))); sn=$(($(jd_lat "$rn" x) - $(jd_lat "$base_n" x)))
      [ -n "$jw" ] && [ -n "$jn" ] && [ "$(jd_field "$jw" bad)" = false ] && [ "$(jd_field "$jn" bad)" = false ] && step "joint dy: the tuned L is planned, not red" ok \
        || step "joint dy: the tuned L is planned, not red" fail "$draw; $(B lineinfo | tail -n +2)"
      [ "$w_l" = $((jl + 2)) ] && [ "$n_l" = $((jl - 1)) ] && step "joint dy: end pieces at the joint's level +2 / -1 (joint $jl, west $w_l, north $n_l)" ok \
        || step "joint dy: end pieces at the joint's level +2 / -1" fail "joint $jl, west $w_l, north $n_l"
      [ "${sw#-}" = 1 ] && [ "$sn" = 0 ] && step "joint dy: against the joint, the west arm one block sideways, the north arm where it was ($sw / $sn)" ok \
        || step "joint dy: against the joint, the west arm one block sideways" fail "west moved $sw ([$base_w] -> [$rw]), north $sn ([$base_n] -> [$rn])"
      # 3. Built in Instant: the end pieces' and the joint's blocks all there (at the heights laid out).
      if jd_build && jd_wait_built "$((cx - JD_ARM)),$cz>$cx,$cz" "$cx,$cz>$cx,$((cz - JD_ARM))"; then
        sleep 8; jw=$(jd_line "$((cx - JD_ARM)),$cz" "$cx,$cz"); jn=$(jd_line "$cx,$cz" "$cx,$((cz - JD_ARM))"); jd_layout
        step "joint dy: the tuned L builds" ok
        jd_check "joint dy: west end piece built at level $w_l" "$jw" "$w_i"
        jd_check "joint dy: north end piece built at level $n_l" "$jn" "$n_i"
        for l in "$jw" "$jn"; do k=$(jd_index_of "$l" "$jb"); [ -n "$k" ] && { jd_check "joint dy: the joint built, nothing missing" "$l" "$k"; break; }; done
        B screenshot jointdy-built >/dev/null
        jd_remove take; sleep 4
      else step "joint dy: the tuned L builds" fail "$(B lineinfo | tail -n +2)"; jd_remove; fi
      # 2b. On a slope: the north arm's land 1-3 blocks higher, the end pieces still at the joint's level +2 / -1.
      if [ -z "$site2" ]; then step "joint dy: no second open spot for the slope (skipped)" ok
      else
        read -r ox oz <<< "$site"; set -- $site2; cx=$1; cz=$2; gy2=$(B ground "$cx $cz"); [[ "$gy2" =~ ^-?[0-9]+$ ]] || gy2=$gy
        B cmd "fill $((cx - 5)) $((gy2 + 1)) $((cz - JD_ARM - 2)) $((cx + 5)) $((gy2 + 8)) $((cz - 4)) air" >/dev/null
        for k in 1 2 3; do B cmd "fill $((cx - 5)) $((gy2 + 1)) $((cz - JD_ARM - 2)) $((cx + 5)) $((gy2 + k)) $((cz - 3 - 4 * k)) grass_block" >/dev/null; done
        sleep 2; B camera "$cx $((cz - 10)) $((gy2 + 40)) 0 75" >/dev/null; sleep 1
        jd_draw; jd_layout
        echo "  slope: $draw; joint level $jl; west end $w_l; north end $n_l; ground at the corner $gy2, north end $(B ground "$cx $((cz - JD_ARM))")"
        [ -n "$jw" ] && [ -n "$jn" ] && [ "$(jd_field "$jw" bad)" = false ] && [ "$(jd_field "$jn" bad)" = false ] && [ "$w_l" = $((jl + 2)) ] && [ "$n_l" = $((jl - 1)) ] \
          && step "joint dy: on a slope too (joint $jl, west $w_l, north $n_l, not red)" ok || step "joint dy: on a slope too" fail "joint $jl, west $w_l, north $n_l; $(B lineinfo | tail -n +2)"
        jd_remove; cx=$ox; cz=$oz
      fi
    fi
    # 4. A deliberate overlap: the north run pushed into the joint until it breaks its blocks, saved with "Save with overlap".
    jd_settings
    jd_open; bad=""
    for i in $(seq 1 12); do jd_nudge "1 0 1 0"; seg=$(echo "$ans" | awk -F'; ' '{print $2}'); [[ "$seg" == *" bad"* ]] && { bad=$seg; break; }; done
    if [ -z "$bad" ]; then step "joint overlap: no destructive depth within 12 steps (skipped)" ok; B close >/dev/null; sleep 1; B modal discard >/dev/null
    else
      B jointsave "" >/dev/null; sleep 1; m=$(B modal); B modal discard >/dev/null; sleep 2
      ov=$(grep -h '^align|' "$JD_PS"/*.txt 2>/dev/null | cut -f2 | grep ',o$' | head -1)
      [[ "$m" == open:* ]] && [ -n "$ov" ] && step "joint overlap: asked, saved with overlap ($bad -> $ov)" ok || step "joint overlap: asked, saved with overlap" fail "modal '$m', stored '$ov'"
      jd_draw; jd_layout
      echo "  overlap: $draw; joint level $jl box $jb; north end $n_l [$n_b]"
      [ -n "$jn" ] && [ "$(jd_field "$jw" bad)" = false ] && [ "$(jd_field "$jn" bad)" = false ] && step "joint overlap: the L with the chosen overlap isn't red" ok \
        || step "joint overlap: the L with the chosen overlap isn't red" fail "$draw; $(B lineinfo | tail -n +2); $(B badpieces "")"
      if jd_build && jd_wait_built "$((cx - JD_ARM)),$cz>$cx,$cz" "$cx,$cz>$cx,$((cz - JD_ARM))"; then
        sleep 8; jw=$(jd_line "$((cx - JD_ARM)),$cz" "$cx,$cz"); jn=$(jd_line "$cx,$cz" "$cx,$((cz - JD_ARM))"); jd_layout
        step "joint overlap: it builds" ok
        # The run's blocks win where it reaches into the joint's box (runs are pasted after every joint).
        jd_check "joint overlap: the run's blocks in the joint's cells" "$jn" "$n_i" "$jb"
        for l in "$jw" "$jn"; do k=$(jd_index_of "$l" "$jb"); [ -n "$k" ] && { echo "  the joint's own blocks within the run's box: $(B piececheck "$l $k ${n_b//,/ }")"; break; }; done
        B screenshot jointdy-overlap >/dev/null
        jd_remove take; sleep 4
      else step "joint overlap: it builds" fail "$(B lineinfo | tail -n +2)"; jd_remove; fi
      # The same value without its o (as a refused one): not applied, the run where it is with no alignment (the saved turn kept).
      f=$(grep -l ',o$' "$JD_PS"/*.txt | head -1)
      if [ -n "$f" ]; then
        sed -i 's/,o$//' "$f"; B reloadsets >/dev/null; sleep 1
        jd_draw; jd_layout; rno=$(jd_rel "$n_b" "$jb"); badno=$(jd_field "$jn" bad); jd_remove
        sed -i '/^align|/d' "$f"; B reloadsets >/dev/null; sleep 1
        jd_draw; jd_layout; rnone=$(jd_rel "$n_b" "$jb"); jd_remove
        [ "$rno" = "$rnone" ] && [ "$badno" = false ] && step "joint overlap: without its o the overlap isn't applied (north end at [$rno] against the joint, as with none)" ok \
          || step "joint overlap: without its o the overlap isn't applied" fail "north end [$rno] against the joint, with no alignment [$rnone], bad=$badno"
      fi
    fi
  fi
  # 5. Nothing left behind for the next steps.
  jd_settings; B tool off >/dev/null
fi
if [ -n "${JD_STANDALONE:-}" ]; then
  echo "== $passes passed, $fails failed, $skips skipped"
  [ "$fails" -gt 0 ] && { printf 'FAILED: %s\n' "${failed[@]}"; exit 1; }
fi
