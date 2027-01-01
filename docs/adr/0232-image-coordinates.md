# ADR 0232：镜像坐标必须单一来源（PostgreSQL digest / Prometheus tag / 部署镜像固定 digest）

## 背景

仓库里的容器镜像坐标是手抄的第二事实，改一边不会让任何构建失败：

| 位置 | 手写内容 | 单一来源 | 漂移后果 |
|---|---|---|---|
| `docker-compose.yml` `services.postgres.image` | `postgres:16-alpine@sha256:f2f9…` | 同一份 PostgreSQL 固定 digest | 只改 compose 或只改 smoke 时，冒烟测试使用的数据库与本地 compose 不是同一版本，CI 仍全绿 |
| `scripts/smoke.sh` `PG_IMAGE` 默认值 | 同上（注释明确写「与 docker-compose.yml 同一个 pinned digest：升级 PostgreSQL 时两处一起改」） | 同上 | 同上 |
| `docker-compose.yml` `services.prometheus.image` | `prom/prometheus:v3.17.0@sha256:…` | Prometheus 镜像 tag | CI / 文档里的 promtool 与 compose 里真正运行的 Prometheus 版本不一致，规则在 A 版本通过不代表 B 版本认可 |
| `.github/workflows/ci.yml` 两处 `docker run --entrypoint promtool prom/prometheus:v3.17.0` | `v3.17.0` | 同上 | 同上 |
| `docs/operations.md` 两条本地 promtool 命令 | `v3.17.0` | 同上 | 本地复现与 CI 版本不一致 |
| `deploy/observability/alerts_test.yml` 文件头注释 | `v3.17.0` | 同上 | 文档/测试注释与实际运行版本脱节 |
| `Dockerfile` 两个 `FROM` 镜像 | `maven:3.9-eclipse-temurin-21@sha256:…`、`eclipse-temurin:21-jre@sha256:…` | 固定 digest 承诺（`docs/security-audit.md` L-3） | 去掉 `@sha256:`、短 digest 或写浮动 tag 都不报错 |
| `docker-compose.yml` 外部服务镜像（postgres / prometheus / grafana） | 三个 `@sha256:…` | 同上 | 新增外部服务只写 `redis:7` 或删掉 digest 不会让任何检查变红 |

## 决策

新增第 75 个校验脚本 `scripts/check_image_coordinates.py`（纯标准库 + PyYAML，只读），把镜像坐标
收敛为单一来源：

- **R1 PostgreSQL digest 一致**：`docker-compose.yml` 的 `services.postgres.image` 与
  `scripts/smoke.sh` 的 `PG_IMAGE="${PG_IMAGE:-...}"` 默认值逐字相等，且都以 `postgres:` 开头并为
  `<repo>:<tag>@sha256:<64 位小写十六进制>`；
- **R2 Prometheus tag 一致**：取 compose `prometheus.image` 去掉 `@sha256:...` 后的
  `prom/prometheus:<tag>`，与 CI（恰好 2 处）、`docs/operations.md`（恰好 2 处）、
  `alerts_test.yml` 文件头注释（恰好 1 处）里的全部 `prom/prometheus:<tag>` 相等；各文件命中次数
  不符（0 次、少一处、多一处）同样判不一致；
- **R3 部署镜像固定 digest**：`Dockerfile` 的每个 `FROM` 镜像（跳过 `--platform=` 等 flag）与
  compose 中所有非 `build` 服务（当前 postgres / prometheus / grafana，共 3 个）都必须满足
  `<repo>:<tag>@sha256:<64 位十六进制>`；compose 缺 postgres / prometheus / grafana 任一锚点也报；
- **R4 自证下限（ADR 0165）**：PostgreSQL 锚点 ≥ 2、Prometheus 引用 ≥ 6（compose 1 + CI 2 + 运维
  文档 2 + 告警测试注释 1）、compose 固定镜像 ≥ 3、Dockerfile 基镜像 ≥ 2、固定 digest 镜像合计 ≥ 5；
  文件缺失 / YAML 解析失败 / 结构不支持 / 低于下限退出码 2，镜像不一致、未固定 digest、锚点命中
  0 次或次数不对退出码 1。

脚本只读仓库文件，不修改任何工件。

## 首跑实测

首跑零既有漂移：PostgreSQL `postgres:16-alpine@sha256:f2f9…` 在 compose 与 smoke 一致；
Prometheus `prom/prometheus:v3.17.0` 在 compose（1 处）、CI（2 处）、运维文档（2 处）、
`alerts_test.yml` 注释（1 处）共 6 处一致；Dockerfile 2 个基镜像 + compose 3 个外部镜像共 5 个
全部固定合法 64 位 sha256 digest。

输出：

```
[OK] 镜像坐标单一来源：PostgreSQL postgres:16-alpine@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d（smoke 同 digest）；Prometheus prom/prometheus:v3.17.0（CI 2 + 运维文档 2 + 告警测试注释 1 + compose 1 = 6 处一致）；Dockerfile 2 个基镜像 + compose 3 个外部镜像（共 5 个）均固定合法 sha256 digest
```

