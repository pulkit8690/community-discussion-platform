# Progress log (autonomous run)

Read this first when starting or resuming. Updated and pushed after every checkpoint.

**Run scope: FULL** (CP12, CP13 and v1.0, then Phase 4 P4-1 to P4-6 and v1.1). Phase 4 plan: [PHASE4_PLAN.md](PHASE4_PLAN.md).

## Checklist

| # | Checkpoint | Status | Commit | Tests | Notes |
|---|---|---|---|---|---|
| 10a | backend: soft delete, usernames, community create/delete | done | d3263e6 | verify 280 | |
| 10b | frontend for 10a | done | 67dcb24 | verify 281, ng test 69 | |
| S0 | live comments under a deleted post: 409 on vote, hide vote buttons | done | (see git log) | SoftDeleteTest 11, ng test 69; full verify runs with CP12 | server rule was missing: added (VoteService), test, UI hides buttons |
| 12 | search backend (vector + fulltext fallback, reindex) | todo | | | |
| 13 | search UI, seed, images, k6, CI, README, v1.0 | todo | | | |
| P4-1 .. P4-6 | Phase 4 (only after v1.0) | todo | | | |

## Decisions I made on my own

(each with the reason)

## Surprises

## Measured numbers

## Next

Start with S0, then CP12.

## Hours (inferred from commit timestamps; NOT comparable to working time)

Filled in at the end.
