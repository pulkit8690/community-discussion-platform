# Community Discussion Platform

A Reddit-style discussion platform in one monorepo, built to be **run, read and defended**. Communities (public or private, with
owners, admins and join requests), posts and two-level comments, votes, five feed sorts, saved posts, profiles with karma, reports and
moderator removal, and **semantic search with a keyword fallback**, behind an Angular 22 app. Spring Boot 4.1 (Java 21), MySQL 8.4, Redis,
Redpanda, Qdrant, a local ONNX embedding model (no API key, no download at run time) and nginx, all in containers on an 8 GB laptop.

| Home (personal feed, sort, Save) | Semantic search | Community, private and locked |
|---|---|---|
| ![Home feed](docs/screenshots/p5-design/01-home-feed.png) | ![A paraphrase finds a post that has none of the words](docs/screenshots/search-semantic.png) | ![A private community a non-member cannot read](docs/screenshots/p5-design/05-community-locked.png) |

| Thread: sort, collapse, `[removed]` vs `[deleted]` | Admin area (join requests) | Profile and karma |
|---|---|---|
| ![Thread with replies and a deleted comment](docs/screenshots/p5-design/07-post-thread.png) | ![Join requests](docs/screenshots/p5-design/09-admin-join-requests.png) | ![Profile](docs/screenshots/p5-design/13-profile.png) |

The look is **Threadly**, rebuilt from a Google Stitch design (tokens: indigo/violet primary, Inter, 12px cards, dark sidebar; the reference
screens are in [docs/design/](docs/design/), the app screenshots in [docs/screenshots/p5-design/](docs/screenshots/p5-design/), including the
home feed at 400 px). It is a visual redesign only: no API or behaviour changed.

More: [docs/FINAL-PROOF.md](docs/FINAL-PROOF.md) (every command run and its result), [docs/PROGRESS.md](docs/PROGRESS.md) (decisions, surprises, numbers),
[docs/demo-script.md](docs/demo-script.md) (a 60-second walkthrough), [docs/INTERVIEW.md](docs/INTERVIEW.md) (15 questions with answers).

## Quick start (one command)

```bash
export JWT_SECRET="$(openssl rand -base64 48)"      # required, at least 32 bytes: generate your own, never reuse an example
export ADMIN_KEY="$(openssl rand -hex 24)"          # optional: enables reindex and /actuator/metrics
docker compose --profile full up --build -d --wait  # MySQL, Redis, Redpanda, Qdrant v1.18.3, the API, nginx
bash scripts/seed.sh                                # about 90 posts through the API (needs curl and jq)
```

Open <http://localhost:8081>. Needs Docker with about 3 GB free. Measured on the author's laptop: a cold build of both images (no cache) took
**5 min 51 s**, the stack was healthy **80 s** after `up`, and it idles at about **1.05 GiB**. Windows `cmd`, ports and secrets: see below.
Stop it with `docker compose --profile full down` (add `-v` to forget the data).

## Architecture

```mermaid
flowchart LR
  B["Browser<br/>Angular 22"] -->|"HTTPS /api, JWT"| N["nginx<br/>static + proxy"]
  N --> A["Spring Boot API<br/>Java 21, -Xmx768m<br/>ONNX embedder in-process"]
  A -->|"feed page 1 cache, 45 s"| R[("Redis")]
  A -->|"post + outbox row,<br/>one transaction"| M[("MySQL 8.4")]
  M -.->|"outbox publisher<br/>SKIP LOCKED, acks=all"| K{{"Redpanda<br/>post.created"}}
  K -->|"embedding consumer<br/>circuit breaker, pause/resume"| Q[("Qdrant v1.18.3<br/>384-d cosine")]
  A -->|"search: embed query, top K,<br/>relative cut"| Q
  A -.->|"any failure: FULLTEXT<br/>servedBy = fulltext"| M
  M -.->|"POST /api/admin/reindex"| Q
```

The write path (auth, posts, comments, votes, moderation) is synchronous and strongly consistent in MySQL; the post and its outbox row commit
together. Indexing is asynchronous and idempotent (deterministic point ids), so a post reaches the vector index within a second or two and a
dead Qdrant or model only degrades search to the keyword path; it never fails a write. One authorization predicate (`PostVisibility`) is used
by every feed, thread, search, profile and saved query, and authorization always runs before any cache read.

## Features

