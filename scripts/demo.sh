#!/usr/bin/env bash
# End-to-end demo of the API. Needs: bash, curl, jq, and the API running (see the README).
#
#   BASE_URL   where the API listens           (default http://localhost:8080)
#   DB_PORT    only used in the hint printed when the API is unreachable (default 3306)
#
# Every step prints a short label and what came back. Each expectation is checked; the script exits 1 if any fails.

set -uo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
DB_PORT="${DB_PORT:-3306}"
FAILURES=0
STATUS=""
BODY=""

command -v curl >/dev/null || { echo "curl is required" >&2; exit 2; }
command -v jq   >/dev/null || { echo "jq is required (https://jqlang.org/download/)" >&2; exit 2; }

step() { printf '\n== %s\n' "$*"; }
info() { printf '   %s\n' "$*"; }

pass() { printf '   [ok]   %s\n' "$*"; }
fail() { printf '   [FAIL] %s\n' "$*"; FAILURES=$((FAILURES + 1)); }

expect_eq() { # label actual expected
  if [ "$2" = "$3" ]; then pass "$1 = $2"; else fail "$1: expected '$3', got '$2'"; fi
}

# call METHOD PATH [TOKEN] [JSON]  -> sets STATUS and BODY
call() {
  local method="$1" path="$2" token="${3:-}" data="${4:-}"
  local args=(-sS -X "$method" -w $'\n%{http_code}' "$BASE_URL$path")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$data" ]  && args+=(-H "Content-Type: application/json" -d "$data")
  local out
  if ! out="$(curl "${args[@]}")"; then
    echo "Could not reach $BASE_URL. Is the API running? (it needs the database on DB_PORT=$DB_PORT; see the README)" >&2
    exit 2
  fi
  STATUS="${out##*$'\n'}"
  BODY="${out%$'\n'*}"
}

expect_status() { # label expected
  if [ "$STATUS" = "$2" ]; then pass "$1 -> HTTP $STATUS"; else fail "$1: expected HTTP $2, got $STATUS: $BODY"; fi
}

EMAIL="demo-$RANDOM$RANDOM@example.com"
USERNAME="demo_$RANDOM$RANDOM"   # 3 to 20 characters: letters, digits, underscore, hyphen
PASSWORD="correct horse battery"

step "0. API is up"
call GET /actuator/health
expect_status "health" 200
info "status: $(jq -r .status <<<"$BODY")"

step "1. Register a new user"
call POST /api/auth/register "" "$(jq -nc --arg e "$EMAIL" --arg u "$USERNAME" --arg p "$PASSWORD" '{email:$e,username:$u,password:$p}')"
expect_status "register $EMAIL as u/$USERNAME" 201
USER_ID="$(jq -r .id <<<"$BODY")"
expect_eq "registered username" "$(jq -r .username <<<"$BODY")" "$USERNAME"
info "user id $USER_ID, createdAt $(jq -r .createdAt <<<"$BODY")"

step "2. Log in"
call POST /api/auth/login "" "$(jq -nc --arg e "$EMAIL" --arg p "$PASSWORD" '{email:$e,password:$p}')"
expect_status "login" 200
TOKEN="$(jq -r .accessToken <<<"$BODY")"
info "token type $(jq -r .tokenType <<<"$BODY"), expires in $(jq -r .expiresIn <<<"$BODY") s, token ${TOKEN:0:20}..."

step "3. List communities (public, no token)"
call GET /api/communities
expect_status "list communities" 200
info "$(jq -r '[.[] | .slug] | join(", ")' <<<"$BODY")"
SLUG="$(jq -r 'map(.slug) | if index("java") then "java" else .[0] end' <<<"$BODY")"
info "using community: $SLUG"

step "4. Create a post"
call POST "/api/communities/$SLUG/posts" "$TOKEN" '{"title":"Demo: why is my feed slow?","body":"Hot ranking is computed in SQL at query time. How would you cache it?"}'
expect_status "create post" 201
POST_ID="$(jq -r .id <<<"$BODY")"
expect_eq "post author is the caller (from the token)" "$(jq -r .authorId <<<"$BODY")" "$USER_ID"
expect_eq "post authorName is the username" "$(jq -r .authorName <<<"$BODY")" "$USERNAME"
expect_eq "new post score" "$(jq -r .score <<<"$BODY")" "0"
info "post id $POST_ID"

