# Community Discussion Platform

A Reddit-style discussion platform in one monorepo: communities, posts, two-level comments, votes and a hot-ranked feed.
Backend: Spring Boot 4.1 (Java 21), MySQL 8.4, Flyway, Spring Security 7 with stateless JWT; Redis, Redpanda and Qdrant are
in Compose for the next weeks. Planned: the semantic search endpoint and screen with a MySQL
FULLTEXT fallback (Week 3).
Everything below is what exists **today (Week 3, checkpoint 11: posts are published from the outbox and indexed into Qdrant; there is no search endpoint yet)**; anything not built yet is marked *planned*.

## Run it

You need:

- **JDK 21** on your `PATH` (`java -version`; an older JDK fails with "release version 21 not supported")
- **Docker**, running (Compose for the database, and the tests start their own containers)
- for `scripts/demo.sh` only: `bash`, `curl` and [`jq`](https://jqlang.org/download/); on Windows use Git Bash for the demo
- free ports: 8080 (API), 3306 (MySQL) and 6379 (Redis), unless you change them (see "If port 3306 is taken")

The first run downloads Maven (through the wrapper) and the MySQL and Redis images, so it is slow once.

**bash / Git Bash**

```bash
docker compose --profile core up -d --wait          # MySQL + Redis
export JWT_SECRET="$(head -c 48 /dev/urandom | base64 | tr -d '\n')"
cd backend
./mvnw spring-boot:run                              # API on http://localhost:8080
```

**Windows cmd**

```bat
docker compose --profile core up -d --wait
set JWT_SECRET=local-dev-secret-change-me-0123456789abcdef
cd backend
.\mvnw.cmd spring-boot:run
```

(That cmd value is a local-dev example; use your own string of at least 32 bytes for anything shared.)

When the log says `Started DiscussionApplication`, the API is up (`curl http://localhost:8080/actuator/health`).
To stop: Ctrl+C in the API terminal, then `docker compose --profile core down` (add `-v` to also delete the database).

Then, from the repo root in another terminal:

```bash
bash scripts/demo.sh        # register -> login -> post -> comment -> reply -> votes -> feed -> thread
```

Swagger UI: <http://localhost:8080/swagger-ui.html> (use "Authorize" with the token from `/api/auth/login`).

### Frontend (Angular)

Needs **Node 24.15 or newer** (Angular 22 requires `^22.22.3 || ^24.15.0 || >=26`; Node 24.14 does not work). With the API
running (above), in another terminal:

```bash
cd frontend
npm ci
npm start                  # http://localhost:4200
```

The app only ever calls relative `/api/...` URLs. In development `ng serve` proxies them to `http://localhost:8080`
(`frontend/proxy.conf.json`), so there is no CORS involved; a later nginx container can proxy the same way.
`npm test` runs the unit tests (Vitest, the Angular CLI default; on an 8 GB machine stop the API and `ng serve` first, or the test workers can run out of memory and crash) and `npm run build` produces `frontend/dist`.

The session token is kept in `localStorage` so a reload keeps you signed in. That is readable by any script running on the
page (an XSS bug would expose it); the mitigations are Angular's default output escaping, no `innerHTML`, no third-party
scripts, and the 24 h token lifetime. An expired or unreadable stored token is treated as logged out and removed.

**What a rejected token does** (the interceptor): a `401` on a *public GET* (communities, feed, thread) means the token
itself was bad (for example signed with an old secret), so the session is cleared and the request is retried once without
the token, and the page just loads as a logged-out visitor sees it. A `401` on the start-up `/api/me` check drops the
session quietly. A `401` on an *action* (create post, comment, reply, vote) clears the session and goes to
`/login?returnUrl=...`, and login brings you back.

### What the app does

- **`/`** the seeded communities.
- **`/c/:slug`** the hot feed, 20 per page. The page number is in the URL (`?page=N`), so Back, Forward and sharing a link
  work. Each card shows the title (a link to the thread), a 200-character preview, score, comment count, `u/{authorId}` and
  a relative time (the exact time is in the tooltip). The score is read-only here. An empty feed explains that it only shows
  the last 7 days. Logged-in users get a post composer (title up to 300, body up to 10,000, with live counters); logged-out
  users get a "Log in to post" link that returns them to the community.
- **`/posts/:id`** the thread. Text is shown as text (escaped, line breaks kept); replies are indented under their
  top-level comment and only top-level comments have a Reply button. After a comment or reply is posted the thread is
  re-fetched (the server decides the order) and the scroll position stays where it was. An unknown post or community shows
  the not-found page.

**Voting in the UI.** Click the up or down arrow on the post, a comment or a reply. Clicking the arrow that is already
active removes the vote; clicking the other one switches it. The score and highlight change immediately (optimistic), then
are replaced by what the server answers; if the request fails the score and highlight go back to exactly what they were and
an error is shown. A target's buttons are disabled while its request is in flight, and a click while logged out goes to
`/login?returnUrl=...`. The click-to-value rule and the score change are one pure function (`core/vote.ts`) tested against
the same nine transitions as the server. The thread is fetched with your token, so your own votes are highlighted after a
reload.

**The feed can show a stale score, for up to 45 seconds.** The feed page is cached (see "Feed cache"), and a vote never
evicts it. Measured in a real browser: user A loaded the feed, user B then upvoted the same post, and A's feed showed the new
score **45 seconds after B's vote** (46 s after A's fetch), when the cached page expired. The thread always shows the current
score, and a new post appears in the feed at once because creating a post evicts the cache.

