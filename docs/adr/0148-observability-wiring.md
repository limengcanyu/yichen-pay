# ADR 0148：观测栈内部的六处引用必须互相咬得上

- 状态：已采纳
- 日期：2026-12-25
- 关联：ADR 0140（规则/测试/文档对齐）、ADR 0141（指标名可溯源）、ADR 0145/0146（compose 与 yml）

## 背景

`deploy/observability/` 与 `docker-compose.yml` 之间不是靠类型或编译器连接，而是一堆**字符串引用**：

| 引用方 | 被引用方 |
|---|---|
| 面板 `datasource.uid` = `prometheus` | `grafana/provisioning/datasources/*.yml` 的 `uid` |
| 数据源 `url` = `http://prometheus:9090` | compose 里 `prometheus` 服务的容器端口 `9090` |
| 面板供给 `path` = `/var/lib/grafana/dashboards` | compose 里 grafana 的卷挂载容器侧 + 宿主目录里有 JSON |
| `--config.file` 与 `rule_files` | compose 里 prometheus 的卷挂载容器侧 + 宿主文件存在 |
| `prometheus.yml` 的 `${YICHEN_ACTUATOR_API_KEY}` | compose 里 prometheus 服务的 `environment` |
| 告警与面板的 `job="yichen-pay"` | `prometheus.yml` 的 `job_name` |

这些引用写错一个字全是**静默**的：`docker compose --profile observability up` 成功、两个容器都 Up、
`/actuator/health` 正常；而 `promtool check rules` 只校语法、`promtool test rules` 用的是测试文件里
**伪造的序列**（job 标签由测试自己写）、`mkdocs build` 与任何 Java 测试都不碰这层。结果只有两种表现：
打开 Grafana 看到一片空面板，或者**应用真的挂掉时那条 `up{job="yichen-pay"} == 0` 永远不响**。
后者是这条 ADR 最想守住的一条——全栈只有这一条「应用整体不可用」的告警，它哑了就等于没有应用级告警。

## 决策

新增 `scripts/check_observability_wiring.py`（纯 stdlib，行级解析 compose 与 provisioning、`json`
读面板），静态校验上表六处引用，每处一个判定、失败时分条报出「哪一处咬不上、会造成什么后果」：

1. 面板 `datasource` 的 uid（字符串或 `{uid}` 两种形态）必须 ∈ provisioning 的 `uid` 集合
2. 数据源 `url` 的 `host:port`：host 必须是 compose 里的服务名，port 必须是该服务 `ports` 的容器侧端口
3. 面板供给 `path`：必须等于 grafana 某个卷挂载的容器侧路径，且宿主侧目录存在、里面至少一个 `.json`
4. `--config.file=` 与 `rule_files` 的每一条：必须在 prometheus 的卷挂载容器侧，且宿主侧是文件
5. `prometheus.yml` 里的每个 `${NAME}`：必须是 prometheus 服务 `environment` 的键
6. `job="…"` 必须 ∈ `job_name` 集合；`instance="…"` 必须 ∈ 静态 `targets`（当前为 0 处，只计数）

守卫：服务解析不到 `prometheus` / `grafana`、面板 target 为 0、provisioning uid 为空、`job_name` 为空、
`environment` 一个变量都没解析到——任一情况直接 FAIL。解析器的锅不许报成「引用错」。

## 为什么不并进现有脚本

M92 查「规则/测试/文档的名字对齐」、M93 查「指标名可溯源」、M97/98 查「compose ↔ yml」，都只覆盖
**一维**（名字、指标、环境变量）。本轮覆盖的是**部署编排内部的拓扑引用**（谁指向谁、端口对不对、
文件在不在），换任何一条都不是在已有一维上加检查，而是新的一维。

## 不做什么

