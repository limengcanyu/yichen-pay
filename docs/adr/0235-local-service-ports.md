# ADR 0235：本地辅助服务端口必须单一来源——PostgreSQL / Prometheus / Grafana 的映射、连接串、数据源与文档入口

## 背景

ADR 0231 / 0234 把应用监听端口（`server.port`）、控制台开发端口（`vite.config.ts`）、压测默认地址与
相关文档锚点收敛到 `check_server_port.py`，但明确把本地辅助服务端口留在判据外。盘点仓库里的
现行引用，PostgreSQL 5432、Prometheus 9090、Grafana 3000 仍各自手抄，改动任一处都不会让构建失败：

| 位置 | 手抄内容 | 不跟着改的后果 |
|---|---|---|
| `docker-compose.yml` `postgres` / `prometheus` / `grafana` | 各一条 `"127.0.0.1:<宿主>:<容器>"` 端口映射 | 改宿主端口漏改本地连接串 / 文档，开发者连旧端口；改容器端口漏改容器内连接串，应用连不上库、Grafana 数据源连不上 Prometheus；去掉 `127.0.0.1:` 或改成 `0.0.0.0:` 会让数据库 / 观测栈对局域网暴露，所有检查仍绿 |
| `docker-compose.yml` `app.environment.DB_URL` | `jdbc:postgresql://postgres:5432/yichen` | 容器内应用连旧容器端口或旧服务名，启动即连接失败；`check_server_port.py` 只看应用对外端口，不看数据库连接串 |
| `yichen-pay-app/src/main/resources/application.yml` | 默认 `spring.datasource.url` `jdbc:postgresql://localhost:5432/yichen` | 本地 `spring-boot:run` 与测试连旧宿主端口，只在运行期报连接拒绝，编译与静态检查全绿 |
| `scripts/smoke.sh` | `DB_URL="jdbc:postgresql://${DB_NAME}:5432/yichen"` | 冒烟容器连不进自己起的数据库，脚本失败却看起来像镜像问题 |
| `deploy/observability/grafana/provisioning/datasources/prometheus.yml` | `url: http://prometheus:9090` | Grafana 数据源指向旧容器端口，面板无数据但 Grafana / Prometheus 容器都健康；`check_observability_wiring.py` 只比容器端口与 compose，不覆盖宿主端口、文档与 PostgreSQL |
| `docs/operations.md` | 配置参考 `spring.datasource.url` 默认值、本地启动表 Prometheus / Grafana 入口、排障句 `http://prometheus:9090` | 运维照文档打开错误地址、照默认连接串排查错端口；`check_server_port.py` 只锚定应用端口，不覆盖这三类行 |

同时发现 `docs/operations.md` 开头「三个端口都只绑 `127.0.0.1`，不对局域网暴露」的表述把应用 `8080`
也算了进去（实际 compose 将 `8080` 对外发布，安全审计已将其记为已知边界），本轮顺手把这句话改为
只指 PostgreSQL / Prometheus / Grafana 三个辅助服务，并避免再手抄端口数字。

ADR 0232 已守镜像坐标（compose 外部镜像 digest 与 tag）、ADR 0231 / 0234 已守应用端口，但没有任何
守卫把上述辅助服务端口与绑定范围放在一起比对。

## 决策

新增第 76 个脚本 `scripts/check_local_service_ports.py`，只读仓库文件，把三个本地辅助服务的端口
与绑定范围收敛为单一来源，判定分五段：

- **R1 compose 端口映射**：`docker-compose.yml` 的 `postgres` / `prometheus` / `grafana` 各自
  `ports` 必须恰好 1 条；解析为 `127.0.0.1:<宿主端口>:<容器端口>`，宿主端口与容器端口相等（本地
  辅助服务 1:1 映射）且都在 1..65535，绑定地址必须是 `127.0.0.1`。服务缺失、YAML 解析失败、端口
  不是整数或越界按解析退化退出码 2；映射缺失 / 多条 / 绑定的不是 `127.0.0.1` / 宿主与容器不相等
  退出码 1；
