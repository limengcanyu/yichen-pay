# syntax=docker/dockerfile:1

# 构建阶段：使用 JDK 21 与 Maven 打包可执行 jar
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -DskipTests package

# 运行阶段：仅保留 JRE 与 jar，并以非 root 用户运行
FROM eclipse-temurin:21-jre
ARG APP_VERSION=0.1.0-SNAPSHOT

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 1001 yichen \
    && useradd --system --uid 1001 --gid yichen --create-home yichen

WORKDIR /app
COPY --from=build /workspace/yichen-pay-app/target/yichen-pay-app-${APP_VERSION}.jar app.jar

USER yichen
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
