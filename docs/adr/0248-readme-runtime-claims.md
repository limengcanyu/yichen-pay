# ADR 0248：README 里的运行时默认值必须与适配器和脚本保持一致

## 背景

`check_readme_examples.py` R6（ADR 0245）只守 README「## 开发」到「## 发布」之间来自
`application.yml` 的配置默认值；但 README 还手抄了三组**非 yml** 的运行时 / 脚本常量：

- Stripe 渠道使用说明：「适配器会用 `Stripe-Signature` 验签，超过 5 分钟的通知会被拒绝」——
  实际来源是 `StripePaymentGateway` 构造 `new StripeSignatureVerifier(webhookSecret, Duration.ofSeconds(300))`；
- 镜像冒烟说明：`HEALTH_TIMEOUT` 默认 120 秒——实际来源是 `scripts/smoke.sh` 的
  `HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-120}"`；
- 压测说明：「阈值要求失败率低于 1%、p95 低于 800 ms」——实际来源是 `scripts/load-test.js`
  的 `http_req_failed: ['rate<0.01']` 与 `http_req_duration: ['p(95)<800']`。

这些常量没有经过 `application.yml`，`check_config_defaults.py`（ADR 0201 / 0247）与 R6 的 yml
默认值守卫都看不到它们。改适配器容忍窗口、冒烟等待上限或压测阈值后，README 仍把旧口径写给
使用者和验收者，而所有静态校验与构建保持绿色。ADR 0246 的已知限制曾点名 Stripe 的
`Duration.ofSeconds(300)` ↔ README「超过 5 分钟」尚未纳入守卫，本轮将其与同类脚本常量一并收口。

## 决策

**在既有第 55 个脚本 `check_readme_examples.py` 扩展 R7，不新增脚本（总数仍 79）。**

- **Stripe 容忍窗口**：README 锚点「`Stripe-Signature` 验签，超过 N 分钟的通知会被拒绝」恰好 1 处；
  `StripePaymentGateway.java` 中 `new StripeSignatureVerifier(webhookSecret, Duration.ofSeconds|ofMinutes(...))`
  恰好 1 处；统一换算秒后相等（`Duration.ofSeconds(300)` ↔ `Duration.ofMinutes(5)` 等价）；
- **smoke 健康检查上限**：README 锚点「`HEALTH_TIMEOUT` 默认 N 秒」恰好 1 处；
  `scripts/smoke.sh` 的 `HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-N}"` 赋值恰好 1 处；秒数相等；
- **压测阈值**：README 锚点「阈值要求失败率低于 N%、p95 低于 M ms」恰好 1 处；
  `scripts/load-test.js` 的 `http_req_failed`（`rate<r`）与 `http_req_duration`（`p(95)<M`）
  各恰好 1 处；百分比换算小数后 `N / 100 == r`（容差 `1e-9`），p95 毫秒数相等；
- **锚点与自证下限（ADR 0165）**：三个 README 锚点各恰好 1 处、来源锚点各恰好 1 处；
  共核对 ≥ 3 个锚点 / ≥ 4 个取值（Stripe 1 个、smoke 1 个、压测 2 个）。锚点 0 处或多处、
  来源文件缺失 / 解析不到、低于下限退出码 2；值不一致退出码 1。

只扫描 README 全文里的固定句式，不泛化到所有数字；`docs/api.md` / `docs/openapi.yaml` 只承诺
「超过容忍期拒绝」而未写具体数字，不强行补文案。

## 首跑实测

扩展后实跑零既有漂移：

```
[OK] README 的演示示例与 quickstart 同源、示例命中契约：
  演示块 15 行与 quickstart 逐行相同；curl 8 条、/api 请求 5 个命中契约
  内联 body 2 处；带路径的 localhost:PORT 8 个 = server.port = 8080
  ENV 名 24 个全部在 application.yml 有占位符
  R6 默认值一致：数值 export 6 处 / ENV 默认断言 3 处 / 请求体 MiB 2 处 / 措辞默认 5 条
  R7 运行时承诺一致：3 个锚点 / 4 个取值（Stripe 容忍窗口 / HEALTH_TIMEOUT / 压测速率与 p95）
```

共核对 3 个锚点 / 4 个取值：Stripe 300 秒（5 分钟）、`HEALTH_TIMEOUT` 120 秒、压测失败率
`rate<0.01`（1%）、p95 `800` ms。

## 反向验证

