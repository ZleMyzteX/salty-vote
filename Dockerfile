ARG NODE_VERSION=22
ARG JAVA_VERSION=21
ARG SPRING_PROFILES_ACTIVE=prod

# Build stages run on the host architecture to avoid QEMU emulation when
# cross-compiling for linux/amd64 on Apple Silicon. The JAR and frontend
# build output are platform-independent so this is always safe.
FROM --platform=$BUILDPLATFORM node:${NODE_VERSION}-alpine AS frontend-build
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm \
    npm ci --prefer-offline
COPY frontend/ .
RUN npm run build

FROM --platform=$BUILDPLATFORM eclipse-temurin:${JAVA_VERSION}-jdk AS backend-build
WORKDIR /app
COPY gradle gradle
COPY gradlew build.gradle.kts settings.gradle.kts ./
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew dependencies --no-daemon
COPY src src
COPY --from=frontend-build /frontend/build/ src/main/resources/static/
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon -PskipFrontend

FROM eclipse-temurin:${JAVA_VERSION}-jre-alpine
ARG SPRING_PROFILES_ACTIVE
RUN addgroup -S -g 1001 appgroup && adduser -S -u 1001 -G appgroup appuser
WORKDIR /app
COPY --from=backend-build --chown=appuser:appgroup /app/build/libs/*.jar app.jar
USER appuser
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/actuator/health || exit 1
ENV SPRING_PROFILES_ACTIVE=${SPRING_PROFILES_ACTIVE}
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Duser.timezone=UTC -Djava.security.egd=file:/dev/./urandom"
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
