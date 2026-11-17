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
| 13 | search UI, seed, images, metrics, k6, CI, README, v1.0 | in progress (gate pending) | 332a8ce | verify 311, ng test 74, e2e 2 flows | see decisions |
| P4-1 .. P4-6 | Phase 4 (only after v1.0) | todo | | | |

## Decisions I made on my own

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

- Real ONNX MiniLM, five paraphrase queries (`./mvnw test -Ponnx -Dtest=OnnxSearchQualityTest`): the expected post ranked first 5 of 5. top / second similarity: cache 0.327 / 0.147, breaker 0.497 / 0.136, pizza-dough 0.228 / 0.110, slow-sql 0.579 / 0.136, similar-docs 0.328 / 0.044. Model load + five posts + five queries: 0.73 s warm.

## Next

CP13 step 1 (seed, tune the cut), then UI, images, metrics, k6, CI, README, gate, tag v1.0.

## Hours (inferred from commit timestamps; NOT comparable to working time)

Filled in at the end.
