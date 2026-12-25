# ADR 0142：控制台前端调用的接口路径必须命中契约

## 状态

已采纳（M94）

## 背景

`OpenApiContractTest` 从 M5-1 起守的是「控制器映射 ↔ `docs/openapi.yaml`」双向相等：控制器加了接口
不写契约会红，契约里写了但控制器删了也会红（`assertEquals(controllerOperations(), documented)` 是集合
相等，不是包含）。这条链上还有一段完全没人守——**控制台前端**：

- `yichen-pay-console/src/api/console.ts` 里 103 处 `http.get/post/put/patch/delete(...)`，路径是手写的
  字面量或模板串，与控制器路径之间只有人脑这根线；
- 前端单测（270 例 / 25 文件）全部 mock 了 `http`，断言的是「拿到响应后页面怎么渲染」，路径对不对
  完全不在断言范围内；
- `lint` / `format:check` / `build` 更不可能知道后端有什么路径。

于是「后端把 `/api/console/ledger/entries` 改成 `/ledger/journal`，前端忘了跟」这种改动可以一路通过
`test`（前端单测）、`docs`（契约与控制器一致）、`console`（构建）、`docker` 四个 job，上线后才在浏览器
里以 404 的形式暴露。M92/M93 补的两个脚本（规则覆盖、指标名溯源）解决的是同类问题在可观测性侧的
表现，这里是它在 HTTP 接口侧的同一形态。

## 决策

### 1. 新增 `scripts/check_console_api_paths.py`，前端路径必须能在契约里找到

- 前缀**从源码读**：正则取 `src/api/http.ts` 的 `baseURL: '/api/console'`，不写死。写死的话改前缀时
  脚本自己就成了瓶颈，而且读得到才有意义——axios 实例的前缀是唯一真相。
- 扫 `yichen-pay-console/src/api/*.ts` 里全部 `http.<method>(...)` 调用的第一个参数（`'…'` 与
  `` `…` `` 两种引号都支持）。
- 把 `${...}`（含 `${encodeURIComponent(id)}`）与契约里的 `{invoiceId}` 都归一化成 `{}`，再抹平重复
  斜杠与尾斜杠，然后要求拼上 `baseURL` 的结果能命中 `docs/openapi.yaml` 的 `paths`。
- `docs/openapi.yaml` 的路径键是缩进 2 空格的 yaml 行（`^  (/api/…):$`），不引 YAML 解析器——与
  M92/M93 一致的取舍：仓库的 CI 不需要为此装 PyYAML，而契约文件的路径行格式由 `OpenApiContractTest`
  的解析保证。
- 「一个都没扫到」「一个都没解析到」都直接 FAIL：正则被写坏时最可能的结局是**全过**，所以两条空集
  都要当故障处理。这一条是本脚本与 M92/M93 的差异点——那两个是「找到的必须合规」，这里是「找到的
  必须合规 + 必须找到东西」。

### 2. 泛型参数用「吃到第一个左括号」匹配，不用 `<[^>]*>`

第一版写成 `http\.(get|post|put|patch|delete)(?:<[^>]*>)?\(`，结果 103 处只抓到 91 处——`PageResult<T>`
这类嵌套泛型是 `>>`，`[^>]*` 吃到第一个 `>` 之后期望 `(` 却撞上第二个 `>`，回溯失败，12 个分页接口
**全部静默漏检**，输出还是 `[OK]`。改成 `\b[^(]*?\(`（吃到第一个左括号）后 103 处全抓。

这是 M93「裸名与带后缀都要接受」之后第二次踩到「正则漏抓 = 静默通过」。结论是这类脚本必须自带
「命中数量下限」，仅靠「找到的都合规」不够。

### 3. 只做「前端 → 契约」一个方向

契约里 92 条 `/api/console/**` 路径不必都被前端用到：部分接口是给运维脚本、开放 API 或未来页面留的，
反向校验会逼着前端写死用不上的调用。

也不从 Java 控制器反推前端该调什么——那需要解析 `@RequestMapping` 的全部组合（类级 + 方法级 + 多值），
且 `@RequestMapping` 之外还有 `ConsoleSecurityConfig` 里的路径模式，重复实现一遍解析没有收益：
「契约 ↔ 控制器」已经由 `OpenApiContractTest` 保证，本脚本只补最后一跳。

