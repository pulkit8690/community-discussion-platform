#!/usr/bin/env bash
# Rebuilds the vector index (Qdrant) from the posts in MySQL. Safe to run twice: same deterministic point ids.
#
#   ADMIN_KEY=<the key the API was started with> scripts/reindex.sh [base-url]
#
# base-url defaults to http://localhost:8080. The API must run with ADMIN_KEY set and search.indexing.enabled=true.
# It answers 404 when no ADMIN_KEY is configured, 401 for a wrong key, 503 if the model or Qdrant is down (run it again later).
set -euo pipefail

BASE="${1:-http://localhost:8080}"
: "${ADMIN_KEY:?set ADMIN_KEY to the key the API was started with}"

body="$(mktemp)"
trap 'rm -f "$body"' EXIT
status="$(curl -sS -o "$body" -w '%{http_code}' -X POST -H "X-Admin-Key: ${ADMIN_KEY}" "${BASE}/api/admin/reindex")"
cat "$body"; echo
case "$status" in
  200) echo "reindex finished (HTTP 200)" ;;
  404) echo "HTTP 404: the API has no ADMIN_KEY configured" >&2; exit 1 ;;
  401) echo "HTTP 401: wrong ADMIN_KEY" >&2; exit 1 ;;
  409) echo "HTTP 409: indexing is switched off (search.indexing.enabled=false)" >&2; exit 1 ;;
  503) echo "HTTP 503: the embedding model or Qdrant is unavailable; the numbers above are how far it got" >&2; exit 1 ;;
  *)   echo "unexpected HTTP ${status}" >&2; exit 1 ;;
esac
