# Community Discussion Platform

A Reddit-style discussion platform built as a single monorepo to show backend, frontend and AI work together:
Spring Boot 4 + MySQL + Redis + Kafka (Redpanda) + Qdrant on the backend, Angular on the frontend, and
local semantic search (ONNX embeddings through Spring AI) with a MySQL FULLTEXT fallback.

**Status: Week 1 in progress.** The backend skeleton, Compose `core` profile and CI are in place; the schema,
auth, posts, comments and votes land checkpoint by checkpoint.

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
cd backend
./mvnw spring-boot:run
```

Defaults (database `community`, user `community`) are local-dev values; copy `.env.example` to `.env` to change them.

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
