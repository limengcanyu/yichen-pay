# ADR 0231：服务监听端口必须只有 `server.port` 一份来源

## 背景

`yichen-pay-app/src/main/resources/application.yml` 的 `server.port: 8080` 是应用监听端口的唯一
事实，但这个数字在仓库里被手抄到了十几处，且各自静默失效：

| 工件 | 手写位置 | 改端口不跟着改的后果 |
|---|---|---|
| 镜像 | `Dockerfile` `EXPOSE 8080` | 只是声明，不报错但镜像元数据过期 |
| 编排 | `docker-compose.yml` `- "8080:8080"` 与 app healthcheck `localhost:8080/actuator/health` | 流量送进没人监听的容器端口；healthcheck 一直失败，app 自己活着而 `docker compose up` 卡在等待健康 |
| 观测栈 | `prometheus.yml` `targets: ["app:8080"]`、`alerts.yml` / `alerts_test.yml` 文案 `app:8080` | 抓取失败只表现成 `ServiceDown`，告警文案还把值班引到旧端口 |
| 运行脚本 | `scripts/smoke.sh` 的 `PORT` 默认值与容器端口映射、`scripts/e2e.sh` 的默认 `BASE_URL` | 冒烟 / e2e 默认打旧端口连不上 |
| 契约与文档 | `docs/openapi.yaml` `servers[0].url`、`docs/operations.md`、`README.md`、`docs/sdk.md`、`docs/security-audit.md` | 调用方与运维照文档操作打旧端口 |

`./mvnw verify` 对这些部署工件一无所知；ADR 0211 / 0212 只守 quickstart 与 README 里「带路径的
`localhost:PORT`」，Dockerfile、compose、观测栈、脚本和其余文档都没有守卫。把 `server.port` 从 8080
改成 8081 时，上面任何一处漏改都不会让构建失败。

## 决策

新增第 74 个校验脚本 `scripts/check_server_port.py`（纯标准库 + PyYAML，只读），以
`application.yml` 的 `server.port` 为唯一期望值，逐段核对全部部署与文档锚点：

- **R1 配置单源**：`application.yml` 的 `server.port` 必须是 1..65535 的整数字面量，或
  `${ENV:默认端口}` 占位符且默认端口是整数；取这个值作为期望 `port`；
- **R2 镜像与编排**：`Dockerfile` 的 `EXPOSE` 恰好 1 个端口（允许 `/tcp` 后缀）且等于 `port`；
  `docker-compose.yml` app 的 `ports` 恰好 1 条映射且宿主端口与容器端口都等于 `port`；app
  `healthcheck.test` 里恰好 1 处 `http://localhost:端口/...` 且等于 `port`；
- **R3 观测栈**：`prometheus.yml` 静态 target 里 `app:端口` 恰好 1 个且等于 `port`；
  `alerts.yml` / `alerts_test.yml` 各自恰好 1 处 `app:端口` 且等于 `port`；
- **R4 运行脚本**：`smoke.sh` 的 `PORT="${PORT:-端口}"` 默认值、`-p "...:${PORT}:端口"` 容器端口、
  `e2e.sh` 的 `BASE_URL="${BASE_URL:-http://localhost:端口}"` 各恰好 1 处且等于 `port`；
- **R5 契约与文档**：`openapi.yaml` 的 `servers` 里至少 1 条 localhost / 127.0.0.1 地址且端口等于
  `port`；`docs/operations.md` 6 个精确锚点（共 8 个端口数字）、`README.md` 4 个现行示例锚点、
  `docs/sdk.md` 的 `.baseUrl(...)` 各恰好命中 1 次且捕获的全部端口等于 `port`；
  `docs/security-audit.md` 里每处 `localhost:端口` 都等于 `port`；
- **R6 自证下限（ADR 0165）**：`Dockerfile EXPOSE ≥ 1`、`compose 端口事实 ≥ 3`、`观测 app 端口 ≥ 3`、
  `脚本端口事实 ≥ 3`、`文档端口捕获 ≥ 13`、`OpenAPI localhost 地址 ≥ 1`、`安全审计文档端口 ≥ 3`；
  文件缺失 / YAML 解析失败 / 端口不是整数 / 低于下限退出码 2，任一处不一致或锚点命中 0 / ≥ 2 次
  退出码 1。

脚本只读仓库文件，不修改任何工件。

## 首跑实测

首跑零既有漂移：`server.port=8080`；Dockerfile `EXPOSE 1` 处 / compose `3` 项（宿主端口 + 容器端口 +
healthcheck）/ 观测栈 `app` 端口 `3` 处 / 脚本默认端口 `3` 处 / 文档端口 `13` 处（运维 8 + README 4 +
SDK 1）/ OpenAPI `servers` `1` 处 / 安全审计 `3` 处全部等于 8080。

输出：

```
[OK] 服务端口单一来源：server.port=8080；Dockerfile EXPOSE 1 处 / compose 3 项 / 观测栈 app 端口 3 处 / 脚本默认端口 3 处 / 文档端口 13 处 / OpenAPI servers 1 处 / 安全审计 3 处均一致
```

## 反向验证