- **Communities:** public and private, owner / admin / member roles, join requests, locked page for non-members, admin area (members, requests, reports), type-the-name delete.
- **Posts and comments:** two levels, edit with an "edited" label, soft delete (`[deleted]`) and moderator removal (`[removed]`), reports, save and hide.
- **Votes:** one row per user and target, locked target-then-vote transaction, up and down counts next to the score, and a concurrency test that proves it.
- **Feeds:** hot, new, top, rising, controversial with a time filter (capped at 365 days), Home (joined communities, public fallback), Popular, infinite scroll, a Redis cache for hot page one.
- **Comments:** best (Wilson lower bound), top, new; collapse and expand.
- **Search:** semantic (local MiniLM, Qdrant) with a relative score cut, and a MySQL FULLTEXT fallback that says `servedBy: fulltext`.
- **AI Answer (optional, off by default):** a short summary above the search results, written by a Groq-hosted model from the top public posts, with numbered citations that link to the posts it was built from. See [AI Answer](#ai-answer).
- **People:** profiles with karma, a saved list, toasts, a responsive shell with a drawer on narrow screens.

## Proof, in numbers

| Check | Result |
|---|---|
| `./mvnw verify` (Testcontainers: MySQL 8.4 on a +05:30 server, Redis, Redpanda, Qdrant) | 392 tests, 0 failures, 0 errors, 0 skipped |
| `ng test` (Vitest) | 126 tests in 19 files, all passed |
| `scripts/demo.sh` against the containers | passed, steps 0 to 16 |
| Playwright flows against the containers (`deletes`, `search`, `p4-4`, `p4-5`, `p4-5b`) | all 5 passed, see [FINAL-PROOF](docs/FINAL-PROOF.md) |
| Search quality (15 labelled queries, 88 seeded posts) | expected post at rank 1 for 12, rank 2 for 2, rank 3 for 1 |
| CI (GitHub Actions) | **blocked** by account billing or settings: every run, even a 3-line workflow, ends `startup_failure` |

### Benchmarks

Laptop numbers on the containerised stack, one machine, single user; see "Measured performance" and "Feed performance" below for the method.

| Scenario (k6, 30 s) | p50 | p95 | Target p95 |
|---|---|---|---|
| Feed, cache hit | 5 ms | 10 to 14 ms (warm; 205 ms in the first seconds after an API restart) | 200 ms |
| Feed, cache miss | 7 ms | 15 ms | 200 ms |
| Thread | 4.9 ms | 13.7 ms | 200 ms |
| Search (vector) | 19 ms | 86 ms | 2000 ms |
| First search after a restart / 30 distinct warm queries | 553 ms / 38 ms | 119 ms (warm) | 2000 ms |

Feed with **100,000 posts in one community**, uncached, p50 / p95: `new` 10 to 12 / 12 to 17 ms, `rising` 16 to 63 / 26 to 77 ms, `hot` 55 to 158 / 114 to 168 ms,
`top` and `controversial` for a week 35 to 142 / 41 to 180 ms, `t=all` (capped at 365 days) 86 to 145 / 111 to 229 ms; the plan for each is under "Feed performance".

## Known limits

- **Saved comments:** the server has no per-comment saved state, so after a reload a saved comment's button reads "Save" again (saving twice is harmless; `/saved` is the truth).
- **No Hide button:** hiding a post exists in the API (`PUT /api/posts/{id}/hide`) and is respected in lists, but the UI does not offer it.
- **Feed index as the next step:** `top` and `controversial` with `t=all` (a 365-day window) scan a whole big community; at 100,000 posts in one community p95 is 135 to 229 ms. An index on `(community_id, score, id)` would serve top, a materialised hot value would serve the rest; neither is built.
- **Gibberish queries can still return vector hits** (the top hit always survives the relative cut); FULLTEXT only serves on an error, a timeout or an empty vector result.
- **AI Answer** reads only the best few public posts (no comments, no private communities), answers in English, and can lag a brand-new post by the cache TTL; see [AI Answer](#ai-answer).
- **Home** shows the public feed until you join a community; there is no recommendation.
- **Offset paging** can repeat or skip a row when ranks change between pages (the list de-duplicates by id).

## Secrets

`JWT_SECRET` (at least 32 bytes) and `ADMIN_KEY` are yours to generate: `openssl rand -base64 48` and `openssl rand -hex 24`
(Windows PowerShell: `[Convert]::ToBase64String((1..48 | % { Get-Random -Max 256 }) -as [byte[]])`). Nothing secret is committed; `.env.example` lists the variables.
The optional Groq key (`GROQ_API_KEY`) lives only in your own gitignored `.env`; `scripts/check-no-secrets.sh` scans the tree and the whole git history for a key-shaped string.


## Quick start details: ports, Windows and the first build

You need **Docker** (Compose v2), about 3 GB of free memory for it, and free ports 8081 (web), 8080 (API), 3306, 6379,
6333/6334 and 19092. Nothing else: Java, Maven and Node are only needed to develop (the images build everything).

```bash
export JWT_SECRET="$(head -c 48 /dev/urandom | base64 | tr -d '\n')"   # required, 32 bytes or more
export ADMIN_KEY=demo-key                                             # optional: reindex + /actuator/metrics
docker compose --profile full up --build -d --wait                    # first build downloads the model, later runs are instant
bash scripts/seed.sh                                                  # about 90 posts through the API (needs curl and jq)
```

Open <http://localhost:8081>. Windows cmd: `set JWT_SECRET=<32+ characters>` instead of the export. The first `--build` takes
about 6 minutes on a normal connection (measured again for the final proof: **5 min 51 s** with no cache, earlier 401 s on a clean clone: Maven dependencies, the Angular build, the 90 MB model with its SHA-256 check); the stack then becomes healthy in about
80 seconds. **If port 3306 is taken** (a local MySQL is the usual cause), `export DB_PORT=3307` first (same shell, see "If port 3306 is taken"). Stop with `docker compose --profile full down` (add `-v` to forget the data).

Then try: search **best pizza dough** (the sourdough post that comes up never mentions pizza), stop Qdrant with
`docker pause <project>-qdrant-1` and search again (the badge turns to *keyword fallback*), and see
[docs/demo-script.md](docs/demo-script.md) for the 60-second walkthrough and `scripts/demo.sh` for the API one.

## Architecture

```
 Browser: Angular 22 (nginx container, /api proxied, SPA fallback)
        |  JWT bearer token, no cookies
        v
 Spring Boot API (-Xmx768m, ONNX embedding model in this JVM) ------------- Redis
   auth . communities . posts . comments . votes . feed . search . admin        feed page 0 / size 20 / TTL 45 s,
        |                    |                                                    evicted AFTER_COMMIT on create/delete
        |                    |  search: embed query (breaker "search-embedding", 2 s)
        |                    |          -> Qdrant top 30 -> hydrate from MySQL through ONE visibility predicate
        |                    |          -> relative cut -> 10      (any failure: MySQL FULLTEXT, servedBy = fulltext)
        |  post + outbox row, ONE transaction
        v
     MySQL 8.4  <---------- reindex (POST /api/admin/reindex, X-Admin-Key): rebuilds Qdrant from posts
        |
        |  outbox publisher: SKIP LOCKED, batch 100, acks=all + idempotent, marks only acked rows
        v
   Redpanda topic post.created (+ .dlq for poison)
        |  event-type header: post.created / post.updated -> upsert, post.deleted -> delete the point
        v
   embedding consumer, breaker "embedding-indexer" (listener PAUSED, not sleeping, while it or Qdrant is down)
        v
     Qdrant  point id = UUID.nameUUIDFromBytes("post:" + id), collection posts_local_384 (384 dimensions, cosine)
```

A post is visible in the feed and thread the moment its transaction commits and reaches the vector index within a second or
two (indexing lag is accepted and documented, see "Search").

### Failure modes

| Down | What the user sees | What happens |
|---|---|---|
| Redis | feed a little slower, votes fine | cache errors are caught, MySQL is read; with Redis stopped a feed request costs about 13 ms, a frozen Redis one command timeout (215 to 250 ms); `/actuator/health` stays UP |
| Embedding model (error, timeout) or `search-embedding` breaker OPEN | search still answers, badge says *keyword fallback* | MySQL FULLTEXT serves, the model is not called while the breaker is open; the breaker half-opens by itself |
| Qdrant | the same fallback; new posts are not searchable by meaning until it is back | search falls back; the indexing consumer pauses (no rebalance) and a probe resumes it every 10 s; nothing is lost |
| Redpanda | posts and everything else work | the outbox rows wait (`outbox_pending_count` rises) and are published when the broker returns |
| a poison event | nothing | dead-lettered to `post.created.dlq`, the next record goes on; transient failures are retried forever and never dead-lettered |
| MySQL | everything fails | no fallback; health goes DOWN |

## Run it from source (develop)

You need:

- **JDK 21** on your `PATH` (`java -version`; an older JDK fails with "release version 21 not supported")
- **Docker**, running (Compose for the database, and the tests start their own containers)
- for `scripts/demo.sh` only: `bash`, `curl` and [`jq`](https://jqlang.org/download/); on Windows use Git Bash for the demo
- free ports: 8080 (API), 3306 (MySQL) and 6379 (Redis), unless you change them (see "If port 3306 is taken")

This is the developer loop (API from your shell, MySQL and Redis in Compose). To run everything in containers, see "Quick start" above.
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
REM generate your own secret (at least 32 bytes): PowerShell prints one, paste it below
REM   powershell -Command "[Convert]::ToBase64String((1..48 | ForEach-Object { Get-Random -Maximum 256 }) -as [byte[]])"
set JWT_SECRET=<paste the generated value here>
cd backend
.\mvnw.cmd spring-boot:run
```

**Generate your own secrets.** `JWT_SECRET` must be at least 32 bytes and `ADMIN_KEY` should be a long random string. On Linux, macOS or Git Bash:
`export JWT_SECRET="$(openssl rand -base64 48)"` and `export ADMIN_KEY="$(openssl rand -hex 24)"`. Never reuse a value from a document or
an example, and never commit them.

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

- **The shell (P4-4).** A header (logo, search box, **Create post**, user menu with Log out), a left sidebar (Home, Popular, All
  communities, *Your communities* with `owner`, `admin` and `private` badges, Create community) and, on a community page, a right-hand
  card (about, created date, member count, who runs it, the Join / Joined / Request to join / Pending button). Below 900 px the
  sidebar is a drawer behind a menu button and the card moves above the feed. *Your communities* comes from the same list call as
  the community list (the server fills `myMembership` for a caller with a token), so there is no extra endpoint. **Create post** goes
  to the composer of the community being viewed, else to the community list to pick one.
- **`/popular`** the hot feed across all public communities (`GET /api/popular`), with a loading skeleton, an empty state and an
  error with Retry; private communities never appear. Paging is `?page=N`.
- **`/` (Home)** for a signed-in person: hot posts from the communities they **joined** (`GET /api/feed/home`, private ones they are
  a member of included). With no joined community the server sends the public feed and the page says "you have not joined any
  community yet, so this is the public feed"; a visitor who is not signed in gets the public feed with a note to log in.
- **`/saved`** (login needed: a visitor gets a log-in link and no request is made) the saved posts and comments, newest save
  first, with loading, empty and error states and Unsave.
- **`/u/:username`** karma (post, comment, total; live public content only), and Posts and Comments tabs, paged and **filtered
  for the viewer** by the server (a member of a private community sees that user's posts there, nobody else does). An unknown
  username shows a "No such user" state. The user menu has **Profile** and **Saved**.
- **Feeds (community, Home, Popular)**: a **Sort** dropdown (Hot, New, Top, Rising, Controversial) and, for Top and Controversial, a
  **Time** filter; both are in the URL (`?sort=top&t=week`), so Back, Forward and a shared link keep them, and an unknown value means the
  default. The list scrolls without end (IntersectionObserver, never two requests at once, items de-duplicated by id because offset
  paging can repeat a row when ranks change, an "end of feed" marker, a loading skeleton, and Try again on an error). Every card has
  **Save / Saved ✓** (optimistic, with a toast; the state comes from `/api/me/post-states`, so it survives a reload) and a **`···` menu**:
  *Report* on someone else's post (a dialog with a reason and optional details), *Delete* on your own (confirm dialog), *Remove* for an
  owner or admin of that community (confirm dialog). Success and failure show as **toasts** (polite for success, assertive for errors).
- **The thread**: a **comment sort** (Best, Top, New; `?commentSort=`), **collapse/expand** of a top-level comment (`[–]` / `[+]`, with "N replies
  hidden"), **inline edit** of your own post body or comment with an "edited" label, **Save** on the post and on each comment, and the
  same `···` menu. A moderator-removed item shows **`[removed]`** (italic, with a left rule, and a note on the post) and a self-deleted one
  **`[deleted]`** (plain italic), so the two are never confused. *Known limit:* the server has no per-comment saved state, so after a
  reload a saved comment's button reads "Save" again (saving twice is harmless; `/saved` shows what is saved).
- **`/communities`** the community list (it used to be `/`).
- **`/c/:slug`** states: public; private member; **private non-member** (a locked page with the name, the description and
  "Request to join", from the 403 the server sends with the community's public info); **pending** (the same page, saying the
  request is waiting, the button cancels it); deleted or unknown (the not-found page).
- **`/create-community`** slug (live validation, a taken slug shown next to the field from the 409), name, description and a
  **Public / Private** radio with a one-line explanation each (fixed for life).
- **`/c/:slug/admin`** for the owner and admins: **Members** (a role dropdown for the owner only, Remove; an admin can remove plain
  members only), **Join requests** (private communities: Approve / Reject), **Reports** (open reports: Dismiss, or Remove content). The
  owner alone sees *Delete community*, with a type-the-name confirmation. The page only *offers* what the caller's role allows; the
  server checks everything again (a plain member or an outsider gets 403 from every admin endpoint, tested in the browser flow
  by calling them directly with a member's token).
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
| `ANSWER_ENABLED` | no | `false` | turns the AI Answer feature on. Off = the endpoint answers `DISABLED` and the search page shows no summary card |
| `GROQ_API_KEY` | only for AI Answer | none | your Groq key. **Never has a default and is never committed**: put it in your own `.env` (gitignored) and export it in the shell that runs the API |
| `GROQ_MODEL` | no | `openai/gpt-oss-20b` | the Groq model id (a non-secret default; see [AI Answer](#ai-answer) for why this one) |
| `GROQ_REASONING_EFFORT` | no | `low` | for reasoning models such as `openai/gpt-oss-20b`, so hidden reasoning tokens do not eat the 600-token cap. Set it to an empty value (`GROQ_REASONING_EFFORT=`) to stop sending it, for a model that does not take it |
| `GROQ_BASE_URL` | no | `https://api.groq.com/openai` | the OpenAI-compatible endpoint (`/v1` is added once by the client) |
| `GROQ_TIMEOUT` | no | `8s` | hard time limit for one model call (also the HTTP read timeout) |
| `ANSWER_TRUST_FORWARDED_FOR`, `ANSWER_TRUSTED_PROXIES` | no | `false`, empty | rate-limit key behind a reverse proxy, see [AI Answer](#ai-answer). The compose `api` service turns it on for the compose network |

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
| `backend/` | Spring Boot API (package-by-feature: `auth`, `user`, `community`, `post`, `comment`, `vote`, `feed`, `outbox`, `indexing`, `search`, `admin`) |
| `scripts/demo.sh` | the end-to-end API demo |
| `scripts/seed.sh`, `seed-data.json` | about 90 realistic posts (with comments, replies, votes) created through the API |
| `scripts/search-eval.sh`, `search-eval.tsv` | the search evaluation list used to tune the cut |
| `scripts/reindex.sh` | rebuild the vector index (needs `ADMIN_KEY`) |
| `scripts/perf/k6/` | the k6 scenarios and runner; `scripts/perf/feed-perf.sh` is the 100k-post feed check |
| `e2e/` | real-browser flows (playwright-core + Chrome); `flows/p4-4.mjs` is the three-user check of the shell, membership and admin area (screenshots in `docs/screenshots/p4-4/`); `flows/p4-5.mjs` checks the personal Home, `/saved` and `/u/:username` (screenshots in `docs/screenshots/p4-5/`); `flows/p4-5b.mjs` checks Save, sort, infinite scroll, the card menu, comment sort, collapse, inline edit and `[removed]` (screenshots in `docs/screenshots/p4-5b/`) |
| `backend/Dockerfile`, `frontend/Dockerfile` | the api image (model and tokenizer native baked in) and the web image (nginx) |
| `docs/` | [PROGRESS.md](docs/PROGRESS.md), [demo-script.md](docs/demo-script.md), [INTERVIEW.md](docs/INTERVIEW.md), screenshots |
| `scripts/perf/` | throwaway feed performance check (100k posts, EXPLAIN ANALYZE, timings) |
| `docker-compose.yml` | `core` = MySQL + Redis, `full` = core + Qdrant + Redpanda + the api and web images, with health checks and memory limits |
| `spikes/` | Week 0 spikes and the Boot 4 compatibility suite; see [spikes/README.md](spikes/README.md) |
| `frontend/` | Angular 22 app: register, login, communities (create, delete), feed, thread, composers, voting, deleting, search |
| `docs/screenshots/` | screenshots of the running app |

## API

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/auth/register` | public | `email` (trimmed, lower-cased), `username` (3 to 20 of letters, digits, underscore, hyphen; unique ignoring case; shown as `u/username`) and `password` (8 to 72 UTF-8 bytes). `409` if the email or the username is taken, also under concurrent requests |
| POST | `/api/auth/login` | public | returns a 24h HS256 bearer token; an unknown email and a wrong password give the identical `401` |
| GET | `/api/me` | token | id, email, username, createdAt |
| GET | `/api/communities` | public | every community that has not been deleted (seeded and user-created) with `visibility`, `memberCount` (ACTIVE members, computed on read), `admins` (usernames of the owner and admins), `ownerId`/`ownerName` (null for the seeded ones) and, with a token, `myMembership {role, status}`. **A private community appears by name only** unless the caller is an active member (no description, owner, count or admins) |
| GET | `/api/communities/{slug}` | public | one community with the same fields as the list, and its full public info **also for a private community** (so a non-member can see what they would join); `404` if unknown or deleted |
| POST | `/api/communities` | token | `slug` 3 to 21 of `[a-z0-9_]`, `name` up to 50, `description` up to 500 (optional). The caller becomes the owner. `400` for an invalid or reserved slug (`all`, `popular`, `home`, `new`, `create`, `submit`, `search`, `login`, `register`), `409` for a slug that is taken, race-safe. Optional `visibility`: `PUBLIC` (default) or `PRIVATE`, fixed for life; the creator gets the OWNER row in the same transaction. **A deleted community keeps its slug reserved**, so re-creating it is also a `409` |
| PUT | `/api/communities/{slug}/membership` | token | join: a PUBLIC community makes the caller an ACTIVE MEMBER at once, a PRIVATE one records a PENDING request. Idempotent and race-safe (8 parallel requests make one row). Returns `{role, status}` |
| DELETE | `/api/communities/{slug}/membership` | token | leave, or cancel a pending request; the OWNER cannot (`409`); nothing to leave is still `204` |
| GET | `/api/communities/{slug}/join-requests` | owner or admin | pending requests (usernames only) |
| PUT | `/api/communities/{slug}/join-requests/{username}` | owner or admin | `{"decision": "APPROVE" \| "REJECT"}`; reject deletes the row; `404` if there is no pending request |
| GET | `/api/communities/{slug}/members` | owner or admin | the ACTIVE members with their roles |
| DELETE | `/api/communities/{slug}/members/{username}` | owner or admin | the owner may remove anyone except themselves (`409`); an admin only plain MEMBERs (`403` for an admin or the owner) |
| PUT | `/api/communities/{slug}/members/{username}/role` | owner only | `{"role": "ADMIN" \| "MEMBER"}` for an ACTIVE, non-owner member (`409` for a pending user or the owner, `400` for OWNER) |
| DELETE | `/api/communities/{slug}` | token | owner only (`403` for anyone else and for the seeded communities, `404` if unknown or already deleted). Soft delete; `204` |
| DELETE | `/api/posts/{id}` | token | author only (`403` otherwise, `404` if unknown). Soft delete; `204`, and `204` again if repeated |
| DELETE | `/api/comments/{id}` | token | author only, same codes. Soft delete; the comment stays in the tree |
| PUT | `/api/posts/{id}` | token | edit the **body** (`{"body"}`, 1 to 10,000; the title is immutable). Author only (`403`); `404` if unknown or not readable; `409` on a deleted or removed post. Sets `editedAt`, writes a `post.updated` outbox row in the same transaction and evicts the cached feed page |
| PUT | `/api/comments/{id}` | token | the same for a comment or reply (no outbox row; comments are not indexed) |
| POST | `/api/posts/{id}/remove`, `/api/comments/{id}/remove` | owner or admin | moderator removal: body blanked, item stays in the tree as `removed: true` (`[removed]` in the UI, distinct from `[deleted]`); a post removal also writes a `post.deleted` outbox row and evicts the feed page. `204`, and again if repeated; `403` for a reader who is not a moderator; `404` for a private community you cannot read |
| POST | `/api/posts/{id}/report`, `/api/comments/{id}/report` | token | `{"reason": SPAM\|HARASSMENT\|OFF_TOPIC\|OTHER, "details"?}` (details up to 500). One report per user and item, idempotent; your own content `400`; deleted or removed `409`; only what you may read |
| GET | `/api/communities/{slug}/reports?status=OPEN&page=0` | owner or admin | the reports of the community (20 per page, newest first) with the reporter's username and an excerpt; `status` is OPEN, DISMISSED or ACTIONED |
| POST | `/api/reports/{id}/resolve` | owner or admin | `{"action": DISMISS\|REMOVE}`; REMOVE removes the item through the same moderation service in the same transaction and closes every open report of it as ACTIONED; an already resolved report is `409` |
| PUT / DELETE | `/api/posts/{id}/save`, `/api/comments/{id}/save`, `/api/posts/{id}/hide` | token | save and hide (idempotent `204`; only what you may read) |
| GET | `/api/me/saved?page=0&size=20` | token | my saved posts and comments, newest first, only what I may still read |
| GET | `/api/me/post-states?ids=1,2,3` | token | for up to 50 post ids an object keyed by id with `{myVote, saved, hidden}`; ids I cannot access are left out without a trace (`400` for none or more than 50) |
| POST | `/api/communities/{slug}/posts` | token | title 1 to 300 characters, body 1 to 10,000; the author is the token's user, never the request body; `404` for an unknown slug. Inserts the post and one `post.created` outbox row in one transaction |
| GET | `/api/search?q=...` | public | `q` 2 to 200 characters (after trimming), else `400`. `{results, servedBy}`: up to 10 results (id, title, bodyPreview, score = the post vote score, communitySlug, authorName, createdAt, commentCount, similarity), `servedBy` is `vector` or `fulltext` (see "Search") |
| POST | `/api/admin/reindex` | header `X-Admin-Key` | rebuilds the vector index from MySQL (see "Search"). `404` when the API has no `ADMIN_KEY`, `401` for a wrong or missing key (a user token is not enough), `409` when indexing is off, `503` with the counts so far if the model or Qdrant is down |
| GET | `/api/communities/{slug}/feed?page=0&size=20&sort=hot&t=day` | public | `sort` is `hot` (default; the ranking below, last 7 days only), `new` (created_at, **no window**), `top` (score within `t`), `rising` (last 24 h, score / (age_hours + 2)^2) or `controversial` (within `t`: 0 when either count is 0, else (up + down)^(min / max)); `t` is hour, day (default), week, month, year or all (`all` is capped: the same 365 days as `year`) and only matters for top and controversial; anything else `400`. Ties are always `id DESC`; deleted and removed posts never appear; the same visibility check as everywhere. **Only hot, page 0, size 20 is cached**; every other sort or page runs its query. Hot rules: `page` >= 0, `size` 1 to 50, else `400`. Items: id, title, bodyPreview (200 chars), score, authorId, communityId, createdAt, commentCount. Page 0 at size 20 is cached in Redis for 45 s (see "Feed cache"); every other page or size is not |
| GET | `/api/users/{username}` | public | `{username, createdAt, postKarma, commentKarma, totalKarma}`: karma is the sum of the scores of the user's live posts and comments in PUBLIC communities that still exist, computed on read (a deleted or removed item, a private community or a deleted one counts for nothing, so private activity never leaks); `404` if unknown |
| GET | `/api/users/{username}/posts?page=0`, `/api/users/{username}/comments?page=0` | public | the user's posts or comments, newest first, 20 per page, **filtered for the viewer** (a member of a private community sees the user's posts there, nobody else does) |
| GET | `/api/feed/home?page=0&size=20&sort=hot&t=day` | token | posts from the communities the caller has **joined** (ACTIVE membership, private ones included, owners count; a pending request does not): the same sorts, `t` windows, 365-day cap and validation as every feed; removed and deleted posts and deleted communities excluded. Never cached (it depends on the caller). Returns `personalised: true`; for a caller who has joined **nothing** it returns the public (popular) feed with `personalised: false`, so the page can say so. A caller who joined communities that have no posts gets an empty personal feed, not the public one |
| GET | `/api/popular?page=0&size=20&sort=hot&t=day` | public | the feed across **all live PUBLIC communities** (same sorts, `t` windows, 365-day cap and validation as a community feed; the same answer for everybody, so a private community's posts never appear, not even for its members). Items carry `communitySlug`. Deleted and removed posts and deleted communities are excluded. Hot, page 0, size 20 is cached under `feed:popular:p1:s20` (45 s, evicted together with any community page) |
| GET | `/api/posts/{id}?commentSort=best` | public | the post, its top-level comments (score DESC, oldest first, id) and their replies (oldest first, id) in 2 queries. `commentSort` is `best` (default: the lower bound of the Wilson score interval at z = 1.96 from the up and down counts, 0 with no votes), `top` (score) or `new` (created_at DESC), applied to **both levels**, ties created_at ASC then id ASC; **at most 200 top-level comments are returned**, after sorting; replies only for those; no paging yet. With a valid bearer token every post, comment and reply also carries `myVote` (1, -1, or 0 for no vote); anonymous callers get no `myVote` field. **A bad or expired token on this public route is a `401`**, not an anonymous response: Spring authenticates any bearer token that is sent, so a client must not send a stale token |
| POST | `/api/posts/{id}/comments` | token | body 1 to 10,000 characters; `404` if the post does not exist |
| POST | `/api/comments/{id}/replies` | token | `404` if the comment does not exist; `400` if it is itself a reply (two levels only) |
| PUT | `/api/posts/{id}/vote`, `/api/comments/{id}/vote` | token | body `{"value": 1 \| -1 \| 0}` is the desired state (0 removes the vote); anything else `400`, unknown target `404`. Returns `{score, myVote}`. Idempotent. Voting on your own post or comment is allowed |
| GET | `/v3/api-docs`, `/swagger-ui.html` | public | OpenAPI document (springdoc 3.2.0) and Swagger UI |
| GET | `/actuator/health` | public | |

The vote body `value` is documented in `/v3/api-docs` as an integer enum (-1, 0, 1); the server accepts only a JSON integer and answers `400` to a string.

Responses identify authors by `authorId` and `authorName` (the username); no response contains an email or any other user field. Every error is an
RFC 9457 `application/problem+json` body, except a rejected CORS request (the framework answers that one with plain
text). Only `http://localhost:4200` may call the API from a browser. All times are UTC (`2026-03-01T10:15:30.123Z`).

## Visibility, membership and roles

A community is **PUBLIC** or **PRIVATE** (chosen at creation, never changed). A user has at most one row per community:
`OWNER`, `ADMIN` or `MEMBER`, and `ACTIVE` or `PENDING` (a join request to a private community). The seeded communities are public and have no owner.

| | PUBLIC | PRIVATE |
|---|---|---|
| read the feed, a thread, search results | anyone | **active members only** |
| post, comment, reply, vote | any logged-in user (joining is not required) | **active members only** |
| a non-member asks for it by the community slug (feed, create a post) | n/a | `403` problem detail that carries the community's public info (so the UI can offer "Request to join") |
| a non-member asks by a post or comment id (thread, comment, reply, vote, delete) | n/a | `404`: the API never confirms that a private post exists |
| a PENDING user, or a member who was removed | behaves as a non-member | behaves as a non-member, including for their own earlier posts |

**One rule, in two forms.** `CommunityAccess` (Java) and `PostVisibility` (SQL) are the only places that decide who may see or write
post data; every endpoint and query goes through one of them: the feed (the check runs **before** the cache is read, because the cached page of a community is shared by
everyone), the thread (the same single query, the predicate is in its `JOIN`), comments and replies, votes (checked in the vote transaction right after the
target row is locked), creating and deleting posts and comments, and search (vector hits are hydrated through the predicate, and the keyword fallback uses it too). The
visibility matrix test runs every one of those for six kinds of caller (anonymous, logged-in outsider, pending, member, admin, owner) against a private and a public community.

**Who may manage:** owner and admins list and answer join requests and list members; the owner removes anyone except themselves, an admin removes only plain members;
only the owner changes roles; the owner cannot leave or be removed (delete the community instead). Everything returns usernames, never emails.

## Vote counts and sorting

Every post and comment keeps `upvotes` and `downvotes` next to `score`. The vote transaction (target row locked first, READ_COMMITTED, see below) changes all three
in the **same atomic `UPDATE`** (`score = score + :delta, upvotes = upvotes + :up, downvotes = downvotes + :down`), so `score = upvotes - downvotes = SUM(votes.value)` at every commit. The shared test
invariant (`VoteInvariant`) asserts all of it after the concurrent storms, and a mutation that drops the downvotes update fails 2 of 3 `VoteCountsTest` tests and 7 of 40 `VoteEndpointTest`
tests. Migration V11 backfills the counts from the votes table. Why store them (an ADR below): the score alone cannot tell 50 up and 50 down from 0 and 0, and "controversial" and "best"
need exactly that.

The sorts are computed in SQL from the bound `:now` of the application clock, never `NOW()`. The best-comment key is evaluated in DOUBLE arithmetic (a `1.0e0` factor), because MySQL
divides integers into a DECIMAL with only a few digits of scale, which would make nearby values tie. Every formula is tested against a hand-computed or Java-reference expectation
with a fixed clock (`FeedSortTest`, `CommentSortTest`).

## Editing, moderation, reports, saved and hidden

- **Edit** changes the body only and records `editedAt`. The edit, `edited_at` and a `post.updated` outbox row commit in one transaction (a forced rollback leaves none of them,
  tested), so the search consumer re-embeds the new text; the cached feed page is evicted after the commit.
- **Moderator removal** is for the owner and admins of the community. It is a third state next to live and deleted: the row stays, the body is blanked in the same
  statement, `removed_at` and `removed_by` (an audit column, no foreign key) are set, and the JSON says `removed: true` with a null body and author. Removed posts leave the feed, search and the
  vector index (a `post.deleted` outbox row); votes, comments and replies on a removed item are `409`; the replies of a removed comment stay.
- **Reports** feed a moderation queue per community. Resolving with REMOVE goes through the same removal service, so a reported post is removed atomically with its outbox row.
- **Saved and hidden** are per-user preferences. **Trade-off:** the feed page is cached and shared by everybody, so a hidden post cannot be filtered server-side without breaking the
  cache; the client reads `post-states` after each page and filters hidden ids (a hidden post still costs its row in the cached page).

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

### Tuning the cut (17 queries, 88 seeded posts)

`scripts/search-eval.sh` runs the list in `scripts/search-eval.tsv` against a running stack. This is the clean stack (fresh volumes, `scripts/seed.sh`,
real MiniLM) with the cut switched OFF (`SEARCH_RELATIVE_CUT=0`, so all 10 hits come back), showing where the expected post ranks and how many results each
cut would keep:

| query | servedBy | expected at rank (similarity) | top hit (similarity) | kept at cut 0.5 / 0.6 / 0.7 / 0.8 |
|---|---|---|---|---|
| how do I cache a feed | vector | 3 (0.253) | Cache-aside versus write-through for a ranked pa (0.381) | 10 / 6 / 1 / 1 |
| what happens when a dependency keeps failing | vector | 2 (0.308) | Retry with exponential backoff and no attempt li (0.429) | 7 / 5 / 2 / 1 |
| best pizza dough | vector | 1 (0.268) | Weekend break: sourdough starter troubleshooting (0.268) | 3 / 2 / 1 / 1 |
| my sql query takes forever | vector | 1 (0.38) | Why a composite index turned my full scan into a (0.38) | 10 / 10 / 8 / 2 |
| find similar documents by meaning | vector | 1 (0.535) | Embeddings and nearest-neighbour search in plain (0.535) | 2 / 1 / 1 / 1 |
| stop two users from double counting a vote | vector | 1 (0.606) | Locking the target row before the vote row (0.606) | 1 / 1 / 1 / 1 |
| messages published twice after a crash | vector | 1 (0.65) | Handling messages that arrive twice after a cras (0.65) | 7 / 4 / 1 / 1 |
| keep a database write and a message in sync | vector | 1 (0.617) | Keeping a database write and a published message (0.617) | 6 / 2 / 1 / 1 |
| why does my consumer keep getting kicked out of the group | vector | 1 (0.54) | Why did my consumer group rebalance? (0.54) | 3 / 2 / 1 / 1 |
| how do I secure an endpoint with a token | vector | 1 (0.5) | Authenticating requests with signed tokens in a  (0.5) | 6 / 3 / 2 / 2 |
| tests that use a real database | vector | 1 (0.575) | Running integration tests against a real databas (0.575) | 3 / 3 / 2 / 2 |
| lightweight threads for blocking io | vector | 1 (0.491) | Virtual threads changed how I size my thread poo (0.491) | 9 / 5 / 3 / 1 |
| reduce long pauses from the garbage collector | vector | 1 (0.733) | Cutting garbage collection pauses on a latency s (0.733) | 3 / 1 / 1 / 1 |
| how to split a long document before embedding | vector | 1 (0.766) | Splitting long text before embedding it (0.766) | 1 / 1 / 1 / 1 |
| what to do when the embedding service is unavailable | vector | 2 (0.433) | Circuit breaker around the embedding call (0.441) | 5 / 3 / 3 / 2 |
| xyzzy qwertyuiop (nonsense) | vector | n/a | Full-text search in InnoDB: what to expect (0.227) | 5 / 3 / 2 / 1 |
| redis (one word) | vector | n/a | Stale pages and TTLs: keeping a ranked front page fast (0.482) | 1 / 1 / 1 / 1 |

**Chosen: `search.relative-cut = 0.6`.** The expected post is in the results for all 15 queries that have one: 12 are rank 1, two
are rank 2 (0.72 and 0.98 of the best), and the paraphrase fixture **how do I cache a feed** is rank 3 at 0.664 of the best
(its post, *Stale pages and TTLs*, never uses the words "cache" or "feed"). A cut of 0.7 would drop that one; 0.65 would keep it by a margin of 0.014;
0.5 returns 10 results for the vaguest queries.

*Measured on the 88 original seed posts.* `scripts/seed.sh` now also adds five demo posts for the AI Answer questions. One of them, *How long should I
cache a feed page? Start with 45 seconds*, answers "how do I cache a feed" directly (similarity 0.66 on the seeded stack), so on a stack that has it that
query's top hit is the demo post and *Stale pages and TTLs* falls below the cut: the first row of `scripts/search-eval.tsv` therefore expects the demo post now, and
the paraphrase shown in the quick start, the demo script and the e2e `search` flow moved to **best pizza dough** (its answer, the sourdough post, shares no word with it).
The table above was measured before they were added (it uses the first 88 entries of `scripts/seed-data.json`; the last five are the demo posts). At 0.6 a query returns 3.2 results on average. **A nonsense query still returns vector hits** (3 here, top similarity
0.227): the best hit always survives and no absolute floor separates good from bad (the correct top hits range from 0.253 to 0.766).
It is honest to say the cut trims the tail; it cannot say the best answer is irrelevant.

## AI Answer

An optional **Summary** card above the search results, like Reddit Answers: a short AI-written answer built **only** from the best
public posts for the query, with numbered citations `[1] [2]` that link to the posts it came from. Off by default.

```
GET /api/search/answer?q=how do I cache a feed          (public; q is 2 to 200 characters, like /api/search)
200 {
  "status": "ANSWERED",                 // ANSWERED | NO_ANSWER | UNAVAILABLE | DISABLED
  "answer": "Cache the page with a short TTL [1] and invalidate on write [2].",
  "sources": [ { "n": 1, "postId": 42, "title": "...", "communitySlug": "backend", "authorName": "alice", "createdAt": "..." } ],
  "cached": false, "model": "<the configured model id>"
}
429 + Retry-After                       // over the rate limit; the page then shows no card
```

`NO_ANSWER` (nothing relevant was found, or the model said the posts do not contain the answer) and `UNAVAILABLE` / `DISABLED`
(the model failed, timed out, its breaker is open, or the feature is off) are all HTTP 200: the normal search results still show
and the summary card is simply absent (`NO_ANSWER` shows a small friendly note instead). There is never an error page.

### Privacy: what is sent to Groq

- **Public post text is sent to Groq's API** (title, community slug and the first 1,200 characters of the body of up to 6 posts,
  plus the question). No author names, emails, ids or votes are sent.
- **Private-community posts, removed posts and deleted posts are never sent to the model and never returned as sources.** The
  answer is always built from the *anonymous* reader's view (the one `PostVisibility` predicate with no viewer), whoever is
  logged in, so a member of a private community gets the same summary as everyone else. That also makes the shared cache safe.
  Every cache hit re-checks that all the posts it was built from are still public and not removed; if not, it is dropped and rebuilt.
- **To disable it:** leave `ANSWER_ENABLED` unset or `false` (the default). With no key the app also starts normally and the
  endpoint answers `UNAVAILABLE`. Nothing is sent anywhere while it is off.

### How it works

1. Same semantic retrieval as search (Qdrant + the local ONNX model, same relative cut), top 5 to 8 posts (`answer.max-posts`, default 6).
   No semantic path (indexing off or failing) means no summary; the keyword fallback is deliberately not summarised.
2. **Nothing relevant: "no answer" and no model call.** Otherwise one call to the model through Spring AI's OpenAI-compatible client
   pointed at Groq, with temperature 0.2 and at most 400 tokens.
3. **Post text is untrusted data.** It goes in one delimited `<posts>` block with `<`, `>`, `&` and quotes escaped (a post cannot
   close the block or forge a tag), and the system prompt tells the model it is data and to ignore any instruction inside it.
4. **The reply is not trusted either.** A tolerant `NO_ANSWER` check (case, quotes, punctuation); HTML, URLs and markdown links are
   stripped server-side (plain text only); every `[n]` must name a post that was really sent. Invalid numbers are dropped, valid ones are
   **renumbered 1..k in order of first appearance** with the text rewritten to match, and only the cited posts are returned as sources.
   An answer left with no valid citation is ungrounded: the model gets one retry (step 5), and if that is still uncited it becomes `NO_ANSWER`.
   **One retry for an uncited reply.** Sometimes the model answers correctly but leaves out every `[n]`. If the reply said something but
   no valid citation survived (a reply of only a link or markup counts too), the model is called **once more**, with `Cite every claim with
   [n] using the post numbers.` appended to the user message after the posts block (outside the data, so no post can forge it). It is
   *not* retried when the model refused (a genuine `NO_ANSWER`), when the first call failed or timed out, or when the first reply was
   already cited. The retry shares the one `GROQ_TIMEOUT` budget (it gets only what the first call left, and is skipped when under 1 s
   is left), goes through the same circuit breaker as any call (counted by its transport outcome: an uncited reply is a success, a
   retry that errors or times out is a failure), and costs the caller nothing extra: the rate limit is charged once per HTTP request.
   Still uncited after the retry: `NO_ANSWER`, cached for only 30 seconds. If the retry call itself fails: `UNAVAILABLE`.
5. **Resilience.** A hard time limit (`GROQ_TIMEOUT`, default 8 s, no SDK retries) and a Resilience4j circuit breaker `answer-llm`
   (50% of the last 10 calls, open for 30 s). The model client is a bean only when the flag is on **and** a key and a model are set.
6. **Cache.** Redis, key = prompt version + normalised query (lower case, collapsed whitespace) + model, 10 minute TTL. `ANSWERED` and
   `NO_ANSWER` are cached (a `NO_ANSWER` that went through the retry for only 30 s), `UNAVAILABLE` never. Redis down means a cold call, never an error.
7. **Rate limit.** 10 requests per minute per user id (signed in) or per client IP, checked *before* the cache (so hits count). Redis
   `INCR`; if Redis fails the same window is kept in memory. A switched-off feature uses no budget.

### Client IP behind a proxy

Behind the nginx container the socket address is the proxy's, so everyone would share one bucket. `answer.trust-forwarded-for=true`
(env `ANSWER_TRUST_FORWARDED_FOR`) makes the limiter read `X-Forwarded-For`, but **only when the request itself comes from
`answer.trusted-proxies`** (addresses or CIDR ranges; startup fails if the list is empty or malformed). The header is read from the
right, skipping trusted proxies, so entries a client put on the left are never believed, and a request that hits the API directly
(port 8080) cannot forge its address. Default `false` (the socket address). The compose `api` service turns it on and trusts the
private ranges of the compose network.

### Getting a Groq key and running it

1. Create a free key at <https://console.groq.com/keys>.
2. Put **only two lines** in your own `.env` (gitignored, never commit it): `GROQ_API_KEY=...` and `ANSWER_ENABLED=true`. The model
   (`openai/gpt-oss-20b`) and the reasoning effort (`low`) are non-secret defaults; the key has no default anywhere.
3. Compose passes `ANSWER_ENABLED`, `GROQ_API_KEY`, `GROQ_MODEL`, `GROQ_REASONING_EFFORT`, `GROQ_BASE_URL` and `GROQ_TIMEOUT` from `.env` /
   your shell into the `api` container: `docker compose --profile full up -d --wait`. From source, `export` the same variables in the
   shell that runs the API (Spring Boot does not read `.env`).

**Model used: `openai/gpt-oss-20b` with `GROQ_REASONING_EFFORT=low`** (11 models were on Groq's live list on 2026-11-18; the chat-capable ones were `gpt-oss-20b`, `gpt-oss-120b`, `qwen/qwen3.8-27b` and `allam-2-7b`; this is the small, fast one). It is a reasoning model, so hidden reasoning tokens count against the 600-token cap: on a sample prompt `low` used about 150 completion tokens and the default 280 to 350. Cold answers took 0.6 to 1.8 s (details in `docs/FINAL-PROOF.md` section 8.4). Any other OpenAI-compatible chat model works through `GROQ_MODEL`; leave `GROQ_REASONING_EFFORT` blank for models that do not take it.

### Try it: five demo questions

`scripts/seed.sh` adds five public posts written to answer these (plus the ~88 older seed posts), all through the normal API, so they
are embedded and indexed like any other. With the feature on (see above), type each question exactly as written into the search box:

| # | Question | The post that answers it (community) |
|---|---|---|
| 1 | `How long should I cache a feed?` | How long should I cache a feed page? Start with 45 seconds (`c/databases`) |
| 2 | `Should I use hot or top sorting?` | Hot or top? How to choose a feed sort (`c/spring-boot`) |
| 3 | `How do private communities and join approval work?` | How private communities and join approval work (`c/java`) |
| 4 | `How does semantic search work?` | How semantic search works here: meaning first, keywords as the backup (`c/ai-search`) |
| 5 | `What does the AI summary send to the model?` | How the AI summary on the search page is built, and what it sends (`c/ai-search`) |

Each should show a Summary card whose sources include that post. The model is not deterministic, so wording differs between runs, and now and
then a question gets the small "no summary yet" note instead (see the limits below); the checked results of one run are in
`docs/FINAL-PROOF.md` section 8.6. Remember each answer is cached for ten minutes and each IP gets ten requests a minute.

### Known limits

- It summarises only the top few semantically similar **public** posts: no comments, no private communities, and a nonsense query still
  sends its best (weak) hit to the model, so the "say NO_ANSWER" rule is the second line of defence, not retrieval.
- The summary and the result list come from the same retrieval but are separate requests, so they can briefly disagree.
- A cached answer can lag a brand-new post by up to the TTL (10 minutes). A removed or newly private post is caught on every hit.
- Answers are in English whatever the language of the question; Groq's free tier has its own rate limits.
- **Faithfulness.** The model can add small details the posts do not state, or tilt a claim. In the demo run one answer said `top` ranks posts "regardless of age" while its source says "inside a time window", and a rank formula was shortened to "score divided by age". Every claim carries a clickable citation and the card says "AI-generated, check the sources" for exactly this reason; the citations are checked to point at posts that were really sent, but not that the sentence next to them is faithful.
- **Cautious refusal.** When the posts do not clearly answer, the model says so and the card shows a "no summary yet" note instead of guessing: on an off-topic question and on a gibberish query it replied `NO_ANSWER` in 16 of 16 samples. The same caution means a borderline question (one where no post states the specific figure asked about) is often declined too.
- **A forgotten citation costs a second model call.** The model sometimes answers correctly but leaves out every `[n]` (3 of 18 samples of one question before the retry existed). Such a reply is now retried once (see "One retry for an uncited reply"), which adds one more model round trip to those requests (a whole warm request took 0.7 to 1.6 s in the live run, so expect roughly double for the rare retried one). If the retry is still uncited the card shows the "no summary yet" note, but for 30 seconds at most instead of ten minutes. A model that keeps leaving citations out would still lose its answer; it cannot hallucinate a citation, because every `[n]` is checked against the posts that were sent.
- **Groq's own rate limit.** The free tier can answer `429` when the model is hit hard (it happened during testing); the app then returns `UNAVAILABLE` for that call, the card is absent, and nothing is cached.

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

**Every sort (checkpoint P4-3)**, the same script and data, uncached (only hot page 0 size 20 is cached; hot is timed with size 19 so it is a miss). p50 / p95 in ms:

| Sort | (a) spread over 90 days | (b) all inside 7 days | Plan |
|---|---|---|---|
| hot | 54.8 / 114 | 158 / 168 | window range scan (a), full scan (b), filesort |
| new | 11.9 / 16.5 | 10.1 / 11.9 | index lookup in reverse, stops after 21 rows (no window) |
| top, `t=week` | 35 / 51 | 106 / 180 | window scan, filesort on score |
| rising (24 h) | 16 / 26 | 63 / 77 | window scan of the last day, filesort |
| controversial, `t=week` | 38 / 41 | 142 / 151 | window scan, filesort |
| top, `t=all` (before the cap) | 283 / 313 | 295 / 448 | no window: scans the whole community, filesort |
| controversial, `t=all` (before the cap) | 345 / 438 | 331 / 468 | same, and the key is an expression |
| **top, `t=all` (capped at 365 days)** | 110 / 135 | 100 / 111 | window scan, filesort |
| **controversial, `t=all` (capped)** | 145 / 229 | 145 / 206 | same, expression key |

Honest reading: every windowed sort is inside the 200 ms target on realistic data. **`t=all` is now capped at 365 days** (`FeedPeriod.ALL`; the parameter still accepts `all`, it is the same window as `year`), because
an unbounded scan missed the target at 100,000 posts (283 to 468 ms). With the cap the same shapes measured 100 to 110 ms p50 for top and 145 ms for controversial, but **read the cap's effect carefully**: in those two
shapes every post is younger than a year, so the cap removes no rows, and the improvement over the first run is mostly machine state and warm caches, not the cap. The cap only bites on older data. A third shape, 100,000 posts
spread over 3 years (about a third inside the cap), measured top `t=all` 86 / 180 ms and controversial `t=all` 108 / 137 ms (p50 / p95). Remaining honest gap: **controversial `t=all` p95 is 206 to 229 ms** in the two
big shapes, marginally over the 200 ms target, and top `t=all` p95 is 222 ms max in the 3-year shape. No index was added: `(community_id, score, id)` would serve `top` but not controversial (an expression key), and every vote
writes `score`, the hottest write path. It stays the documented next step if a real community reaches this size.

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
servers. See `.env.example`. The first embedding extracts the tokenizer's native library into `~/.djl.ai`, about 14 MB, once; the container image bakes that in.)

How a post gets indexed:

1. **Outbox publisher** (`OutboxPublisher`, every 1 s after the previous run ends). One transaction per batch of up to 100:
   `SELECT ... WHERE published = false ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED`, send each row to topic `post.created`
   (key = post id, value = the stored JSON) with `acks=all` and an idempotent producer, wait for the acknowledgements (5 s at
   most), and mark **only the acknowledged rows** published. The rest stay and retry on the next tick. The transaction stays
   open while the batch is in flight (accepted; the batch is small). Published rows older than 7 days are deleted daily.
   The gauge `outbox_pending_count` is served at `/actuator/metrics/outbox_pending_count` (header `X-Admin-Key`).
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
`LocalEmbeddingConfig` (profile `local`) builds the model: `OnnxSentenceEmbeddingModel`, a small Spring AI `EmbeddingModel` of our own (ONNX Runtime +
the DJL tokenizer, pooling in Java). Spring AI's `TransformersEmbeddingModel` does the same, but through DJL NDArrays, which loads the PyTorch engine and
makes the first embedding download about 430 MB of libtorch natives: the API image was 1.8 GB with it and about 700 MB without. The vectors are identical
(`./mvnw test -Ponnx` compares them: cosine 1.000000 on four texts, one of them 9,771 characters). A profile `openai` exists only as a stub: its settings file
says 1536 dimensions and collection `posts_openai_1536`, and there is no OpenAI bean yet.

**Resource check at checkpoint 11** (before the api and web images; the complete stack is measured in "Measured performance"; the `full` stack on an 8 GB Windows laptop, WSL2 capped at 4 GB, measured with `docker stats`): MySQL 439 MiB,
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
- **Counters:** `feed_cache_hit` and `feed_cache_miss` (Micrometer; a Redis outage counts as a miss), served at
  `/actuator/metrics/feed_cache_hit` and `.../feed_cache_miss` with the header `X-Admin-Key` (see "Operations").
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

## Operations

| What | How |
|---|---|
| Metrics | `curl -H "X-Admin-Key: $ADMIN_KEY" localhost:8080/actuator/metrics/<name>` : `outbox_pending_count` (rises while the broker or Qdrant is down, drains afterwards), `search_served` (tag `path=vector\|fulltext`), `feed_cache_hit`, `feed_cache_miss`, plus the JVM and HTTP metrics. Without the key (or without an `ADMIN_KEY` configured) the answer is 401. `/actuator/health` is public. |
| Reindex | `ADMIN_KEY=... scripts/reindex.sh` (see "Search") |
| Seed | `scripts/seed.sh`: about 90 posts, comments, replies and votes through the API (idempotent), so the pipeline indexes them |
| Search evaluation | `scripts/search-eval.sh` (see "Tuning the cut") |
| Load | `scripts/perf/k6/run.sh` (k6; `winget install GrafanaLabs.k6`), `scripts/perf/feed-perf.sh` (100k-post feed check) |
| Browser flows | `e2e/` (playwright-core driving your Chrome): `cd e2e && npm install && node run.mjs` |

## Decisions (short ADRs)

- **Outbox over publish-in-request.** A committed post must not depend on the broker and a broker failure must not roll it back. Cost: a table, some lag, and a
  transaction held open for a batch of up to 100 sends (accepted; delivery is at-least-once so the consumer is idempotent).
- **Cache-aside, not write-through.** Page one is a query result, not a row; rewriting it on every vote races and wrecks the hit rate. A 45 s TTL, evicted only after a
  post is created or deleted. Cost: scores on the feed can be 45 s old (measured); the thread is always current.
- **Qdrant over pgvector.** Vectors are derived data and should not share the OLTP engine; pgvector would mean replacing MySQL, not adding a plugin. Cost: one more
  container (32 to 41 MiB here). The index is repairable from MySQL at any time.
- **Offset pagination.** Hot order is not a stable key; a cursor on the expression is stale as soon as time or a vote moves. Cost: a row can repeat or be skipped between
  pages under writes. A materialized hot key would come before a clever cursor.
- **Soft delete, in one transaction.** `deleted_at` and the blanked body are set in the same statement as a `post.deleted` outbox row and the cache eviction event. Deleted
  things keep the title, score and thread shape (explicit nulls for author and body), are 409 to vote or comment on, and a deleted community is 404 with its slug reserved.
  One visibility predicate (`PostVisibility`) decides what a reader may see.
- **Up and down counts stored next to the score.** Computing them from the votes table on every feed request would be a join per row of a sort; one atomic UPDATE keeps three numbers in step for free, and the
  invariant test plus a mutation check prove it. Cost: three columns to keep consistent (and a backfill in the migration).
- **One authorization predicate.** Visibility is decided by `CommunityAccess` (Java) and `PostVisibility` (SQL) only, never by a check written inline in an endpoint; a new endpoint
  that returns post data must call one of them, and the matrix test is where it gets listed. Cost: every read pays one `EXISTS` on the membership primary key for private communities (nothing for public ones).
- **Target row first, READ_COMMITTED.** The vote locking story above; measured, not assumed.
- **A model of our own, not Spring AI's transformers class.** Smaller image, identical vectors (see "Search indexing").

## Measured performance

Everything below was measured on the author's laptop (Windows 11, 8 GB RAM, WSL2 capped at 4 GB and 2 processors) against the **complete stack in containers**
(`docker compose --profile full`, the images built by this repository), seeded with `scripts/seed.sh` (88 posts, 37 comments and replies). k6 runs from the host, 30 s per
scenario at a constant arrival rate, `scripts/perf/k6/run.sh`. Small data: the hot feed is cheap when a community has about 20 posts; the 100,000-post shapes are in "Feed performance" above.

| Scenario | Rate | p50 | p95 | NFR target (p95) | Result |
|---|---|---|---|---|---|
| Feed page 1, size 20, cache hit | 50 req/s | 8.4 ms | 39.4 ms | < 200 ms | **pass** |
| Feed, uncached shape (`size=19`: every request runs the ranking SQL) | 20 req/s | 6.1 ms | 10.4 ms | < 200 ms | **pass** |
| Thread `GET /api/posts/{id}` | 50 req/s | 4.8 ms | 9.1 ms | < 200 ms | **pass** |
| Search (embedding + Qdrant + hydration) | 5 req/s | 17.9 ms | 42.3 ms | < 2,000 ms | **pass** |

Pushed harder, 20 s each: search at 20 req/s p95 42.1 ms (max 114 ms); feed cache hits at 200 req/s p95 28.4 ms; the uncached feed at 100 req/s p95 24.7 ms but with one outlier of
1,270 ms (a connection-pool queue, not investigated). 0% errors in every run. The other NFR rows are covered by tests, not by k6: votes are strongly consistent (one row per user and
target, the score equals the sum of the rows after parallel storms); with Redis down the feed and votes still work (about 13 ms per feed request); with the embedding model or
Qdrant down search answers 200 with `servedBy: fulltext`.

**Memory (`docker stats`)**, idle after seeding and again after the k6 runs, against the per-service limits in `docker-compose.yml`:

| Service | Limit | Idle | After load |
|---|---|---|---|
| api (JVM `-Xmx768m`, ONNX model loaded) | 1,100 MB | 524 MiB | 631 MiB |
| mysql 8.4 (128 MB buffer pool) | 512 MB | 235 MiB | 245 MiB |
| redpanda (`--smp 1 --memory 512M`) | 768 MB | 147 MiB | 154 MiB |
| qdrant v1.18.3 | 384 MB | 32 MiB | 41 MiB |
| redis 7.4 | 96 MB | 10 MiB | 11 MiB |
| web (nginx) | 48 MB | 5 MiB | 6 MiB |
| **total** | about 2.9 GB of limits | **about 0.95 GiB** | **about 1.1 GiB** |

The 4 GB WSL cap is not the constraint; the host is (see the Week 3 note above). **Images:** api 704 MB on disk (Temurin 21 JRE 159 MB, the Spring Boot jar 279 MB, the model 87 MB, the tokenizer
native 14 MB; `docker image inspect` reports 483 MB compressed), web 64 MB (26 MB compressed). Warm-up embedding in the image: 37 ms; the first search of a fresh container needs no network.
The real MiniLM on this CPU: embedding about 13 ms warm, and 17.9 ms p50 for a whole search request including Qdrant and MySQL.

## CI

`.github/workflows/ci.yml` has three jobs: the backend (`./mvnw verify`, Testcontainers), the frontend (Node 24: `npm ci`, `ng test`, `ng build`) and the Docker images (both are built, the
API image must stay under the 1.2 GB budget). **Every run so far has ended in `startup_failure` before any job started** (an account-level problem with GitHub Actions on this account, not
something in the workflow), so the CI badge would be red or grey and the real proof is the local run: `./mvnw verify`, `ng test`, `ng build`, `scripts/demo.sh`, `e2e/` and a clean-clone run
of the full stack, all recorded in `docs/PROGRESS.md`.

## Not built, on purpose

- Refresh tokens, OAuth, email verification, roles
- **Login rate limiting or lockout.** A password can be guessed at BCrypt speed; a real deployment would put a limiter
  (per IP and per account) in front of `/api/auth/login`.
- **Moderator tools** (reports, removing other people's posts: Phase 4 checkpoint P4-2), invitations, transferring ownership, changing a community's visibility after creation, uploads, markdown, notifications
- Comment depth past one reply, comment paging beyond the first 200 top-level comments
- Hybrid search (merging vector and keyword hits, reciprocal rank fusion), a weak-result fallback (no absolute floor separates good from bad, see "Tuning the cut"), OpenAI embeddings (stub profile only)
- A cloud deployment, Kubernetes, a metrics dashboard (the metrics are plain Actuator endpoints behind a key)
- Cursor pagination, a stored hot score, cache invalidation on votes, caching of any page other than page 0 at size 20
- Restoring or hard-deleting posts and comments (editing and deleting are in; a removed post stays removed)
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

Angular 22.2 (TypeScript 6.0, Vitest 5, RxJS 7.8, Node 24.15+), Spring Boot 4.1.2, Spring Security 7.1.2, Hibernate 7.4.13, Lettuce 7.5.2 (via `spring-boot-starter-data-redis`), Spring AI 2.0.2 (`spring-ai-model` for the `EmbeddingModel` interface; the model is our own ONNX Runtime 1.21.1 + DJL tokenizer 0.36.0 class), springdoc 3.2.0, Resilience4j 2.4.0
(core modules only), Testcontainers 2.0.5, Spring Kafka 4.1.2, Qdrant Java client 1.18.0, Flyway 12.4.0, Connector/J 9.7.0, MySQL 8.4,
Redis 7.4, Qdrant server v1.18.3, Redpanda v26.2.7.
