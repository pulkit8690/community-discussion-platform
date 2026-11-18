# Final proof (P4-6)

Evidence for the claims in the README: what was run, the command, the result, and where the screenshots are. Everything below was run on
2026-11-18 on the author's laptop (Windows 11, 8 GB RAM, Docker Desktop with WSL2 capped at 4 GB), against **the real containers**
built from scratch, not `ng serve` or `spring-boot:run`, unless a line says otherwise. Nothing was weakened to make it pass.

Code under test: the commit that contains this file's parent (the last code change is `de709e3` plus the flow and doc commits after it; no
application code changed after the test runs in section 4).

## 1. Images from scratch, the full stack, cold start, idle memory

```bash
docker compose --profile full down -v ; docker rmi community-discussion/api:local community-discussion/web:local ; docker builder prune -af
export DB_PORT=3307 JWT_SECRET="$(openssl rand -base64 48)" ADMIN_KEY="$(openssl rand -hex 16)"
time docker compose --profile full build --no-cache      # real 5m51s
time docker compose --profile full up -d --wait          # real 1m19.8s to every service healthy
bash scripts/seed.sh                                     # 88 posts + 37 comments through the API in 1m47s; Qdrant then holds 88 points
```

| Thing | Measured |
|---|---|
| Cold build of both images, no cache (Maven dependencies, Angular build, 90 MB model download with SHA-256 check, DJL warm-up) | **5 min 51 s** |
| `up --wait` to MySQL, Redis, Redpanda, Qdrant v1.18.3, API and web all healthy | **79.8 s** (80 s by wall clock) |
| API image | **483 MB** by `docker image inspect --format '{{.Size}}'` (the figure the CI size budget of 1.2 GB uses); `docker images` shows 1.22 GB on this Docker Desktop (containerd image store, which reports unpacked layers); `docker save` gzipped is 481 MB |
| Web (nginx) image | 93.3 MB |
| Baked into the API image | `model.onnx` plus tokenizer under `/opt/models/all-MiniLM-L6-v2` (91 MB layer), the fat jar (292 MB layer), `~/.djl.ai` is only **14 MB** (the own ONNX embedder needs the tokenizer natives, not the 250 MB PyTorch ones the first spike found) |
| Pulled images | redpanda v26.2.7 498 MB, mysql 8.4 1.12 GB, qdrant v1.18.3 270 MB, redis 7.4 170 MB |

Container memory at idle (about 30 s after healthy, `docker stats --no-stream`):

| Container | Memory | Compose limit |
|---|---|---|
| api (`-Xmx768m`, ONNX in the JVM) | 663 MiB | 1.07 GiB |
| mysql | 228 MiB | 512 MiB |
| redpanda | 140 MiB | 768 MiB |
| qdrant | 23 MiB | 384 MiB |
| redis | 12 MiB | 96 MiB |
| web | 5 MiB | 48 MiB |
| **total** | **about 1.07 GiB** | 2.9 GiB of limits |

**What would not fit a small free-tier host:**
- **Memory.** Six containers idle at about 1.07 GiB and the limits add to 2.9 GiB. A 512 MB to 1 GB free instance cannot run it; 2 GB is tight with MySQL and Redpanda; 4 GB is comfortable. The API alone is 663 MiB because the embedding model lives in its JVM.
- **Redpanda and Qdrant** are the two services a managed free tier does not offer, so they would have to be self-hosted on the same box.
- **The build** needs a few GB of RAM and 6 minutes (Maven plus the Angular build); on a small host build elsewhere and push the two images (483 MB and 93 MB).
- **Disk:** about 3.3 GB of images (MySQL 1.1 GB is the largest).
- What does fit: the `core` profile (MySQL and Redis only, about 250 MB) with search turned off still runs the whole product except semantic search.

## 2. `demo.sh` and every Playwright flow, against the containers

