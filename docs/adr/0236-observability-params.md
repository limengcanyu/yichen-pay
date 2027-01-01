# ADR 0236：观测栈运行参数必须单一来源——compose profile、Prometheus 抓取间隔、Grafana 匿名只读与管理员默认口令

## 背景

ADR 0148 校验了 `deploy/observability/` 与 `docker-compose.yml` 之间的拓扑引用（数据源 uid、
host:port、卷挂载、`--config.file` / `rule_files`、`${ENV}`、`job` 标签），并在「不做什么」里明确
留下一条：**不校验 Prometheus 的 `scrape_interval`、`retention` 这类取值**。继续盘点现行观测栈
运行参数，仍有四处各自手抄，改动任一侧都不会让任何构建失败：

| 位置 | 手抄内容 | 不跟着改的后果 |
|---|---|---|
| `docker-compose.yml` `prometheus` / `grafana` 的 `profiles` | 各写一份 `profiles: ["observability"]` | compose 改 profile 名后，`docker compose --profile observability up` 仍然成功，只是两个观测服务不在该 profile 下、根本不会启动；`/actuator/health` 与应用都正常，表现成面板空 / 告警不响，没有任何报错 |
| `deploy/observability/prometheus.yml` | `global.scrape_interval: 15s`、`evaluation_interval: 15s` | 抓取 / 评估间隔改大改小后，`docs/operations.md` 仍写「抓取间隔 15 秒」；告警评估延迟与面板分辨率的口径与文档不一致，且 `check_observability_wiring.py` 只解析引用不读取值 |
| `docker-compose.yml` `grafana.environment` | `GF_AUTH_ANONYMOUS_ENABLED: "true"`、`GF_AUTH_ANONYMOUS_ORG_ROLE: Viewer` | 文档启动表承诺「总览面板，匿名只读」；角色改成 `Editor` / `Admin` 时匿名访问从只读变成可改面板（安全边界倒退），文档仍写只读；关闭匿名后文档承诺的只读入口又打不开 |
| `docker-compose.yml` `grafana.environment` 与 `docs/operations.md` | `${GRAFANA_ADMIN_PASSWORD:-admin}` 与「管理员密码取 `GRAFANA_ADMIN_PASSWORD`，未设置时为 `admin`，仅限本地」 | 变量名改掉后运维仍照文档设置旧变量，以为改掉了默认口令，实际 Grafana 继续用默认 `admin`；默认值改了而文档不跟着改，运维照文档排查 / 登录会用错口令 |

`check_docs_env_names.py` 只扫描 `YICHEN_*` / `STRIPE_*`，不覆盖 `GRAFANA_ADMIN_PASSWORD`；
`check_observability_wiring.py` 只校验引用；因此这些取值没有任何守卫。

## 决策

新增第 77 个脚本 `scripts/check_observability_params.py`，只读仓库文件，按五段判定：

- **R1 profile 单源**：`docker-compose.yml` 的 `prometheus` / `grafana` 各自 `profiles` 必须恰好是
  1 个非空字符串，且两者相等，取它作为唯一 profile 名；`docs/operations.md` 的三条精确锚点——
  启动命令 `docker compose --profile <name> up -d --build`、默认不启动说明
  `不带 \`--profile <name>\``、排障命令 `` `compose --profile <name> up` ``——各恰好命中 1 次且
  profile 名相同。服务缺失、YAML 解析失败按解析退化退出码 2；`profiles` 缺失 / 空列表 / 多条 /
  两服务不一致 / 文档锚点缺失、重复或写错退出码 1；
- **R2 Prometheus 抓取间隔**：`prometheus.yml` 的 `global.scrape_interval` 与
  `global.evaluation_interval` 必须是合法的正 Prometheus 时长（整数 + `ms/s/m/h/d/w/y`，解析为
  精确有理数秒；非法 / 缺失 / ≤0 按解析退化退出码 2）；`docs/operations.md` 的「抓取间隔 N 秒」
  恰好命中 1 次，换算为秒后等于 `scrape_interval`（支持 `1m` ↔ 文档 `60 秒` 这类单位等价）；
