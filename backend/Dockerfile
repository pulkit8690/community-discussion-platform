# syntax=docker/dockerfile:1
#
# The API image. Build context is the REPOSITORY ROOT (the model fetch script lives in scripts/):
#   docker build -f backend/Dockerfile -t community-discussion/api:local .
#
# Stages:
#   build   Temurin 21 JDK + the Maven wrapper -> the Spring Boot jar (tests are run by CI and `./mvnw verify`, not here)
#   model   downloads all-MiniLM-L6-v2 with scripts/fetch-model.sh, which VERIFIES the SHA-256 of model.onnx and tokenizer.json
#   run     Temurin 21 JRE; the model is baked in, and a warm-up embedding at build time bakes in the tokenizer natives
#           (~/.djl.ai, about 14 MB), so a fresh container never downloads anything and its first search is fast.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline
COPY backend/src src
RUN ./mvnw -B -ntp -o -DskipTests package && mv target/discussion-backend-*.jar /app.jar

FROM debian:bookworm-slim AS model
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/*
COPY scripts/fetch-model.sh /fetch-model.sh
# (sed: a Windows checkout without the .gitattributes rule would hand bash a CRLF script)
RUN sed -i 's/\r$//' /fetch-model.sh && MODEL_DIR=/models bash /fetch-model.sh

FROM eclipse-temurin:21-jre AS run
RUN useradd --system --create-home --uid 10001 app
COPY --from=model --chown=app:app /models /opt/models
COPY --from=build --chown=app:app /app.jar /app/app.jar
USER app
WORKDIR /app
# one embedding at build time: extracts the tokenizer native library into /home/app/.djl.ai (kept in this layer)
RUN java -Xmx768m -Duser.timezone=UTC -Dloader.main=com.community.discussion.indexing.ModelWarmup \
    -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher /opt/models

ENV TZ=UTC \
    MODEL_DIR=/opt/models \
    SPRING_PROFILES_ACTIVE=local \
    SEARCH_INDEXING_ENABLED=true
EXPOSE 8080
# -Xmx768m: the heap of the plan (the ONNX model runs in this JVM); the container limit in compose leaves room for native memory
ENTRYPOINT ["java", "-Xmx768m", "-XX:+ExitOnOutOfMemoryError", "-Duser.timezone=UTC", "-jar", "/app/app.jar"]
