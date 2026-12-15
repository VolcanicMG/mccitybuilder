#!/bin/bash
# In-game smoke suite for City Builder, driven by the dev bridge (src/bridge, localhost:25599).
#   tools/smoke.sh [checkout]       launch that checkout via ~/mcdev/tools/splaunch.sh (default: this repo), then run
#   tools/smoke.sh --no-launch      run against the client that is already up (planner is switched on)
# Per pack (Byzantine_for_1.20, Sword and Kingdom, Colonial): palette tabs, road / wall tools, role panel, Set up pieces,
# joint editor + Auto-fix, a drawn crossing + Clear, a Huts search; the tuned-joint ratchet (src/test/resources/joint-tuned.txt); then the game log is scanned for failures.
# Prints PASS / FAIL per step; exits non-zero with a summary when any step or the log scan failed.
# Pixel layout assumptions: none of the UI is clicked by coordinates (bridge commands drive it); the crossing is drawn
# with world-projected clicks (like ~/mcdev/tools/draw.sh) around the player, which needs the planner's map view and no
# panel over the screen centre (a 1600x900 window at gui scale 2, as splaunch.sh sets).
SELF=$(cd "$(dirname "$0")/.." && pwd)
# One client at a time: the bridge port is shared, so every run (also --no-launch) must run inside the smoke lock
# (flock <lock> env SMOKE_LOCK_HELD=1 bash tools/smoke.sh ..., as the smoke-run.sh wrapper does).
SMOKE_LOCK=${SMOKE_LOCK:-/home/ethan/.claude/jobs/b19d4547/tmp/smoke.lock}
if [ "${SMOKE_LOCK_HELD:-}" != 1 ] || flock -n "$SMOKE_LOCK" true 2>/dev/null; then
  echo "refusing to run: the smoke lock is not held (SMOKE_LOCK_HELD=1 and a held $SMOKE_LOCK needed; use: flock $SMOKE_LOCK <wrapper that sets SMOKE_LOCK_HELD=1 and runs tools/smoke.sh>)" >&2; exit 2
fi
LOG=~/mcdev/testing-claude/logs/latest.log
PACKS=("Byzantine_for_1.20" "Sword and Kingdom" "Colonial")
# SMOKE_PACKS="A|B" runs only those packs' per-pack block, SMOKE_STOP=packs ends the run after it (diagnosis; the default is the full suite).
[ -n "${SMOKE_PACKS:-}" ] && IFS='|' read -r -a PACKS <<< "$SMOKE_PACKS"
B() { curl -s -m 25 -H 'X-Bridge: 1' -X POST "localhost:25599/$1" --data "$2"; }
fails=0; passes=0; skips=0; failed=()

# step <name> <ok|fail> [detail]: records and prints one result.
step() {
  if [ "$2" = ok ] && [[ "$1" == *skipped* ]]; then skips=$((skips + 1)); echo "SKIP  $1"; elif [ "$2" = ok ]; then passes=$((passes + 1)); echo "PASS  $1"
  else fails=$((fails + 1)); failed+=("$1: $3"); echo "FAIL  $1 -- $3"; fi
}
# screen: the open screen's class (state's screen=).
screen() { B state | sed -n 's/.*screen=\([^ ]*\).*/\1/p'; }
# expect_screen <step> <class>
expect_screen() { local s; s=$(screen); [ "$s" = "$2" ] && step "$1" ok || step "$1" fail "screen is '$s', wanted $2"; }
# retry <bridge cmd> <body>: calls until the answer stops matching "loading" (up to 20 s); answer in $ans.
retry() { for _ in $(seq 20); do ans=$(B "$1" "$2"); [[ "$ans" == loading* ]] || return; sleep 1; done; }

if [ "${1:-}" != "--no-launch" ]; then
  ~/mcdev/tools/splaunch.sh "${1:-$SELF}" || { echo "FAIL  launch"; exit 1; }