![The feed](docs/screenshots/feed.png)
![A thread](docs/screenshots/thread.png)
![Login](docs/screenshots/login.png)
![Communities](docs/screenshots/communities.png)

### Environment variables

| Variable | Needed | Default | Notes |
|---|---|---|---|
| `JWT_SECRET` | **yes** | none | at least 32 bytes (256 bits, the HS256 minimum). The app refuses to start without it, on purpose |
| `ADMIN_KEY` | no | unset | shared secret for operator endpoints (`POST /api/admin/reindex`, later `/actuator/metrics`), sent as header `X-Admin-Key`. Unset = `/api/admin/*` answers 404 |
| `DB_PORT` | no | `3306` | host port of MySQL. Read by **both** Compose and the app, so just export it once (below) |
| `REDIS_PORT` | no | `6379` | host port of Redis. Read by **both** Compose and the app (the feed cache), like `DB_PORT` |
| `REDIS_HOST` | no | `localhost` | where the app finds Redis |
| `DB_USERNAME`, `DB_PASSWORD` | no | `community` | local-dev values, same defaults in Compose and the app |
| `CORS_ALLOWED_ORIGIN` | no | `http://localhost:4200` | the one browser origin allowed to call the API |
| `BASE_URL` | no | `http://localhost:8080` | used by `scripts/demo.sh` only |

**If port 3306 (or 6379) is already taken** (a local MySQL install is the usual cause). Compose then fails with
`ports are not available: exposing port TCP 0.0.0.0:3306 ... Only one usage of each socket address` (Windows) or
`address already in use` (Linux/macOS). Pick another port **in the same shell for both commands**:

```bash
export DB_PORT=3307            # cmd:  set DB_PORT=3307
docker compose --profile core up -d --wait
cd backend && ./mvnw spring-boot:run
DB_PORT=3307 bash scripts/demo.sh   # the demo only uses it in an error hint
```

A `.env` file (copy `.env.example`) also changes the Compose ports, but Spring Boot does **not** read `.env`, so the
app would still use 3306; exporting the variable is the one method that covers both.

### Tests

```bash
cd backend && ./mvnw verify          # about 3.5 minutes once Maven is downloaded; Docker must be running
cd backend && ./mvnw test -Ponnx     # one extra test that loads the REAL embedding model (needs the model files; not in verify)
```

The tests start their own MySQL 8.4 and Redis 7.4 containers, and, for the indexing tests, Redpanda and Qdrant (Testcontainers); the MySQL one has a server time zone that is
deliberately `+05:30`, so a UTC bug cannot hide. They do not touch the Compose containers. On a 4 GB WSL2 limit this fits.

## Layout

