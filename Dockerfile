# syntax=docker/dockerfile:1

# 构建阶段：使用 JDK 21 与 Maven 打包可执行 jar
# 基础镜像固定 digest 保证可重复构建；升级时同步更新 tag 与 digest
FROM maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /workspace
COPY . .
# frontend-maven-plugin 在 package 阶段构建控制台，npm 缓存单独挂载避免重复下载
RUN --mount=type=cache,target=/root/.m2 \
    --mount=type=cache,target=/root/.npm \
    mvn -B -DskipTests package

# 运行阶段：仅保留 JRE 与 jar，并以非 root 用户运行
# digest 不含 pebble（Go 二进制，会带出 Go stdlib 漏洞）；升级时同步更新 digest
FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
ARG APP_VERSION=0.1.0-SNAPSHOT

# 基础镜像的 Ubuntu 包落后于安全更新，安装 curl 时一并升级（修复 glibc 等 CVE）；
# 基础镜像另带一份不受 dpkg 管理的 /usr/bin/pebble（Go 二进制），本镜像不使用，删除以消除 Go stdlib CVE
RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install -y --no-install-recommends curl \
    && rm -f /usr/bin/pebble \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 1001 yichen \
    && useradd --system --uid 1001 --gid yichen --create-home yichen

WORKDIR /app
COPY --from=build /workspace/yichen-pay-app/target/yichen-pay-app-${APP_VERSION}.jar app.jar

USER yichen
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
