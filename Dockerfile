# syntax=docker/dockerfile:1.7

FROM eclipse-temurin:22-jdk-jammy@sha256:d8e6ba486df17bf758888d2b1b608133d1eedca8daf69d3fc6bf78d8be81e07e AS build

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

FROM eclipse-temurin:22-jre-jammy@sha256:dbcae8b5dd4d63f81739a538ec2c09797735f04a21d814f9071b62f018326043 AS runtime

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