```bash
bash scripts/demo.sh                                                     # API on :8080
cd e2e && BASE=http://localhost:8081 API=http://localhost:8080 SHOTS=... FLOWS=<flow> QDRANT_CONTAINER=community-discussion-qdrant-1 node run.mjs
```

| Run | Result | What it proves |
|---|---|---|
| `scripts/demo.sh` | **PASSED**, steps 0 to 16 | register, login, post, comment, reply, depth rule, vote idempotency, feed, thread, soft delete, private community and join request, edit, report, moderator removal, save, post-states |
| flow `deletes` | **PASSED** | usernames, create community, post, comment, soft deletes, `[deleted]`, type-the-name community delete, not-found pages |
| flow `search` | **PASSED** (first real end-to-end run of Qdrant and the ONNX model behind the API in the browser) | the header search finds a paraphrase with none of the words, the badge says *semantic*; with Qdrant paused it says *keyword fallback* and still returns results; unpaused it is semantic again |
| flow `p4-4` | **PASSED** | three users: public join, private request, locked page, approve, remove, ten admin and membership calls with an outsider's token all answer 403, delete a community, the narrow-screen drawer |
| flow `p4-5` | **PASSED** | personal Home with public fallback, `/saved` states, `/u/:username`, karma, viewer-filtered lists, no such user |
| flow `p4-5b` | **PASSED** | Save with toast and state after reload, sort and time filter in the URL, infinite scroll (47 of 47, no duplicates), card menu Report/Remove/Delete, comment sort, collapse, inline edit, `[removed]` vs `[deleted]` |

All five flows and the demo passed on the first run against the containers (266 `[ok]` checks in that run). Screenshots, taken in those runs, are in
[`docs/screenshots/`](screenshots/) (older flows and search), [`p4-4/`](screenshots/p4-4/), [`p4-5/`](screenshots/p4-5/) and [`p4-5b/`](screenshots/p4-5b/).

## 3. The Week 0 spike findings, re-checked in the real stack

| Spike claim | Re-measured on the containers |
|---|---|
| Embed latency, cold vs warm | Spike (in-JVM, raw embed): cold 1.2 s with the native cache, p50 6.5 ms and p95 8.5 ms warm. **Real stack, end to end** (`GET /api/search`: HTTP, embed, Qdrant top 30, hydrate from MySQL, relative cut): the **first search after an API restart took 553 ms**, then **30 distinct queries: p50 38 ms, p95 119 ms, max 165 ms**. These include everything, so they are not comparable to the raw embed figure; the point is that the baked model needs no download (the 26 s first embed of the spike is gone) |
| Qdrant upsert idempotency | `POST /api/admin/reindex` run **twice**: both answered 200, the collection held **88 points** before, after the first and after the second run (deterministic point ids); the consumer's at-least-once redelivery relies on the same property |
| Relative score cut on the real seed | **88 seeded posts, 15 labelled queries** (`scripts/search-eval.tsv`, run with `scripts/search-eval.sh`): the expected post is at **rank 1 for 12, rank 2 for 2, rank 3 for 1**, all returned `servedBy: vector`. Chosen **`search.relative-cut = 0.6`, K = 10**. With the cut off (`SEARCH_RELATIVE_CUT=0`) the results kept at cut 0.5 / 0.6 / 0.7 / 0.8 were, for example, `how do I cache a feed` 10 / 6 / 1 / 1 and `my sql query takes forever` 10 / 10 / 8 / 2. 0.7 would drop the expected post of the hardest query (it scores 0.253 against a top hit of 0.381, a ratio of 0.66), 0.5 keeps too much tail; 0.6 kept every expected post |
| Gibberish | `xyzzy qwertyuiop` still returns 3 vector hits at 0.6 and `redis` returns 1: **the top hit always survives the cut**, as the README says; no weak-result fallback was added because no absolute floor separates right from wrong with this model |

## 4. Last test runs

