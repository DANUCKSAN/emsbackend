# syntax=docker/dockerfile:1.7

FROM eclipse-temurin:25-jdk-jammy@sha256:0348e7b24ad4479cf35927b750671bb4b78465c303003b08536f6f2fa6f180cd AS build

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

FROM eclipse-temurin:25-jre-jammy@sha256:b8ba5fca9d88b6ecc3a46c8e75b744f84aca9a9d08587901b5ab480baf641ab5 AS runtime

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