- **R3 Grafana 匿名只读**：`grafana.environment` 必须存在 `GF_AUTH_ANONYMOUS_ENABLED` 且值为真、
  `GF_AUTH_ANONYMOUS_ORG_ROLE` 必须严格等于 `Viewer`；`docs/operations.md` 的 Grafana 启动表行
  （说明「总览面板，匿名只读」）恰好命中 1 次；缺任一环境变量、角色不是 `Viewer`（大小写也严格）
  或文档说明不匹配退出码 1；
- **R4 Grafana 管理员默认口令**：`grafana.environment.GF_SECURITY_ADMIN_PASSWORD` 必须是
  `${ENV:-默认值}` 形态；`docs/operations.md` 的「Grafana 管理员密码取 `ENV`，未设置时为
  `默认值`，仅限本地。」恰好命中 1 次，变量名与默认值分别等于 compose 读到的两项；写成字面量、
  缺变量、变量名或默认值不一致、锚点命中 0 / ≥ 2 次退出码 1；
- **R5 自证下限（ADR 0165）**：服务 ≥ 2、profile 文档锚点 ≥ 3、参数事实 ≥ 7、文档锚点 ≥ 6；
  任一不足或解析退化退出码 2，不一致退出码 1。

脚本使用 `yaml.safe_load` 解析 compose 与 `prometheus.yml`，兼容 `environment` 的映射与
`NAME=value` 列表写法；接入位置为 CI 的 docs job，放在 `check_local_service_ports.py` 之后、安装
文档依赖之后（脚本 `import yaml`）。同步登记 `docs/operations.md` 与校验脚本登记簿，脚本总数由
76 变为 77。

## 首跑实测

首跑零既有漂移（profile=`observability`，2 个服务 / 3 处文档命令；Prometheus 抓取与评估间隔均
`15s`、文档「抓取间隔 15 秒」；Grafana 匿名只读 `Viewer`；管理员默认口令 `admin` 由
`GRAFANA_ADMIN_PASSWORD` 覆盖；7 项参数事实 / 6 处文档锚点一致），输出：

```
[OK] 观测栈运行参数单一来源：profile=observability（2 个服务、3 处文档命令）；Prometheus 抓取间隔 15s（评估间隔 15s，文档 15 秒）；Grafana 匿名只读 Viewer；管理员默认口令 admin（GRAFANA_ADMIN_PASSWORD）；7 项参数事实 / 6 处文档锚点一致
```

## 反向验证

`/tmp/m188_rev.py`，47 段检查全部通过（基线 1 段 + V1–V38 + P1–P3 正对照 3 段 + T1–T4 下限抬高
4 段 + 复位 1 段）：

| # | 变异 | 期望 |
|---|---|---|
| V1–V5 | compose profile：prometheus 改名、grafana 改名、多一项、缺 `profiles`、空列表 | exit 1 |
| V6–V10 | 文档三条 `--profile` 锚点分别写错、启动命令去掉 `--profile`、启动命令重复 | exit 1 |
| V11–V18 | 抓取间隔 15s→30s、非法 `fifteen`、`0s`、文档改 20 秒、删 `evaluation_interval`、`evaluation_interval: foo`、文档抓取句缺失 / 重复 | 非法为 exit 2，其余 exit 1 |
| V19–V25 | Grafana 匿名开关改 false / 缺失、角色改 `Editor` / `viewer` / 缺失、文档匿名只读说明改词 / 行重复 | exit 1 |
| V26–V33 | 管理员密码变量改名、默认值改 `secret`、写成字面量、缺变量、文档变量改名、文档默认口令改 `123456`、文档句缺失 / 重复 | exit 1 |
| V34–V38 | 缺失 compose / `prometheus.yml` / `operations.md`、grafana 服务改名、`prometheus.yml` YAML 语法错误 | exit 2 |
| P1 | 正对照：`scrape_interval: 1m` + 文档「抓取间隔 60 秒」单位等价 | exit 0 |
| P2 | 正对照：profile 同步 `observability`→`obs`（compose 两服务 + 文档三处） | exit 0 |
| P3 | 正对照：管理员口令变量与默认值同步改 `GRAFANA_PASS` / `secret` | exit 0 |
| T1–T4 | `MIN_SERVICES` / `MIN_PROFILE_ANCHORS` / `MIN_VALUE_FACTS` / `MIN_DOC_ANCHORS` 抬到 999 | exit 2 |