`/tmp/m183_rev.py`，30 段反向变异（V1–V30）+ 1 段正对照（P1）+ 7 段下限抬高（T1–T7）+ 基线绿
+ 复位后绿（40/40）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | `application.yml` `server.port` 8080→8081 | exit 1 |
| V2 | `Dockerfile` `EXPOSE 8080`→8081 | exit 1 |
| V3 | compose `"8080:8080"` 宿主端口改 8081 | exit 1 |
| V4 | compose `"8080:8080"` 容器端口改 8081 | exit 1 |
| V5 | compose healthcheck `localhost:8080`→8081 | exit 1 |
| V6 | `prometheus.yml` `["app:8080"]`→`["app:8081"]` | exit 1 |
| V7 | `alerts.yml` 文案 `app:8080`→8081 | exit 1 |
| V8 | `alerts_test.yml` 文案 `app:8080`→8081 | exit 1 |
| V9 | `smoke.sh` `PORT` 默认值 8080→8081 | exit 1 |
| V10 | `smoke.sh` 容器端口映射 8080→8081 | exit 1 |
| V11 | `e2e.sh` 默认 `BASE_URL` 8080→8081 | exit 1 |
| V12 | `openapi.yaml` `servers.url` 8080→8081 | exit 1 |
| V13 | `operations.md` 本地启动表应用地址 8080→8081 | exit 1 |
| V14 | `operations.md` 配置参考 `server.port` 表 8080→8081 | exit 1 |
| V15 | `operations.md` smoke 宿主默认值句 8080→8081 | exit 1 |
| V16 | `operations.md` smoke 容器内端口句 8080→8081 | exit 1 |
| V17 | `operations.md` context-path healthcheck 表 8080→8081 | exit 1 |
| V18 | `operations.md` Prometheus curl 示例 8080→8081 | exit 1 |
| V19 | `operations.md` 排障容器内端口 8080→8081 | exit 1 |
| V20 | `operations.md` 排障不要填 `127.0.0.1:8080`→8081 | exit 1 |
| V21 | `README.md` `.baseUrl(...)` 8080→8081 | exit 1 |
| V22 | `README.md` 启动后访问地址 8080→8081 | exit 1 |
| V23 | `README.md` `BASE_URL` 示例 8080→8081 | exit 1 |
| V24 | `README.md` e2e 默认地址注释 8080→8081 | exit 1 |
| V25 | `docs/sdk.md` `.baseUrl(...)` 8080→8081 | exit 1 |
| V26 | `docs/security-audit.md` 一处 `localhost:8080`→8081 | exit 1 |
| V27 | `Dockerfile` 删掉 `EXPOSE` | exit 1 |
| V28 | `application.yml` `server.port` 改成非数字 `auto` | exit 2 |
| V29 | `application.yml` `server.port` 改成越界 `70000` | exit 2 |
| V30 | 缺失 `application.yml` | exit 2 |
| P1 | 正对照：13 个工件里的独立 `8080` 同步改成 8081 | exit 0 |
| T1–T7 | 七项自证下限逐项抬到 999 | exit 2 |

## 关键取舍

- **单源取 `application.yml` 而不是环境变量**：`${ENV:默认端口}` 只取冒号后的默认端口；实际部署
  可覆盖 `PORT`（compose / smoke 宿主端口）或 `SERVER_PORT`，但镜像内监听端口必须与默认值一致，
  否则 healthcheck 与抓取在默认部署下直接失灵；
- **文档锚点精确匹配，不做全局数字扫描**：`docs/operations.md` 与 `README.md` 里存在合法的覆盖
  示例（`PORT=18080`、前端代理 `5173`、e2e 连 `18080`）以及历史数量叙述（1080 / 1099 等），
  全局替换数字会误伤；精确锚点要求恰好命中 1 次，命中 0 次或 ≥ 2 次都报出；
- **安全审计文档用全量 `localhost:端口` 扫描**：该文档里所有 `localhost:端口` 都是「验证命令」的
  现行地址，没有覆盖示例，全量扫描能覆盖换行新增的命令；
- **compose 同时检查宿主端口与容器端口**：只改宿主端口或只改容器端口都会让流量落到无人监听的
  端口，两个数都必须等于 `server.port`；
- **观测栈把告警文案纳入**：`app:8080` 出现在告警 description 与测试期望文案里，改端口时若只改
  prometheus target 不改文案，值班照告警仍会看到旧端口；
- **不把 `scripts/smoke.sh` 的 `PORT=18080` 覆盖示例纳入守卫**：它是显式用法示例，不是默认值。

## 已知限制

- 只核对仓库内手写的默认端口与文档现行示例；不解析 Docker Compose 覆盖文件（`*-override.yml`）、
  用户自定义 `.env`、Kubernetes manifests 或反向代理配置；
- `docs/operations.md` / `README.md` 新增端口示例不会被自动发现，若将来再加一处现行端口说明，
  需要同步扩充 `DOC_ANCHORS` 登记表；
- 不校验端口是否被宿主机占用、不执行 `docker compose config` 或健康检查；改动端口后仍需在真实
  环境跑一遍 `scripts/smoke.sh` 与 `scripts/e2e.sh`；
- 控制台开发代理端口（5173）与 `load-test.js` 默认地址等剩余手抄面由后续 M186 / ADR 0234 补齐。
- 仅覆盖 `api` / 应用端口，不覆盖 PostgreSQL 端口（5432）、控制台开发代理端口（5173）或其他
  辅助服务的端口约定。
