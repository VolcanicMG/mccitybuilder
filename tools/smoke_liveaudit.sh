#!/bin/bash
# Joint audit of the packs that only exist in the live client (their blueprints aren't in the unit tests): every road / wall family x level of each pack,
# the joint check's counts (bridge `inv count`) and per-case issues (`inv issues`) printed as LIVE lines. LIVE_TUNE=1 also runs `inv tune` (Auto-fix / deep search +
# Save into the test client's piecesets/<pack>.txt, merged afterwards with tools/merge_builtins.py). Sourced by tools/smoke.sh when LIVE_AUDIT=1, which then
# stops (nothing else runs); LIVE_PACKS overrides the pack list (separated by |).
LA_PACKS=${LIVE_PACKS:-"Byzantine_for_1.20|Nile|Shogun|Sword and Kingdom|剑与王国风格"}
IFS='|' read -r -a la_list <<< "$LA_PACKS"
for pk in "${la_list[@]}"; do
  ans=$(B pack "$pk")
  [[ "$ans" == "$pk of "* ]] || { echo "LIVE $pk: not in this instance ($ans)"; continue; }
  sleep 3
  info=""
  for _ in $(seq 60); do info=$(B inv info); [[ "$info" == loading* || -z "$info" ]] || break; sleep 1; done
  echo "LIVE $pk: $(grep -c . <<< "$info") families"
  while IFS=$'\t' read -r fam lv rest; do
    [ -z "$fam" ] && continue
    echo "LIVE $pk | $fam | $lv | $(sed 's/^roles=//' <<< "$rest" | cut -c1-400)"
    for l in $(sed -n 's/^levels=\[\(.*\)\]/\1/p' <<< "$lv" | tr -d ','); do
      cnt=""
      for _ in $(seq 40); do cnt=$(B inv "count|$fam|$l"); [[ "$cnt" =~ ^[0-9]+/[0-9]+ && "$cnt" != *+* ]] && break; sleep 1; done
      echo "LIVE $pk | $fam | L$l | count $cnt"
      if [ "${cnt%%/*}" != 0 ]; then B inv "issues|$fam|$l" | sed "s/^/LIVE $pk | $fam | L$l | issue /"; fi
      if [ -n "${LIVE_TUNE:-}" ] && [ "${cnt%%/*}" != 0 ]; then B inv "tune|$fam|$l|${LIVE_MIN:-0.6}" | sed "s/^/LIVE $pk | $fam | L$l | tune /"; fi
    done
  done <<< "$info"
done
echo "LIVE done"