- **R2 PostgreSQL 连接**：`application.yml` 的默认 `spring.datasource.url` 恰好命中 1 次，端口等于
  compose `postgres` 宿主端口；compose `app` 的 `DB_URL` 主机必须是服务名 `postgres`、端口等于
  `postgres` 容器端口；`scripts/smoke.sh` 的 `DB_URL` 恰好命中 1 次、端口等于 `postgres` 容器端口；
- **R3 Grafana 数据源**：`deploy/observability/grafana/provisioning/datasources/prometheus.yml` 的
  `datasources` 恰好 1 条，`url` 主机必须是服务名 `prometheus`、端口等于 compose `prometheus`
  容器端口；
- **R4 运维文档锚点**：`docs/operations.md` 的四个精确锚点各恰好命中 1 次——
  配置参考 `spring.datasource.url` 行（PostgreSQL 宿主端口）、本地启动表 Prometheus 行与 Grafana 行
  （各自宿主端口）、排障句 `http://prometheus:端口`（Prometheus 容器端口）；
- **R5 自证下限（ADR 0165）**：服务 ≥ 3、端口事实（宿主 + 容器）≥ 6、绑定 `127.0.0.1` 的服务 ≥ 3、
  消费者端口 ≥ 8；任一项不足或解析退化退出码 2，锚点命中 0 / ≥ 2 次或端口不一致退出码 1。

当前接入位置是 CI 的 docs job，紧随 `check_server_port.py` 之后、位于安装文档依赖之后（脚本
`import yaml`，需在 `pip install -r requirements-docs.txt` 之后运行），并同步登记
`docs/operations.md` 与校验脚本登记簿；脚本总数由 75 变为 76。

## 首跑实测

首跑零既有漂移（`postgres` 5432、`prometheus` 9090、`grafana` 3000 均为 `127.0.0.1` 1:1 映射；
3 个服务均绑定 `127.0.0.1`，8 处消费者一致），输出：

```
[OK] 辅助服务端口单一来源：postgres 127.0.0.1:5432→5432 / prometheus 127.0.0.1:9090→9090 / grafana 127.0.0.1:3000→3000；3 个服务均绑定 127.0.0.1，8 处消费者一致（应用默认连接串 / compose DB_URL / smoke DB_URL / Grafana 数据源 / 运维文档锚点）
```

## 反向验证

`/tmp/m187_rev.py`，34 段检查全部通过（基线 1 段 + V1–V25 共 25 段 + P1–P3 正对照 3 段 + T1–T4
下限抬高 4 段 + 复位 1 段）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | `docker-compose.yml` postgres 宿主端口 5432→5433 | exit 1 |
| V2 | `docker-compose.yml` postgres 容器端口 5432→5433 | exit 1 |
| V3 | `docker-compose.yml` postgres 映射去掉 `127.0.0.1` 绑定 | exit 1 |
| V4 | `docker-compose.yml` postgres 绑定 `0.0.0.0` | exit 1 |
| V5 | `docker-compose.yml` prometheus 宿主端口 9090→9091 | exit 1 |
| V6 | `docker-compose.yml` prometheus 容器端口 9090→9091 | exit 1 |
| V7 | `docker-compose.yml` grafana 宿主端口 3000→3001 | exit 1 |
| V8 | `docker-compose.yml` grafana 容器端口 3000→3001 | exit 1 |
| V9 | `application.yml` 默认连接串端口 5432→5433 | exit 1 |
| V10 | compose `app` `DB_URL` 端口 5432→5433 | exit 1 |
| V11 | compose `app` `DB_URL` 主机 `postgres`→`db` | exit 1 |
| V12 | `scripts/smoke.sh` `DB_URL` 端口 5432→5433 | exit 1 |
| V13 | Grafana 数据源端口 9090→9091 | exit 1 |
| V14 | Grafana 数据源主机 `prometheus`→`prom` | exit 1 |
| V15 | 运维文档 `spring.datasource.url` 行 5432→5433 | exit 1 |
| V16 | 运维文档 Prometheus 本地入口 9090→9091 | exit 1 |
| V17 | 运维文档 Grafana 本地入口 3000→3001 | exit 1 |
| V18 | 运维文档排障 `http://prometheus:9090`→9091 | exit 1 |
| V19 | 运维文档 Prometheus 锚点重复出现 | exit 1 |
| V20 | compose postgres 端口映射删空 | exit 1 |
| V21 | compose postgres 端口非整数 | exit 2 |
| V22 | 缺失 `application.yml` | exit 2 |
| V23 | `application.yml` 默认连接串路径 `yichen`→`other` | exit 1 |
| V24 | compose `app` `DB_URL` 置空 | exit 1 |
| V25 | Grafana 数据源 `url` 置空 | exit 1 |
| P1 | 正对照：PostgreSQL 5432→5433 在 compose / `application.yml` / `smoke.sh` / `operations.md` 同步 | exit 0 |
| P2 | 正对照：Prometheus 9090→9091 在 compose / Grafana 数据源 / `operations.md` 同步 | exit 0 |
| P3 | 正对照：Grafana 3000→3001 在 compose / `operations.md` 同步 | exit 0 |
| T1 | `MIN_SERVICES` 抬到 999 | exit 2 |
| T2 | `MIN_SERVICE_PORT_FACTS` 抬到 999 | exit 2 |
| T3 | `MIN_BOUND_SERVICES` 抬到 999 | exit 2 |
| T4 | `MIN_CONSUMERS` 抬到 999 | exit 2 |

