# ADR 0182：e2e 脚本调用的端点必须命中契约

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M134
- 相关：ADR 0142（控制台前端调用的方法 + 路径必须命中契约）、ADR 0147（方法 + 路径一起比对）、
  ADR 0159（query 参数）、ADR 0160（路径变量）、ADR 0165（校验脚本的空真）、ADR 0181（docs/api.md 与契约）

## 背景

`scripts/e2e.sh` 是发布前唯一的端到端验收：支付创建 → 幂等重复 → 渠道回调 → 查询 → 部分退款 →
超额退款被拒 → 退款幂等 → 全额退款 → 流水导入 → 对账 → 重跑 → 工单处理，19 处 `request` 调用、
10 个不同端点。它写的路径是**手抄**契约的字面量：

```sh
request GET "/api/payments/$PAYMENT_ID"
request POST "/api/reconciliation/statements?provider=$PROVIDER"
request POST "/api/dev/payments/$PAYMENT_ID/pay"
```

这些路径从来没人跟契约比对过。M94 / M99（ADR 0142 / 0147）守住的是**控制台前端** TS 代码里的调用，
M133（ADR 0181）守住的是**文档**里的表格，shell 脚本两头都不覆盖。

后果比前两者更晚才暴露：e2e 只在 `docker compose up` 之后手工跑、以及在发布前跑。路径写错、
方法写错、query 键改名，`bash -n` 语法检查照样通过，脚本"能跑"，只是每条断言都以 404 / 空响应失败——
而失败信息是 `期望 200，实际 404`，看起来像环境没起来，不像脚本自身与契约脱节。

四种漂移同样静默：

1. 方法写错（`request POST "/api/payments/$ID"`，实际是 GET）→ 405；
2. 路径少一段或多一段（`/api/payments` 少了 `/refunds`）→ 404；
3. query 键改名（`?provider=` 写成 `?channel=`）→ Spring 静默丢弃、回落默认渠道，对账跑在错渠道上却全绿；
4. 契约把 `{id}` 改成 `{orderNo}` 只是名字变化，脚本用 shell 变量拼路径，**不受影响**——
   但这条恰恰说明 e2e 的路径模板是「隐式契约」，谁也没在比对。

## 决策

新增 `scripts/check_e2e_endpoints.py`（第 27 个校验脚本），四段判定 + 一条结构守卫：

- **R1 命中契约**：每个 `request METHOD PATH` 的「方法 + 归一化路径（`$VAR` / `${VAR}` / `$((…))`
  一律抹成 `{}`）」必须命中契约；
- **R2 query 键**：PATH 里写的 query 键必须是契约该操作 query 参数的子集；
- **R3 白名单必须是运行面端点**：`/actuator/health` 不在业务契约里（OpenAPI 只管业务 API），
  登记进 `OUTSIDE_CONTRACT` 且每条要写理由；白名单里的键**必须真被 e2e 调用**，否则报僵尸白名单
  （同 ADR 0178 的反证思路）；
- **R4 不许绕过 `request()`**：除 `request()` 函数体内那行 `curl "${args[@]}"`、`require curl`
  与注释之外，脚本里任何出现 `curl` 且带 `/api/` 或 `$BASE_URL` 的行都报红——绕过 `request()`
  就绕过了统一的状态码收集与 API Key，而且守卫看不见它；
- **结构守卫**：`request()` 函数定义必须存在，且解析出的调用数不得少于 `MIN_CALLS=15`、
  不同端点不得少于 `MIN_ENDPOINTS=8`（现状 19 / 10）。改了解析器读不到的写法（比如把调用改成
  `curl` 直调、或把路径拆到数组里）会先在这里暴露，而不是安静地少读几行后报 OK。

## 实现

- 新增 `scripts/check_e2e_endpoints.py`，只读；
- `.github/workflows/ci.yml` 的 console job 里（该 job 已有 `check_console_api_paths` /
  `check_path_variables` 一组契约侧校验），排在 `check_console_api_paths` 之后；
- `docs/adr/index.md` 追加本行。

解析细节：

- PATH 参数允许裸词、双引号、单引号三种写法；
- 变量归一化放在 query 切分**之前**做：`?provider=$PROVIDER` 若不先抹掉 `$PROVIDER`，
  键名不受影响，但值里带 `=` 或 `&` 的极端情况会把键切错——先抹后切更稳；
- 契约解析要展开 `$ref: '#/components/parameters/X'`；
- 归一化后若两个契约路径撞键，脚本直接 `SystemExit` 报歧义。

## 取舍

**为什么不做「契约的每个开放 API 都必须被 e2e 覆盖」。** 开放 API 32 个，e2e 只走主链路 9 个；
把没覆盖的列出来会让守卫长期处于红或长期靠白名单，两条路都会把守卫养成摆设。这个方向要的是
「写了的必须对」，不是「必须写全」——覆盖度是发布检查清单的事，不是静态守卫的事。

**为什么不解析 `expect_jq` 的断言表达式。** 断言里引用了响应字段（`.refundedMinor`、`.items[]`），
要判它得先有响应 schema 的完整递归解析，投入远超收益；而且断言写错会在 e2e 实跑时报出来
（`expect_jq` 失败），不像路径写错那样「看起来像环境问题」。这一期只守路径这一层。

**已知限制。** ① 不判请求体字段是否命中 schema（`check_console_request_fields` 守的是控制台前端）；
② 不判断言表达式；③ 通过 shell 变量间接拼出的路径（如 `request GET "$SOME_URL"`）会被归一化成
`{}` 而命中不到契约，报 R1——这是有意的，间接拼路径本来就不该出现在验收脚本里。

## 反向验证

六段，每段改一处、确认红且文案指向该处，恢复后回绿：

1. `request POST /api/payments` 改成 `PUT`（路径对、方法错）→ R1；
2. `/api/payments/$PAYMENT_ID` 改成 `/api/payment/$PAYMENT_ID` → R1；
3. `?provider=$PROVIDER` 改成 `?channel=$PROVIDER` → R2；
4. 把 `request GET "/api/payments/$PAYMENT_ID"` 换成 `curl -s "$BASE_URL/api/payments/$PAYMENT_ID"` → R4
   （顺带 R1 不报，说明 R4 独立成立）；
5. 删掉 `OUTSIDE_CONTRACT` 里被调用的 `/actuator/health` 健康检查调用 → 僵尸白名单；
6. `MIN_CALLS` 调成 999 → exit 2。
