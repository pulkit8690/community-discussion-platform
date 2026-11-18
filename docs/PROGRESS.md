# Progress log (autonomous run)

Read this first when starting or resuming. Updated and pushed after every checkpoint.

**Run scope: FULL** (CP12, CP13 and v1.0, then Phase 4 P4-1 to P4-6 and v1.1). Phase 4 plan: [PHASE4_PLAN.md](PHASE4_PLAN.md).

## Checklist

| # | Checkpoint | Status | Commit | Tests | Notes |
|---|---|---|---|---|---|
| 10a | backend: soft delete, usernames, community create/delete | done | d3263e6 | verify 280 | |
| 10b | frontend for 10a | done | 67dcb24 | verify 281, ng test 69 | |
| S0 | live comments under a deleted post: 409 on vote, hide vote buttons | done | (see git log) | SoftDeleteTest 11, ng test 69; full verify runs with CP12 | server rule was missing: added (VoteService), test, UI hides buttons |
| 12 | search backend (vector + fulltext fallback, reindex) | done | 61d6d33 | verify 309 (28 new); onnx tests 2 (manual) | |
| 13 | search UI, seed, images, metrics, k6, CI, README, v1.0 | **done, tag v1.0** | 332a8ce | verify 311, ng test 74, e2e 2 flows | see decisions |
| P4-1 | communities: visibility, membership, roles, one authorization predicate (backend) | done | 5868308 | verify 333 (22 new: VisibilityMatrixTest 5, MembershipTest 13, vector private-search 1, schema/security updates) | |
| P4-2 | edit, save/hide, report, moderator removal (backend) | done | a33bb0f | verify 349 (16 new: EditTest 4, ModerationTest 5, ReportTest 3, LibraryTest 3, schema 1) | |
| P4-3 | vote counts, sorting, karma, profile (backend) | done | 25ebd2c | verify 377 (20 new: FeedSortTest 9, CommentSortTest 5, VoteCountsTest 3, ProfileTest 3); mutation check on the downvotes update caught | `t=all` for top/controversial misses 200 ms at 100k posts (283-468 ms); no index added, logged in README |
| P4-4 | frontend A: layout and communities | done | (see git log) | verify 384, ng test 91, e2e p4-4 passed (three users, 60+ checks, 18 screenshots in docs/screenshots/p4-4) | `/popular` backend added first (7be4413) |
| P4-5 | frontend B: **scoped down by the owner** to /saved, /u/:username and a personal Home | done (scoped) | (see git log) | verify 392, ng test 102, e2e p4-5 passed (about 35 checks, 12 screenshots in docs/screenshots/p4-5) | **not built from the original P4-5 plan:** post card menu (save/hide/report/share/edit/delete/remove), sort dropdown with URL state, infinite scroll, comment sort / collapse / inline edit, `[removed]` styling, toasts |
| P4-5b | UI gaps of P4-5: Save, sort dropdown, infinite scroll, card menu with toasts, comment sort/collapse/inline edit, [removed] styling | done | (see git log) | ng test 126, e2e p4-5b passed (see Measured numbers), 10 screenshots in docs/screenshots/p4-5b | no backend change; Hide is not offered in the UI |
| P4-6 | final proof against the real containers | done (scoped) | (see git log) | verify 392, ng test 126, demo + 5 e2e flows passed on the containers; see docs/FINAL-PROOF.md | **not done from the original P4-6 plan:** dark theme, an accessibility pass, a v1.1 tag (the owner asked for the proof, README and FINAL-PROOF only); CI still blocked |
| P5 | visual redesign to the Stitch "Threadly" design (frontend only, no API or behaviour change) | done | 050add0 to the final P5-8 commit (see git log) | ng test 126 (19 files), ng build clean (initial 327.96 kB raw, 89.72 kB transfer), 5 e2e flows passed on the containers (178 checks, 0 failed), 19 screenshots in docs/screenshots/p5-design | Stitch-only elements with no data behind them (audit logs, health index, auto-moderation, trending, online now, rules, tags, Message Mods, Settings tab) were left out; see the design notes below |

## Decisions I made on my own

- **P4-5b: Save is a visible text button** on cards and the thread (and a menu item was not duplicated); the menu holds Report, Delete, Remove (and Edit in the thread). **Hide** (backend exists) has no UI.
- **P4-5b: edit is thread-only.** A feed card has only a 200-character preview, so editing there would overwrite with a truncated body; the author edits inline on the post page.
- **P4-5b: a locked private community is decided from the person's own membership row**, not from a 403 on the feed, so no feed request is made at all for it.
- **P4-5b: replaced the `?page=N` pager** of the community, Home and Popular feeds with infinite scroll; profile and saved lists keep their pagers.