```bash
cd backend && ./mvnw verify          # Testcontainers: MySQL 8.4 (+05:30 server), Redis, Redpanda, Qdrant
cd frontend && npx ng test --no-watch && npx ng build
```

| Suite | Result |
|---|---|
| `./mvnw verify` | 392 tests, 0 failures, 0 errors, 0 skipped |
| `ng test` | 126 tests in 19 files, all passed |
| `ng build` | clean, initial bundle 317 kB raw / 87 kB transfer |

## 5. Benchmarks (containerised stack, 30 s per scenario, one machine, single user)

`scripts/perf/k6/run.sh` (k6), then `scripts/perf/feed-perf.sh` for the 100,000-post feed check (earlier checkpoints, MySQL plans in the README):

| Scenario | Rate | p50 | p95 | Target p95 | Result |
|---|---|---|---|---|---|
| feed, cache hit | 45/s | 7.4 ms | **205.5 ms** | < 200 ms | **FAIL on the first run**, see below |
| feed, cache hit (re-run, warm) | 45/s | 5.1 ms / 4.7 ms | 13.5 ms / 10.5 ms | < 200 ms | PASS (two runs) |
| feed, cache miss | 20/s | 7 ms | 15 ms | < 200 ms | PASS |
| thread | 50/s | 4.9 ms | 13.7 ms | < 200 ms | PASS |
| search | 5/s | 19 ms | 86.2 ms | < 2000 ms | PASS |

**About the one failure:** the first k6 pass started a minute after the API had been restarted (I had restarted it to test the relative cut), so the
first scenario ran against a cold JVM and its p95 was 205.5 ms. I did not hide it: I re-ran `feed_hit` twice on the warm API and it measured p95 13.5 ms and 10.5 ms.
The honest reading is "passes warm, can miss the target in the first seconds after a restart". The 100,000-post feed numbers per sort are in the README
("Feed performance"); `t=all` is capped at 365 days and `controversial` with `t=all` is still the slowest (p95 137 to 229 ms).

## 6. CI

GitHub Actions **has never run**: every push ends `startup_failure` after 0 seconds. A three-line `echo hello` workflow on a throwaway branch ended the same
way (the branch was deleted), so it is not `.github/workflows/ci.yml`. The cause is on the account or repository side (billing, spending limit or Actions
settings of a private repository on a user account). **Blocked on account billing or settings; not worked around.** The proof of the suite is the local runs above.
If the account is fixed, re-run the workflow and add the result here.

**Re-checked after the owner reported it fixed (2026-11-18, about 08:00 UTC):** `ci.yml` was given a `workflow_dispatch` trigger and run again, by a push
([run 44263219457](https://github.com/pulkit8690/community-discussion-platform/actions/runs/44263219457)) and by a manual dispatch
([run 44263295549](https://github.com/pulkit8690/community-discussion-platform/actions/runs/44263295549)). Both still ended `startup_failure` in 0 to 2 seconds, and the
repository was still private. So no green run exists yet, the README has no CI badge and `v1.1` is **not tagged**; a tag that implies a green CI would be false.

## 7. What was not run

- The `ci.yml` workflow itself (blocked, section 6).
- A deployment to a real free-tier host (sizing above is from measurements, not a deploy).
- A load test beyond the 30 s k6 scenarios (a 60 s, 200 rps push is in PROGRESS from v1.0).

**Re-checked again once the repository was public (2026-11-18, 08:02 UTC):** with the repository public, a manual dispatch
([run 44263594380](https://github.com/pulkit8690/community-discussion-platform/actions/runs/44263594380)) now **creates its jobs** (it was `startup_failure` before), but all three end
`failure` after 2 seconds with no runner and no steps. The check-run annotation gives the exact cause:
**"The job was not started because your account is locked due to a billing issue."** Making the repository public does not lift an account billing lock, so this is
still blocked on the account's billing, not on the workflow. When the billing page is clear, run `gh workflow run ci.yml`, then add the badge, the green run link and the `v1.1` tag.
