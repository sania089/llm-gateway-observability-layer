FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
# Dependencies get their own layer, so a source change does not download them again.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/llm-gateway-*.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre-alpine
# Connects the published package to this repository, which lets CI push it.
LABEL org.opencontainers.image.source="https://github.com/sania089/llm-gateway-observability-layer-"
# The base image lags behind Alpine's security fixes.
RUN apk upgrade --no-cache && addgroup -S gateway && adduser -S -G gateway gateway
WORKDIR /app
# Spring's layers, least often changed first.
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./
RUN mv llm-gateway-*.jar gateway.jar
USER gateway
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=6 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${PORT:-8080}/actuator/health/liveness" || exit 1
# Without this a container under 2 GB gets the serial collector, whose pauses showed up in p95 latency.
ENTRYPOINT ["java", "-XX:+UseG1GC", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "gateway.jar"]
