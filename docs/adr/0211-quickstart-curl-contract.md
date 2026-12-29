# ADR 0211：快速开始里的每个示例都必须能从契约里核对出来

## 背景

`docs/quickstart.md` 是新人接触本仓库的第一份文档，它同时承担三件事：怎么起服务、照抄哪几条
`curl`、配哪几个环境变量。但它里面的**四个事实**全都是手写的第二份，没有任何脚本看它：

| 文档里的事实 | 单一来源 | 现有守卫是否覆盖 quickstart |
|---|---|---|
| 示例 `curl` 的「方法 + 路径」 | `docs/openapi.yaml` | 否——ADR 0181 守 `docs/api.md` 的端点表，ADR 0182 守 `scripts/e2e.sh`，ADR 0142/0147 守控制台前端 |
| 示例内联 JSON body 的字段 | 契约 `requestBody` schema | 否——ADR 0152 守控制台写操作请求体（契约 ↔ 后端 ↔ 前端），quickstart 不在三方之内 |
| 「常用配置」表 13 行的默认值 | `application.yml` 的 `${ENV:def}` | 否——ADR 0201 只扫 `docs/operations.md` 的「配置参考」表（85 行 yichen 键） |
| 示例里的端口 `8080` | `application.yml` 的 `server.port` | 否——ADR 0202 守的是「请求路径口径」（context-path），不是端口 |

失败方向很清楚，而且都是**读者侧才炸**：

- 契约把 `amountMinor` 改名（ADR 0152 那一族已经在控制台侧发生过同样的事），quickstart 的
  `-d '{...}'` 照旧 → 读者第一次 `curl` 拿到 400 `{"message":"参数错误"}`，看不出少的是哪个字段。
- 契约给 `CreatePaymentRequest` 加了第 5 个必填字段，示例少了它 → 同上，示例本身成了错误示范。
- yml 把 `yichen.rate-limit.max-clients` 从 `10000` 调到 `1000`，表里还写 `10000` → 运维按文档
  估容量，估错一个数量级。
- `server.port` 改了，示例还在 `localhost:8080` → 读者连不上，第一反应是「项目起不来」。

这四条都不可能被现有测试抓到：`./mvnw verify` 不读 markdown，`mkdocs build --strict` 只校验链接
与语法（示例里的字段名对它完全合法），CI 的 `docs` job 跑的是「契约 ↔ 控制器」「api.md ↔ 契约」，
没有一段读 quickstart。

另有一处**已经存在的口径分裂**：示例里的路径占位符写的是 `<id>`（3 处），而契约的路径变量叫
`{orderNo}`（`/api/payments/{orderNo}`、`/api/payments/{orderNo}/refunds`、
`/api/dev/payments/{orderNo}/pay`）。ADR 0161 已经把「路径变量按业务对象命名」定成规矩，
quickstart 是唯一还叫 `<id>` 的地方——读者不知道这一格该填支付单号还是数据库主键。

## 决策

新增第 54 个校验脚本 `scripts/check_quickstart_contract.py`，把 `docs/quickstart.md` 的四个事实
逐条钉到单一来源上，并把占位符名并入 ADR 0161 的口径。五段：

- **R1 端点**：quickstart 里每个以 `/api` 开头的请求，其「方法 + 路径」必须命中契约 `paths`。
  只认 `/api` 前缀——`/actuator/health` 与前端 `5173` 不在契约内，属于「起服务」说明而非业务示例。
  路径按 `/` 切段逐段比：契约的 `{x}` 与示例的 `<x>` 视为同一格（位置匹配），字面段必须逐字相等。
- **R2 占位符名**：示例的 `<x>` 必须与契约同位置路径变量名**相同**（`<orderNo>` ↔ `{orderNo}`）。
  这条把 quickstart 的 `<id>` 判红，与 ADR 0161 的口径对齐。
- **R3 请求体**：`-d '{...}'` 的内联 JSON 必须是该操作 `requestBody` schema 的**键集合子集**，
  且 schema 的 `required` 一个都不缺。JSON 解析失败（单引号里带未转义内容）按 FAIL 处理，不静默跳过。
- **R4 配置表**：「常用配置」表每一行的 ENV 必须在 `application.yml` 出现 `${ENV:def}` 形态，
  且文档写的默认值等于 yml 的 `def`。两种文档写法单独承认：`空` 对应空串 `''`；
  `同 X` 这类引用形态只校验 X 本身存在，不比对值（`YICHEN_GATEWAYS` 的默认值是
  `${YICHEN_GATEWAY:fake}` 的嵌套，不是字面量）。
- **R5 端口**：文档里每处 `localhost:<port>` 的 port 必须等于 `application.yml` 的
  `server.port` 字面量。

R1–R5 之外再加**自证下限**（ADR 0165 的教训）：curl ≥ 4 个、内联 body ≥ 2 处、占位符 ≥ 3 处、
配置行 ≥ 10 行、`localhost:<port>` ≥ 3 处。任一段扫到 0 条直接 FAIL——否则把 quickstart 删空
也能「全绿」。

## 现状盘点（本期实测）

| 项 | 实测 | 判定 |
|---|---|---|
| `/api` 请求 | **4** 个（`POST /api/payments`、`GET /api/payments/<id>`、`POST /api/dev/payments/<id>/pay`、`POST /api/payments/<id>/refunds`）；`GET /actuator/health` ×2 不计 | R1 全过 |
| 内联 body | **2** 处：创建支付 5 键（`merchantOrderNo/amountMinor/currency/subject/idempotencyKey`）、退款 4 键（`amountMinor/currency/idempotencyKey/reason`） | R3 全过，字段名与契约逐字一致 |
| 路径占位符 | **3** 处，全是 `<id>`，契约是 `{orderNo}` | **R2 判红 → 本期修** |
| 配置表 | **13** 行，ENV 13 个，值与 yml 的 def 全部一致（`空` ×4 对应空串） | R4 过 |
| 端口 | 带路径的 `localhost:8080` **6** 处（另有 `http://localhost:5173` 是前端 dev server，不参与）；`server.port: 8080` | R5 过 |

