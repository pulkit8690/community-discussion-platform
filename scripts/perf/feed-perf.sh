#!/usr/bin/env bash
# THROWAWAY feed performance sanity check (checkpoint 6). Not a test, not run by CI.
#
# For each data shape it generates 100,000 posts in one community through SQL, runs EXPLAIN ANALYZE on the feed
# query, times 20 requests to a RUNNING app (page 0, size 20, after one unmeasured warm-up), and deletes everything
# it created.
#
#   shape "spread": created_at spread evenly over the last 90 days (about 7.8% fall inside the 7-day window)
#   shape "recent": all 100,000 inside the last 7 days (the whole table is a candidate for the ranking)
#
# Prerequisites: `docker compose --profile core up -d --wait` and the API running against it
# (JWT_SECRET exported, DB_PORT matching .env). It writes to the dev database, in its own community and user.
#
# Usage: scripts/perf/feed-perf.sh [spread|recent|both]    env: APP_URL (default http://localhost:8080)

set -euo pipefail

SHAPE="${1:-both}"
APP_URL="${APP_URL:-http://localhost:8080}"
SLUG="perf-feed"
RUNS=20
ROWS=100000
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

mysql_exec() {
  docker compose -f "$ROOT/docker-compose.yml" exec -T -e MYSQL_PWD=community mysql \
    mysql -ucommunity community --table "$@"
}

cleanup() {
  mysql_exec <<'SQL' >/dev/null
DELETE FROM posts WHERE community_id IN (SELECT id FROM communities WHERE slug = 'perf-feed');
DELETE FROM communities WHERE slug = 'perf-feed';
DELETE FROM users WHERE email = 'perf-user@example.invalid';
SQL
}
trap cleanup EXIT

generate() { # $1 = how many seconds back created_at is spread over
  mysql_exec <<SQL
SET SESSION cte_max_recursion_depth = 200000;
INSERT INTO users (email, username, password_hash, created_at) VALUES ('perf-user@example.invalid', 'perf_user', 'x', UTC_TIMESTAMP(3));
SET @uid = LAST_INSERT_ID();
INSERT INTO communities (slug, name, created_at) VALUES ('$SLUG', 'Perf feed', UTC_TIMESTAMP(3));
SET @cid = LAST_INSERT_ID();
INSERT INTO posts (community_id, author_id, title, body, score, created_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $ROWS)
SELECT @cid, @uid, CONCAT('perf post ', i), REPEAT('lorem ipsum dolor sit amet ', 20), FLOOR(RAND() * 500),
       UTC_TIMESTAMP(3) - INTERVAL FLOOR(RAND() * $1) SECOND
FROM n;
ANALYZE TABLE posts;
SELECT COUNT(*) AS posts_in_community,
       SUM(created_at > UTC_TIMESTAMP(3) - INTERVAL 7 DAY) AS inside_7_day_window
FROM posts WHERE community_id = @cid;
SQL
}

explain_feed() {
  # Keep this SQL in sync with FeedService.SQL (:now is a literal here because the mysql client has no bind params).
  mysql_exec <<'SQL'
SET @cid = (SELECT id FROM communities WHERE slug = 'perf-feed');
SET @now = UTC_TIMESTAMP(3);
EXPLAIN SELECT p.id, p.title, p.body_preview, p.score, p.author_id, p.community_id, p.created_at,
       (SELECT COUNT(*) FROM comments c WHERE c.post_id = p.id) AS comment_count
FROM (
    SELECT id, title, LEFT(body, 200) AS body_preview, score, author_id, community_id, created_at,
           score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, @now), 0) / 3600.0 + 2, 1.5) AS hot
    FROM posts
    WHERE community_id = @cid AND created_at > @now - INTERVAL 7 DAY
    ORDER BY score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, @now), 0) / 3600.0 + 2, 1.5) DESC, id DESC
    LIMIT 21 OFFSET 0
) p
ORDER BY p.hot DESC, p.id DESC;
EXPLAIN ANALYZE SELECT p.id, p.title, p.body_preview, p.score, p.author_id, p.community_id, p.created_at,
       (SELECT COUNT(*) FROM comments c WHERE c.post_id = p.id) AS comment_count
FROM (
    SELECT id, title, LEFT(body, 200) AS body_preview, score, author_id, community_id, created_at,
           score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, @now), 0) / 3600.0 + 2, 1.5) AS hot
    FROM posts
    WHERE community_id = @cid AND created_at > @now - INTERVAL 7 DAY
    ORDER BY score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, @now), 0) / 3600.0 + 2, 1.5) DESC, id DESC
    LIMIT 21 OFFSET 0
) p
ORDER BY p.hot DESC, p.id DESC\G
SQL
}

time_requests() {
  local url="$APP_URL/api/communities/$SLUG/feed?page=0&size=20"
  curl -s -o /dev/null -w '' "$url"                       # warm-up, not measured
  local times=()
  for _ in $(seq "$RUNS"); do
    times+=("$(curl -s -o /dev/null -w '%{time_total}' "$url" | awk '{printf "%.1f", $1 * 1000}')")
  done
  printf '%s\n' "${times[@]}" | sort -n | awk -v n="$RUNS" '
    { a[NR] = $1 }
    END {
      p50 = (a[int((n + 1) / 2)] + a[int(n / 2) + 1]) / 2   # median
      p95 = a[int(n * 0.95 + 0.9999)]                       # nearest rank
      printf "  %d requests (page 0, size 20): min %.1f ms, p50 %.1f ms, p95 %.1f ms, max %.1f ms\n", n, a[1], p50, p95, a[n]
    }'
  echo "  items in the response: $(curl -s "$url" | grep -o '"commentCount"' | wc -l)"
}

run_shape() { # $1 = name, $2 = seconds to spread over
  echo "=================== shape: $1 ($ROWS posts) ==================="
  cleanup
  generate "$2"
  echo "--- EXPLAIN / EXPLAIN ANALYZE"
  explain_feed
  echo "--- timing"
  time_requests
  cleanup
}

case "$SHAPE" in
  spread) run_shape "spread over 90 days" 7776000 ;;
  recent) run_shape "all inside the last 7 days" 600000 ;;
  both)   run_shape "spread over 90 days" 7776000; run_shape "all inside the last 7 days" 600000 ;;
  *) echo "usage: $0 [spread|recent|both]" >&2; exit 1 ;;
esac
echo "cleaned up: perf community, its posts and the perf user were deleted"
