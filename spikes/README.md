# Week 0 spikes (throwaway)

Measured on: Windows 11, 8 GB RAM, WSL2 capped at 4 GB / 2 CPUs (`.wslconfig`), Docker 29.4.3, JDK 21.0.11.
Date: 2026-11-17. Nothing here ships; it exists to prove the stack before Week 1.

## Pinned versions (verified from the resolved classpath)

| Library | Version | Note |
|---|---|---|
| Spring Boot | **4.1.2** | latest stable 4.1.x on Maven Central; 4.0.x support ends 2026-12 |
| Spring AI | **2.0.2** | docs: 2.0.x supports Boot 4.0.x and 4.1.x; 2.1 is still RC |
| Spring Framework | 7.0.10 | via Boot |
| Spring Kafka | 4.1.2 | via `spring-boot-starter-kafka` |
| springdoc-openapi | **3.2.0** | the Boot 4 line; 2.8.x is Boot 3 |
| Resilience4j | **2.4.0** | core modules only (circuitbreaker, timelimiter, micrometer), no Spring starter |
| Testcontainers | **2.0.5** | Boot-managed; 1.x cannot talk to Docker 29 |
| Flyway | 12.4.0 | Boot-managed |
| Qdrant server (docker) | **v1.18.3** | must match the client's 1.18 line (see Spike 3) |
| Redpanda (docker) | v26.2.7 | |

## Boot 4 compatibility smoke test (`mvn test`, 8 tests, 0 failures)

| Library | Version | Test class | Tests / Failures | Boot 4 |
|---|---|---|---|---|
| Resilience4j (core, programmatic) | 2.4.0 | `Resilience4jTest` | 2 / 0 (CLOSED to OPEN to HALF_OPEN with `automaticTransitionFromOpenToHalfOpenEnabled`; TimeLimiter 2 s) | OK |
| springdoc | 3.2.0 | `SpringdocTest` | 2 / 0 (`/v3/api-docs`, `/swagger-ui/index.html`) | OK |
| Testcontainers MySQL + Flyway | 2.0.5 / 12.4.0 | `TestcontainersMySqlTest` | 1 / 0 (migration runs, unique vote key enforced) | OK |
| Spring Kafka | 4.1.2 | `SpringKafkaTest` | 2 / 0 (`KafkaTemplate`, listener factory wired) | OK |
| Spring AI Qdrant + transformers | 2.0.2 | `SpringAiQdrantTest` | 1 / 0 (VectorStore + EmbeddingModel wired) | OK |

Boot 4 changes that bit during setup (all fixed, none a library incompatibility):

- No `resilience4j-spring-boot4` exists. Use core modules and register the breaker yourself.
- `TestRestTemplate` is gone; use `RestClient` / `webmvc-test`.
- Testcontainers 2.x renamed artifacts (`testcontainers-mysql`, `testcontainers-junit-jupiter`) and moved `MySQLContainer` to `org.testcontainers.mysql`.
- `spring-boot-starter-web` is now `spring-boot-starter-webmvc`; Kafka and Flyway have their own starters.
- Spring AI autoconfig switches: `spring.ai.model.embedding` and `spring.ai.vectorstore.type` (`none` turns them off).

## Spike results

| # | Spike | Measured | Verdict |
|---|---|---|---|
| 1 | ONNX all-MiniLM-L6-v2 via Spring AI, `-Xmx768m` | load 1.4 s; cold embed 1.2 s (26 s the first time, see below); warm embed p50 6.5 ms, p95 8.5 ms; heap used 190 MB peak, 12 MB after GC; **RSS 447 MB after load, 543 MB peak** (limit was 1.5 GB); 384 dims | **GO** |
| 2 | Redpanda `--smp 1 --memory 512M`, Java client, acks=all + idempotent producer | healthy in under 2 s; 100/100 produced and consumed; container memory 41 MiB | **GO** |
| 3 | Spring AI `QdrantVectorStore` + ONNX embeddings | 384-d cosine collection created; 2nd upsert with the same UUIDs left 6 points (idempotent); paraphrase query ranks the right post first; container memory 19 MiB | **GO**, with the two findings below |

