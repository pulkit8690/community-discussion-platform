#!/usr/bin/env bash
# Seeds realistic content THROUGH THE API (so every post takes the normal outbox -> Kafka -> embedding -> Qdrant path):
# six users, about 90 posts across the five seeded communities, comments, replies and votes. Idempotent: users that exist
# just log in, and a post whose title already exists in its community is skipped together with its comments and votes.
#
#   scripts/seed.sh            (API on http://localhost:8080; override with BASE_URL)
#
# Needs curl and jq. Content lives in scripts/seed-data.json. Seed users share one throwaway password (SEED_PASSWORD).
set -euo pipefail

BASE="${BASE_URL:-http://localhost:8080}"
PASSWORD="${SEED_PASSWORD:-seed-password-123}"
DATA="$(cd "$(dirname "$0")" && pwd)/seed-data.json"
command -v jq >/dev/null || { echo "jq is required" >&2; exit 1; }
command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# api METHOD PATH TOKEN [JSON]  -> body in $tmp/body, prints the HTTP status
api() {
  local method="$1" path="$2" token="$3" json="${4:-}"
  local args=(-sS -o "$tmp/body" -w '%{http_code}' -X "$method" "${BASE}${path}")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer ${token}")
  [ -n "$json" ] && args+=(-H 'Content-Type: application/json' --data-binary "$json")
  curl "${args[@]}"
}

curl -sf "${BASE}/actuator/health" >/dev/null || { echo "The API is not answering on ${BASE}. Start it first." >&2; exit 1; }

# ---- users -------------------------------------------------------------------------------------
mapfile -t USERS < <(jq -r '.users[]' "$DATA" | tr -d '\r')
declare -a TOKENS
for i in "${!USERS[@]}"; do
  name="${USERS[$i]}"
  email="${name}@example.com"
  status="$(api POST /api/auth/register "" "$(jq -nc --arg e "$email" --arg u "$name" --arg p "$PASSWORD" '{email:$e,username:$u,password:$p}')")"
  case "$status" in 201|409) ;; *) echo "register ${name} -> HTTP ${status}: $(cat "$tmp/body")" >&2; exit 1 ;; esac
  status="$(api POST /api/auth/login "" "$(jq -nc --arg e "$email" --arg p "$PASSWORD" '{email:$e,password:$p}')")"
  [ "$status" = 200 ] || { echo "login ${name} -> HTTP ${status}" >&2; exit 1; }
  TOKENS[$i]="$(jq -r .accessToken "$tmp/body" | tr -d '\r')"
done
echo "users ready: ${#USERS[@]}"

# ---- titles that already exist (the feed shows the last 7 days, which covers everything this script creates) ----
: > "$tmp/existing"
for slug in $(jq -r '.posts[].c' "$DATA" | sort -u | tr -d '\r'); do
  page=0
  while :; do
    api GET "/api/communities/${slug}/feed?page=${page}&size=50" "" >/dev/null
    jq -r '.items[].title' "$tmp/body" | tr -d '\r' | sed "s|^|${slug}\t|" >> "$tmp/existing"
    [ "$(jq -r .hasNext "$tmp/body")" = true ] || break
    page=$((page + 1))
  done
done

# vote VOTER_INDEX KIND ID VALUE
vote() {
  local status
  status="$(api PUT "/api/$2/$3/vote" "${TOKENS[$1]}" "{\"value\":$4}")"
  [ "$status" = 200 ] || echo "  vote ${2}/${3} -> HTTP ${status}" >&2
}

# spread_votes KIND ID AUTHOR_INDEX: a deterministic mix of up, down and no vote from the other users
spread_votes() {
  local kind="$1" id="$2" author="$3" u r
  for u in "${!USERS[@]}"; do
    [ "$u" = "$author" ] && continue
    r=$(( (id * 7 + u * 5) % 7 ))
    if [ "$r" -le 2 ]; then vote "$u" "$kind" "$id" 1
    elif [ "$r" -eq 3 ]; then vote "$u" "$kind" "$id" -1
    fi
  done
}

created=0; skipped=0; comments=0
total="$(jq '.posts | length' "$DATA")"
for ((i = 0; i < total; i++)); do
  post="$(jq -c ".posts[$i]" "$DATA" | tr -d '\r')"
  slug="$(jq -r .c <<<"$post")"; title="$(jq -r .t <<<"$post")"; author="$(jq -r .a <<<"$post")"
  if grep -Fxq "$(printf '%s\t%s' "$slug" "$title")" "$tmp/existing"; then
    skipped=$((skipped + 1)); continue
  fi
  status="$(api POST "/api/communities/${slug}/posts" "${TOKENS[$author]}" "$(jq -nc --arg t "$title" --arg b "$(jq -r .b <<<"$post")" '{title:$t,body:$b}')")"
  [ "$status" = 201 ] || { echo "create post '${title}' -> HTTP ${status}: $(cat "$tmp/body")" >&2; exit 1; }
  post_id="$(jq -r .id "$tmp/body")"
  created=$((created + 1))
  spread_votes posts "$post_id" "$author"

  for ((c = 0; c < $(jq '.cm | length' <<<"$post"); c++)); do
    comment="$(jq -c ".cm[$c]" <<<"$post")"
    ca="$(jq -r .a <<<"$comment")"
    status="$(api POST "/api/posts/${post_id}/comments" "${TOKENS[$ca]}" "$(jq -nc --arg b "$(jq -r .t <<<"$comment")" '{body:$b}')")"
    [ "$status" = 201 ] || { echo "comment on ${post_id} -> HTTP ${status}" >&2; exit 1; }
    comment_id="$(jq -r .id "$tmp/body")"; comments=$((comments + 1))
    spread_votes comments "$comment_id" "$ca"
    for ((r = 0; r < $(jq '(.r // []) | length' <<<"$comment"); r++)); do
      reply="$(jq -c ".r[$r]" <<<"$comment")"
      ra="$(jq -r .a <<<"$reply")"
      status="$(api POST "/api/comments/${comment_id}/replies" "${TOKENS[$ra]}" "$(jq -nc --arg b "$(jq -r .t <<<"$reply")" '{body:$b}')")"
      [ "$status" = 201 ] || { echo "reply on ${comment_id} -> HTTP ${status}" >&2; exit 1; }
      comments=$((comments + 1))
    done
  done
  [ $((created % 10)) -eq 0 ] && echo "  ... ${created} posts created"
done

echo "seed finished: ${created} posts created, ${skipped} already there, ${comments} comments and replies added"
