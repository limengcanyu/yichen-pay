# syntax=docker/dockerfile:1

# 构建阶段：使用 JDK 21 与 Maven 打包可执行 jar
# 基础镜像固定 digest 保证可重复构建；升级时同步更新 tag 与 digest
FROM maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /workspace

# 依赖下载的韧性（ADR 0109）：CI 里一次 registry 抖动就能让整条流水线变红，只能靠重跑。
# npm 放宽重试次数与退避上限，并关掉 audit/fund 这两次纯装饰性的网络往返。
ENV NPM_CONFIG_FETCH_RETRIES=5 \
    NPM_CONFIG_FETCH_RETRY_MINTIMEOUT=20000 \
    NPM_CONFIG_FETCH_RETRY_MAXTIMEOUT=120000 \
    NPM_CONFIG_AUDIT=false \
    NPM_CONFIG_FUND=false

COPY . .
# frontend-maven-plugin 在 package 阶段构建控制台。
# 只挂 Maven 本地仓库：npm 缓存不做挂载——它寄生在 CI 的 gha 构建缓存里，条目一旦损坏，
# `npm ci` 会在几十秒内稳定失败，而换一个缓存 key 重跑又能过，属于修不了根因、只能重跑的那类抖动；
# 每次干净下载只多几十秒，比一次 5 分钟的误红重跑便宜。
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -DskipTests -Dmaven.wagon.http.retryHandler.count=3 package

# 运行阶段：仅保留 JRE 与 jar，并以非 root 用户运行
# digest 不含 pebble（Go 二进制，会带出 Go stdlib 漏洞）；升级时同步更新 digest
FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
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

# 容器基础时区（ADR 0200）：与 application.yml 的 yichen.schedule.zone 必须一致，
# 否则 cron 型 @Scheduled 会按镜像默认的 UTC 触发（凌晨任务落到营业时段）
ENV TZ=Asia/Shanghai

WORKDIR /app
COPY --from=build /workspace/yichen-pay-app/target/yichen-pay-app-${APP_VERSION}.jar app.jar

USER yichen
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
