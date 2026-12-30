# ADR 0212：README 的示例必须与 quickstart 同源，并同样能从契约里核对出来

## 背景

ADR 0211 把 `docs/quickstart.md` 的四个事实钉到了契约与 yml 上，并在「关键取舍」里明写
**README 暂不纳入**。这一期补的就是那半张没盖的：

| README 里的事实 | 单一来源 | 现有守卫是否覆盖 README |
|---|---|---|
| 「演示流程」代码块（4 条 curl + 2 个 body） | `docs/quickstart.md` 的「演示请求」块 | 否——两份是逐字复制的第二份，没有比对 |
| README 自己那条 `curl localhost:8080/api/payments/PO-xxx` | `docs/openapi.yaml` | 否——ADR 0181 守 `docs/api.md`、ADR 0182 守 `e2e.sh`、ADR 0211 守 quickstart |
| README 里 8 处 `localhost:8080/...` | `application.yml` 的 `server.port` | 否——ADR 0202 守 context-path，不是端口 |
| README 里 24 个 `YICHEN_*` / `STRIPE_*` 名字 | `application.yml` 的 `${ENV:...}` | 否——ADR 0145 守 compose 的 ENV、ADR 0201 守 operations 的配置表 |

第一行是**已经存在的漂移**：M163 只改了 quickstart 的 3 处 `<id>` → `<orderNo>`，README 的演示块
仍是 `<id>`（3 处：`/api/payments/<id>`、`/api/dev/payments/<id>/pay`、`/api/payments/<id>/refunds`）。
实测两份演示块 15 行里只差这 3 行。读者从 GitHub 首页照着抄，填进去的仍是错名字。

第四行的失败是**静默**的：Spring 对未知环境变量不报错也不告警，配了 `YICHEN_NO_SUCH_FLAG=true`
等于没配，读配置时取默认值。README 里 `export YICHEN_GATEWAY=stripe` 这类写法是读者第一份要抄的
配置，写错一个字母的后果与「没设」长得一模一样。

## 决策

新增第 55 个校验脚本 `scripts/check_readme_examples.py`，五段判定 + 自证下限：