- **P4-4: Home is the popular feed.** There is no endpoint for "posts from the communities I joined", so Home and Popular show the same public feed and the page says so; a personalised Home would need a new endpoint (a join over `community_members`). Logged as the documented default.
- **P4-4: `/popular` is cached** under `feed:popular:p1:s20` (hot, page 0, size 20, 45 s) and evicted by the same events as a community page; it is safe to share because the response never depends on the viewer (private posts are excluded for everybody, members included).
- **P4-4: "Create post" in the header** goes to the composer of the community on screen, else to the community list. A global "pick a community" composer is not built.
- **P4-4: delete community moved** from the community page to the admin page (owner only), as the plan says.

(each with the reason)

- **CP13, own embedding model:** replaced Spring AI `TransformersEmbeddingModel` with `OnnxSentenceEmbeddingModel` (ONNX Runtime + DJL tokenizer, pooling in Java), still a Spring AI `EmbeddingModel`. Reason: the image budget (1.8 GB vs 1.2 GB) and a 43 s build-time native download. Equivalence is tested (tag `onnx`: cosine 1.000000 on four texts, including a 9,771-character one) and the five-query quality table is unchanged. `spring-ai-transformers` stays as a test-scoped dependency for that comparison only. Image: 704 MB on disk (`docker image inspect` 483 MB compressed).
- **CP13, relative cut stays 0.6:** the highest round value that keeps the expected post for all 15 evaluation queries with a margin (the paraphrase fixture is rank 3 at 0.664 of the best; 0.7 would drop it; 0.65 keeps it by 0.014). Tuned on the CLEAN compose stack (fresh volumes), because the dev database is full of leftover noise ("Burst post N: why is my feed slow?" from earlier perf runs).
- **CP13, seed content:** I wrote 88 posts, 37 comments and replies (scripts/seed-data.json), including two deliberately off-topic posts (sourdough, marathon) as the noise floor for the "best pizza dough" and nonsense queries. Idempotence: a post whose title already exists in its community feed (the last 7 days, which covers everything the script creates) is skipped with its comments and votes.
- **CP13, compose:** `JWT_SECRET: ${JWT_SECRET:-}` (not `:?`), so `--profile core` still works without a secret and the api fails fast with its own clear message; the web container is published on 8081 (API on 8080); healthchecks use bash `/dev/tcp` where the image has no curl; the proof runs use a separate compose project `-p cdp-proof` and the dev containers (project `community-discussion`) were STOPPED, not deleted, so their volumes keep the dev data.
- **CP13, k6 cache-miss scenario:** implemented as `size=19` (never cached) so every request runs the ranking SQL, plus the real 100k-post numbers from CP6 stay in the README.
- **CP13, metrics:** `/actuator/metrics` is exposed but only reachable with `X-Admin-Key` (the same filter as reindex); with no key configured it stays 401.
- **CP13, CI:** added `frontend` (setup-node@v6, Node 24) and `images` jobs; `actions/setup-node@v6` verified with `gh api .../git/ref/tags/v6`. Every run still ends `startup_failure` (account-level), documented in the README, not touched.

- **S0:** the server did not have the rule "vote on a live comment under a deleted post is 409", so I added it (VoteService reads `p.deleted_at` in the comment lock query) rather than only hiding buttons.
- **CP12, result field `similarity`:** the spec lists `score`; I kept `score` = the post vote score (same meaning as the feed) and added `similarity` (cosine on the vector path, MySQL relevance on the fallback) so the tuning table in the README can show real numbers. Additive.
- **CP12, relative cut base:** computed from the best *usable* (hydrated, visible) hit, not the best Qdrant hit, so a deleted post that is still in Qdrant cannot skew the cut.
- **CP12, reindex also removes stale points:** "skips deleted posts" is implemented as skip + delete the point if one exists, so reindex is a real repair (a missed `post.deleted` event is healed). Counts: `{indexed, removed, batches}`. A failure stops it with 503 and the counts so far.
- **CP12, admin key:** one `AdminKeyFilter` (built by the security chain, not a bean) guards `/api/admin/**` and `/actuator/metrics`. With no ADMIN_KEY: `/api/admin/*` is 404 (as asked) but `/actuator/metrics` stays 401 like any private path (an existing security test asserts that). A right key grants the ADMIN authority for that request only.
- **CP12, `search.*` properties:** `search.relative-cut`, `search.limit` (10), `search.over-fetch` (3), `search.embedding-breaker.*`. Bound on the prefix `search` next to the existing `search.indexing` / `search.qdrant` records (unknown nested keys are ignored by each).
- **CP12, tests:** vector tests control similarity by pinning the query text to a vector (FakeEmbeddingModel.pin) and overwriting each post point at a chosen angle on a per-test pair of axes, so points left by other tests in the shared collection are orthogonal and cannot interfere.