### Findings that change the plan

1. **First run downloads about 350 MB.** `model.onnx` is a 90 MB Git LFS object (the jar ships a 133-byte pointer, and `raw.githubusercontent.com` also serves only the pointer). The DJL tokenizer then fetches **PyTorch natives (~250 MB) from publish.djl.ai on the first embed** (26 s). Action for the API image: copy `model.onnx` and `tokenizer.json` in, set `spring.ai.embedding.transformer.onnx.model-uri` and `...tokenizer.uri` to `file:` paths, and run one warm-up embed at image build so `~/.djl.ai` is baked in. Verify the model with SHA-256 `e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3` (90,387,630 bytes, from the LFS pointer; the download matched). The working download URL is `https://media.githubusercontent.com/media/spring-projects/spring-ai/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/model.onnx`.
2. **Qdrant client/server versions must line up.** Spring AI 2.0.2 ships client 1.18.0; against server 1.20.2 it logs an incompatibility warning. Use `qdrant/qdrant:v1.18.3` in Compose. Re-check when the Spring AI pin moves.
3. **MiniLM scores are low and the gaps are small.** Seed of 6 posts:

   | Query | Top hit (correct?) | Score | Next |
   |---|---|---|---|
   | how do I cache a feed | post 1 (yes) | 0.290 | 0.273 (partly relevant) |
   | what happens when a dependency keeps failing | post 4 (yes) | 0.140 | 0.136 (sourdough, noise) |
   | best pizza dough | post 5 (sourdough) | 0.228 | 0.088 |

   A correct answer scored 0.140 while an off-topic one scored 0.228, so **no single absolute `minScore` separates them**. Ranking was right in all three; the threshold is the weak part. Week 3 must tune `minScore` on the real ~80-post seed with a small eval list (try a relative cut such as "score >= 0.6 x top score" or a minimum margin over the next hit), and embed title + body, not the body alone. Do not promise "fallback triggers when results are weak" until that is measured.

### Memory budget implied by the spikes (4 GB WSL cap)

| Component | Measured |
|---|---|
| API JVM (`-Xmx768m`) with ONNX | RSS peak ~550 MB |
| Redpanda `--memory 512M` | 41 MiB after the 100-message round trip (not measured under sustained load) |
| Qdrant | 19 MiB with 6 points |
| MySQL 8 | not measured in Week 0; expect ~400 to 500 MB |
| Redis | not measured |

The `full` profile fits comfortably in 4 GB on these numbers. Re-measure with the ~80-post seed loaded.

## Reproduce

```
cd spikes
mvn test                                   # compatibility smoke tests (needs Docker for the MySQL test)
mvn -q compile && mvn -q dependency:build-classpath -Dmdep.outputFile=cp.txt
# model files: models/all-MiniLM-L6-v2/{model.onnx,tokenizer.json}  (gitignored, see finding 1)
java -Xmx768m -cp "target/classes;$(cat cp.txt)" com.boot4.spikes.Spike1Onnx
docker run -d --name spike-redpanda -p 19092:19092 docker.redpanda.com/redpandadata/redpanda:v26.2.7 redpanda start --mode dev-container --smp 1 --memory 512M --reserve-memory 0M --overprovisioned --node-id 0 --check=false --kafka-addr internal://0.0.0.0:9092,external://0.0.0.0:19092 --advertise-kafka-addr internal://127.0.0.1:9092,external://localhost:19092
java -cp "target/classes;$(cat cp.txt)" com.boot4.spikes.Spike2Redpanda
docker run -d --name spike-qdrant -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.3
java -Xmx768m -cp "target/classes;$(cat cp.txt)" com.boot4.spikes.Spike3Qdrant
```

The classpath separator is `;` because this was run on Windows; use `:` elsewhere.