step "5. Comment on the post"
call POST "/api/posts/$POST_ID/comments" "$TOKEN" '{"body":"Cache page 1 for a few seconds."}'
expect_status "comment" 201
COMMENT_ID="$(jq -r .id <<<"$BODY")"
expect_eq "comment parentId" "$(jq -r .parentId <<<"$BODY")" "null"
info "comment id $COMMENT_ID"

step "6. Reply to the comment"
call POST "/api/comments/$COMMENT_ID/replies" "$TOKEN" '{"body":"And invalidate it when a new post lands."}'
expect_status "reply" 201
REPLY_ID="$(jq -r .id <<<"$BODY")"
expect_eq "reply parentId" "$(jq -r .parentId <<<"$BODY")" "$COMMENT_ID"
expect_eq "reply postId (copied from the parent)" "$(jq -r .postId <<<"$BODY")" "$POST_ID"
info "reply id $REPLY_ID"

step "7. Reply to the reply (must be rejected: two levels only)"
call POST "/api/comments/$REPLY_ID/replies" "$TOKEN" '{"body":"a third level"}'
expect_status "reply to a reply" 400
info "$(jq -c '{status, title, detail}' <<<"$BODY")"

step "8. Vote +1 twice (the score must not move the second time)"
call PUT "/api/posts/$POST_ID/vote" "$TOKEN" '{"value":1}'
expect_status "first +1" 200
FIRST="$(jq -r .score <<<"$BODY")"
expect_eq "score after the first +1" "$FIRST" "1"
call PUT "/api/posts/$POST_ID/vote" "$TOKEN" '{"value":1}'
expect_status "second +1" 200
expect_eq "score after the second +1 (idempotent)" "$(jq -r .score <<<"$BODY")" "$FIRST"

step "9. Change to -1 (moves the score by -2)"
call PUT "/api/posts/$POST_ID/vote" "$TOKEN" '{"value":-1}'
expect_status "switch to -1" 200
AFTER="$(jq -r .score <<<"$BODY")"
expect_eq "score delta (1 -> -1)" "$((AFTER - FIRST))" "-2"
info "score $FIRST -> $AFTER, myVote $(jq -r .myVote <<<"$BODY")"

step "10. Change of mind: back to +1 (moves the score by +2, so the post ranks positively in the feed)"
call PUT "/api/posts/$POST_ID/vote" "$TOKEN" '{"value":1}'
expect_status "switch to +1" 200
expect_eq "score delta (-1 -> 1)" "$(( $(jq -r .score <<<"$BODY") - AFTER ))" "2"

step "11. The community feed (public, hot order, page 0)"
call GET "/api/communities/$SLUG/feed?page=0&size=50"
expect_status "feed" 200
ITEM="$(jq -c --argjson id "$POST_ID" '.items[] | select(.id == $id)' <<<"$BODY")"
if [ -z "$ITEM" ]; then
  fail "our post $POST_ID is not on page 0 of the feed"
else
  pass "our post is on page 0"
  expect_eq "feed score" "$(jq -r .score <<<"$ITEM")" "1"
  expect_eq "feed commentCount (1 comment + 1 reply)" "$(jq -r .commentCount <<<"$ITEM")" "2"
  info "$(jq -c '{id, title, score, commentCount, authorId}' <<<"$ITEM")"
fi
info "page $(jq -r .page <<<"$BODY"), size $(jq -r .size <<<"$BODY"), items $(jq -r '.items | length' <<<"$BODY"), hasNext $(jq -r .hasNext <<<"$BODY")"

step "12. The thread (public): post, comment, reply"
call GET "/api/posts/$POST_ID"
expect_status "thread" 200
expect_eq "post score" "$(jq -r .post.score <<<"$BODY")" "1"
expect_eq "top-level comments" "$(jq -r '.comments | length' <<<"$BODY")" "1"
expect_eq "replies under the comment" "$(jq -r '.comments[0].replies | length' <<<"$BODY")" "1"
info "$(jq -c '{post: .post.title, comment: .comments[0].body, reply: .comments[0].replies[0].body}' <<<"$BODY")"
if grep -qiF "$EMAIL" <<<"$BODY"; then fail "the thread leaks the author's email"; else pass "the thread contains no email, only authorId"; fi