## 关键取舍

- **新增独立脚本而不扩展 `check_server_port.py`**：应用端口与辅助服务端口虽然都是「端口」，但
  辅助服务多了绑定范围（必须 `127.0.0.1`）、宿主 / 容器两侧与各自的消费者，且要读取 compose
  多服务、Grafana provisioning 与 `application.yml` 三类 YAML；独立脚本便于把 R1–R5 分别落在
  这些工件上，也避免 `check_server_port.py` 从「应用监听端口」扩成无所不包；
- **1:1 映射作为不变量**：`postgres` / `prometheus` / `grafana` 在当前本地编排里宿主与容器端口
  相同，且 Grafana 容器端口没有仓库内第二个消费者（不像 PostgreSQL 有 `app` / smoke 连接串、
  Prometheus 有 Grafana 数据源）；要求宿主 == 容器才能让只改容器侧的变异（V2 / V6 / V8）也变红，
  而不是静默通过；
- **绑定范围纳入判据**：端口一致但写成 `"5432:5432"` 或 `"0.0.0.0:..."` 时，本地数据库 / 观测栈
  会对局域网暴露，安全审计 M-3 的承诺落空；因此把绑定地址必须为 `127.0.0.1` 作为 R1 的
  业务不一致退出码 1（不是解析退化）；
- **Git 历史与安全审计里的历史 5432 不作为锚点**：`docs/security-audit.md` 中「原先将 5432 发布到
  所有网卡」属于历史叙述，不随当前端口变化；守卫只锚定现行 `docker-compose.yml`、应用默认连接串、
  冒烟脚本、Grafana 数据源与 `docs/operations.md` 的四类现行位置，新增位置需显式登记。

## 已知限制

- 只做静态核对，不实际启动 compose、不执行 `psql` / Prometheus / Grafana 连通性测试；端口同步
  后仍需要真跑一次 `docker compose up` 验证映射可用；
- 不覆盖 `docker-compose.yml` 里 `app` 自身端口的绑定范围（应用 `8080` 对外发布是既有边界，
  由安全审计记录，`check_server_port.py` 只守端口数值），也不覆盖 `postgres` 之外的 profile
  服务或未来新增的辅助服务（新增时需同步扩充 `SERVICES` 与 `DOC_ANCHORS`）；
- 运维文档只锚定四个精确句式；`docs/operations.md` 其他位置的辅助服务端口说明（如历史叙述、
  排障示例）不在判据内，新增现行入口时要补锚点；
- 不校验 `docs/operations.md` 开头的绑定范围散文（该句已改为不带端口数字的描述），绑定事实仍由
  R1 的 compose 映射与 R4 的文档入口锚点共同约束。
