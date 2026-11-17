# Interview notes

Answers to the questions this project is meant to survive, written from what was actually built and measured here
(numbers are from this repository's tests, scripts and the README, not from memory).

**1. Why an outbox instead of publishing to Kafka in the request?**
A committed post must not depend on the broker, and a broker failure must not roll a good post back. The post and one
`post.created` row are written in ONE MySQL transaction; a separate `@Scheduled(fixedDelay = 1000)` publisher claims unpublished rows
with `SELECT ... FOR UPDATE SKIP LOCKED` (batch 100), sends them with `acks=all` and an idempotent producer, and marks only the rows
the broker acknowledged. Delivery is at-least-once, so the consumer is idempotent. The cost is a table, a little lag and a
transaction held open across a batch send (accepted, with batch 100 and a 5 s ack timeout). A test forces a rollback after the
insert and asserts there is no outbox row; another acks only a subset and asserts only that subset is marked.

**2. Why Redpanda/Kafka for one consumer, instead of `@Async`?**
`@Async` dies with the JVM and shares the API's fate. The outbox row survives a crash and a stopped broker. The broker is there for
retry, pause and a dead-letter topic, not for throughput. Redpanda runs on `--smp 1 --memory 512M` in 41 MiB of RAM on this laptop.

**3. How does a vote never double count, and what was the deadlock?**
`UNIQUE (user_id, target_type, target_id)` plus a transaction that locks the TARGET row first (`FOR UPDATE`), then the vote row,
then applies a relative delta in SQL (`score = score + :delta`, never a score computed in Java). Every voter of one post queues on
that row. The surprise: at REPEATABLE READ a locking read of a vote row that does not exist yet takes a GAP lock, and two voters on
different posts deadlocked on the insert (reproduced 2 runs out of 2). At READ_COMMITTED there are no gap locks for that read, and
it never reproduced. The vote transaction is READ_COMMITTED, with a comment explaining why, and a concurrency suite asserts the
invariant `score == SUM(votes.value)` after parallel storms (same user, different users, mixed).

**4. Why is the hot score not stored?**
It rots every minute without votes. The ranking `score / (age_hours + 2)^1.5` is computed in SQL from a bound `:now` (a `Clock`)
over a 7-day indexed window, with `GREATEST(age, 0)` because a future-dated row made MySQL fail the query. Measured with 100,000
posts: 54 ms p95 when the posts are spread over 90 days, 191 ms p95 when all 100,000 are inside the window (a full scan and a
filesort; marginal against 200 ms). Materializing it is the scale fix, and only after a measurement shows the sort.

**4b. And why offset pagination, then?**
Hot order is not a stable key: a cursor on the expression is stale as soon as time or a vote moves. Offset can repeat or skip a row
while someone scrolls, and the README says so instead of pretending the rank is frozen.

**5. Why does a vote not evict the feed cache?**
Evicting on every vote makes the hottest page a permanent miss. Page one at size 20 is cached for 45 s and evicted only AFTER a
post is created, deleted, or its community deleted (an `AFTER_COMMIT` listener, so a rolled-back change never evicts). Measured in a
real browser: user B upvoted, and user A's cached feed showed the new score 45 s later. The thread always shows the current score.
Authorization (deleted community = 404) is checked before the cache is read.

**6. What if Redis is down?**
The feed and votes still work; Redis is allowed to make the feed slower, not to make it fail. Measured with the Lettuce client:
with Redis stopped a cache-eligible request costs about 13 ms (the same as a normal MySQL read) because the client is set to
`REJECT_COMMANDS` while disconnected; before that setting it was about 220 ms, because Lettuce buffered commands until the 200 ms
timeout. A FROZEN Redis (connection open, nothing answering) still costs one command timeout, 215 to 250 ms per request.
`/actuator/health` stays UP.

**7. The Jackson 3 silent dead-letter bug.**
After the upgrade to Jackson 3 (Spring Boot 4), `FAIL_ON_NULL_FOR_PRIMITIVES` defaults to TRUE. A `post.deleted` event carries only
`{postId}`, so `communityId` (a primitive) was missing and the consumer's deserializer threw: delete events went to the dead-letter
topic and the points stayed in the index. The old tests fed the consumer a full payload and passed. It was found by a test that
published each event type with its real, smaller payload; the fix is one line in the deserializer and a test per event type.
The lesson: test every event with its actual shape, and read the defaults of a major upgrade.

**8. Why a relative score cut, not a `minScore`?**
Measured with the real model: the correct top hit scored anywhere from 0.228 to 0.579 across five paraphrase queries, and the
runner-up 0.044 to 0.147, so no absolute floor works. A hit is kept if its similarity is at least `search.relative-cut` times the best
hit's. It cannot say that the best hit itself is irrelevant, so a nonsense query can still return vector hits; the README says so and
there is deliberately no "weak result" fallback until data supports one. The cut was tuned on a 17-query evaluation list
(`scripts/search-eval.sh`, table in the README).

**9. What happens when the embedding model or Qdrant dies?**
Search never returns an error: the embedder throwing or timing out (2 s), the `search-embedding` breaker being OPEN (the model is not
even called), Qdrant failing, an empty result, or indexing being off all serve the MySQL FULLTEXT query, and `servedBy` says
`fulltext`. The indexing consumer has its own breaker instance and PAUSES its Kafka listener container instead of sleeping (sleeping
would trip `max.poll.interval.ms` and rebalance); the breaker moves OPEN to HALF_OPEN by itself and resumes the container, and a
`@Scheduled` probe resumes it when Qdrant answers again. Poison payloads go to the dead-letter topic; transient failures never do.

**10. Why is the Qdrant point id derived from the post id, and how do you repair the index?**
The consumer is at-least-once; `UUID.nameUUIDFromBytes("post:" + id)` turns a redelivery or a reindex into an upsert of the same point.
Replaying the topic is not a repair (retention will not hold everything). `POST /api/admin/reindex` reads the posts table in batches
of 100 and upserts, skipping (and removing the stale point of) deleted posts and posts in deleted communities. It is idempotent and
guarded by a shared `X-Admin-Key`, a key rather than a role, compared in constant time and answering 404 when none is configured.

**11. How are soft deletes designed?**
`deleted_at` is set and the body blanked in the SAME statement, in the same transaction as a `post.deleted` outbox row (so the
index forgets it) and the cache eviction event. The API returns explicit nulls for author and body plus `deleted: true`, and keeps
the title, score and the comments (a deleted comment stays in the tree so replies stay readable). Voting or commenting on a
deleted thing is 409. A deleted community is 404 everywhere and keeps its slug reserved forever. One visibility predicate
(`PostVisibility`) is used by search hydration and the keyword fallback, and it is the single place private communities will plug in.

**12. Why run the embedding model inside the API?**
A recruiter's `docker compose up` cannot depend on an API key. Measured in Week 0: 543 MB peak RSS at `-Xmx768m`, warm embed p95
8.5 ms. The first-run cost is the tokenizer native library, so the image bakes in the model (90 MB, SHA-256 verified by
`scripts/fetch-model.sh`) and runs one warm-up embedding at build time. Spring AI's `TransformersEmbeddingModel` was replaced by a
small `EmbeddingModel` of our own (ONNX Runtime plus the tokenizer, pooling in Java) because Spring AI's pooling goes through
DJL NDArrays and makes the PyTorch engine download about 430 MB of natives: the image was 1.8 GB. Now it is a fraction of that, with
vectors identical to the reference (a tagged test compares them: cosine 1.000000 on 4 texts including a 9,771-character post).

**13. Security choices and their trade-offs.**
Stateless JWT (HS256, secret of at least 256 bits or the app refuses to start, token without `exp` rejected). The token lives in
localStorage: any script on the origin could read it (an HttpOnly cookie could not be), and the alternative brings CSRF and a
session story; mitigations are Angular output escaping, no `innerHTML`, no third-party scripts, a 24 h life. An invalid token on a
PUBLIC route is a 401 by design (so a stale token never silently downgrades), and the client interceptor drops it and retries once
without it. Errors are RFC 9457 problem details with fixed sentences that never echo input. No response contains an email.

**14. What breaks first at 10x?**
In order: the hot `ORDER BY` filesort when the 7-day window is large (fix: a materialized hot value or a Redis ZSET per community);
one InnoDB row for a viral post's score; ONNX embedding throughput on a small CPU (search p95 dies first); a single partition once
lag is measured in minutes. None of these are built; each is measured or reasoned about in the README.

**15. How is it tested, and what is deliberately not?**
Real MySQL, Redis, Redpanda and Qdrant in Testcontainers, one shared Spring context per configuration; heavy tests only for the
invariants that must never break (vote locking and concurrency, outbox atomicity, the visibility of deleted content, authorization),
lean elsewhere. Mutation checks were used to prove the tests bite (for example, removing `@Transactional` from the delete failed the
atomicity tests; replacing the visibility predicate with `1 = 1` failed the search visibility tests). Real-model tests are tagged
`onnx` and excluded from the default build; real-browser flows live in `e2e/`. Not tested: the GitHub Actions run (it has never
started, an account-level `startup_failure`), and cross-platform native behaviour beyond Windows and the Linux container.