## 关键取舍

- **新增脚本而不扩展 `check_observability_wiring.py`**：ADR 0148 的脚本是行级解析 compose 的
  拓扑引用（如 `${NAME}` 与 job 名），本轮读的是 YAML 结构与取值（`profiles` 列表、
  `global` 时长、`environment` 键值），并比对运维文档的三类新锚点；独立脚本让「引用是否闭合」与
  「取值是否对得上文档」各守一维，也回应了 ADR 0148 已知限制中「不校验取值」的留白；
- **profile 名从 compose 派生而非写死 `observability`**：单一来源是 compose 的 `profiles`，文档
  三处命令跟着它走；同步把 compose 与文档都改成 `obs` 时守卫应绿（P2 正对照），而不是再养一份
  「必须是 observability」的常量；
- **抓取间隔按精确有理数换算秒**：`ms/s/m/h/d/w/y` 都用 `Fraction` 换算，支持 `1m` 与文档
  `60 秒` 等价（P1 正对照）；不做浮点近似，也不解析 `1h30m` 这类复合写法，遇到不支持格式直接
  按解析退化退出码 2，避免默默算错；
- **Grafana 匿名角色严格等于 `Viewer`**：Grafana 角色是大小写敏感的枚举（`Viewer` / `Editor` /
  `Admin`），只接受精确 `Viewer`；这个取值直接对应文档「匿名只读」的安全承诺，写错或降级都要红；
- **管理员口令只比变量名与默认值，不执行 Grafana**：compose 写 `${GRAFANA_ADMIN_PASSWORD:-admin}`
  时变量名与默认值正是运维会照着做的两件事；守卫不模拟 Grafana 的环境变量解析，也不把默认口令
  当成生产推荐值。

## 已知限制

- 只做静态核对，不实际执行 `docker compose --profile observability up`、不启动 Grafana / Prometheus
  验证参数生效；发现不一致仍需真跑一次观测栈确认；
- 不覆盖 `--storage.tsdb.retention.time=7d`（当前运维文档没有复述该值，属于 compose 单点配置），
  也不覆盖 Grafana 的其他 `GF_*` 开关（如 `GF_USERS_ALLOW_SIGN_UP`）；
- `evaluation_interval` 只校验存在、合法正时长，不要求与 `scrape_interval` 相等，也没有文档锚点；
  只改评估间隔不会触发本脚本；
- `docs/operations.md` 只锚定三条 `--profile` 命令 / 说明、「抓取间隔 N 秒」、Grafana 启动表行
  与管理员密码句；`docs/adr/` 与 `CHANGELOG.md` 里的历史 `observability` / `15 秒` 叙述不更新，
  也不在扫描范围；
- 抓取间隔解析只支持整数 + 单单位（`ms/s/m/h/d/w/y`），文档只接受「N 秒」整句；若以后改成
  `1m30s` 或文档换成毫秒 / 分钟表述，需要同步扩展解析器与锚点；
- 不校验 `GF_SECURITY_ADMIN_PASSWORD` 的 `GRAFANA_ADMIN_PASSWORD` 是否出现在其他文档或部署模板，
  只锁定 compose 与 `docs/operations.md` 这处现行说明。
