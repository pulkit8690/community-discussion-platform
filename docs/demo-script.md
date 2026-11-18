# 60-second demo

Setup (once, not part of the minute): the stack is up and seeded.

```bash
export JWT_SECRET="$(head -c 48 /dev/urandom | base64 | tr -d '\n')" ADMIN_KEY=demo-key
docker compose --profile full up --build -d --wait      # first build downloads the model and natives, later runs are instant
scripts/seed.sh                                           # ~90 posts through the API, indexed by the pipeline
```

Open <http://localhost:8081>. Keep a terminal next to the browser.

| Time | Do | Say |
|---|---|---|
| 0:00 | Open **c/databases**. | "A Reddit-style community. The feed is hot-ranked in SQL at query time and the first page is cached in Redis for 45 seconds." |
| 0:10 | Search **best pizza dough**. Point at the *semantic* badge and the result **Weekend break: sourdough starter troubleshooting**. | "That post never mentions pizza. The query and the posts are embedded locally with MiniLM (ONNX, in the JVM), stored in Qdrant, and the hits are hydrated from MySQL so deleted posts can never leak." |
| 0:25 | `docker pause community-discussion-qdrant-1` (or your project's Qdrant container), then search **database index**. Point at the *keyword fallback* badge. | "Vector store down: the API answers 200 from the MySQL full-text index and says so. Writes never depended on Qdrant." |
| 0:35 | `docker unpause ...`, search again: *semantic* is back. | "The circuit breaker and the consumer pause resume by themselves." |
| 0:40 | `curl -s -H "X-Admin-Key: demo-key" localhost:8080/actuator/metrics/outbox_pending_count`, then `.../search_served?tag=path:fulltext`, then `.../feed_cache_hit`. | "Operational numbers behind a shared key: the outbox backlog (it rose while Qdrant was down and drained), what served search, cache hits." |
| 0:50 | Create a post in the browser: it is on the feed at once. Search for its title: usually not found for a second or two, then found. | "Indexing lag is accepted and documented: the post exists immediately, the vector index follows through outbox, Redpanda and the consumer." |
| 0:57 | `ADMIN_KEY=demo-key scripts/reindex.sh` | "And if the index is ever wrong or lost, one call rebuilds it from MySQL. Same deterministic ids, so it is safe to run twice." |

Stop: `docker compose --profile full down` (add `-v` to forget the data).