## 反向验证

`/tmp/m184_rev.py`，25 段反向变异（V1–V25）+ 1 段正对照（P1）+ 5 段下限抬高（T1–T5）+ 基线绿
+ 复位后绿（33/33）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | compose PostgreSQL digest 改最后一位 | exit 1 |
| V2 | smoke `PG_IMAGE` digest 改最后一位 | exit 1 |
| V3 | compose PostgreSQL tag `16-alpine`→`17-alpine` | exit 1 |
| V4 | compose postgres 去掉 `@sha256:` | exit 1 |
| V5 | smoke `PG_IMAGE` 去掉 `@sha256:` | exit 1 |
| V6 | compose Prometheus tag `v3.17.0`→`v3.18.0` | exit 1 |
| V7 | CI 第一处 promtool tag 漂移 | exit 1 |
| V8 | CI 第二处 promtool tag 漂移 | exit 1 |
| V9 | 运维文档第一处 promtool tag 漂移 | exit 1 |
| V10 | 运维文档第二处 promtool tag 漂移 | exit 1 |
| V11 | `alerts_test.yml` 注释 promtool tag 漂移 | exit 1 |
| V12 | CI 少一处 promtool 引用 | exit 1 |
| V13 | 运维文档多一处 promtool 引用 | exit 1 |
| V14 | Dockerfile 构建镜像去掉 digest | exit 1 |
| V15 | Dockerfile 运行镜像去掉 digest | exit 1 |
| V16 | Dockerfile digest 只有 63 位 | exit 1 |
| V17 | compose grafana 去掉 digest | exit 1 |
| V18 | compose 新增外部服务 `redis:7`（无 digest） | exit 1 |
| V19 | compose 的 `postgres` 服务被改名 | exit 1 |
| V20 | compose 的 `prometheus` 服务被改名 | exit 1 |
| V21 | smoke 删掉 `PG_IMAGE` 默认值 | exit 1 |
| V22 | 缺失 `Dockerfile` | exit 2 |
| V23 | 缺失 `docker-compose.yml` | exit 2 |
| V24 | compose 缺少 `services` 段 | exit 2 |
| V25 | compose YAML 解析失败 | exit 2 |
| P1 | 正对照：compose 与 smoke 同步升级 PG digest、四处 promtool 同步升级 tag、Dockerfile 基镜像同步改 digest | exit 0 |
| T1–T5 | 五项自证下限逐项抬到 999 | exit 2 |

## 关键取舍

- **只要求外部服务固定 digest，跳过带 `build` 的 compose 服务**：`app` 镜像 `yichen-pay:local`
  是本地构建产物，digest 由构建产生，不应被要求手写；外部服务（postgres / prometheus / grafana）
  必须固定到 64 位 sha256；
- **Prometheus 验 tag 而不是 digest**：compose 保留 digest，而 CI / 文档 / 注释里的 promtool
  只写 tag（`prom/prometheus:v3.17.0`）；把四处统一到同一个仓库 tag 即可保证运行版本一致，
  digest 只在 compose 一处存在，无第二份可比；
- **Prometheus 非 compose 引用数写死为 2 / 2 / 1**：删除或新增一条 promtool 命令会改变锚点数，
  必须显式同步守卫的登记表，避免「删掉一条只剩一条也绿」或「复制出第三条没人看」；
- **PostgreSQL 用整串逐字相等**：compose 与 smoke 必须同 tag 同 digest，不能只比 digest 或只比
  tag，升级 PostgreSQL 主版本时两处一起换；smoke 的 `PORT=18080` 之类覆盖示例不受影响；
- **不扫描 `docs/adr/`、`CHANGELOG.md`、`AGENTS.md`**：它们是历史记录（例如旧版 Prometheus
  tag 的叙述），不是现行部署坐标；
- **自证下限独立于业务不一致**：Dockerfile 基镜像数量不足不塞进问题列表，而是落入 R4 退化检查
  （退出码 2），这样把下限抬高能用 `T2`–`T5` 这类反向用例证明下限真的生效。

## 已知限制

- 只校验仓库内手写的镜像坐标；不解析 `.env` 覆盖、compose override 文件、Kubernetes manifests
  或 CI 之外的外部部署清单；
- 只校验「固定 digest 的形状」而不验证 digest 在镜像仓库真实存在、可拉取或与 tag 指向一致；
  升级镜像后仍需在真实环境 `docker compose pull` / 构建验证；
- `docs/security-audit.md` 里复述的镜像 tag 文案（`maven:3.9-eclipse-temurin-21` 等）未纳入
  本守卫，仍由修订该审计报告时人工同步；
- 新增 Prometheus promtool 命令需要同步 `PROM_TEXT_EXPECTED` 次数，否则会以锚点次数不符报红；
- 不覆盖测试代码里的 `postgres:16-alpine` Testcontainers 镜像名（与部署 digest 不同，
  允许测试用浮动 tag 跟随本地缓存）。