fi
B planner on >/dev/null; sleep 2
# The test client runs on DEFAULT piece settings: splaunch copies Ethan's tuned piece-set files in, so they are removed (and read again); only the tuning pass installs its fixture.
rm -f ~/mcdev/testing-claude/mccitybuilder/piecesets/*.txt; B reloadsets >/dev/null; sleep 1
expect_screen "planner opens" PlannerScreen
[ "$(screen)" = PlannerScreen ] || { echo "planner not open, aborting"; exit 1; }
# LIVE_AUDIT=1: only the live-pack joint audit (tools/smoke_liveaudit.sh), nothing else.
if [ -n "${LIVE_AUDIT:-}" ]; then . "$SELF/tools/smoke_liveaudit.sh"; exit 0; fi

# aclick / ahover <anchor>: mouse click / move at the centre of a drawn panel control (bridge anchor); returns 1 when it isn't drawn.
aclick() { local c; c=$(B anchor "$1"); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "click $5 $6" >/dev/null; }
ahover() { local c; c=$(B anchor "$1"); [[ -z "$c" || "$c" == none || "$c" == usage* ]] && return 1; set -- $c; B mouse "move $5 $6" >/dev/null; }

# lines_now: the plan's line count.
lines_now() { B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p'; }
# ground_at <x> <y> <z>: the screen point on the ground at x z (the pick polled until the world under the camera is
# drawn: headless software rendering is slow), or the raw projection after ~9 s.
ground_at() {
  local s g i
  for i in $(seq 30); do
    s=$(B project "$1 $2 $3"); g=$(B pick "$s" | awk -F', ' '{print $2}')
    [[ "$g" =~ ^-?[0-9]+$ ]] && { B project "$1 $((g + 1)) $3"; return; }
    sleep 0.3
  done
  B project "$1 $2 $3"
}
# click_at <screen point>: hover (the planner aims on the move), then click.
click_at() { B mouse "move $1" >/dev/null; sleep 0.3; B mouse "click $1" >/dev/null; }
# wait_lines <n>: up to 5 s for the plan to hold more than n lines.
wait_lines() { local i; for i in $(seq 25); do [ "$(lines_now)" -gt "$1" ] && return 0; sleep 0.2; done; return 1; }
# wait_family: up to 20 s for the tool's family (its pieces) to load; clicks before that draw nothing.
wait_family() { local i; for i in $(seq 40); do B state | grep -q 'family=null' || return 0; sleep 0.5; done; return 1; }

# crossing <x y z>: two straight road segments crossing at the player's block, clicked at their ground points, chains ended.
# <half> is the segments' half length: the caller retries longer when a pack's straights don't fit (Sword and
# Kingdom's 5-lane roads need 15+ cells), short first since longer ones reach into the colony's buildings.
# Waits for the family to load, then repeats each segment's end click (up to 3 times) until the plan gains a line;
# one Escape per segment as before (a second would put the tool away, a third close the planner).
crossing() {
  local px=$1 py=$2 pz=$3 h=$4 seg try n a b
  wait_family
  B camera "$px $pz $((py + 45)) 0 80" >/dev/null; sleep 1
  for seg in "-$h 0 $h 0" "0 -$h 0 $h"; do
    set -- $seg
    n=$(lines_now)
    a=$(ground_at "$(echo "$px + $1 + 0.5" | bc)" "$py" "$(echo "$pz + $2 + 0.5" | bc)")
    b=$(ground_at "$(echo "$px + $3 + 0.5" | bc)" "$py" "$(echo "$pz + $4 + 0.5" | bc)")
    click_at "$a"; sleep 0.5
    for try in 1 2 3; do click_at "$b"; wait_lines "${n:-0}" && break; done
    B key escape >/dev/null; sleep 0.5
  done
}

# chain <x y z> <dx dz>...: one chain through the points (offsets from x z), clicked at their ground points, then ended.
# Every click after the first waits for the plan to gain its segment (clicked again up to 3 times).
chain() { chain_open "$@"; B key escape >/dev/null; sleep 0.5; }
# chain_open: the same clicks, the chain left drawing.
chain_open() {
  local px=$1 py=$2 pz=$3 pt n try first=1; shift 3
  wait_family
  B camera "$px $pz $((py + 45)) 0 80" >/dev/null; sleep 1
  while [ $# -ge 2 ]; do
    pt=$(ground_at "$(echo "$px + $1 + 0.5" | bc)" "$py" "$(echo "$pz + $2 + 0.5" | bc)"); shift 2
    for try in 1 2 3; do
      n=$(lines_now); click_at "$pt"
      [ "$first" = 1 ] && { sleep 0.5; break; }
      wait_lines "${n:-0}" && break
    done
    first=0
  done
}

# recover <step>: back to the planner when a step left another screen (its question box answered Discard, then
# closed): reported as a FAIL of that step, so one stuck screen doesn't fail every later step.
recover() {
  local s; s=$(screen)
  [ "$s" = PlannerScreen ] && return
  step "$1" fail "left screen $s (modal: $(B modal))"
  B modal discard >/dev/null; sleep 0.5
  [ "$(screen)" = PlannerScreen ] || { B close >/dev/null; sleep 1; }
  [ "$(screen)" = PlannerScreen ] || { B modal discard >/dev/null; sleep 0.5; }
}

# Fit (windowed, restored after): a window of <w>x<h> at GUI scale <scale> is <gw>x<gh> GUI units; the panel must stay wholly on screen
# with its footer and (edit mode) Picks controls reachable. window() is sent twice: the GUI scale is clamped against the old size the first time.
setwin() { B window "$1 $2 $3" >/dev/null; sleep 2; B window "$1 $2 $3" >/dev/null; sleep 3; }
# fit_case <label> <win w> <win h> <scale> <gui h> <tool> <edit 0|1>: skipped (ok) when the window doesn't reach that GUI height.
fit_case() {
  local label=$1 gh=$5 tool=$6 edit=$7 lay ly lh qb ph tr lx lw ok=1 a c
  B tool off >/dev/null; B tool "$tool" >/dev/null; setwin "$2" "$3" "$4"
  [ "$edit" = 1 ] && { aclick edit; sleep 1; }
  lay=$(B panelstate layout); read -r lx ly lw lh qb ph tr _ <<< "$lay"
  if [ "${lay##*x}" != "$gh" ]; then step "fit $label: skipped, window is ${lay##*gui=}" ok
  else
    [ "${ly:-0}" -ge 0 ] && [ $((ly + lh)) -le "$gh" ] || ok=0
    local want="edit pieces build undo remove clear done tile_STRAIGHT"; [ "$edit" = 1 ] && want="$want pick_segment pick_whole"; [ "$tool" = wall ] && want="$want gate"
    for a in $want; do
      c=$(B anchor "$a"); if [ "$c" = none ]; then ok=0; else set -- $c; [ $(($2 + $4)) -le "$gh" ] && [ "$2" -ge 0 ] || ok=0; fi
    done
    [ $ok = 1 ] && step "fit $label: panel and every control on screen ($lay)" ok || step "fit $label: panel and every control on screen" fail "$lay"
  fi
  [ "$edit" = 1 ] && { aclick edit; sleep 1; }
}
B tool road >/dev/null; setwin 1280 720 2
lay=$(B panelstate layout); read -r lx ly lw lh qb ph tr _ <<< "$lay"; gh=${lay##*x}
if [ "$gh" != 360 ]; then step "fit 1280x720: window resize" fail "gui height $gh ($lay)"
elif [ "${ph:-0}" -ge 48 ] && [ "${ly:-0}" -ge $((qb + 4)) ] && [ $((ly + lh)) -le 360 ] && [ "$(B anchor card)" != none ]; then step "fit 1280x720: preview shown, clear of the queue, on screen ($lay)" ok
else step "fit 1280x720: preview shown, clear of the queue, on screen" fail "$lay"; fi
fit_case "480x270 road" 1920 1080 4 270 road 0
fit_case "480x270 wall edit" 1920 1080 4 270 wall 1
fit_case "426x240 wall edit" 852 480 2 240 wall 1
B tool off >/dev/null; B tool road >/dev/null; setwin 1600 900 2

# The large preview window takes a drag (it turns the piece): press inside it, dragging is on; release, off; then close it.
if aclick expand; then
  sleep 1; c=$(B anchor big_card)
  if [ "$c" = none ]; then step "large preview: drag turns it" fail "window not drawn"
  else
    set -- $c; B mouse "press $5 $6" >/dev/null; d1=$(B panelstate dragging); B mouse "release $5 $6" >/dev/null; d2=$(B panelstate dragging)
    [ "$d1" = true ] && [ "$d2" = false ] && step "large preview: drag turns it (dragging $d1, after release $d2)" ok || step "large preview: drag turns it" fail "dragging $d1 / $d2"
  fi
  aclick big_close; sleep 1
  [ "$(B anchor big_card)" = none ] && step "large preview: close button closes it" ok || step "large preview: close button closes it" fail "still drawn"
else step "large preview: drag turns it" fail "no expand button"; fi
B tool off >/dev/null

# The set-up screen's fit: save / More / Cancel, the straight tile and the first row stay on screen at 1280x720 (GUI 640x360) and 1920x1080 (480x270).
setup_fit() {
  local w=$1 h=$2 sc=$3 gw=$4 gh=$5 ok=1 a c st gui ans
  setwin "$w" "$h" "$sc"
  ans=$(B open "setup wall"); for _ in 1 2 3 4 5 6; do [[ "$ans" == ok* ]] && break; sleep 3; ans=$(B open "setup wall"); done
  [[ "$ans" == ok* ]] || { step "set-up fit ${gw}x${gh}: skipped ($ans)" ok; return; }
  sleep 3; st=$(B state); gui=${st#*gui=}; gui=${gui%%@*}
  if [ "$gui" != "${gw}x${gh}" ]; then step "set-up fit ${gw}x${gh}: skipped, window is $gui" ok; B close >/dev/null; sleep 1; return; fi
  for a in save more cancel tile_STRAIGHT row_0; do
    c=$(B anchor "$a"); if [ "$c" = none ]; then ok=0; else set -- $c; [ "$1" -ge 0 ] && [ "$2" -ge 0 ] && [ $(($1 + $3)) -le "$gw" ] && [ $(($2 + $4)) -le "$gh" ] || ok=0; fi
  done
  [ $ok = 1 ] && step "set-up fit ${gw}x${gh}: footer, tiles and rows on screen" ok || step "set-up fit ${gw}x${gh}: footer, tiles and rows on screen" fail "$(B anchor save) / $(B anchor tile_STRAIGHT) / $(B anchor row_0)"
  B close >/dev/null; sleep 1
}
setup_fit 1280 720 2 640 360
setup_fit 1920 1080 4 480 270
B tool off >/dev/null; setwin 1600 900 2

# Materials check: the line panel's "Needs" row and the Materials panel. Hidden in creative Instant; a road's needs > 0;
# items in the player's inventory and in a warehouse's racks raise "have" (the server answers the stock request); a hut entry shows under Huts.
# mfield <name>: a number out of the first line of `materials`.
echo "== materials"
mfield() { B materials | head -1 | sed 's/^/ /' | sed -n "s/.* $1=\([^ ]*\).*/\1/p"; }
# mrow <item> <field>: that item's need= / have= / missing= in the current tab.
mrow() { B materials | grep "^$1 " | sed -n "s/.* $2=\([0-9]*\).*/\1/p"; }
recover "materials: start on the planner"
B pack "Colonial" >/dev/null; sleep 2
B cmd "gamemode creative" >/dev/null; B tool off >/dev/null; B tool road >/dev/null; sleep 1
B materials "mode INSTANT" >/dev/null; sleep 1
[ "$(mfield shown)" = false ] && [ "$(B anchor materials)" = none ] && step "materials: hidden in creative Instant" ok || step "materials: hidden in creative Instant" fail "shown=$(mfield shown) row=$(B anchor materials)"
B materials "mode BUILDERS_FREE" >/dev/null; sleep 1
[ "$(mfield shown)" = false ] && step "materials: hidden in creative Builders (free)" ok || step "materials: hidden in creative Builders (free)" fail "shown=$(mfield shown)"
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
if [ -z "$pos" ]; then step "materials: checks" fail "no player position"
else
  set -- $pos; mx=$1; my=$2; mz=$3
  # A warehouse for the stock (placed instantly in creative Instant; the colony registers it a moment later).
  B materials "mode INSTANT" >/dev/null; B ghost "minecolonies:blockhutwarehouse $((mx - 9)) $my $((mz - 11))" >/dev/null; sleep 3; B key key.keyboard.enter >/dev/null
  wh=""; for _ in $(seq 30); do wh=$(B buildings | grep "minecolonies:warehouse" | head -1 | sed -n 's/^\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\) .*/\1 \2 \3/p'); [ -n "$wh" ] && break; sleep 2; done
  B ghost off >/dev/null
  B materials "mode BUILDERS" >/dev/null; sleep 1
  [ "$(mfield shown)" = true ] && [ "$(B anchor materials)" != none ] && step "materials: shown in creative Builders" ok || step "materials: shown in creative Builders" fail "shown=$(mfield shown) row=$(B anchor materials)"
  B tool off >/dev/null; B tool road >/dev/null; sleep 1
  # Deltas, not absolutes: the world's own plan (huts, roads) may already need items.
  for _ in $(seq 20); do [ "$(mfield loading)" = false ] && break; sleep 1; done
  need_a=$(mfield need); huts_a=$(mfield huts); roads_a=$(mfield roads)
  # The road must land (a click during the warehouse's arrival could miss): drawn again until a new road is planned,
  # then its pieces laid out (complete=true) before the needs are read.
  lines_a=$(B route lines | wc -w)
  for _ in 1 2 3; do chain $mx $my $mz -8 0 8 0; sleep 1; [ "$(B route lines | wc -w)" -gt "$lines_a" ] && break; done
  for _ in $(seq 20); do [[ "$(B lineinfo | grep -v "^$" | tail -1)" == *"complete=true pieces="[1-9]* ]] && break; sleep 1; done
  need=0; for _ in $(seq 30); do need=$(mfield need); [ "${need:-0}" -gt "${need_a:-0}" ] && [ "$(mfield loading)" = false ] && break; sleep 1; done
  [ "${need:-0}" -gt "${need_a:-0}" ] && [ "$(mfield roads)" -gt "${roads_a:-0}" ] && [ "$(mfield huts)" = "$huts_a" ] && [ $((need - need_a)) = $(( $(mfield roads) - roads_a )) ] && step "materials: a planned road needs items (+$((need - need_a)) items, all in roads; huts unchanged at $huts_a)" ok || step "materials: a planned road needs items" fail "before need=$need_a roads=$roads_a huts=$huts_a; $(B materials | head -1)"
  item=$(B materials | sed -n '2p' | cut -d' ' -f1)
  need0=$(mrow "$item" need); miss0=$(mfield missing)
  # The open panel: tabs, rows, screenshots.
  aclick materials; sleep 1
  [ "$(mfield open)" = true ] && [ "$(B anchor materials_tab_huts)" != none ] && step "materials: the row opens the panel" ok || step "materials: the row opens the panel" fail "open=$(mfield open)"
  B screenshot "materials-panel" >/dev/null
  aclick materials_tab_huts; sleep 1
  [ "$(mfield huts)" = "$huts_a" ] && [ "$(mfield tab)" = HUTS ] && step "materials: Huts tab total not changed by the planned road ($huts_a)" ok || step "materials: Huts tab total not changed by the planned road" fail "$(B materials | head -1)"
  aclick materials_tab_roads; sleep 1
  [ -n "$(B materials | sed -n 2p)" ] && step "materials: Roads & walls tab lists the road's items" ok || step "materials: Roads & walls tab lists the road's items" fail "empty"
  aclick materials_tab_all; sleep 1
  # Inventory raises have.
  # A modest amount (the creative inventory holds only so much): have rises by exactly what was given, short falls with it.
  amt=$need0; [ "$amt" -gt 256 ] && amt=256
  have0=$(mrow "$item" have)
  B cmd "give @s $item $amt" >/dev/null; sleep 2
  [ "$(mrow "$item" have)" = $((have0 + amt)) ] && [ "$(mfield missing)" -lt "$miss0" ] && step "materials: items in the inventory raise have by what was given ($item +$amt)" ok || step "materials: items in the inventory raise have" fail "have $have0 +$amt -> $(mrow "$item" have); $(B materials | head -3 | tr '\n' '|')"
  # Warehouse racks raise have, after the refresh button asks the server (at most one request per 2 s).
  if [ -z "$wh" ]; then step "materials: warehouse stock (no warehouse registered: skipped)" fail "warehouse not found"
  else
    item2=$(B materials | sed -n '3p' | cut -d' ' -f1); h0=$(mrow "$item2" have)
    B stock "$wh $item2 7" >/dev/null; sleep 2.5
    aclick materials_refresh; sleep 3
    h1=$(mrow "$item2" have)
    [ "$(mfield stockKnown)" = true ] && [ "${h1:-0}" -eq $((h0 + 7)) ] && step "materials: warehouse racks raise have after refresh ($item2 $h0 -> $h1)" ok || step "materials: warehouse racks raise have after refresh" fail "$item2 $h0 -> $h1; $(B materials | head -1)"
  fi
  # A planned hut shows under Huts, and the totals add up.
  B planentry "minecolonies:blockhutbuilder Colonial fundamentals/builder1.blueprint 1 $((mx + 20)) $my $((mz + 20))" >/dev/null
  hn=0; for _ in $(seq 30); do hn=$(mfield huts); [ "${hn:-0}" -gt "$huts_a" ] && [ "$(mfield loading)" = false ] && break; sleep 1; done
  [ "${hn:-0}" -gt "$huts_a" ] && [ "$(mfield need)" -ge "$hn" ] && step "materials: a planned hut adds to Huts ($huts_a -> $hn)" ok || step "materials: a planned hut adds to Huts" fail "$(B materials | head -1)"
  B screenshot "materials-huts" >/dev/null
  # Fit: the panel stays on screen in a small window.
  setwin 852 480 2
  c=$(B anchor materials_close); set -- $c
  [ "$c" != none ] && [ "$2" -ge 0 ] && [ $(($2 + $4)) -le 240 ] && step "materials: panel on screen at 426x240 ($c)" ok || step "materials: panel on screen at 426x240" fail "close at $c"
  setwin 1600 900 2
  aclick materials_close; sleep 1
  [ "$(mfield open)" = false ] && step "materials: close button closes the panel" ok || step "materials: close button closes the panel" fail "open=$(mfield open)"
  # The plan panel's Materials button (no road tool): opens the same panel on the Huts tab, listing the planned hut's items.
  B tool off >/dev/null; aclick toolbar_plan; sleep 2
  if aclick plan_materials; then
    sleep 1; B screenshot "materials-plan" >/dev/null
    [ "$(mfield open)" = true ] && [ "$(mfield tab)" = HUTS ] && [ -n "$(B materials | sed -n 2p)" ] && [ "$(B anchor materials_close)" != none ] && step "materials: plan panel button opens the Huts tab ($(B materials | sed -n 2p | cut -d' ' -f1)...)" ok || step "materials: plan panel button opens the Huts tab" fail "$(B materials | head -2 | tr '\n' '|')"
    aclick materials_close; sleep 1
  else step "materials: plan panel button opens the Huts tab" fail "no plan_materials button"; fi
  # Plan mode + road tool: the plan panel (with its Materials button) stacks above the line panel, both on screen, clear of the queue.
  B tool road >/dev/null
  for wc in "1920 1080 4 270" "1280 720 2 360"; do
    set -- $wc; setwin "$1" "$2" "$3"; gh=$4
    read -r lx ly lw lh qb ph tr _ <<< "$(B panelstate layout)"; read -r _ py _ phh _ <<< "$(B anchor plan_panel)"
    if [ "$(B state | sed -n 's/.*gui=[0-9]*x\([0-9]*\)@.*/\1/p')" != "$gh" ]; then step "materials: plan + line panels at GUI height $gh (skipped, window differs)" ok
    elif [ -n "$py" ] && [ "$phh" -le 98 ] && [ "$(B anchor plan_materials)" = none ] && [ $((py + phh)) -le "$ly" ] && [ $((ly + lh)) -le "$gh" ]; then step "materials: plan + line panels on screen, plan panel not grown by the Materials button at GUI height $gh (plan $py+$phh, line $ly+$lh, queue $qb)" ok
    else step "materials: plan + line panels at GUI height $gh" fail "plan y=$py h=$phh, line $ly+$lh, queue bottom $qb"; fi
  done
  setwin 1600 900 2; B tool off >/dev/null
  aclick toolbar_plan; sleep 1; B tool road >/dev/null
  B planentry clear >/dev/null; B clearlines >/dev/null
  need=1; for _ in $(seq 10); do need=$(mfield need); [ "$need" = 0 ] && break; sleep 1; done
  [ "$need" = 0 ] && step "materials: Clear empties the needs" ok || step "materials: Clear empties the needs" fail "need=$need"
  # A hut planned at level 3 is built through levels 1-3: its needs exceed the level-3 blueprint alone (the same path planned at level 1).
  wait_huts() { local v=0; for _ in $(seq 30); do v=$(mfield huts); [ "${v:-0}" -gt 0 ] && [ "$(mfield loading)" = false ] && { v=$(mfield huts); break; }; sleep 1; done; echo "$v"; }
  B planentry "minecolonies:blockhutbuilder Colonial fundamentals/builder3.blueprint 3 $((mx + 20)) $my $((mz + 20))" >/dev/null; h3=$(wait_huts)
  B planentry clear >/dev/null; sleep 2
  B planentry "minecolonies:blockhutbuilder Colonial fundamentals/builder3.blueprint 1 $((mx + 20)) $my $((mz + 20))" >/dev/null; h1=$(wait_huts)
  [ "${h1:-0}" -gt 0 ] && [ "${h3:-0}" -gt "$h1" ] && step "materials: a level-3 hut counts levels 1-3 ($h3 > level-3 alone $h1)" ok || step "materials: a level-3 hut counts levels 1-3" fail "level 3: $h3, level-3 blueprint alone: $h1"
  B planentry clear >/dev/null