| Path | What |
|---|---|
| `backend/` | Spring Boot API (package-by-feature: `auth`, `user`, `community`, `post`, `comment`, `vote`, `feed`, `outbox`) |
| `scripts/demo.sh` | the end-to-end demo above |
| `scripts/perf/` | throwaway feed performance check (100k posts, EXPLAIN ANALYZE, timings) |
| `docker-compose.yml` | `core` = MySQL + Redis, `full` = core + Qdrant + Redpanda |
| `spikes/` | Week 0 spikes and the Boot 4 compatibility suite; see [spikes/README.md](spikes/README.md) |
| `frontend/` | Angular 22 app: register, login, communities, feed, thread, composers, voting |
| `docs/screenshots/` | screenshots of the running app |

## API

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/auth/register` | public | `email` (trimmed, lower-cased), `username` (3 to 20 of letters, digits, underscore, hyphen; unique ignoring case; shown as `u/username`) and `password` (8 to 72 UTF-8 bytes). `409` if the email or the username is taken, also under concurrent requests |
| POST | `/api/auth/login` | public | returns a 24h HS256 bearer token; an unknown email and a wrong password give the identical `401` |
| GET | `/api/me` | token | id, email, username, createdAt |
| GET | `/api/communities` | public | every community that has not been deleted (seeded and user-created), with `ownerId` and `ownerName` (null for the seeded ones) |
| POST | `/api/communities` | token | `slug` 3 to 21 of `[a-z0-9_]`, `name` up to 50, `description` up to 500 (optional). The caller becomes the owner. `400` for an invalid or reserved slug (`all`, `popular`, `home`, `new`, `create`, `submit`, `search`, `login`, `register`), `409` for a slug that is taken, race-safe. **A deleted community keeps its slug reserved**, so re-creating it is also a `409` |
| DELETE | `/api/communities/{slug}` | token | owner only (`403` for anyone else and for the seeded communities, `404` if unknown or already deleted). Soft delete; `204` |
| DELETE | `/api/posts/{id}` | token | author only (`403` otherwise, `404` if unknown). Soft delete; `204`, and `204` again if repeated |
| DELETE | `/api/comments/{id}` | token | author only, same codes. Soft delete; the comment stays in the tree |
| POST | `/api/communities/{slug}/posts` | token | title 1 to 300 characters, body 1 to 10,000; the author is the token's user, never the request body; `404` for an unknown slug. Inserts the post and one `post.created` outbox row in one transaction |
| GET | `/api/search?q=...` | public | `q` 2 to 200 characters (after trimming), else `400`. `{results, servedBy}`: up to 10 results (id, title, bodyPreview, score = the post vote score, communitySlug, authorName, createdAt, commentCount, similarity), `servedBy` is `vector` or `fulltext` (see "Search") |
| POST | `/api/admin/reindex` | header `X-Admin-Key` | rebuilds the vector index from MySQL (see "Search"). `404` when the API has no `ADMIN_KEY`, `401` for a wrong or missing key (a user token is not enough), `409` when indexing is off, `503` with the counts so far if the model or Qdrant is down |
| GET | `/api/communities/{slug}/feed?page=0&size=20` | public | hot ranking, last 7 days only (see below). `page` >= 0, `size` 1 to 50, else `400`. Items: id, title, bodyPreview (200 chars), score, authorId, communityId, createdAt, commentCount. Page 0 at size 20 is cached in Redis for 45 s (see "Feed cache"); every other page or size is not |
| GET | `/api/posts/{id}` | public | the post, its top-level comments (score DESC, oldest first, id) and their replies (oldest first, id) in 2 queries. **At most 200 top-level comments are returned**, best first; replies only for those; no paging yet. With a valid bearer token every post, comment and reply also carries `myVote` (1, -1, or 0 for no vote); anonymous callers get no `myVote` field. **A bad or expired token on this public route is a `401`**, not an anonymous response: Spring authenticates any bearer token that is sent, so a client must not send a stale token |
| POST | `/api/posts/{id}/comments` | token | body 1 to 10,000 characters; `404` if the post does not exist |
| POST | `/api/comments/{id}/replies` | token | `404` if the comment does not exist; `400` if it is itself a reply (two levels only) |
| PUT | `/api/posts/{id}/vote`, `/api/comments/{id}/vote` | token | body `{"value": 1 \| -1 \| 0}` is the desired state (0 removes the vote); anything else `400`, unknown target `404`. Returns `{score, myVote}`. Idempotent. Voting on your own post or comment is allowed |
| GET | `/v3/api-docs`, `/swagger-ui.html` | public | OpenAPI document (springdoc 3.2.0) and Swagger UI |
| GET | `/actuator/health` | public | |

The vote body `value` is documented in `/v3/api-docs` as an integer enum (-1, 0, 1); the server accepts only a JSON integer and answers `400` to a string.

Responses identify authors by `authorId` and `authorName` (the username); no response contains an email or any other user field. Every error is an
RFC 9457 `application/problem+json` body, except a rejected CORS request (the framework answers that one with plain
text). Only `http://localhost:4200` may call the API from a browser. All times are UTC (`2026-03-01T10:15:30.123Z`).