step "13. The same thread with my token: myVote is added"
call GET "/api/posts/$POST_ID" "$TOKEN"
expect_status "thread with a token" 200
expect_eq "myVote on the post" "$(jq -r .post.myVote <<<"$BODY")" "1"
expect_eq "myVote on the comment (I did not vote on it)" "$(jq -r '.comments[0].myVote' <<<"$BODY")" "0"
expect_eq "myVote on the reply" "$(jq -r '.comments[0].replies[0].myVote' <<<"$BODY")" "0"

step "14. Delete the post (soft delete): the thread keeps the title and the comments, hides the body and the author"
call DELETE "/api/posts/$POST_ID" "$TOKEN"
expect_status "delete post" 204
call DELETE "/api/posts/$POST_ID" "$TOKEN"
expect_status "delete it again (idempotent)" 204
call GET "/api/posts/$POST_ID"
expect_status "thread of a deleted post" 200
expect_eq "post.deleted" "$(jq -r .post.deleted <<<"$BODY")" "true"
expect_eq "post.body" "$(jq -r .post.body <<<"$BODY")" "null"
expect_eq "post.authorName" "$(jq -r .post.authorName <<<"$BODY")" "null"
expect_eq "post.authorId" "$(jq -r .post.authorId <<<"$BODY")" "null"
expect_eq "post.title is kept" "$(jq -r .post.title <<<"$BODY")" "Demo: why is my feed slow?"
expect_eq "the comment is still there" "$(jq -r '.comments | length' <<<"$BODY")" "1"
info "$(jq -c '{deleted: .post.deleted, title: .post.title, body: .post.body, authorName: .post.authorName}' <<<"$BODY")"
call POST "/api/posts/$POST_ID/comments" "$TOKEN" '{"body":"too late"}'
expect_status "commenting on a deleted post" 409

step "15. A private community: only members read it; a join request is approved by the owner"
PRIV_SLUG="demo_priv_$RANDOM$RANDOM"
call POST /api/communities "$TOKEN" "$(jq -nc --arg s "$PRIV_SLUG" '{slug:$s,name:"Private demo",description:"Members only",visibility:"PRIVATE"}')"
expect_status "create a PRIVATE community" 201
expect_eq "visibility" "$(jq -r .visibility <<<"$BODY")" "PRIVATE"
expect_eq "creator is the owner" "$(jq -r .myMembership.role <<<"$BODY")" "OWNER"
call POST "/api/communities/$PRIV_SLUG/posts" "$TOKEN" '{"title":"Secret plans","body":"for members only"}'
expect_status "owner posts in it" 201
PRIV_POST_ID="$(jq -r .id <<<"$BODY")"

EMAIL2="demo2-$RANDOM$RANDOM@example.com"; USERNAME2="demo2_$RANDOM$RANDOM"
call POST /api/auth/register "" "$(jq -nc --arg e "$EMAIL2" --arg u "$USERNAME2" --arg p "$PASSWORD" '{email:$e,username:$u,password:$p}')"
expect_status "register a second user" 201
call POST /api/auth/login "" "$(jq -nc --arg e "$EMAIL2" --arg p "$PASSWORD" '{email:$e,password:$p}')"
TOKEN2="$(jq -r .accessToken <<<"$BODY")"

call GET "/api/communities/$PRIV_SLUG/feed" "$TOKEN2"
expect_status "a non-member reads the feed" 403
expect_eq "the 403 carries the public info" "$(jq -r .community.name <<<"$BODY")" "Private demo"
call GET "/api/posts/$PRIV_POST_ID" "$TOKEN2"
expect_status "a non-member opens the thread (404: the API does not confirm it exists)" 404
call GET "/api/search?q=Secret%20plans" "$TOKEN2"
expect_eq "search does not return the private post to a non-member" "$(jq '[.results[] | select(.title == "Secret plans")] | length' <<<"$BODY")" "0"

call PUT "/api/communities/$PRIV_SLUG/membership" "$TOKEN2"
expect_status "ask to join" 200
expect_eq "membership status" "$(jq -r .status <<<"$BODY")" "PENDING"
call GET "/api/communities/$PRIV_SLUG/join-requests" "$TOKEN2"
expect_status "a pending user cannot list requests" 403
call GET "/api/communities/$PRIV_SLUG/join-requests" "$TOKEN"
expect_status "the owner lists requests" 200
expect_eq "the request is from the second user" "$(jq -r '.[0].username' <<<"$BODY")" "$USERNAME2"
call PUT "/api/communities/$PRIV_SLUG/join-requests/$USERNAME2" "$TOKEN" '{"decision":"APPROVE"}'
expect_status "the owner approves" 204
call GET "/api/communities/$PRIV_SLUG/feed" "$TOKEN2"
expect_status "the new member reads the feed" 200
expect_eq "and sees the post" "$(jq -r '.items[0].title' <<<"$BODY")" "Secret plans"
call DELETE "/api/communities/$PRIV_SLUG/members/$USERNAME2" "$TOKEN"
expect_status "the owner removes the member" 204
call GET "/api/communities/$PRIV_SLUG/feed" "$TOKEN2"
expect_status "the removed member is locked out again" 403
call DELETE "/api/communities/$PRIV_SLUG" "$TOKEN"
expect_status "the owner deletes the community" 204

