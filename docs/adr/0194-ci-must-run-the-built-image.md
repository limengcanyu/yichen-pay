# ADR 0194：CI 必须真的把构建产物起起来跑一遍

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M146
- 相关：ADR 0182（e2e 脚本调用的端点必须命中契约）、ADR 0109（镜像构建韧性）、
  ADR 0149（发布坐标一致）、ADR 0189（查询参数区间）、ADR 0165（校验脚本的空真）、
  ADR 0193（上一期的唯一出口收口）

## 背景

仓库里有两类「检查」：

| 类别 | 例子 | 在 CI 里跑吗 |
|---|---|---|
| 单元 / 集成测试 | `./mvnw verify`（788 例，Testcontainers 起真实 PG） | 跑 |
| 静态一致性脚本 | `scripts/check_*.py` 36 个（契约 ↔ 后端 ↔ 前端 ↔ 文档 ↔ yml） | 跑 |
| 真的把服务起起来点一遍 | `scripts/e2e.sh`（185 行，30 项断言：健康 → 建单 → 回调 → 查询 → 部分退款 → 超额退款被拒 → 全额退款 → 流水导入 → 对账 → 差异工单） | **不跑** |
| 真的跑一遍构建出来的镜像 | `docker` job 构建出 `yichen-pay:ci` 之后 | **不跑** |

`docker` job 的三步是：`build-push-action`（`load: true`）→ Trivy 扫镜像 → 汇总漏洞并阻断。
**镜像构建成功了，但从来没有被 `docker run` 过。** `scripts/e2e.sh` 唯一的 CI 痕迹是
`check_e2e_endpoints.py`——它静态解析脚本里的路径，确认这些端点都在契约里，**保证的是 URL 拼写，
不是服务能起来**。

## 静默失效在哪

**一、镜像「构建成功」与「能启动」是两件事。** 下面每一条都能让 `docker` job 保持全绿：

- Flyway 迁移在空库跑不通（新增的 `V*.sql` 在 Testcontainers 之外的真实启动路径上失败）——
  构建阶段只 `mvn -DskipTests package`，迁移一行都不会执行，镜像照样产出，容器起来 3 秒退出。
- `/actuator/health` 被改名或加鉴权：compose 的 healthcheck 是本地用的，CI 里没有任何东西 curl 它。
- `USER yichen`（uid 1001）对 `/app/app.jar` 或日志目录没权限 → `Permission denied` 启动即死。
- ENTRYPOINT 从 `sh -c 'exec java …'` 丢掉 `exec`：信号转发失效，`docker stop` 变成等 10 秒 SIGKILL，
  优雅停机与 Outbox 收尾静默退化。
- `YICHEN_DEV_ENDPOINTS_ENABLED` 默认 `false`，`/api/dev` 不注册：e2e 的第一条回调就 404，
  而这个事实只有在本机跑过 e2e 的人知道。

**二、`e2e.sh` 自己也会漂，但它红不了。** 30 项断言里 29 处是「HTTP 码 + jq 表达式」。把创建支付的
期望码从 201 改成 200、把「超额退款必须 409」写成 400，脚本在开发者机器上一跑就红——**但只要没人跑，
它永远绿**。ADR 0182 只接管了「路径是否存在于契约」，没有接管「跑起来对不对」。

**三、发布时才第一次启动。** `release.yml` 打 tag 后重新全量测试 + 重新扫镜像再推 GHCR，
同样不启动。也就是说「这个镜像能不能起」第一次被验证，是在某个人的服务器上。

**四、静态脚本再多也补不上这一格。** 36 个脚本检查的都是「两处事实是否一致」，没有一个是
「这个产物是否运行」。这是本条与前面三十多期不同之处：缺的不是一致性，是**执行**。

## 决策

**1. 新增 `scripts/smoke.sh`：把构建产物真的起起来，跑一遍 e2e。**

- 起一个 `postgres:16-alpine`（与 `docker-compose.yml` 同一个 pinned digest）+ 一个 app 容器；
- 等 `/actuator/health` 返回 `UP`（`HEALTH_TIMEOUT` 默认 120 秒，容器提前退出立即失败）；
- 以 `BASE_URL` 指向该端口执行 `scripts/e2e.sh`，**退出码原样透传**；
- 失败时先 dump app 容器最后 200 行日志，再无条件精确清理；
- 容器与网络名一律 `yichen-pay-smoke-{db,app,net}`，并带 `io.yichen.project=yichen-pay` 标签；
  清理按**精确名**，禁止 `docker rm -f $(docker ps …)` 这类全机级过滤（本机多仓并行）。