- **R1 同源**：README 的「演示流程」代码块与 quickstart 的「演示请求」代码块必须逐行相同
  （去行尾空白与首尾空行）。提取方式：fenced ```bash 块里含「# 1. 创建支付」的那一块，两侧各必须
  恰好 1 块（`0` 块是标记被删了，`>1` 块是语义不明）。这就是把「两份手抄」变成「一份 + 一次比对」。
- **R2 端点**：README 全文每个 `curl` 逻辑命令里以 `/api` 开头的路径，其「方法 + 路径」必须命中契约。
  路径按 `/` 切段比对：契约的 `{x}` 段允许两种写法——占位符 `<x>`（必须与契约变量同名，ADR 0161）
  或具体示例值（如 `PO-xxx`，是给人抄的样例编号，不要求同名）。
- **R3 请求体**：README curl 里 `-d '{...}'` 的内联 JSON，键集合是契约 `requestBody` schema 的
  `properties` 子集，且 `required` 一个不缺；JSON 解析失败按 FAIL（不静默跳过），带了 body 而契约
  没有 requestBody 也 FAIL。
- **R4 端口**：README 里带路径的 `localhost:PORT` 端口等于 `application.yml` 的 `server.port`。
- **R5 ENV**：README 里出现的 `YICHEN_*` / `STRIPE_*` 名字必须是 `application.yml` 里的
  `${ENV:...}` 占位符。

另加自证下限（ADR 0165）：演示块 ≥ 10 行、curl ≥ 5 条、`/api` 请求 ≥ 4 个、ENV 名 ≥ 15 个、
带路径的 `localhost:PORT` ≥ 3 处。解析口径失灵时不许「0 条全合规」。

复用：契约解析、curl 折行、URL 形态、`LOCAL_HOST_PATH`、`ENV_PLACEHOLDER` 全部取自
`check_quickstart_contract`（ADR 0211）——同一份文档两份守卫用同一把尺子，不各写一套正则。

## 现状盘点（本期实测）

| 项 | 实测 | 判定 |
|---|---|---|
| 演示块 | README 15 行 / quickstart 15 行，只差 3 处 `<id>` vs `<orderNo>` | **R1 判红 → 本期修** |
| README curl | **8** 条逻辑命令；5 条 `/api`（`POST /api/payments`、`GET /api/payments/<orderNo>`、`POST /api/dev/payments/<orderNo>/pay`、`POST /api/payments/<orderNo>/refunds`、`GET /api/payments/PO-xxx`），3 条 `/actuator/*` 不计 | R2 全过（`<id>` 3 处判红，其余通过） |
| 内联 body | **2** 处：创建支付 5 键、退款 4 键 | R3 全过 |
| 端口 | 带路径的 `localhost:8080` **8** 处 = `server.port: 8080` | R4 过 |
| ENV | **24** 个名字（`YICHEN_*` / `STRIPE_*`）全部在 yml 里 | R5 过 |

所以本期唯一的真实漂移与 M163 是同一处（`<id>`）：M163 修了 quickstart 那一份，README 这一份没动。
其余四段是「首跑即绿」的预防型守卫（与 M159 的按钮状态同类）。

## 反向验证

十二段变异，逐段断言「退出码与预期段号」：

| # | 变异 | 期望 |
|---|---|---|
| V1 | README 演示块占位符改回 `<id>` | exit 1 / R1 |
| V2 | README 演示块 body 加键 `amount` | exit 1 / R3 |
| V3 | README 演示块 body 删必填 `idempotencyKey` | exit 1 / R3 |
| V4 | README 独立 curl 路径写错 `/api/payment/PO-xxx` | exit 1 / R2 |
| V5 | README 独立 curl 占位符改名 `<id>` | exit 1 / R2 |
| V6 | README 演示块回调方法 `POST` 改 `GET` | exit 1 / R2 |
| V7 | README 端口改 `9090` | exit 1 / R4 |
| V8 | README 加一个 yml 没有的 ENV `YICHEN_NO_SUCH_FLAG` | exit 1 / R5 |
| V9 | quickstart 演示块单独改一行（只动它） | exit 1 / R1 |
| V10 | README 删掉演示块标记「# 1. 创建支付」 | exit 1 / R1 |
| V11 | README 的 curl 把 `localhost` 写坏成 `localh0st` | exit 1 / 取不到 URL |
| V12 | README 的 `YICHEN_` 全改名成 `YICHENX_`（解析不到 ENV） | exit 2 / 解析下限 |

十二段全红（含基线绿与复位后绿）。

## 关键取舍

- **同源比「逐行相同」，而不是「语义相等」**：两份演示块本就是从同一份拷贝出来的，语义相等还要先定义
  「语义」——注释、空行、参数顺序算不算差异？逐行比较零歧义，代价是改演示流程必须两份一起改
  （这正是想要的：让读者看到的与 quickstart 完全一致）。
- **R2 允许具体示例值（`PO-xxx`）**：README 的 API Key 一节写的是「拿一个已有的单号来试」的写法，
  写成 `<orderNo>` 反而读不出「换成你的单号」。契约变量位置上的字面值按样例放行，占位符 `<x>` 仍要求同名。
- **R5 只认 `YICHEN_*` / `STRIPE_*` 前缀**：README 还有 `APP_VERSION` / `POSTGRES_*` 之类属于
  compose/Dockerfile 的名字（ADR 0149/0145 各自归口），把它们拉进 yml 占位符比对会逼着加白名单。
- **只比对演示块、不把 README 里其它 bash 块都纳入 R1**：README 其它块（如 `docker compose up`、
  `e2e.sh`）是单份事实，只受 R2/R4 等约束，不参与「两份一致」。

## 已知限制

- R2 只比「方法 + 路径」，不比 header（`X-API-Key`、`Content-Type`）与鉴权要求；
- R3 不校验字段类型与取值域（`amountMinor` 写成字符串仍过）；
- R1 只认「含 `# 1. 创建支付` 的 fenced ```bash 块」，块的语言标记改成 ```sh 会让两侧都取不到而判红（有意为之：
  标记是提取锚，改了要同步改脚本）；
- R5 只认 `application.yml` 的占位符，不认 `docker-compose.yml` 里给 app 设的 ENV（ADR 0145 守那一层）；
- 脚本只读；`<id>` → `<orderNo>` 与说明句是本期一次性人工改动。

## 影响

- 新增第 55 个校验脚本 `scripts/check_readme_examples.py`，接进 CI 的 `docs` job
  （与 `check_quickstart_contract.py` 相邻，都需要 PyYAML，必须排在「安装依赖」之后）
- 修 `README.md` 演示流程的 3 处 `<id>` → `<orderNo>`，并加一句「`<orderNo>` 是第 1 步响应里的支付单号」；
- `docs/adr/index.md`、`docs/operations.md`（脚本总数 54 → 55）、`AGENTS.md`、`CHANGELOG.md` 同步