所以本期唯一的真实漂移是占位符名（`<id>` vs `{orderNo}`，3 处），其余三段是「首跑即绿」的预防型守卫
（与 M159 的按钮状态同类）。这不是巧合：quickstart 的示例当初是照着契约手写的，只是写的时候
用了自己习惯的 `<id>`。

## 反向验证

九段变异，逐段断言「退出码非 0 且命中预期段号」：

| # | 变异 | 期望命中 |
|---|---|---|
| V1 | 示例改一条不存在的路径 `/api/pay` | R1 |
| V2 | 示例方法改错（`POST /api/payments/<orderNo>` 改 `GET`） | R1 |
| V3 | 占位符改名回 `<id>` | R2 |
| V4 | body 里加一个契约没有的键 `amount` | R3 |
| V5 | body 里删掉必填键 `idempotencyKey` | R3 |
| V6 | 配置表把 `YICHEN_RATE_LIMIT_MAX_CLIENTS` 的默认值改 `1000` | R4 |
| V7 | 配置表加一行 yml 里不存在的 ENV `YICHEN_NO_SUCH_FLAG` | R4 |
| V8 | 文档把 `localhost:8080` 改成 `localhost:9090` | R5 |
| V9 | 清空全部 `/api` 示例（只剩 health） | 自证下限 |
| V10 | 把 `CURL_URL` 的 `localhost` 写成 `localh0st` | 自证下限 |

十段全绿，且第一轮抓出两处判据错，已修正：

1. **业务缺口被下限吞掉**：V1（路径改错）与 V2（方法改错）本应落 R1、exit 1，实际却因为「这条请求
   没被 /api 计数」让 `bodies`/`holders` 掉到下限以下，先走到 exit 2。原因是下限检查写在 problems
   检查之前。改成 **problems 优先**（有问题先报问题，exit 1；下限信息作为附带说明追加），
   只有「全绿但条目数异常少」时才承认 exit 2——那才是解析器坏了。
2. **解析失败被当成文档写错**：「这条 curl 没有 URL」原先进 problems（于是 V10 报 exit 1），
   但那明明是脚本的正则坏了。改成计入 `unparsed` → 落进下限（ADR 0165 的原意：先查解析器）。

## 关键取舍

- **只认 `/api` 前缀，不认 actuator 与 5173**：健康检查与前端代理不是「业务示例」，把它们塞进契约
  匹配会逼着给契约加假端点（`/actuator/health` 从不由控制器映射，是 Boot 提供的）。代价是
  「示例里写了个 actuator 端点但端口错」只能靠 R5 的端口比对兜住。
- **R2 要求占位符同名，而不是「只求位置对」**：位置匹配只会发现「多了一段/少了一段」，改名（`<id>`
  ↔ `<orderNo>`）是语义漂移，正是 ADR 0161 要治的那一种。代价是 quickstart 必须改 3 处 `<id>`。
- **R4 承认 `空` 与 `同 X` 两种写法**：文档的「默认值」列是给人看的，`空` 比 `''` 可读，
  `同 YICHEN_GATEWAY` 比展开成 `${YICHEN_GATEWAY:fake}` 可读。硬要求字面量相等会逼文档写难看的
  东西，反而降低可读性。代价是这两种写法要显式列出，新增第三种写法必须同时改脚本。
- **不覆盖 README 的示例**：README 里也有 curl 与配置表，但 README 是「项目介绍」而非「照着跑」，
  且它引用了 quickstart 的链接。把 README 也纳入会让判据翻倍、白名单变多；先只钉 quickstart，
  README 的漂移留给未来的期（已知限制里记）。

## 已知限制

- R1 只比「方法 + 路径」，不比 header 与鉴权要求（`X-API-Key`、`Content-Type`）——示例漏了
  `-H 'Content-Type: application/json'` 仍会绿，但读者拿到的会是 415 而不是 400，容易自查。
- R3 不校验字段类型与取值域（`amountMinor` 写成字符串 `"9900"` 也能过）——类型一致性已由
  ADR 0151/0152 在控制台侧守，quickstart 侧只守「键名存在」。
- R4 只认 `application.yml`，不认 `docker-compose.yml` 里给 app 设的 ENV（那一层由 ADR 0145 守）。
  若某个配置项只存在于 compose、不在 yml，quickstart 表里写它会被判「yml 无此占位符」。
- README 的示例不在判据内（见关键取舍）。
- 脚本只读，不修改文档；`<id>` → `<orderNo>` 的修复是本期一次性人工改动。

## 影响

- 新增第 54 个脚本 `scripts/check_quickstart_contract.py`，接进 CI 的 `docs` job
  （要读 `docs/openapi.yaml`，该 job 已装 `requirements-docs.txt` 里的 PyYAML，
  且 `check_api_doc_contract.py` 就在同一 job）
- 修 `docs/quickstart.md` 的 3 处 `<id>` → `<orderNo>`
- `scripts/check_script_registry.py` 的登记簿要加一行（第 61 个位置的序号 54）
- `.github/workflows/ci.yml`、`docs/adr/index.md`、`docs/operations.md`（脚本总数 53 → 54）、
  `README.md`、`AGENTS.md`、`CHANGELOG.md` 同步
