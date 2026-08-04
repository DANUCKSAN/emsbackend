# syntax=docker/dockerfile:1.7

FROM eclipse-temurin:17-jdk-jammy@sha256:723151f3fc88ca2060153ee08ab8dbbea7983d6ed6f2622fe440acf178737c94 AS build

RUN apt-get update \
    && apt-get install --yes --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

RUN chmod +x mvnw
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -DskipTests dependency:go-offline

COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -DskipTests clean package

FROM eclipse-temurin:17-jre-jammy@sha256:475d8e96b4b2bfe08999e5e854755c773af1581acdf959a4545d88f0696a2339 AS runtime

RUN groupadd --system --gid 10001 eventhub
RUN useradd --system --uid 10001 --gid 10001 --home-dir /app --create-home --shell /usr/sbin/nologin eventhub

WORKDIR /app

COPY --from=build /workspace/target/eventhub-api.jar /app/eventhub-api.jar
RUN chmod 0444 /app/eventhub-api.jar

LABEL org.opencontainers.image.title="EventHub API" \
      org.opencontainers.image.description="Spring Boot API for the EventHub event management platform" \
      org.opencontainers.image.source="https://github.com/DanSihe/emsbackend"

ENV PORT=8080
ENV JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/urandom -Duser.timezone=UTC"

EXPOSE 8080

USER eventhub

ENTRYPOINT ["java", "-jar", "/app/eventhub-api.jar"]