- **CP13, k6 install:** the winget id in the instructions (`Grafana.k6`) does not exist; the real id is `GrafanaLabs.k6` (v2.4.0, found with `winget search k6`). Installed.
- **CP13, the Spring AI model class pulls PyTorch:** the first API image was 1.8 GB (budget 1.2 GB): `spring-ai-transformers` depends on DJL's PyTorch engine, which downloads 432 MB of libtorch natives on the first embedding (43.6 s at image build), only to do 6 NDArray pooling operations. See the decision below.
- **CP13, CRLF:** every python rewrite of a shell script on Windows silently converted it to CRLF; `bash` in the Docker build then failed with `set: pipefail: invalid option name`. Scripts were normalized to LF, the Dockerfile strips CR defensively, `.gitattributes` already forces LF for `*.sh`.
- **CP13, first image build hung** on a 90 MB download with curl's progress bar in a non-TTY build; `fetch-model.sh` now prints no progress bar when stderr is not a terminal and abandons a stalled transfer.
- **CP13, a leftover dev API** (pid 19872, started before this run) was still listening on 8080 when I started mine, so the first seed went to the old process; I stopped it (it was this project's own dev API) and re-ran.

- My own scratch file named `types.py` shadowed the standard library `types` module for every python script run from that folder (renamed).
- Harness: bash heredocs containing an apostrophe fail to parse; all multi-line files are written with the Write tool.
- Windows memory pressure kills test JVMs and vitest workers ("Unable to allocate", exit 134): re-run once; stop the API/dev servers first.

## Measured numbers

- **P4-6 (2026-11-18), real containers:** cold `build --no-cache` 5m51s, healthy 80 s after `up`, idle 1.07 GiB, API image 483 MB (inspect) and web 93 MB. demo.sh and all five Playwright flows passed on the containers (266 checks). Search: expected post rank 1 for 12 of 15 labelled queries, 2 for two, 3 for one at cut 0.6; first search after restart 553 ms, warm p50 38 ms; reindex twice kept 88 points. k6: first feed_hit run p95 205.5 ms (cold JVM after a restart), warm re-runs 13.5 and 10.5 ms. Details and the commands: docs/FINAL-PROOF.md.

- **P4-5b (2026-11-18):** `ng test` 126 passed (was 102), `ng build` initial 317 kB raw / 87 kB transfer, no backend change. `e2e/flows/p4-5b.mjs` (45 posts, two users, 6 sections, about 55 checks) passed on its third run; the first runs failed on test mistakes (a `data-post-id` read from the wrong element, menu items read before they rendered, `.deleted` is italic too so the check moved to the left rule). The older flows needed changes because the product changed: `deletes` and `p4-4` now expect the `···` menu on other people's items (Report) and a different empty-feed sentence; they pass again. Infinite scroll loaded 47 of 47 posts with no duplicate cards and the end marker.

- **P4-5 (2026-11-18):** `GET /api/feed/home` backend: verify 392 tests, 0 failures (HomeFeedTest 7). Frontend `ng test` 102 passed, `ng build` initial 311.4 kB / 85.6 kB transfer. `e2e/flows/p4-5.mjs` passed on its third run (the first two failed on three mistakes in the script, not the app: a seeded database ranks a brand-new score-0 post below the first 20 hot posts, CSS `text-transform` changes `innerText`, and one wrong expectation). The `p4-4` and `deletes` flows were re-run against the new Home and pass. **GitHub Actions: every run is `startup_failure`; a 3-line `echo hello` workflow on a throwaway branch also failed the same way (then deleted), so it is not `ci.yml`; the cause is account or repository level (a private repo on a user account), see the README CI section. I cannot fix it without touching billing or Actions settings, which the rules forbid.**

- **P4-4 (2026-11-18):** `GET /api/popular` backend: verify 384 tests, 0 failures (PopularFeedTest 5, FeedSortTest 10). Frontend: `ng test` 91 passed (was 74), `ng build` initial 310.6 kB raw / 85.5 kB transfer. The Playwright check `e2e/flows/p4-4.mjs` against `ng serve` + `spring-boot:run` passed on the second run: step 5 calls ten admin/membership endpoints with Bob's token (an outsider of the private community and a plain member of the public one), every one answered 403, and no token answered 401. The existing `deletes` flow was updated for the moved delete button and the inline 409 and passes. The `search` flow was NOT run (it needs the full container stack with Qdrant).

- **P4-3 follow-up (2026-11-18):** `t=all` capped at 365 days (FeedSortTest 10, verify green). Benchmark with the cap, p50/p95: top t=all 110/135 (90-day spread), 100/111 (all in 7 days), 86/180 (3-year spread); controversial t=all 145/229, 145/206, 108/137. The cap removes no rows when all data is under a year old, so the gain over the uncapped run is mostly machine state; controversial t=all p95 is still marginally over 200 ms. **`scripts/demo.sh` against the live API: PASSED, steps 0 to 16, 0 failures** (API started and stopped by me).

- **v1.0 clean-clone gate** (fresh clone of origin/main at 34088de in a new temp directory, project `cdp-clean`, DB on 3307 because a local MySQL owns 3306): COLD `docker compose build --no-cache` of both images **401 s**; `up --wait` to all six services healthy **84 s**; idle memory api 611 / mysql 230 / redpanda 153 / qdrant 25 / redis 12 / web 5 MiB (about 1.0 GiB); `scripts/seed.sh` 88 posts + 37 comments, 88 points in Qdrant; `scripts/demo.sh` PASSED; the search demo: *how do I cache a feed* vector, paraphrase fixture in the top 4; Qdrant paused: `servedBy fulltext` with 10 results; unpaused: `vector` again after 2 s; `scripts/reindex.sh`: `{"indexed":88,"removed":1,"batches":1}`; metrics need the key (401 without); both e2e flows PASSED (including the Qdrant stop in the browser); torn down with `down -v`, temp clone removed. **GATE PASSED.**
- **Final v1.0 checks:** `./mvnw verify` 311 tests, 0 failures (4m42s); `ng test` 74 passed; `ng build` ok (285 kB initial); onnx-tagged tests 3 (manual).
- **k6 against the container stack** (seeded, 30 s each): feed hit 50 rps p50 8.4 / p95 39.4 ms; feed uncached 20 rps 6.1 / 10.4 ms; thread 50 rps 4.8 / 9.1 ms; search 5 rps 17.9 / 42.3 ms; all PASS (targets 200 ms, search 2 s). Pushed: search 20 rps p95 42 ms, feed hits 200 rps p95 28 ms, uncached feed 100 rps p95 25 ms with one 1.27 s outlier. Memory under load: api 631, mysql 245, redpanda 154, qdrant 41, redis 11, web 6 MiB (about 1.1 GiB of the 4 GiB WSL cap).
- **Images:** api 704 MB on disk (483 MB compressed in `docker image inspect`), web 64 MB; first API image (Spring AI transformers class) was 1.8 GB.

- Real ONNX MiniLM, five paraphrase queries (`./mvnw test -Ponnx -Dtest=OnnxSearchQualityTest`): the expected post ranked first 5 of 5. top / second similarity: cache 0.327 / 0.147, breaker 0.497 / 0.136, pizza-dough 0.228 / 0.110, slow-sql 0.579 / 0.136, similar-docs 0.328 / 0.044. Model load + five posts + five queries: 0.73 s warm.

## Next

v1.0 is tagged. Phase 4: P4-1 (communities with visibility, membership, roles; backend) is next. 

## Hours (inferred from commit timestamps; NOT comparable to working time)

Filled in at the end.

## P5 design notes (Threadly redesign)

- **Tokens** live in `frontend/src/styles.css` (`:root`); the old names (`--paper`, `--ink`, `--accent`...) are aliases. Inter is bundled with `@fontsource-variable/inter` (no call to Google Fonts at run time).
- **One dark sidebar** (not the design's icon rail plus drawer); below 900 px it is still the menu-button drawer. Header is one row at 400 px (Create post is an icon, the user chip an avatar).
- **Voting stays on the post page:** the feed card's pillar shows the score only, because the feed has no vote endpoint use; the design's arrows would have been dead buttons.
- **Left out on purpose (no data in the API):** audit logs, Healthy Discourse Index, community health, auto-moderation, trending topics, online now, Top 1% rank, rules, tags, pinned posts, flair, link/code preview cards, notifications bell, command-K hint and the header "Semantic" chip, Message Mods, bulk approve/reject, member search, karma column, Settings tab, tab counts other than Members (the only one already loaded). The semantic / keyword badge on the search page is unchanged.
- **Demo data for screenshots:** `e2e/p5-shots.mjs` creates its own users and communities through the API and remembers them in the gitignored `e2e/.p5-state.json`. Its demo posts must not resemble the seeded corpus: a demo post about cache stampedes once out-ranked the seeded one in the search flow's paraphrase query, so the demo titles avoid that topic.
