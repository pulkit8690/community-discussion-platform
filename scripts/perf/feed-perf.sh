#!/usr/bin/env bash
# Feed performance check for EVERY sort (checkpoints 6 and P4-3). Not a test, not run by CI.
#
# For each data shape it generates 100,000 posts in one community through SQL (with random up and down counts), then for each sort runs
# EXPLAIN ANALYZE on the feed query and times 20 requests to a RUNNING app (page 0, size 20, after one unmeasured warm-up), and deletes
# everything it created. Only the hot first page is cached by the application, so for every other sort each request pays the full query;
# for hot the numbers here are the CACHE-MISS path (the key is evicted before the timing by creating no cache entry: the page is requested
# with size 19, which is never cached, so hot is measured uncached too).
#
#   shape "spread": created_at spread evenly over the last 90 days (about 7.8% fall inside the 7-day window)
#   shape "recent": all 100,000 inside the last 7 days (the whole table is a candidate for hot)
#
# Prerequisites: `docker compose --profile core up -d --wait` and the API running against it
# (JWT_SECRET exported, DB_PORT matching .env). It writes to the dev database, in its own community and user.
#
# Usage: scripts/perf/feed-perf.sh [spread|recent|years|both] [sort ...]    env: APP_URL (default http://localhost:8080), EXPLAIN=0 to skip the plans
#   e.g. scripts/perf/feed-perf.sh both hot new top rising controversial

set -euo pipefail

SHAPE="${1:-both}"
shift || true
SORTS=("$@")
[ ${#SORTS[@]} -eq 0 ] && SORTS=(hot new top rising controversial)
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
INSERT INTO posts (community_id, author_id, title, body, score, upvotes, downvotes, created_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $ROWS),
     v(i, up, down) AS (SELECT i, FLOOR(RAND() * 400), FLOOR(RAND() * 100) FROM n)
SELECT @cid, @uid, CONCAT('perf post ', i), REPEAT('lorem ipsum dolor sit amet ', 20), up - down, up, down,
       UTC_TIMESTAMP(3) - INTERVAL FLOOR(RAND() * $1) SECOND
FROM v;
ANALYZE TABLE posts;
SELECT COUNT(*) AS posts_in_community,
       SUM(created_at > UTC_TIMESTAMP(3) - INTERVAL 7 DAY) AS inside_7_day_window,
       SUM(created_at > UTC_TIMESTAMP(3) - INTERVAL 24 HOUR) AS inside_24_hours
FROM posts WHERE community_id = @cid;
SQL
}

# key and window of each sort: keep in sync with FeedSort.java
sort_key() {
  case "$1" in
    hot)           echo "score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, @now), 0) / 3600.0 + 2, 1.5)" ;;
    new)           echo "created_at" ;;
    top)           echo "score" ;;
    rising)        echo "score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, @now), 0) / 3600.0 + 2, 2.0)" ;;
    controversial) echo "CASE WHEN upvotes = 0 OR downvotes = 0 THEN 0 ELSE POW(upvotes + downvotes, LEAST(upvotes, downvotes) / GREATEST(upvotes, downvotes)) END" ;;
  esac
}
sort_window() { # the WHERE fragment; top and controversial are measured with t=week and with t=all
  case "$1" in
    hot)                         echo "AND created_at > @now - INTERVAL 7 DAY" ;;
    new)                         echo "" ;;
    rising)                      echo "AND created_at > @now - INTERVAL 24 HOUR" ;;
    top|controversial)           echo "AND created_at > @now - INTERVAL 7 DAY" ;;
    top_all|controversial_all)   echo "AND created_at > @now - INTERVAL 365 DAY" ;;   # t=all is capped at one year (FeedPeriod.ALL)
  esac
}
sort_url() { # query string for the request
  case "$1" in
    hot)               echo "sort=hot&page=0&size=19" ;;       # size 19: never cached, so this is the cache-MISS cost of hot
    top_all)           echo "sort=top&t=all&page=0&size=20" ;;
    controversial_all) echo "sort=controversial&t=all&page=0&size=20" ;;
    top|controversial) echo "sort=$1&t=week&page=0&size=20" ;;
    *)                 echo "sort=$1&page=0&size=20" ;;
  esac
}

explain_feed() { # $1 = variant name
  local base="${1%_all}"
  local key window
  key="$(sort_key "$base")"
  window="$(sort_window "$1")"
  mysql_exec <<SQL
SET @cid = (SELECT id FROM communities WHERE slug = 'perf-feed');
SET @now = UTC_TIMESTAMP(3);
EXPLAIN SELECT p.id FROM (
    SELECT id, $key AS sort_key
    FROM posts
    WHERE community_id = @cid AND deleted_at IS NULL AND removed_at IS NULL $window
    ORDER BY $key DESC, id DESC
    LIMIT 21 OFFSET 0
) p ORDER BY p.sort_key DESC, p.id DESC;
EXPLAIN ANALYZE SELECT p.id FROM (
    SELECT id, $key AS sort_key
    FROM posts
    WHERE community_id = @cid AND deleted_at IS NULL AND removed_at IS NULL $window
    ORDER BY $key DESC, id DESC
    LIMIT 21 OFFSET 0
) p ORDER BY p.sort_key DESC, p.id DESC\G
SQL
}

time_requests() { # $1 = variant name
  local url="$APP_URL/api/communities/$SLUG/feed?$(sort_url "$1")"
  curl -s -o /dev/null -w '' "$url"                       # warm-up, not measured
  local times=()
  for _ in $(seq "$RUNS"); do
    times+=("$(curl -s -o /dev/null -w '%{time_total}' "$url" | awk '{printf "%.1f", $1 * 1000}')")
  done
  printf '%s\n' "${times[@]}" | sort -n | awk -v n="$RUNS" -v name="$1" '
    { a[NR] = $1 }
    END {
      p50 = (a[int((n + 1) / 2)] + a[int(n / 2) + 1]) / 2   # median
      p95 = a[int(n * 0.95 + 0.9999)]                       # nearest rank
      printf "  | %-18s | %6.1f ms | %6.1f ms | %6.1f ms |\n", name, p50, p95, a[n]
    }'
}

run_shape() { # $1 = name, $2 = seconds to spread over
  echo "=================== shape: $1 ($ROWS posts) ==================="
  cleanup
  generate "$2"
  if [ "${EXPLAIN:-1}" != 0 ]; then
    for s in "${SORTS[@]}"; do
      echo "--- EXPLAIN ANALYZE: $s"
      explain_feed "$s" | grep -E "type:|key:|rows:|Extra:|actual time|-> (Limit|Sort|Filter|Table scan|Index range scan|Index scan)" | head -12
    done
  fi
  echo "--- timing, 20 requests each after one warm-up (page 0, size 20; hot uses size 19 so it is never served from the cache)"
  echo "  | sort               | p50      | p95      | max      |"
  echo "  |--------------------|----------|----------|----------|"
  for s in "${SORTS[@]}"; do
    time_requests "$s"
    case "$s" in top|controversial) time_requests "${s}_all" ;; esac
  done
  cleanup
}

case "$SHAPE" in
  years)  run_shape "spread over 3 years (about a third inside the 365-day cap)" 94608000 ;;
  spread) run_shape "spread over 90 days" 7776000 ;;
  recent) run_shape "all inside the last 7 days" 600000 ;;
  both)   run_shape "spread over 90 days" 7776000; run_shape "all inside the last 7 days" 600000 ;;
  *) echo "usage: $0 [spread|recent|years|both] [sort ...]" >&2; exit 1 ;;
esac
echo "cleaned up: perf community, its posts and the perf user were deleted"