step "16. Edit, report, moderator removal, save and post-states"
MOD_SLUG="demo_mod_$RANDOM$RANDOM"
call POST /api/communities "$TOKEN" "$(jq -nc --arg s "$MOD_SLUG" '{slug:$s,name:"Moderated demo"}')"
expect_status "create a public community (the caller is its owner)" 201
call POST "/api/communities/$MOD_SLUG/posts" "$TOKEN2" '{"title":"Edit me","body":"first version"}'
expect_status "the second user posts there (public: no join needed)" 201
EDIT_POST_ID="$(jq -r .id <<<"$BODY")"
call PUT "/api/posts/$EDIT_POST_ID" "$TOKEN2" '{"body":"second version","title":"ignored"}'
expect_status "the author edits the body" 200
expect_eq "title is immutable" "$(jq -r .title <<<"$BODY")" "Edit me"
expect_eq "body" "$(jq -r .body <<<"$BODY")" "second version"
expect_eq "editedAt is set" "$(jq -r '.editedAt != null' <<<"$BODY")" "true"
call PUT "/api/posts/$EDIT_POST_ID" "$TOKEN" '{"body":"hijack"}'
expect_status "someone else cannot edit it" 403

call POST "/api/posts/$EDIT_POST_ID/report" "$TOKEN" '{"reason":"SPAM","details":"demo report"}'
expect_status "the owner reports it as a user" 200
REPORT_ID="$(jq -r .id <<<"$BODY")"
call POST "/api/posts/$EDIT_POST_ID/report" "$TOKEN2" '{"reason":"SPAM"}'
expect_status "reporting your own post" 400
call GET "/api/communities/$MOD_SLUG/reports" "$TOKEN2"
expect_status "a non-moderator lists reports" 403
call GET "/api/communities/$MOD_SLUG/reports" "$TOKEN"
expect_status "the owner lists the open reports" 200
expect_eq "one open report" "$(jq -r '.items | length' <<<"$BODY")" "1"
call POST "/api/reports/$REPORT_ID/resolve" "$TOKEN" '{"action":"REMOVE"}'
expect_status "the owner resolves it with REMOVE" 200
expect_eq "report status" "$(jq -r .status <<<"$BODY")" "ACTIONED"
call GET "/api/posts/$EDIT_POST_ID"
expect_eq "the post is removed" "$(jq -r .post.removed <<<"$BODY")" "true"
expect_eq "and its body is hidden" "$(jq -r .post.body <<<"$BODY")" "null"

call POST "/api/communities/$MOD_SLUG/posts" "$TOKEN" '{"title":"Keep me","body":"worth saving"}'
KEEP_ID="$(jq -r .id <<<"$BODY")"
call PUT "/api/posts/$KEEP_ID/save" "$TOKEN2"
expect_status "save a post" 204
call GET "/api/me/post-states?ids=$KEEP_ID,$EDIT_POST_ID" "$TOKEN2"
expect_status "post states" 200
expect_eq "saved is true" "$(jq -r --arg id "$KEEP_ID" '.[$id].saved' <<<"$BODY")" "true"
expect_eq "the removed post is not listed" "$(jq -r --arg id "$EDIT_POST_ID" 'has($id)' <<<"$BODY")" "false"
call GET "/api/me/saved" "$TOKEN2"
expect_eq "the saved list" "$(jq -r '.items[0].title' <<<"$BODY")" "Keep me"
call DELETE "/api/communities/$MOD_SLUG" "$TOKEN"
expect_status "clean up: the owner deletes the community" 204

printf '\n'
if [ "$FAILURES" -eq 0 ]; then
  echo "DEMO PASSED: every expectation held."
else
  echo "DEMO FAILED: $FAILURES expectation(s) did not hold." >&2
  exit 1
fi
