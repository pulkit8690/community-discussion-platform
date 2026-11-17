# Community Discussion Platform

A Reddit-style discussion platform built as a single monorepo to show backend, frontend and AI work together:
Spring Boot 4 + MySQL + Redis + Kafka (Redpanda) + Qdrant on the backend, Angular on the frontend, and
local semantic search (ONNX embeddings through Spring AI) with a MySQL FULLTEXT fallback.

**Status: Week 1 in progress.** Done: backend skeleton, Compose `core` profile, CI workflow, the Flyway schema,
authentication (register, login, `/api/me`), communities, posts, two-level comments, the transactional outbox row, votes and the hot feed.
Next (Week 2): feed caching and the Angular app.

## Layout

| Path | What |
|---|---|
| `backend/` | Spring Boot 4.1.2 API (Java 21, package-by-feature) |
| `docker-compose.yml` | `core` = MySQL + Redis, `full` = core + Qdrant + Redpanda |
| `spikes/` | Week 0 throwaway spikes and the Boot 4 compatibility suite; see [spikes/README.md](spikes/README.md) |
| `frontend/` | Angular app (Week 2) |

## Run (core profile)

```
docker compose --profile core up -d --wait
export JWT_SECRET="$(head -c 48 /dev/urandom | base64 | tr -d '\n')"   # required: at least 32 bytes
cd backend
./mvnw spring-boot:run
```

`JWT_SECRET` has no default on purpose: the app refuses to start without a secret of at least 32 bytes (256 bits,
the minimum for HS256). Spring Boot does not read `.env`, so export it in the shell that runs the app.
Database defaults (database `community`, user `community`) are local-dev values; copy `.env.example` to `.env`
to change the Compose ones. If something already uses port 3306, set `DB_PORT` in `.env` and also
`export DB_PORT=...` for the app.

## API (so far)

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/auth/register` | public | email is trimmed and lower-cased; password 8 to 72 UTF-8 bytes; `409` if the email exists (also under concurrent requests) |
| POST | `/api/auth/login` | public | returns a 24h HS256 bearer token; an unknown email and a wrong password give the identical `401` |
| GET | `/api/me` | bearer token | id, email, createdAt |
| GET | `/api/communities` | public | the seeded communities (no create endpoint) |
| POST | `/api/communities/{slug}/posts` | bearer token | title 1 to 300 characters, body 1 to 10,000; the author is the token's user, never the request body; `404` for an unknown slug. Inserts the post and one `post.created` outbox row in one transaction |
| GET | `/api/posts/{id}` | public | the post, its top-level comments (score DESC, oldest first, id) and their replies (oldest first, id) in 2 queries. **At most 200 top-level comments are returned** (best first); replies are returned for those only, and there is no paging yet |
| POST | `/api/posts/{id}/comments` | bearer token | body 1 to 10,000 characters; `404` if the post does not exist |
| POST | `/api/comments/{id}/replies` | bearer token | `404` if the comment does not exist; `400` if it is itself a reply (two levels only); the reply's post comes from its parent |
| GET | `/api/communities/{slug}/feed?page=0&size=20` | public | hot ranking `score / (age_hours + 2)^1.5` (fractional hours, computed at query time from the app clock, last 7 days only, ties by id DESC). `page` >= 0, `size` 1 to 50, else `400`; unknown slug `404`. Items: id, title, bodyPreview (200 chars), score, authorId, communityId, createdAt, commentCount. Offset paging: under concurrent votes a row can repeat or be skipped between pages. Not cached yet |
| PUT | `/api/posts/{id}/vote`, `/api/comments/{id}/vote` | bearer token | body `{"value": 1 \| -1 \| 0}` is the desired state (0 removes the vote); anything else is `400`, an unknown target `404`. Returns `{score, myVote}`. Idempotent. Voting on your own post or comment is allowed |
| GET | `/v3/api-docs` | public | live OpenAPI document (springdoc 3.2.0) |
| GET | `/swagger-ui.html` | public | Swagger UI; use "Authorize" with the token from `/api/auth/login` |
| GET | `/actuator/health` | public | |

Responses identify authors by `authorId` only; no response contains an email or any other user field.

Every error is an RFC 9457 `application/problem+json` body, except a rejected CORS request (the framework answers
that one with plain text). Only `http://localhost:4200` may call the API from a browser (`CORS_ALLOWED_ORIGIN` overrides it).

## Votes: how they stay correct

One transaction per vote. It locks the target row (`SELECT ... FOR UPDATE`) first, so all voters on one post queue
there; then it reads the caller's vote row, applies the 9-case transition table (`VoteTransition`), and changes the
score with `UPDATE ... SET score = score + :delta`. A stored vote is only 1 or -1. The transaction runs at
**READ_COMMITTED**: under REPEATABLE READ, locking-reading a vote row that does not exist takes a gap lock, and two
voters on different posts deadlock on the insert (reproduced: the mixed-storm test fails with "Deadlock found" on
the first try under REPEATABLE READ and never under READ_COMMITTED). There is no retry loop. The tests assert
`score == SUM(votes.value)` for every target after parallel storms.

## Not built, on purpose

- Refresh tokens, OAuth, email verification, roles
- **Login rate limiting or lockout.** A password can be guessed at BCrypt speed; a real deployment would add a
  limiter (per IP and per account) in front of `/api/auth/login`. Not in the 3-week MVP.

## Test

```
cd backend
./mvnw verify
```

The tests start a real MySQL 8.4 with Testcontainers, so Docker must be running. On a 4 GB WSL2 limit this
fits; see the memory notes in `spikes/README.md`.

## Pinned versions

Spring Boot 4.1.2, Spring AI 2.0.2, springdoc 3.2.0, Resilience4j 2.4.0 (core modules only), Testcontainers 2.0.5,
Spring Kafka 4.1.2, Flyway 12.4.0, MySQL 8.4, Redis 7.4, Qdrant v1.18.3, Redpanda v26.2.7.
