# syntax=docker/dockerfile:1
# 모든 백엔드 서비스가 함께 쓰는 Dockerfile 입니다.
# 사용: docker build --build-arg MODULE=order-service -t opstalk/order-service .
# (보통은 직접 쓰지 않고 infra/docker-compose.yml 이 서비스마다 MODULE 을 넘겨 빌드합니다)

# ── 1단계: 빌드 ─────────────────────────────────────────
FROM eclipse-temurin:21-jdk AS build
ARG MODULE
WORKDIR /workspace

# Gradle 설정만 먼저 복사해 래퍼를 받아 둠 (소스가 바뀌어도 이 층은 캐시됨)
COPY gradlew settings.gradle build.gradle gradle.properties ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --version > /dev/null

COPY common common
COPY ${MODULE} ${MODULE}
# settings.gradle 이 모든 모듈을 include 하므로 다른 모듈의 빌드 파일도 필요
COPY gateway/build.gradle              gateway/
COPY order-service/build.gradle        order-service/
COPY stock-service/build.gradle        stock-service/
COPY notification-service/build.gradle notification-service/
COPY agent-service/build.gradle        agent-service/
COPY readmodel-projector/build.gradle  readmodel-projector/
COPY simulator/build.gradle            simulator/

RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :${MODULE}:bootJar -x test --no-daemon --console=plain

# ── 2단계: 실행 ─────────────────────────────────────────
FROM eclipse-temurin:21-jre
ARG MODULE
WORKDIR /app
RUN useradd --system --uid 1001 app
COPY --from=build /workspace/${MODULE}/build/libs/app.jar app.jar
USER app

# 메모리는 compose 의 JAVA_TOOL_OPTIONS 로 조절
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