## Architecture (today, and what is planned)

```
 Angular app [planned, Week 2]
        |  JWT in the Authorization header, CORS limited to one origin
        v
 Spring Boot API  [built] ---------------- Redis [built: feed cache, page 0 size 20, TTL 45 s]
   auth . posts . comments . votes . feed          (the cache is optional: the API works with Redis down)
        |
        |  post + outbox row in ONE transaction  [built]
        v
      MySQL 8.4  [built]
        |
        |  outbox publisher (SKIP LOCKED)        [built, off unless search.indexing.enabled=true]
        v
   Redpanda topic post.created                   [built]  (+ post.created.dlq for poison records)
        |
        v
   embedding consumer (ONNX, Spring AI) --> Qdrant      [built, same switch]
        |
   search: Qdrant top-K, or MySQL FULLTEXT when the vector path fails   [planned, next checkpoint]
```

A post is visible in the feed and thread the moment its transaction commits. With indexing switched on, the outbox row is
published and the post is indexed within a second or two (see "Search indexing"); with it off (the default) the rows just wait.

## Soft deletes

Deleting never removes a row: it sets `deleted_at`, so threads, replies, votes and the outbox keep pointing at something.

| | What happens |
|---|---|
| **Post** | `deleted_at` is set and the body is blanked (`''`) in one statement, in the same transaction that writes a `post.deleted` outbox row (so the search index forgets it) and publishes the event that evicts the community's feed key after the commit. If anything in that transaction fails, the post is not deleted and no outbox row exists. Votes never evict the feed key. |
| **Comment** | `deleted_at` is set and the body blanked. The comment **stays in the tree**, so its replies stay readable. No outbox row, no cache eviction (comment counts in the cached feed page may lag up to 45 s, like scores). |
| **Community** | `deleted_at` is set. Its feed, its posts' threads, and creating, commenting or voting inside it all answer `404`; it leaves `GET /api/communities`; its feed key is evicted. The row, and so the slug, is kept forever. |

What a deleted item looks like in the JSON: its id, community, title (posts), score and time stay; `body`, `authorId` and
`authorName` are **explicit nulls**, and `deleted` is `true` (the thread has `deleted` on the post and on every comment
and reply; the field is `false` otherwise). The text, the author and any email never appear in the response.

Around deleted items: the feed excludes deleted posts and counts only live comments; commenting or replying on a deleted
post, replying under a deleted comment, and voting on a deleted post or comment are `409`. The thread of a deleted post is
still readable. Delete is by the author only (a moderator role comes later); repeating it is a `204` that changes nothing.

The search consumer routes on the outbox `event_type`, which the publisher sends as the `event-type` record header:
`post.created` and `post.updated` embed and upsert the point, `post.deleted` removes it (deleting a missing point is fine).
A record without the header counts as `post.created`; an unknown type is dead-lettered.

## Search

`GET /api/search?q=` is **semantic search with a keyword fallback**, not a hybrid: a response is served by one path and says
which in `servedBy`.

1. **Vector path** (`servedBy: "vector"`). The query is embedded (title and body of a post are embedded the same way) through
   the Resilience4j circuit breaker `search-embedding` (2 s time limit, `automaticTransitionFromOpenToHalfOpenEnabled`; a
   different instance from the indexing consumer breaker, so failing index writes never trip query traffic). Qdrant returns the
   nearest K x 3 = 30 points; they are **hydrated from MySQL through one visibility predicate** (`PostVisibility`: a deleted
   post, or a post in a deleted community, is dropped even if its point is still in Qdrant; this is the single place where
   private-community membership will be added), kept in similarity order, cut with a **relative cut** and then to K = 10.
