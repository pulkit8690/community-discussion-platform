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
| 13 | search UI, seed, images, k6, CI, README, v1.0 | todo | | | |
| P4-1 .. P4-6 | Phase 4 (only after v1.0) | todo | | | |

## Decisions I made on my own

(each with the reason)

- **S0:** the server did not have the rule "vote on a live comment under a deleted post is 409", so I added it (VoteService reads `p.deleted_at` in the comment lock query) rather than only hiding buttons.
- **CP12, result field `similarity`:** the spec lists `score`; I kept `score` = the post vote score (same meaning as the feed) and added `similarity` (cosine on the vector path, MySQL relevance on the fallback) so the tuning table in the README can show real numbers. Additive.
- **CP12, relative cut base:** computed from the best *usable* (hydrated, visible) hit, not the best Qdrant hit, so a deleted post that is still in Qdrant cannot skew the cut.
- **CP12, reindex also removes stale points:** "skips deleted posts" is implemented as skip + delete the point if one exists, so reindex is a real repair (a missed `post.deleted` event is healed). Counts: `{indexed, removed, batches}`. A failure stops it with 503 and the counts so far.
- **CP12, admin key:** one `AdminKeyFilter` (built by the security chain, not a bean) guards `/api/admin/**` and `/actuator/metrics`. With no ADMIN_KEY: `/api/admin/*` is 404 (as asked) but `/actuator/metrics` stays 401 like any private path (an existing security test asserts that). A right key grants the ADMIN authority for that request only.
- **CP12, `search.*` properties:** `search.relative-cut`, `search.limit` (10), `search.over-fetch` (3), `search.embedding-breaker.*`. Bound on the prefix `search` next to the existing `search.indexing` / `search.qdrant` records (unknown nested keys are ignored by each).
- **CP12, tests:** vector tests control similarity by pinning the query text to a vector (FakeEmbeddingModel.pin) and overwriting each post point at a chosen angle on a per-test pair of axes, so points left by other tests in the shared collection are orthogonal and cannot interfere.

## Surprises

- My own scratch file named `types.py` shadowed the standard library `types` module for every python script run from that folder (renamed).
- Harness: bash heredocs containing an apostrophe fail to parse; all multi-line files are written with the Write tool.
- Windows memory pressure kills test JVMs and vitest workers ("Unable to allocate", exit 134): re-run once; stop the API/dev servers first.

## Measured numbers

- Real ONNX MiniLM, five paraphrase queries (`./mvnw test -Ponnx -Dtest=OnnxSearchQualityTest`): the expected post ranked first 5 of 5. top / second similarity: cache 0.327 / 0.147, breaker 0.497 / 0.136, pizza-dough 0.228 / 0.110, slow-sql 0.579 / 0.136, similar-docs 0.328 / 0.044. Model load + five posts + five queries: 0.73 s warm.

## Next

CP13 step 1 (seed, tune the cut), then UI, images, metrics, k6, CI, README, gate, tag v1.0.

## Hours (inferred from commit timestamps; NOT comparable to working time)

Filled in at the end.
