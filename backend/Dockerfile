# StressGuard backend image. Build context is this folder (backend/).
#
#   docker build -t stressguard-backend:local backend
#
# The image holds NO secrets and NO settings values. Everything comes from environment
# variables at run time (see documentation/DEPLOYMENT.md and .env.example).
#
# Tests are NOT run during the image build: they need a Docker daemon (Testcontainers).
# Run them with `mvn verify` before you build the image.

# ---- stage 1: build the jar ------------------------------------------------------------
FROM maven:3-eclipse-temurin-21-alpine AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
# The cache mount keeps downloaded Maven libraries between builds. It is not part of the image.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -Dmaven.test.skip=true package \
 && cp "$(ls target/stressguard-backend-*.jar | grep -v '\.original$' | head -n 1)" /build/app.jar

# ---- stage 2: run it -------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine
# A normal user with no shell and no home folder. The application never runs as root.
RUN addgroup -S -g 10001 app && adduser -S -D -H -u 10001 -G app -s /sbin/nologin app
WORKDIR /app
COPY --from=build --chown=10001:10001 /build/app.jar /app/app.jar
USER 10001:10001

# The application listens on $PORT (default 8080), see application.yml.
EXPOSE 8080

# Liveness only: answers 200 when the web server is up. It shows no details (management.endpoint.health.show-details=never).
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${PORT:-8080}/actuator/health" || exit 1

# Exec form: java is process 1 and receives SIGTERM, so Spring's graceful shutdown works.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