## 不做什么

1. ~~不校验**方法**与路径的搭配。~~ **已在 [ADR 0147](0147-console-api-method-path-pairing.md) 收口**：
   同一路径 GET/POST 成对出现时（`/api/console/plans` 等）「方法写错是次要故障」不再成立，脚本改成
   「(方法, 路径) 二元组」比对，并加了「每条路径至少一个方法」的解析守卫。下文保留原判断，便于回看取舍链。
2. 不校验**查询参数、请求体字段**。契约里的 `parameters` / `requestBody` 与 `console.ts` 里
   `{ params: query }` / body 对象的一致性，需要 TS 类型系统才有意义，脚本用正则做不到可靠。
3. 不校验语义：把某个函数改成调用另一个**真实存在**的接口，脚本仍报 OK（见验证第 5 条）。
4. 不覆盖 `yichen-pay-console/src/api/types.ts` 里的类型与契约 schema 的对应关系。
5. 不整理 `docs/adr/index.md` 的历史乱序（0136/0135 排在 0141 之后、0120 排在 0127 之后）。本轮只
   在 0141 之后追加一行，避免无关大 diff。

## 已知限制

1. 只扫 `src/api/*.ts`。将来某个 `.vue` 里直接调 `http` 或绕过 `console.ts` 封装时脚本看不到（当前
   `grep -rn "http\.\(get\|post\)" src --include=*.vue` 为空）。
2. 只认 `http.<verb>(...)` 的**第一个参数是字符串字面量或模板串**。把路径先存进常量再传
   （`const URL = '/payments'; http.get(URL)`）会漏抓——当前没有这种写法，但一旦出现就是静默漏检；
   「必须找到东西」的空集守卫只能防全量失效，防不了这种局部漏抓。
3. 归一化把任何 `{}` 视作同一个占位符，所以 `/x/{a}/y/{b}` 与 `/x/{id}/y` 会被判成不同路径（前者多一段），
   但 `/x/{a}` 与 `/x/{b}` 视为相同——前者是路径结构差异（应当报错），后者是命名差异（不该报错）。
4. 契约侧只认 `^  (/api/…):$`。若哪天给 paths 加上了引号或改变缩进，脚本会因为「一个都没解析到」而红，
   而不是静默通过——这是刻意让它响亮地失败。

## 验证

- 首跑：`python3 scripts/check_console_api_paths.py` →
  `[OK] 103 处控制台调用（DELETE/GET/POST/PUT）全部命中契约：91 个不同路径，前缀 /api/console`，
  零误报。
- 反向验证五处，四处如期变红、一处**无效**（如实记录）：
  1. 前端侧拼错：`'/payments/stalled/summary'` → `'/payments/stalled/summery'` →
     报 `console.ts:122 的 GET /api/console/payments/stalled/summery 不在 docs/openapi.yaml 的 paths 里`；
  2. 契约侧改名：`/api/console/ledger/entries` → `/api/console/ledger/entry` → 报
     `console.ts:244 的 GET /api/console/ledger/entries 不在 ...`——证明不是单向「前端必须能被契约解释」，
     契约少一条同样红；
  3. 改 `http.ts` 的 `baseURL` 为 `/api/console-v2` → 103 处全红。证明前缀确实是从源码读的，没有写死；
  4. 两条空集守卫：把 `API_DIR` 指到空目录 → `没有解析到任何 http 调用（正则或写法变了？）`；
     把契约路径正则改成匹配 `/nothing/…` → `没有解析到任何路径`。两条都 exit 1。
  5. 无效的一条：把 `'/payments/stalled/summary'` 改成 `'/payments'`（契约里真实存在的另一个路径）→
     仍 `[OK]`。这正是「只查存在性、不查语义」的设计边界（不做什么第 3 条），不是漏检。
- 归一化等价性单独验了一次：把 `` `/payments/${encodeURIComponent(id)}` `` 改成
  `` `/payments/${id}` `` → 仍 OK，证明模板变量写法不影响判定（两者都归一化成 `/payments/{}`）。
- 接入 CI 后 console job 仍绿（run 见 M94 提交）。
