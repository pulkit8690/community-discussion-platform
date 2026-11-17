#!/usr/bin/env bash
# Runs the search evaluation list (scripts/search-eval.tsv: query <TAB> expected title prefix, "-" = nothing expected)
# against a running API and prints a markdown table: how it was served, the rank and similarity of the expected post, the
# top hit, and how many results each relative cut would keep. Used to tune `search.relative-cut`.
#
#   scripts/search-eval.sh            (BASE_URL defaults to http://localhost:8080)
#
# For the cut columns to mean something, run the API with SEARCH_RELATIVE_CUT=0 (it then returns all K = 10 hits and the
# columns show what each cut WOULD keep). With any other value the server has already cut the list.
set -euo pipefail
BASE="${BASE_URL:-http://localhost:8080}"
LIST="$(cd "$(dirname "$0")" && pwd)/search-eval.tsv"
command -v jq >/dev/null || { echo "jq is required" >&2; exit 1; }

echo "| query | servedBy | expected at rank (similarity) | top hit (similarity) | kept at cut 0.5 / 0.6 / 0.7 / 0.8 |"
echo "|---|---|---|---|---|"
while IFS=$'\t' read -r query expected; do
  query="${query%$'\r'}"; expected="${expected%$'\r'}"
  [ -z "$query" ] && continue
  json="$(curl -sS -G --data-urlencode "q=${query}" "${BASE}/api/search")"
  jq -r --arg q "$query" --arg e "$expected" '
    . as $r
    | ($r.results | map(.similarity)) as $sims
    | ($sims[0] // 0) as $top
    | def kept($c): [$sims[] | select(. >= $top * $c)] | length;
      ([$r.results | to_entries[] | select(.value.title | startswith($e))][0]) as $hit
    | "| \($q) | \($r.servedBy) | "
      + (if $e == "-" then "n/a"
         elif $hit == null then "not in results"
         else "\($hit.key + 1) (\($hit.value.similarity * 1000 | round / 1000))" end)
      + " | "
      + (if ($r.results | length) == 0 then "none"
         else "\($r.results[0].title | .[0:48]) (\($top * 1000 | round / 1000))" end)
      + " | \(kept(0.5)) / \(kept(0.6)) / \(kept(0.7)) / \(kept(0.8)) |"' <<<"$json"
done < "$LIST"