脚本本身不构建镜像：CI 传 `APP_IMAGE=yichen-pay:ci`（复用上一步刚构建的那个），本地可传任意镜像名。

**2. CI 的 `docker` job 在漏洞汇总之后加一步 `bash scripts/smoke.sh`。**

顺序有意义：先构建、再扫漏洞、最后启动。漏洞汇总那步是 `if: always()` 的收口，冒烟放在它之后，
两者互不掩盖。

**3. 新增第 37 个校验脚本 `check_smoke_wiring.py`，守住这条链不再断。**

静态脚本守不住「跑起来对不对」，但能守住「这步还在不在」：

- R1 `docker` job 里必须在「构建镜像」之后出现 `bash scripts/smoke.sh`（顺序错也红）；
- R2 `smoke.sh` 必须真的调用 `scripts/e2e.sh` 并把 `BASE_URL` 传过去；
- R3 退出码必须透传：不允许 `|| true`、`|| echo`、`|| exit 0` 把 e2e 的失败吞掉；
- R4 该步骤不得 `continue-on-error`；
- R5 清理必须精确：脚本里出现 `docker rm -f $(` + `docker ps` 的全机级写法即红；
- R6 自证计数（脚本数 ≥ 1、e2e 断言数 ≥ 20），防空真。

**4. 文档：`docs/operations.md` 增「镜像冒烟」一节，写明 CI 与本地各怎么跑。**

## 取舍

- **不复用 `docker-compose.yml`**：compose 的 `app` 服务带 `build:`，`up` 会触发第二次镜像构建
  （CI 里就是白等 5 分钟）；而且 compose 的项目名、卷、端口与本地开发共用，CI 里清理不干净。
  两个 `docker run` + 一个专用 network 更可控。
- **冒烟不进 `test` job**：`test` job 在 ubuntu 上跑 Testcontainers 已经 15 分钟，再加一次容器编排
  只会拉长反馈；`docker` job 本来就为镜像而生。
- **不做 k6 压测进 CI**：`scripts/load-test.js` 的阈值（p95 < 800ms）在共享 runner 上会抖，
  压测属于本地/预发事项，冒烟只做功能。
- **失败即红，不加 `continue-on-error`**：这一期要的就是「镜像起不来必须红」。
- **端口默认 8080 可覆盖**：CI runner 上 8080 空闲；本地其他项目可能占着，用 `PORT` 覆盖即可。

## 已知限制

- 冒烟只覆盖 `fake` 渠道；Stripe 真实联调需要密钥，不进 CI。
- 本地跑需要先有镜像（`docker build -t yichen-pay:local .` 或 `docker compose build app`），
  `smoke.sh` 不负责构建——避免「冒烟脚本偷偷变成构建脚本」。
- 冒烟库每次新建、结束即删，与 `./mvnw verify` 的 Testcontainers 库互不相干，也不共享 Flyway 历史。
- 冒烟不覆盖控制台前端页面（`console` job 已单独构建前端并跑 vitest）；控制台接口由 `./mvnw verify`
  里的集成测试覆盖。
- 冒烟一次约 40–60 秒（含 PG 启动与应用启动），给 `docker` job 增加约 1 分钟。

## 反向验证

| 变异 | 期望 |
|---|---|
| 删掉 `ci.yml` 里的 `bash scripts/smoke.sh` 步骤 | `check_smoke_wiring` 红（R1 找不到） |
| 把该步骤挪到「构建镜像」之前 | 红（R1 顺序） |
| `smoke.sh` 里把 e2e 调用改成 `… \|\| true` | 红（R3 吞码） |
| `smoke.sh` 删掉对 `e2e.sh` 的调用 | 红（R2） |
| 给该步骤加 `continue-on-error: true` | 红（R4） |
| `smoke.sh` 清理改成 `docker rm -f $(docker ps -aq)` | 红（R5 全机级过滤） |
| 把 `e2e.sh` 里「创建支付单」的期望码 201 改成 200，再真跑一次 `smoke.sh` | 冒烟真红、日志里能看到 ❌ 与容器日志（证明它不是空转） |