1. 不校验 Prometheus 的 `scrape_interval`、`retention` 这类**取值**，只看引用能否解析。
2. 不校验 Grafana 的 `GF_*` 环境变量是否真被 Grafana 读取（那是 Grafana 自己的契约，本仓无法溯源）。
3. 不校验告警 `expr` 的语义（ADR 0140/0141 已分别守测试与指标名）。
4. 不起容器验证（`docker compose up` 后看面板是否有数据属人工验收，见 `docs/operations.md`）。
5. 不覆盖 `docker-compose.yml` 里 `app` 服务与观测栈之间的抓取可达性（已在 ADR 0145/0146 覆盖变量名
   与默认值，target 的 `app:8080` 与端口属于同一层，静态校验不住容器网络）。

## 已知限制

1. compose 解析是行级、只认 2/4/6 三级缩进。`environment` 换成 `NAME=value` 列表写法时由 ITEM 分支
   接住，但若改成 `environment: {NAME: value}` 行内对象形式会解析不到，被「environment 一个变量都没
   解析到」的守卫抓住（响亮失败）。
2. `rule_files` 只认顶层键 + 缩进列表；PromQL 里的 `job` 只认相等匹配 `job="…"`，不认 `job=~"…"`
   正则（写了正则时脚本不校验这一条，也不报错——刻意不猜正则语义）。
3. 只覆盖 `deploy/observability/` 这一个栈；将来加 Tempo/Loki 需按同一形状扩判定。
4. 面板里的 `datasource` 若写成 Grafana 的 `-- Mixed --` 或表达式（`${datasource}`）会解析成空 uid，
   此时不报错（`used_uids` 只收非空值），这是刻意留的口子：混用数据源属面板设计范畴。

## 验证

- 首跑：`[OK] 观测栈内部引用一致（docker-compose.yml ↔ deploy/observability/）` 六行明细——
  15 个 target 引用 uid `prometheus`、`http://prometheus:9090` 命中服务与容器端口、1 个面板 JSON
  命中 grafana 卷挂载、2 个 Prometheus 文件命中卷挂载且宿主侧存在、1 个 `${ENV}` 命中 compose、
  1 处 `job="yichen-pay"` 命中抓取 `job_name`。
- 反向验证十处，九处如期变红、一处**无效**（如实记录）：
  1. 面板 uid 改成 `prom`（首版用 `sed` 改单行，而面板里是 `"datasource": {"type": …, "uid": …}`
     **多行写法**，`sed` 没命中、脚本仍 OK）——改用 python 改 JSON 后报
     `面板引用的数据源 uid `prom` 不在 provisioning 的 ['prometheus'] 里`；
  2. 数据源 url 指向 `loki:9090` → `docker-compose.yml 里没有这个服务`；
  3. 数据源 url 端口 `9091` → `该服务对外暴露的容器端口是 ['9090']`；
  4. 面板供给 path 改 `/var/lib/grafana/dash` → `不在 grafana 的卷挂载 […] 里`；
  5. 宿主侧目录改成不存在的路径 → `面板供给 path 的宿主侧 … 不存在`；
  6. 面板目录里没有 JSON（挪走文件）→ `grafana/dashboards 里没解析到任何面板 target`；
  7. `rule_files` 拼成 `alert.yml` → `没有被挂进 prometheus 容器 … Prometheus 起不来`；
  8. `prometheus.yml` 引用 `${YICHEN_ACT_KEY}` → `compose 的 prometheus 服务没设这个环境变量`；
  9. 告警 `job="yichen-pay-app"` → `不在抓取 job_name ['yichen-pay'] 里（告警永不触发、面板画空线）`；
  10. 守卫：把 grafana 服务改名 → `没解析到服务 grafana（结构或缩进变了？）`。
- 开发中自然踩到一次同类坑并修掉：`environment:` 的子项缩进是 6 空格（与其它服务键的 4 空格不同），
  首版没处理，判定 5 误报「compose 没设这个变量」。这是 ADR 0142 `>>`、0143 引号二次提取、0146 嵌套
  `}` 之后的第五次「第一版解析器漏东西」，都是先由空集守卫或误报暴露、再修。
- 复原后重跑退出码 0，工作区仅新增脚本本身。
