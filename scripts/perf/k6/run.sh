#!/usr/bin/env bash
# Runs the four k6 scenarios against a running stack and prints a markdown table (p50, p95, errors, pass/fail against the
# NFR target of each scenario). Needs k6 (https://k6.io; on Windows: winget install GrafanaLabs.k6) and jq.
#
#   scripts/perf/k6/run.sh                     (BASE_URL defaults to http://localhost:8080; seed the stack first)
#   DURATION=60s scripts/perf/k6/run.sh
#
# The table says what the numbers are for: the laptop, the data volume and the request rate all matter, so they are printed too.
set -euo pipefail
cd "$(dirname "$0")"
command -v k6 >/dev/null || { echo "k6 is required (winget install GrafanaLabs.k6)" >&2; exit 1; }
command -v jq >/dev/null || { echo "jq is required" >&2; exit 1; }
BASE="${BASE_URL:-http://localhost:8080}"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT

echo "| scenario | rate | requests | p50 | p95 | target p95 | errors | result |"
echo "|---|---|---|---|---|---|---|---|"
for scenario in feed_hit feed_miss thread search; do
  if k6 run --quiet -e SCENARIO="$scenario" -e BASE_URL="$BASE" --summary-export "$out/$scenario.json" scenarios.js >"$out/$scenario.log" 2>&1; then
    result="PASS"
  else
    result="FAIL"
  fi
  [ -s "$out/$scenario.json" ] || { echo "| $scenario | - | - | - | - | - | - | NO RESULT (see below) |"; cat "$out/$scenario.log"; continue; }
  jq -r --arg s "$scenario" --arg r "$result" '
    .metrics.http_req_duration as $d
    | .metrics.http_reqs as $n
    | .metrics.http_req_failed as $f
    | (if $s == "search" then 2000 else 200 end) as $target
    | "| \($s) | \($n.rate * 10 | round / 10)/s | \($n.count) | \($d.med * 10 | round / 10) ms | \($d["p(95)"] * 10 | round / 10) ms | < \($target) ms | \($f.value * 1000 | round / 10)% | \($r) |"' "$out/$scenario.json"
done