fi
B materials "mode BUILDERS_FREE" >/dev/null; B tool off >/dev/null
[ -n "${SMOKE_ONLY:-}" ] && { echo "== $passes passed, $fails failed, $skips skipped"; [ "$fails" -gt 0 ] && printf 'FAILED: %s\n' "${failed[@]}"; exit $((fails > 0)); }

# LIVE_PROBE=<letters>: diagnostic probes (tools/smoke_probe.sh), nothing else.
if [ -n "${LIVE_PROBE:-}" ]; then . "$SELF/tools/smoke_probe.sh"; exit 0; fi
for pack in "${PACKS[@]}"; do
  echo "== $pack"
  recover "$pack: start on the planner"
  ans=$(B pack "$pack")
  case "$ans" in "$pack of "*) step "$pack: pack selected" ok ;; *) step "$pack: pack selected" fail "$ans"; continue ;; esac
  sleep 2
  B tool off >/dev/null

  # Palette tabs: Huts / Decor / Other each keep the planner open.
  for tab in huts deco other; do
    ans=$(B tab "$tab"); sleep 1
    [ "$(screen)" = PlannerScreen ] && [[ "$ans" == "tab=$tab "* ]] && step "$pack: tab $tab ($ans)" ok || step "$pack: tab $tab" fail "$ans, screen $(screen)"
  done
  B tab huts >/dev/null

  # Road and wall tools.
  for t in road wall; do
    ans=$(B tool "$t"); sleep 1
    [ "$ans" = "tool=$t" ] && [ "$(screen)" = PlannerScreen ] && step "$pack: $t tool" ok || step "$pack: $t tool" fail "$ans"
  done

  # Role panel (the wall tool's family; a pack without wall pieces has none: reported, not failed). The family loads late on a slow first pack: waited for.
  wait_family
  ans=$(B rolepanel on); sleep 1
  [ "$(screen)" = PlannerScreen ] && step "$pack: role panel (${ans#*family=})" ok || step "$pack: role panel" fail "screen $(screen)"
  B rolepanel off >/dev/null

  # The line panel's controls (bridge anchors: boxes of the drawn controls, clicked at their centre; skipped without a family).
  if [ "$(B rolepanel off)" = "rolepanel=off family=null" ]; then step "$pack: panel controls (no wall set: skipped)" ok
  else
    sleep 1
    [ "$(B panelstate picks)" = false ] && step "$pack: Picks row hidden while drawing" ok || step "$pack: Picks row hidden while drawing" fail "$(B panelstate picks)"
    aclick edit; sleep 1
    [ "$(B panelstate picks)" = true ] && step "$pack: Picks row shown in edit mode" ok || step "$pack: Picks row shown in edit mode" fail "$(B panelstate picks)"
    aclick edit; sleep 1
    [ "$(B panelstate picks)" = false ] && step "$pack: Picks row hidden again" ok || step "$pack: Picks row hidden again" fail "$(B panelstate picks)"
    # Pieces button opens the panel; a role's > changes the pick, < puts it back (the start pick is restored by value at the end).
    aclick pieces; sleep 1
    if ! ahover role_next_CORNER; then step "$pack: Pieces button opens the Pieces panel" fail "no role rows"
    else
      step "$pack: Pieces button opens the Pieces panel" ok
      sleep 1; tp=$(B tip)
      [ -n "$tp" ] && step "$pack: role > hover shows a tooltip ($tp)" ok || step "$pack: role > hover shows a tooltip" fail "empty"
      r0=$(B panelstate "role CORNER"); orig=${r0##*pick=}
      aclick role_next_CORNER; sleep 1; r1=$(B panelstate "role CORNER")
      aclick role_prev_CORNER; sleep 1; r2=$(B panelstate "role CORNER")
      B panelstate "setrole CORNER $orig" >/dev/null
      [ "$r0" != "$r1" ] && [ "$r0" = "$r2" ] && step "$pack: role > changes the pick, < restores it ($r0 -> $r1)" ok || step "$pack: role > changes the pick" fail "$r0 / $r1 / $r2"
    fi
    B rolepanel off >/dev/null; sleep 1
    [ "$(B anchor role_next_CORNER)" = none ] && step "$pack: Pieces panel closes" ok || step "$pack: Pieces panel closes" fail "still drawn"
    # Piece-type tiles: a click selects the preview's role, hover shows that piece in 3D (the first part this set has besides the straight).
    role=""; for r in CORNER TOWER END TEE CROSS GATE; do [ "$(B panelstate "has $r")" = true ] && [ "$(B anchor "tile_$r")" != none ] && { role=$r; break; }; done
    if [ -z "$role" ]; then step "$pack: tile click selects the preview role (set has only straights: skipped)" ok
    else
      aclick "tile_$role"; sleep 1; pr=$(B panelstate preview)
      # (the families rebuild after the role-pick step saved its override: wait for the piece, up to 10 s, re-aiming each time)
      tp=""; for _ in $(seq 10); do ahover "tile_$role"; sleep 1; tp=$(B tip); [ -n "$tp" ] && break; done
      [ "$pr" = "$role" ] && step "$pack: tile click selects the preview role ($pr)" ok || step "$pack: tile click selects the preview role" fail "preview is '$pr', wanted $role"
      [ -n "$tp" ] && step "$pack: tile hover shows a 3D tooltip ($tp)" ok || step "$pack: tile hover shows a 3D tooltip" fail "empty"
      aclick tile_STRAIGHT; sleep 0.5
      B mouse "move 5 5" >/dev/null
    fi
  fi

  # Joint count ("Fix joints (N)"): what the line panel worked out, a fresh probe and the joint check's own verdicts agree, for a road and a wall set.
  for t in road wall; do
    B tool off >/dev/null; B tool "$t" >/dev/null; sleep 2
    for _ in 1 2 3 4 5 6 7 8; do jc=$(B jointcount); [[ "$jc" == "no family"* || ( "$jc" == *panel=*/* && "$jc" != *+* && "$jc" != *panel=none* ) ]] && break; sleep 2; done
    if [[ "$jc" == "no family"* ]]; then step "$pack: joint count, $t (no $t set: skipped)" ok
    else
      ref=${jc#ref=}; ref=${ref%% *}; pr=${jc#*probe=}; pr=${pr%% *}; pn=${jc#*panel=}; pn=${pn%% *}
      [ "$ref" = "$pr" ] && [ "$pr" = "$pn" ] && [[ "$ref" != *+* ]] && step "$pack: joint count, $t: panel = probe = check ($jc)" ok || step "$pack: joint count, $t" fail "$jc"
      # The badge is the number of real problems (minor ones never badge): equal to the check's real count, empty for 0.
      bad=${ref%%/*}; bd=${jc#*badge=[}; bd=${bd%%]*}; want=""; [ "$bad" -gt 0 ] 2>/dev/null && want=$bad
      [ "$bd" = "$want" ] && step "$pack: joint count, $t: badge [$bd] = real problems ($bad; minor never badge)" ok || step "$pack: joint count, $t: badge = real problems" fail "badge [$bd], real $bad; $jc"
      sleep 1
      if [ "$bad" -gt 0 ] 2>/dev/null; then [ "$(B anchor joints_badge)" != none ] && step "$pack: joint count, $t: badge shown for $bad" ok || step "$pack: joint count, $t: badge shown" fail "no badge for $bad"
      else [ "$(B anchor joints_badge)" = none ] && step "$pack: joint count, $t: no badge for 0" ok || step "$pack: joint count, $t: no badge for 0" fail "badge drawn"; fi
    fi
  done
  B tool off >/dev/null; B tool wall >/dev/null; sleep 1

  # Set up pieces.
  retry open setup
  if [[ "$ans" == ok* ]]; then sleep 1; expect_screen "$pack: Set up pieces opens" PieceSetScreen; else step "$pack: Set up pieces opens" fail "$ans"; fi
  # "Same as…": the pick list (long in big folders, it scrolls) keeps Cancel reachable as its last button.
  # (the list needs every blueprint folder of the pack read: a big pack under load takes longer than retry's 20 s)
  t0=$SECONDS; for _ in $(seq 120); do ans=$(B variantpick ""); [[ "$ans" == loading* ]] || break; sleep 1; done; echo "NOTE  $pack: Same as… list ready after $((SECONDS - t0)) s"
  [[ "$ans" == open:*"| Cancel" ]] && step "$pack: Same as… list keeps Cancel ($(grep -o '|' <<< "$ans" | wc -l) buttons)" ok || step "$pack: Same as… list keeps Cancel" fail "${ans:0:120}"
  B modal keep >/dev/null; sleep 0.5
  B close >/dev/null; sleep 1
  # Nothing changed: Cancel closes without a question.
  ans=$(B modal); [ "$ans" = none ] && step "$pack: Set up pieces Cancel asks nothing" ok || step "$pack: Set up pieces Cancel asks nothing" fail "$ans"
  expect_screen "$pack: Set up pieces Cancel" PlannerScreen
  recover "$pack: Set up pieces Cancel"

  # Set up pieces screen: change a piece's role with its picker, the role tile's badge follows; save; reopen: it persisted; restore.
  # (The first piece that plays the straight is the one stepped: it is in the family whose tiles show.)
  rowrole() { local r=${1#*rows=}; tr ',' '\n' <<< "$r" | grep -m1 "^$2:" | cut -d: -f2; }
  for t in road wall; do
    ans=$(B open "setup $t"); [[ "$ans" == ok* ]] || { step "$pack: set-up picker, $t (no $t set: skipped)" ok; continue; }
    sleep 2; st=$(B setupstate)
    miss=$(grep -o '[A-Z]*:missing' <<< "$st" | head -1); miss=${miss%%:*}
    idx=$(tr ',' '\n' <<< "${st#*rows=}" | grep -m1 ':STRAIGHT$' | cut -d: -f1)
    if [ -z "$miss" ] || [ -z "$idx" ]; then step "$pack: set-up picker, $t (every role set, or no straight row: skipped)" ok
    else
      # The same row's > clicked twice (the mouse stays over the list, so the order holds): that row advances twice, no other row changes.
      except_row() { tr ',' '\n' <<< "${1#*rows=}" | grep -v "^$2:" | paste -sd,; }
      # (a straight row that is in view: the list may be long and scrolled to its top)
      vis=""; for c in $(tr ',' '\n' <<< "${st#*rows=}" | grep ':STRAIGHT$' | cut -d: -f1); do [ "$(B anchor "row_next_$c")" != none ] && { vis=$c; break; }; done
      if [ -z "$vis" ]; then step "$pack: set-up picker clicked twice (no straight row in view: skipped)" ok
      else
      ra=$(rowrole "$st" "$vis"); aclick "row_next_$vis"; sleep 0.6; s1=$(B setupstate); aclick "row_next_$vis"; sleep 0.6; s2=$(B setupstate)
      rb=$(rowrole "$s1" "$vis"); rc=$(rowrole "$s2" "$vis")
      if [ -n "$rb" ] && [ "$ra" != "$rb" ] && [ "$rb" != "$rc" ] && [ "$(except_row "$st" "$vis")" = "$(except_row "$s2" "$vis")" ]; then step "$pack: set-up picker clicked twice steps the same row ($t: $ra -> $rb -> $rc, others unchanged)" ok
      else step "$pack: set-up picker clicked twice steps the same row" fail "row $vis $ra -> $rb -> $rc; $s2"; fi
      B setupstep "$vis -1" >/dev/null; B setupstep "$vis -1" >/dev/null; B mouse "move 5 5" >/dev/null; sleep 0.6
      fi
      st=$(B setupstate)
      # A folder of several roads (Sword and Kingdom's lane families) shows one family's tiles: the first straight row may belong to another family, so
      # each straight row is tried until one turns the shown tile; a row that doesn't is put back.
      got=""; first=$idx
      for ci in $(tr ',' '\n' <<< "${st#*rows=}" | grep ':STRAIGHT$' | cut -d: -f1 | head -8); do
        for _ in $(seq 14); do B setupstep "$ci 1" >/dev/null; sleep 0.4; st2=$(B setupstate); [ "$(rowrole "$st2" "$ci")" = "$miss" ] && break; done
        if [ "$(rowrole "$st2" "$ci")" = "$miss" ] && [[ "$st2" == *"$miss:ok"* ]]; then idx=$ci; got=1; break; fi
        for _ in $(seq 14); do [ "$(rowrole "$(B setupstate)" "$ci")" = STRAIGHT ] && break; B setupstep "$ci -1" >/dev/null; sleep 0.4; done
      done
      [ -z "$got" ] && idx=$first
      [ -n "$got" ] && [[ "$st2" == *"$miss:ok"* ]] && step "$pack: set-up picker, $t: STRAIGHT -> $miss turns its tile to a check" ok || step "$pack: set-up picker, $t: tile badge follows" fail "$miss row $idx; $st2"
      aclick save; sleep 1; B close >/dev/null; sleep 1
      B open "setup $t" >/dev/null; sleep 2; st3=$(B setupstate)
      [ "$(rowrole "$st3" "$idx")" = "$miss" ] && [[ "$st3" == *"$miss:ok"* ]] && step "$pack: set-up save persisted ($t: row $idx is $miss after reopening)" ok || step "$pack: set-up save persisted" fail "row $idx; $st3"
      # Restore: back to the straight, saved.
      for _ in $(seq 14); do [ "$(rowrole "$(B setupstate)" "$idx")" = STRAIGHT ] && break; B setupstep "$idx -1" >/dev/null; sleep 0.4; done
      aclick save; sleep 1; B close >/dev/null; sleep 1
      B open "setup $t" >/dev/null; sleep 2; st4=$(B setupstate)
      [ "$(rowrole "$st4" "$idx")" = STRAIGHT ] && [[ "$st4" == *"$miss:missing"* ]] && step "$pack: set-up restored ($t: row $idx is a straight again, $miss not set)" ok || step "$pack: set-up restored" fail "row $idx; $st4"
    fi
    B close >/dev/null; sleep 1
    [ "$(screen)" = PlannerScreen ] || { B modal discard >/dev/null; sleep 1; }
  done
  recover "$pack: set-up picker"

  # Joint editor + Auto-fix.
  retry open joint
  if [[ "$ans" == ok* ]]; then
    sleep 1; expect_screen "$pack: joint editor opens" JointEditorScreen
    # Simple mode lists every case Advanced lists (both corner turns), one of them shown.
    sleep 1; cs=$(B jointcases); B jointmode more >/dev/null; sleep 1; ca=$(B jointcases); B jointmode simple >/dev/null
    if [[ "$cs" == "simple:" ]]; then step "$pack: joint editor case list (no cases yet: skipped)" ok
    elif [ "${cs#simple:}" = "${ca#more:}" ] && [[ "$cs" == *"*"* ]] && { [[ "$cs" != *"Corner (turning right)"* ]] || [[ "$cs" == *"Corner (turning left)"* ]]; }; then
      step "$pack: joint editor Simple lists both corner turns, as Advanced (${cs:0:90})" ok
    else step "$pack: joint editor Simple lists both corner turns" fail "simple '$cs' / advanced '$ca'"; fi
    # Mirror joint piece (M): the chosen orientation gains the mirror bit (4-7); M again takes it off.
    retry editorturn ""
    if [[ "$ans" == *layout=true ]]; then
      B key key.keyboard.m >/dev/null; sleep 0.5; m1=$(B editorturn)
      B key key.keyboard.m >/dev/null; sleep 0.5; m2=$(B editorturn)
      t1=${m1#turn=}; t1=${t1%% *}; t2=${m2#turn=}; t2=${t2%% *}
      [ "${t1:--1}" -ge 4 ] && [ "${t2:--1}" -ge 0 ] && [ "${t2:-9}" -lt 4 ] && [ $((t1 - 4)) -eq "$t2" ] \
        && step "$pack: joint editor Mirror (M: $t1, again: $t2)" ok || step "$pack: joint editor Mirror" fail "$m1 / $m2"
    else step "$pack: joint editor Mirror (no case lays out: skipped)" ok; fi
    retry autofix ""
    fixed="$ans"
    [[ "$ans" == ok* ]] && step "$pack: Auto-fix ($ans)" ok || step "$pack: Auto-fix" fail "$ans"
    sleep 1
  else step "$pack: joint editor opens" fail "$ans"; fi
  B close >/dev/null; sleep 1
  # Cancel with unsaved adjustments (Auto-fix drafted some) asks "Discard N unsaved change(s)?" first; without any it
  # closes at once (a set whose pieces were never made to join leaves nothing to discard).
  ans=$(B modal)
  if [[ "$ans" == open:* ]]; then
    [[ "$ans" == *Discard* ]] && step "$pack: joint editor Cancel asks to discard (${ans:6:40})" ok || step "$pack: joint editor Cancel asks to discard" fail "$ans"
    expect_screen "$pack: joint editor stays while asked" JointEditorScreen
    B modal discard >/dev/null; sleep 1
  else
    [[ "$fixed" == "ok turn=-1" ]] && step "$pack: joint editor Cancel (nothing drafted, no question)" ok || step "$pack: joint editor Cancel asks to discard" fail "no question after $fixed"
  fi
  expect_screen "$pack: joint editor Cancel" PlannerScreen
  recover "$pack: joint editor Cancel"
  # Save (nothing changed: nothing written) closes the editor.
  retry open joint
  if [[ "$ans" == ok* ]]; then
    sleep 1; retry jointsave ""
    sleep 1; [ "$ans" = ok ] && [ "$(screen)" = PlannerScreen ] && step "$pack: joint editor Save closes it" ok || step "$pack: joint editor Save closes it" fail "$ans, screen $(screen)"
  fi
  recover "$pack: joint editor Save"

  # A crossing with the road tool, then Clear (back to the lines there were).
  B tool off >/dev/null; B tool road >/dev/null
  before=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
  pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
  if [ -n "$pos" ]; then
    for half in 6 9 12; do
      crossing $pos $half
      sleep 2
      after=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
      [ "${after:-0}" -ge $((before + 2)) ] && break
      B clearlines >/dev/null; sleep 1
    done
    B screenshot "smoke-${pack// /_}" >/dev/null
    [ "${after:-0}" -ge $((before + 2)) ] && step "$pack: crossing drawn ($before -> $after lines)" ok || step "$pack: crossing drawn" fail "lines $before -> $after"
    # The joint menu's Mirror, then Turn, on the crossing's joint: kept for that joint, and the piece is laid out so.
    set -- $pos
    r=none
    [ "${after:-0}" -ge $((before + 2)) ] && r=$(B jointorient "mirror $1 $3")
    if [ "${after:-0}" -lt $((before + 2)) ]; then step "$pack: per-joint Mirror (no crossing: skipped)" ok
    elif [[ "$r" == none* ]]; then step "$pack: per-joint Mirror (no joint piece at the crossing: skipped)" ok
    else
      # settled <x> <z>: the joint's state once its (mirrored) piece has loaded and laid out, up to 15 s; in $s.
      settled() { for _ in $(seq 15); do sleep 1; s=$(B jointorient "show $1 $2"); local o=${s#*orient=}; [ "${s##*piece=}" = "${o%% *}" ] && return; done; }
      settled "$1" "$3"; o=${s#*orient=}; o=${o%% *}; pc=${s##*piece=}
      [ "${o:--1}" -ge 4 ] && [ "$pc" = "$o" ] && step "$pack: per-joint Mirror ($s)" ok || step "$pack: per-joint Mirror" fail "$r / $s"
      B jointorient "turn $1 $3" >/dev/null; settled "$1" "$3"; s2=$s; o2=${s2#*orient=}; o2=${o2%% *}; pc2=${s2##*piece=}
      [ "${o2:--1}" -ge 4 ] && [ "$o2" != "$o" ] && [ "$pc2" = "$o2" ] && step "$pack: per-joint Turn keeps the mirror ($s2)" ok || step "$pack: per-joint Turn" fail "$s -> $s2"
    fi
    # An edit-mode joint menu opened over the line panel takes its clicks (its rows win over the panel under them): the "none" row sets that type.
    if [ "${after:-0}" -ge $((before + 2)) ] && aclick edit; then
      sleep 1; mo=$(B jointmenu "open $1 $3"); sleep 1
      row=$(B anchor menu_row_6); pa=$(B anchor edit)
      if [[ "$mo" != ok* ]] || [ "$row" = none ]; then step "$pack: joint menu over the panel (no menu: skipped, $mo)" ok
      else
        set -- $row; rx=$1; ry=$2; set -- $pa; px=$1
        B mouse "click $(( rx + 3 )) $(( ry + 3 ))" >/dev/null; sleep 1; jt=$(B jointmenu type)
        [ "$jt" = 6 ] && step "$pack: joint menu row clicked over the line panel applies (type $jt, menu at $rx,$ry, panel at $px)" ok || step "$pack: joint menu row clicked over the line panel applies" fail "type $jt, menu at $rx,$ry, panel at $px"
      fi
      B jointmenu "set 0" >/dev/null; aclick edit; sleep 1
    fi
    set -- $pos
    ans=$(B clearlines); sleep 1
    [ "$ans" = "lines=$before" ] && step "$pack: Clear" ok || step "$pack: Clear" fail "$ans, wanted lines=$before"
    [ "$(screen)" = PlannerScreen ] && step "$pack: planner after crossing" ok || step "$pack: planner after crossing" fail "screen $(screen)"
    # Single piece while a chain is drawn: the dropped segment stays planned with its own ghosts, the chain ends (as Done).
    B tool off >/dev/null; B tool road >/dev/null; sleep 1
    n0=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
    chain_open $pos 0 0 12 0 12 8
    n1=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
    sp=$(B single list | sed -n 's/^straights=\([^,]*\),.*/\1/p')
    if [ -z "$sp" ] || [ "${n1:-0}" -le "${n0:-0}" ]; then step "$pack: Single piece keeps the chain (no road set or segment: skipped)" ok
    else
      B single open >/dev/null; B single "pick $sp" >/dev/null; sleep 2
      n2=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p'); si=$(B single info | head -1)
      [ "$n2" = "$n1" ] && [[ "$si" == *"chain=false hidden=0"* ]] && step "$pack: Single piece keeps the drawn segment ($n0 -> $n1 -> $n2 lines; $si)" ok \
        || step "$pack: Single piece keeps the drawn segment" fail "$n0 -> $n1 -> $n2 lines; $si"
    fi
    # Back to the lines there were (the road tool still on: Clear is per tool).
    B single off >/dev/null; B single close >/dev/null; ans=$(B clearlines); sleep 1
    [ "$ans" = "lines=$n0" ] || step "$pack: Single piece step cleaned up" fail "$ans, wanted lines=$n0"
    # Flipped segments heading west, then north: their straights / gates go out plain (RotationMirror ordinal < 4).
    for t in road wall; do
      B tool off >/dev/null; B tool "$t" >/dev/null; sleep 1
      [ "$(B rolepanel off)" = "rolepanel=off family=null" ] && { step "$pack: flipped $t straights plain (no $t set: skipped)" ok; continue; }
      B key key.keyboard.r >/dev/null
      chain $pos 14 0 0 0 0 -14
      lt=$(B lineturns); B key key.keyboard.r >/dev/null
      if [[ "$lt" == *flip=true* ]] && [[ "$lt" == *rot=[0-9]* ]] && ! grep -qE 'rot=([0-9]+/)*[4-7]/' <<< "$lt"; then step "$pack: flipped $t straights plain ($lt)" ok
      else step "$pack: flipped $t straights plain" fail "${lt:-no segments}"; fi
      B clearlines >/dev/null; sleep 1
    done
  else step "$pack: crossing drawn" fail "no player position in state"; fi
  B tool off >/dev/null

  # Search on Huts finds the quarries.
  B tab huts >/dev/null
  ans=$(B search "quarr")
  cnt=$(sed -n 's/.*count=\([0-9]*\).*/\1/p' <<< "$ans")
  [ "${cnt:-0}" -gt 0 ] && step "$pack: search 'quarr' ($ans)" ok || step "$pack: search 'quarr'" fail "$ans"
  B search "" >/dev/null
done
[ "${SMOKE_STOP:-}" = packs ] && { echo "== $passes passed, $fails failed, $skips skipped (SMOKE_STOP=packs)"; [ "$fails" -gt 0 ] && printf 'FAILED: %s\n' "${failed[@]}"; exit 0; }

# Walls face out on their own: Minecolonies Original's palisade drawn as a ring clockwise (every wall flips) and
# counter-clockwise (none does), each closed on its start; screenshots smoke-palisade-ring-cw / -ccw.
echo "== Minecolonies Original: walls face out"
recover "palisade: start on the planner"
ans=$(B pack "Minecolonies Original"); sleep 2
B tool off >/dev/null; B tool wall >/dev/null; sleep 1
fam=""
for _ in $(seq 12); do fam=$(B rolepanel off); [[ "$fam" == *walls/palisade* ]] && break; B key key.keyboard.equal >/dev/null; sleep 0.5; done
pos=$(B state | sed -n 's/.*player=\(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')
# An open spot for the ring (claimed, no buildings / entries / planned pieces within 4 of it), whatever was built there.
spot=""
if [ -n "$pos" ]; then
  set -- $pos
  for off in "0 0" "30 20" "-30 20" "30 -30" "-40 -10" "50 40" "-50 -40" "60 0" "0 60" "-60 0" "0 -60"; do
    set -- $pos $off; cx=$(($1 + $4)); cz=$(($3 + $5))
    [ "$(B openarea "$((cx - 16)) $((cz - 16)) $((cx + 16)) $((cz + 16))")" = open ] && { spot="$off"; pos="$cx $2 $cz"; break; }
  done
fi
if [[ "$fam" != *walls/palisade* ]] || [ -z "$pos" ]; then step "palisade ring" fail "pack '$ans', family '$fam', player '$pos'"
elif [ -z "$spot" ]; then skips=$((skips + 1)); echo "SKIP  palisade ring / lasso: no open spot near the player (the world's buildings)"
else
  echo "NOTE  palisade: ring spot offset ($spot)"
  before=$(B plan | sed -n 's/.*lines=\([0-9]*\).*/\1/p')
  for way in cw ccw; do
    # East, south, west, north (clockwise seen from above, north up), or the other way round.
    if [ $way = cw ]; then chain $pos -10 -10 10 -10 10 10 -10 10 -10 -10; else chain $pos -10 -10 -10 10 10 10 10 -10 -10 -10; fi
    sleep 3
    # Only the ring's segments (the plan's earlier lines come first).
    lt=$(B lineturns | tr ' ' '\n' | awk -F: -v b="$before" '$1 >= b' | tr '\n' ' '); want=$([ $way = cw ] && echo true || echo false)
    n=$(grep -o "flip=" <<< "$lt" | wc -l); m=$(grep -o "flip=$want" <<< "$lt" | wc -l)
    B screenshot "smoke-palisade-ring-$way" >/dev/null
    [ "$n" -ge 4 ] && [ "$m" -eq "$n" ] && step "palisade ring $way faces out (flip=$want x$m)" ok || step "palisade ring $way faces out" fail "${lt:-no segments}"
    B clearlines >/dev/null; sleep 1
  done
  # A lasso: the chain ends on its own first wall (split there into a T); the ring and its tail face one way, out of the ring (clockwise: flipped).
  chain $pos -10 -10 10 -10 10 10 0 10 0 -10
  sleep 3
  lt=$(B lineturns | tr ' ' '\n' | awk -F: -v b="$before" '$1 >= b' | tr '\n' ' ')
  n=$(grep -o "flip=" <<< "$lt" | wc -l); m=$(grep -o "flip=true" <<< "$lt" | wc -l)
  B screenshot "smoke-palisade-lasso" >/dev/null
  [ "$n" -ge 5 ] && [ "$m" -eq "$n" ] && step "palisade lasso faces out of its ring (flip=true x$m)" ok || step "palisade lasso faces out" fail "${lt:-no segments}"
  B clearlines >/dev/null; sleep 1
fi
B tool off >/dev/null

# Tuned joints (ratchet): each family in src/test/resources/joint-tuned.txt (pack, family, level, max bad) keeps its bad-joint count
# (the Fix joints badge, bridge `inv count`) at or under the recorded maximum. Third-party blueprints aren't in the unit test, so this is where it runs.
echo "== tuned joints"
recover "tuned joints: start on the planner"
B tool off >/dev/null
while IFS=$'\t' read -r tpack tfam tlvl tmax; do
  [[ -z "$tpack" || "$tpack" == \#* ]] && continue
  ans=$(B pack "$tpack")
  [[ "$ans" == "$tpack of "* ]] || { step "tuned joints $tpack $tfam L$tlvl: pack not in this instance (skipped)" ok; continue; }
  cnt=""
  for _ in $(seq 40); do cnt=$(B inv "count|$tfam|$tlvl"); [[ "$cnt" =~ ^[0-9]+/[0-9]+ && "$cnt" != *+* ]] && break; sleep 1; done
  bad=${cnt%%/*}
  [[ "$bad" =~ ^[0-9]+$ ]] && [ "$bad" -le "$tmax" ] && step "tuned joints $tpack $tfam L$tlvl: $bad bad (max $tmax)" ok || step "tuned joints $tpack $tfam L$tlvl" fail "'$cnt' vs max $tmax"
done < "$SELF/src/test/resources/joint-tuned.txt"
# Route (auto-route): its own file, also runnable alone against a running client.
recover "route: start on the planner"
. "$SELF/tools/smoke_routecheck.sh"
. "$SELF/tools/smoke_route.sh"
# Route chain check on every pack, the user-tuning pass (must be detected), route ends (open end / road body / hut door): helpers sourced above, run here.
recover "route chain: start on the planner"
rc_main
# The piece cards' shared 3D angle survives Fix joints / Set up pieces.
recover "preview angle: start on the planner"
. "$SELF/tools/smoke_viewangle.sh"
# Step / builders' stock / end markers / guide: its own file, also runnable alone.
recover "tools: start on the planner"
. "$SELF/tools/smoke_tools.sh"
recover "end join: start on the planner"
. "$SELF/tools/smoke_endjoin.sh"
recover "built T: start on the planner"
. "$SELF/tools/smoke_builtt.sh"
recover "builder T: start on the planner"
. "$SELF/tools/smoke_builtt_builders.sh"
recover "T arms: start on the planner"
. "$SELF/tools/smoke_tarms.sh"
recover "joint dy: start on the planner"
. "$SELF/tools/smoke_jointdy.sh"
recover "fill: start on the planner"
. "$SELF/tools/smoke_fill.sh"
recover "adopt: start on the planner"
. "$SELF/tools/smoke_adopt.sh"
# Smart slopes, then single pieces (both on a test hill / pad they fill inside the colony): their own files too.
recover "slopes: start on the planner"
. "$SELF/tools/smoke_slopes.sh"
recover "single: start on the planner"
. "$SELF/tools/smoke_single.sh"


# The game log: failures the mod reports itself, exceptions out of the mod, and baked pieces with no blocks.
echo "== log $LOG"
if [ -f "$LOG" ]; then
  scan() { # <name> <pattern>
    local hits; hits=$(grep -n -- "$2" "$LOG" | head -5)
    [ -z "$hits" ] && step "log: no '$1'" ok || step "log: no '$1'" fail "$(echo "$hits" | head -3 | cut -c1-200 | tr '\n' '|')"
  }
  scan "CityBuilder failed" "CityBuilder failed"
  scan "baked no blocks" "baked no blocks"
  ex=$(grep -n -A6 "Exception" "$LOG" | grep -i "mccitybuilder" | head -5)
  [ -z "$ex" ] && step "log: no mccitybuilder exceptions" ok || step "log: no mccitybuilder exceptions" fail "$(echo "$ex" | head -3 | cut -c1-200 | tr '\n' '|')"
else step "log present" fail "$LOG missing"; fi

echo "== $passes passed, $fails failed, $skips skipped"
if [ "$fails" -gt 0 ]; then printf 'FAILED: %s\n' "${failed[@]}"; exit 1; fi