`/tmp/m200_rev.py`，20 段检查全部通过（基线 + V1–V16 变异 + P1–P3 正对照 + 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0：`R7 运行时承诺一致：3 个锚点 / 4 个取值` |
| V1 | README Stripe 容忍窗口 5→6 分钟 | exit 1：README 写 6 分钟，适配器 300 秒 |
| V2 | 适配器容忍窗口 300→360 秒 | exit 1：适配器 360 秒，README 写 5 分钟 |
| V3 | README `HEALTH_TIMEOUT` 120→180 秒 | exit 1：README 写 180 秒，脚本 120 |
| V4 | `smoke.sh` 默认值 120→180 | exit 1：脚本 180，README 写 120 |
| V5 | README 压测失败率 1%→2% | exit 1：README 写 2%，脚本 `rate<0.01` |
| V6 | README 压测 p95 800→900 ms | exit 1：README 写 900，脚本 `p(95)<800` |
| V7 | `load-test.js` 失败率阈值 0.01→0.02 | exit 1：脚本 0.02，README 写 1% |
| V8 | `load-test.js` p95 阈值 800→900 | exit 1：脚本 900，README 写 800 ms |
| V9 | README Stripe 锚点句式改写（0 处） | exit 2：锚点缺失 |
| V10 | README `HEALTH_TIMEOUT` 锚点改写（0 处） | exit 2：锚点缺失 |
| V11 | README 压测阈值锚点改写（0 处） | exit 2：锚点缺失 |
| V12 | 适配器 `StripeSignatureVerifier` 构造锚点改写 | exit 2：来源锚点 0 处 |
| V13 | `smoke.sh` 默认值赋值锚点改写 | exit 2：来源锚点 0 处 |
| V14 | `load-test.js` `http_req_failed` 锚点改写 | exit 2：来源锚点 0 处 |
| V15 | README 追加第二条 Stripe 容忍窗口声明 | exit 2：锚点 2 处 |
| V16 | `load-test.js` 追加第二条 `http_req_duration` 阈值 | exit 2：来源锚点 2 处 |
| P1 | 正对照：适配器 `Duration.ofSeconds(300)` 改等价 `Duration.ofMinutes(5)` | exit 0 |
| P2 | 正对照：README `1%` 改 `1.0%`、`800 ms` 改 `800ms` | exit 0 |
| P3 | 正对照：`load-test.js` `rate<0.01` 改 `rate<0.010` | exit 0 |

## 关键取舍

- **扩展 README 示例脚本而不是新增第 80 个脚本**：`check_readme_examples.py` 已经读 README 全文，
  新增 R7 不改变 CI 接线（docs job 已有该步骤），也保持脚本总数 79；
- **按语义换算而不是字符串相等**：Stripe 秒 / 分钟、失败率百分比 / 小数、时间单位带空格与否
  都能对上，避免把等价写法误报成漂移；
- **锚点与来源各恰好 1 处**：README 句式改写、适配器构造改写或复制第二句时都按解析口径失效
  退出 2，不默默少看一条；
- **HEALTH_TIMEOUT 说明位于 README 的 Roadmap（M146 条目）**：该句以现在时描述 `scripts/smoke.sh`
  当前默认值，且是 README 唯一写出该默认值的位置；按当前行为承诺纳入守卫，但不把 M146 的其它
  历史验收数字（如测试数）拉进来；
- **不覆盖未写成数字的容忍窗口**：`docs/api.md` 与 `docs/openapi.yaml` 只说「超过容忍期」，
  没有具体分钟数，不为此新增文档承诺；Stripe 请求超时 20 秒 / 连接超时 10 秒同样未写进
  README，不纳入本轮。

## 已知限制

- R7 只认这三个固定中文句式；若 README 改成表格、换行断句或改词（如「失败率 < 1%」），
  需要同步扩展正则；
- `scripts/load-test.js` 的 VUS / DURATION 默认值（10 / `30s`）没有在 README 中被当作默认值
  承诺（README 示例显式传 `-e VUS=20 -e DURATION=30s`），不纳入；
- Stripe 适配器的 `REQUEST_TIMEOUT`（20 秒）与连接超时（10 秒）没有文档面，不比对；
- 不校验 README 中其它脚本 / 镜像的说明文字（如 smoke 里 PostgreSQL 60 秒就绪等待）。

## 影响

- 修改文件：`scripts/check_readme_examples.py`（R7 + 解析辅助 + 自证下限 + 输出）、
  `docs/adr/0248-readme-runtime-claims.md`、`docs/adr/index.md`、`docs/operations.md`、
  `AGENTS.md`、`README.md` Roadmap、`CHANGELOG.md`；
- 不新增校验脚本，总数仍 79；不改变适配器、脚本或应用运行时行为；CI `docs` job 既有
  `check_readme_examples.py` 步骤自动执行 R7。