2. **Relative cut.** A hit is kept only if its similarity is at least `search.relative-cut` (default 0.6) times the best usable
   hit's similarity. An absolute minimum score does not work with MiniLM: its cosine scores are low and close together (measured
   with the real model, `./mvnw test -Ponnx -Dtest=OnnxSearchQualityTest`: the correct top hit scored anywhere from 0.228 to
   0.579 across five queries, so no single floor fits them all). The best hit always survives, so **a nonsense query can still return a
   vector hit**; there is no "weak result" fallback because no absolute floor separates good from bad (numbers in the table below).
3. **Keyword fallback** (`servedBy: "fulltext"`): `MATCH(title, body) AGAINST (? IN NATURAL LANGUAGE MODE)` with the query as a
   bound parameter (operators and SQL in the query are inert text), the same visibility predicate, limit K. It serves when: the
   embedder throws or times out, the breaker is OPEN (the model is not even called), Qdrant fails or has no collection, the
   vector path yields no usable hit (for example an empty collection), or `search.indexing.enabled=false`.

`search_served{path=vector|fulltext}` counts what was served, and every request logs its path.

**Indexing lag (accepted).** A new post is in MySQL at once but reaches the vector index only after the outbox publisher and
the consumer handled it, so for a moment the default path does not return it; the keyword path finds it when it is the one serving.

**Reindex.** `POST /api/admin/reindex` (or `ADMIN_KEY=... scripts/reindex.sh`) rebuilds the collection from the `posts` table
in batches of 100 through the same embedding path and breaker as live events, with the same deterministic point ids, so it is
safe to run twice. Deleted posts and posts in deleted communities are not indexed (and a stale point of one is removed). It is
the repair path: replaying the topic is not, because retention will not hold the full history. `ADMIN_KEY` is a deploy-time
shared secret, compared in constant time, never logged; it is a key, not a role.

## The hot feed

```
hot = score / (age_hours + 2) ^ 1.5        age_hours = GREATEST(seconds_since_created, 0) / 3600.0   (fractional)
```

Only posts created in the last 7 days are candidates; ties are broken by `id DESC`. The query is
`WHERE community_id = :cid AND created_at > :now - INTERVAL 7 DAY ORDER BY <hot> DESC, id DESC LIMIT :limit OFFSET :offset`,
with `:now` bound from the application's UTC clock (never `NOW()`, so tests can fix the time).

**Why hot is not a stored column.** The value changes every second even when nobody votes, so a stored copy is wrong
the moment it is written and needs a job to keep refreshing it. Computing it at query time is always correct and
needs no job. The price is the sort (see the numbers below); the fix, if it is ever needed, is a materialized hot
value or a Redis sorted set, not a column that is only right at write time.

Details that came from tests: the age is fractional because integer hours would rank a post from 5 minutes ago and one
from 15 minutes ago identically; `GREATEST(..., 0)` guards a future-dated `created_at`, because without it MySQL fails
the query (a negative age makes the `POW()` base negative with a fractional exponent) and the endpoint answers 500.
Paging is offset-based: under concurrent votes a row can repeat or be skipped between page 1 and page 2.

**Known limitation: the 7-day window.** A post older than 7 days is not in any feed, however high its score. It stays
reachable by its direct link (`GET /api/posts/{id}`) and, in Week 3, through search.

### Feed performance (100,000 posts in one community, one machine, page 0, size 20)

Measured with `scripts/perf/feed-perf.sh` on the author's laptop (MySQL 8.4 in Docker, API from `spring-boot:run`),
20 timed requests after one warm-up. These are single-user numbers, not a load test.

| Data shape | Posts in the 7-day window | Plan | Rows examined | HTTP p50 | HTTP p95 | max |
|---|---|---|---|---|---|---|
| (a) spread over 90 days | 7,717 | range scan on `idx_posts_community_created`, filesort | 7,644 | 41 ms | 54 ms | 57 ms |
| (b) all inside the last 7 days | 100,000 | **full table scan**, filesort | 100,000 | 162 ms | 191 ms | 250 ms |

Honest reading: the cost of a feed request grows with the **number of posts in the 7-day window**, not with the page
size, and every page pays it, because the rank is computed and cannot use an index for ordering. Shape (b), the worst
realistic case, is 9 ms inside the 200 ms p95 target, which is marginal, not comfortable. The first fixes, in order, are a
cache of page 1 (built, see "Feed cache": it protects the worst case, but a miss still pays about 190 ms) and then a materialized hot
value or a Redis sorted set per community.

## Search indexing (Redpanda, Qdrant, local embeddings)

**Off by default.** Without `search.indexing.enabled=true` the API behaves exactly as before and needs only MySQL and Redis:
no Kafka, no Qdrant and no model are touched (a test asserts none of those beans exist).

To turn it on locally:

```bash
docker compose --profile full up -d --wait      # adds Qdrant (gRPC 6334) and Redpanda (Kafka API on localhost:19092)
scripts/fetch-model.sh                          # one-off: downloads and SHA-256-verifies all-MiniLM-L6-v2 into ./models
cd backend
SEARCH_INDEXING_ENABLED=true SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

(`MODEL_DIR` changes where the model is read from; `KAFKA_BOOTSTRAP_SERVERS`, `QDRANT_HOST` and `QDRANT_GRPC_PORT` move the two
servers. See `.env.example`. The first embedding also downloads the tokenizer's native library into `~/.djl.ai`, about 250 MB, once.)

How a post gets indexed:

1. **Outbox publisher** (`OutboxPublisher`, every 1 s after the previous run ends). One transaction per batch of up to 100:
   `SELECT ... WHERE published = false ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED`, send each row to topic `post.created`
   (key = post id, value = the stored JSON) with `acks=all` and an idempotent producer, wait for the acknowledgements (5 s at
   most), and mark **only the acknowledged rows** published. The rest stay and retry on the next tick. The transaction stays
   open while the batch is in flight (accepted; the batch is small). Published rows older than 7 days are deleted daily.
   The gauge `outbox_pending_count` exists in the metrics registry; it is not exposed over HTTP yet.
2. **Consumer** (`@KafkaListener`, group `embedding-indexer`): embeds title + body with the Spring AI `EmbeddingModel` and upserts
   a point into the Qdrant collection `posts_local_384` (384 dimensions, cosine; created on first use). The point id is
   `UUID.nameUUIDFromBytes("post:" + postId)` and the payload is `{postId}`, so a redelivered event is an upsert of the same point.
3. **Two kinds of failure, kept apart.** A record that is not a valid post event (bad bytes, or JSON without a title) is
   **poison**: it is published to `post.created.dlq` with its original bytes and the next record carries on. Everything else is
   **transient** (the model or Qdrant is unavailable): the record is retried with exponential backoff (50 ms doubling, capped)
   **forever** and is never dead-lettered, because the backoff has no maximum number of attempts.
4. **Breaker and pause.** The embedding call runs through a Resilience4j circuit breaker `embedding-indexer` (2 s time limit, opens
   on repeated failures, moves to HALF_OPEN by itself after its wait time). While it is OPEN, or while Qdrant is unreachable, the
   listener container is **paused** instead of sleeping: it keeps polling (no rebalance) but receives nothing and commits nothing.
   It resumes when the breaker goes HALF_OPEN, and, for Qdrant, from a health probe every 10 s. A restart replays from the last commit.

`scripts/fetch-model.sh` pins the model's SHA-256 (it verifies the download and keeps a file only if the checksum matches).
`LocalEmbeddingConfig` (profile `local`) builds the ONNX model by hand. A profile `openai` exists only as a stub: its settings file
says 1536 dimensions and collection `posts_openai_1536`, and there is no OpenAI bean yet.

**Resource check** (the `full` stack on an 8 GB Windows laptop, WSL2 capped at 4 GB, measured with `docker stats`): MySQL 439 MiB,
Redpanda 104 MiB (`--smp 1 --memory 512M`), Qdrant 18 MiB, Redis 3 MiB: **564 MiB for all containers** against the 4 GB cap, idle or
during a burst. The API JVM (`-Xmx768m`, ONNX loaded) peaked at a 481 MB working set. A burst of 100 posts through the API was
published, embedded and upserted in about 6 to 9 seconds (about 13 ms per embedding on 2 cores). The real constraint is the host,
not WSL: with the IDE, a browser and Docker open, Windows had only 50 to 800 MB free and was trimming the API's working set to
under 50 MB while it kept working.

## Feed cache (Redis)

Cache-aside for **one page**: page 0 at size 20, per community, key `feed:{communityId}:p1:s20`, TTL 45 s, value = the
response as JSON (Jackson, not JDK serialization). Any other page or size never touches Redis.

- **Invalidation:** the key is deleted in an `AFTER_COMMIT` listener on the post-created event, so a rolled-back post
  cannot evict a good page. **A vote never deletes it**: scores on the feed can be up to 45 s stale (a vote response and the
  thread are always current). Evicting on every vote would make the hottest page a permanent miss.
- **Redis can never fail a request.** Read, write and delete errors are caught, logged at WARN, and MySQL is read. The
  client has 200 ms command and connect timeouts (`spring.data.redis.timeout`, `spring.data.redis.connect-timeout`).
  After a failed read the request does not try to write to Redis again. The Redis health indicator is switched off, so
  a cache outage does not turn `/actuator/health` DOWN.
- **What an outage costs (measured with the Lettuce client):** Lettuce is set to `REJECT_COMMANDS` while disconnected
  (`RedisConfig`), so with Redis stopped a cache-eligible feed request takes about 13 ms (the same as a normal request: it
  just reads MySQL). Before that setting it was about 220 ms, because Lettuce buffered commands during a reconnect until the
  200 ms command timeout. A **frozen** Redis (connection open, nothing answering) still costs one command timeout, 215 to
  250 ms per request. Recovery is automatic. Votes do not touch Redis at all, and creating a post pays at most one timeout
  when Redis is frozen.
- **Counters:** `feed_cache_hit` and `feed_cache_miss` (Micrometer; a Redis outage counts as a miss). The
  `/actuator/metrics` endpoint is not exposed (only `health` and `info` are), so today the counters are visible to tests and
  to any registry you add later, not over HTTP.
- **Accepted race:** a request that read MySQL just before a post's commit can write its now-stale page just after
  the delete; the 45 s TTL bounds it.

## Votes

`PUT .../vote` with `{"value": 1 | -1 | 0}`: the body is the **desired state**, so repeating a request changes nothing.
A stored vote is only 1 or -1 (0 deletes the row). The score changes by the difference between the new and the old state:

| From | To | Row | Score delta |
|---|---|---|---|
| none | 1 | insert 1 | +1 |
| none | -1 | insert -1 | -1 |
| none | 0 | nothing | 0 |
| 1 | 1 | nothing | 0 |
| -1 | -1 | nothing | 0 |
| 1 | -1 | update | -2 |
| 1 | 0 | delete | -1 |
| -1 | 1 | update | +2 |
| -1 | 0 | delete | +1 |

The delta is applied in SQL (`UPDATE ... SET score = score + :delta`), never as a read-modify-write in Java.
`VoteTransition` is this table as a pure function and has a unit test for all 9 rows.

### The locking story

One transaction per vote:

1. `SELECT ... FOR UPDATE` on the **target row** (the post or comment). Every voter on one target queues here, so for a
   given target there is exactly one vote transaction at a time.
2. `SELECT ... FOR UPDATE` on the caller's vote row, if any.
3. Insert, update or delete the vote row, then `score = score + :delta`.

**It runs at READ_COMMITTED, and that was measured, not assumed.** The first design left the default REPEATABLE READ.
A `FOR UPDATE` read of a vote row that does not exist yet takes a *gap lock* there. Two users voting on *different*
posts are not serialized by the target lock, their gap locks can overlap, and then each one's `INSERT` waits for the
other's gap lock. With the concurrency test switched back to REPEATABLE READ, the mixed storm failed with
`Deadlock found when trying to get lock` on the vote `INSERT` in 2 of 2 runs; at READ_COMMITTED it never deadlocked in
any run. READ_COMMITTED takes no gap locks for that read and every statement sees the latest committed data, so
correctness does not depend on the order of statements. There is no retry loop: a deadlock should surface as a failure,
not be hidden.

The invariant the tests assert after parallel storms: for every target, `score == COALESCE(SUM(votes.value), 0)`.
Tests: 20 parallel `+1` from one user (one row, score 1), 20 users on one post (20 rows, score 20, returned scores exactly
1..20), and a mixed storm (8 users x 2 threads x 40 random votes across 3 posts and 2 comments, all HTTP 200). Removing
the target-row lock or turning the delta into a blind `+1` makes them fail.

## Not built, on purpose

- Refresh tokens, OAuth, email verification, roles
- **Login rate limiting or lockout.** A password can be guessed at BCrypt speed; a real deployment would put a limiter
  (per IP and per account) in front of `/api/auth/login`.
- **Roles and moderators, private communities, joining and membership** (create and delete of a community is in, with a single
  owner; everything else about who may do what inside it is Phase 4), moderation, uploads, markdown, notifications
- Comment depth past one reply, comment paging beyond the first 200 top-level comments
- The search endpoint, the search screen and the FULLTEXT fallback (next checkpoint); a reindex endpoint; OpenAI embeddings (stub profile only)
- Cursor pagination, a stored hot score, cache invalidation on votes, caching of any page other than page 0 at size 20
- Editing posts and comments (deleting is in; there is no edit, no restore and no hard delete)
- Renaming a username, or changing a community's slug, name or owner

## Spring Boot 4 / Spring Security 7 differences that bit

Found while building this, each confirmed by a jar, a compiler error or a test:

- Starter names: `spring-boot-starter-webmvc` (not `-web`), `spring-boot-starter-security-oauth2-resource-server`
  (the short name is deprecated), `spring-boot-starter-flyway`, `-webmvc-test`. `TestRestTemplate` is gone; tests use MockMvc.
- Spring Security 7's DSL is lambda-only (`csrf(c -> c.disable())`, no `.and()`).
- Jackson 3 is the MVC default (`tools.jackson.*`; the annotations are still `com.fasterxml.jackson.annotation`); Jackson 2
  is also on the classpath through springdoc. `JsonMapper` is the injectable bean and its exceptions are unchecked.
- Test annotations moved: `@AutoConfigureMockMvc` is in `org.springframework.boot.webmvc.test.autoconfigure`.
  Testcontainers 2: `org.testcontainers.mysql.MySQLContainer`, artifact `testcontainers-mysql`.
- Filter-level 401/403 never reach `@RestControllerAdvice`; the entry point and denied handler delegate to the
  `handlerExceptionResolver` so they render as ProblemDetail too.
- Public routes are exact patterns, not `/**` prefixes (a broad pattern silently made future `GET`s public).
- `JwtTimestampValidator.setAllowEmptyExpiryClaim(true)` lets a signed token without `exp` through; it is set to `false`.
- Hibernate 7: `Instant` validates against `DATETIME(3)`; a MySQL `TEXT` column needs `@JdbcTypeCode(SqlTypes.LONGVARCHAR)`
  or schema validation fails; `@Column(insertable = false, updatable = false)` makes `score` read-only (it moves only by SQL deltas).
- Connector/J 9.7: `connectionTimeZone=UTC` alone does **not** change the session time zone; `forceConnectionTimeZoneToSession=true`
  is required too (the tests run MySQL at `+05:30` to prove it). `TINYINT(1)` columns are read as `Boolean`.
- MySQL `DATETIME(3)` **rounds** extra precision, so the clock is `Clock.tickMillis(UTC)`; otherwise a response and a later read
  disagree in the last digits.
- Spring Data: a bare `Repository<T, ID>` interface gives a read-only repository, which suits the `@Immutable` community entity.
- springdoc 3.x is the Boot 4 line (2.8.x is Boot 3); `springdoc-openapi-starter-webmvc-ui` includes the API starter.

## Pinned versions

Angular 22.2 (TypeScript 6.0, Vitest 5, RxJS 7.8, Node 24.15+), Spring Boot 4.1.2, Spring Security 7.1.2, Hibernate 7.4.13, Lettuce 7.5.2 (via `spring-boot-starter-data-redis`), Spring AI 2.0.2 (`spring-ai-transformers`, core module only), springdoc 3.2.0, Resilience4j 2.4.0
(core modules only), Testcontainers 2.0.5, Spring Kafka 4.1.2, Qdrant Java client 1.18.0, Flyway 12.4.0, Connector/J 9.7.0, MySQL 8.4,
Redis 7.4, Qdrant server v1.18.3, Redpanda v26.2.7.
