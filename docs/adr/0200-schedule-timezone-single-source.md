# ADR 0200：定时任务的触发时区必须单一来源，容器基础时区不得靠镜像默认

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M152
- 相关：ADR 0163（定时任务的键与默认值）、ADR 0006（Actuator 保护与 Trivy）、ADR 0194（CI 真跑镜像）、
  ADR 0199（Actuator 对外路径单一来源）、ADR 0143（yml 配置项必须有代码读它）、ADR 0165（校验脚本的空真）

## 背景

仓库里 14 个 `@Scheduled`：10 个用 `cron`、4 个用 `fixedDelayString`。`cron` 的语义是**本地时间**，
Spring 默认取 `TaskScheduler` 的时区，也就是 **JVM 默认时区**。

实测现状（`grep -A2 @Scheduled` + 括号内实参解析）：

| 任务 | cron | 意图（按注释与键名） | `zone` 属性 |
|---|---|---|---|
| `SubscriptionBillingScheduler` ×6 | 计费/扣款/回查/逾期/宽限期/试用到期 | 02:30、每小时第 5 分… | 有（`yichen.billing.zone`） |
| `PaymentRecoverScheduler` | 每两小时第 20 分 | 悬置单回查 | 有（`yichen.payment.zone`） |
| `ReconciliationScheduler` | `0 30 1 * * ?` | **凌晨 1:30 对前一业务日对账** | **没有** |
| `LedgerIntegrityMonitor` | `0 40 4 * * ?` | **凌晨 4:40 全账试算平衡** | **没有** |
| `AuditLogRetentionJob` | `0 30 3 * * ?` | **凌晨 3:30 批量删超期审计** | **没有** |

同时：基础镜像 `eclipse-temurin:21-jre`（Ubuntu）默认 `TZ=UTC`，`Dockerfile` 没有 `ENV TZ`，
compose 的 app 服务也没有 `TZ`。也就是说，**容器里 JVM 默认时区是 UTC**，那三个任务在容器内
按 UTC 触发 —— 换算成北京时间是 09:30、12:40、11:30。

这三个时刻都在营业时段：

| 后果 | 机制 |
|---|---|
| 对账撞营业高峰 | 全量比对当日支付/退款与渠道流水，与回调、退款重放争同一批行锁（ADR 0085/0133 那条链） |
| 账本巡检在白天跑 | 全账试算平衡要扫 `journal_line` 全表，白天扫描把 IO 与连接池借走 |
| 审计保留在白天删数据 | `DELETE` 超期 `audit_log`（默认 180 天前），批量删除持锁，与审计写入互斥 |

同一份「时区」知识散在两处语义上：`ReconciliationScheduler` 已经在构造器里注入
`yichen.reconciliation.zone` 用来**算业务日**（`clock.instant().atZone(zone).toLocalDate().minusDays(1)`，
算得对），但它的 `@Scheduled` **没有 zone**，触发时刻走 JVM 默认。**同一个类里两套时区**——一个决定
「算哪一天的钱」，一个决定「什么时候跑」，后者随镜像漂走。

这件事在 `./mvnw verify` 里完全隐形：

- `@Scheduled` 在测试里不真触发（测试直接调 `runOnce()`），时区选谁都不影响断言；
- 本机 macOS 是 `Asia/Shanghai`，本地 `docker compose up` 看到的也是「凌晨跑」，看不出问题；
- `check_timing_config`（ADR 0163）守的是「yml 有键、注解占位符默认值与 yml 一致、文档覆盖」，
  从不看 `zone` 属性；
- `check_config_keys`（ADR 0143）只要求每个 `yichen.*` 键有代码读它，`zone` 缺失不是「多了个键」而是
  「少了个属性」，两头都不在它的判据里。

## 决策

### 1. 触发时区单一来源：`yichen.schedule.zone`

```yaml
yichen:
  schedule:
    # 所有 cron 定时任务的触发时区；与 Dockerfile 的 ENV TZ 必须一致（ADR 0200）
    zone: ${YICHEN_SCHEDULE_ZONE:Asia/Shanghai}
```

10 个 cron 型注解的 `zone` **逐字**统一为 `${yichen.schedule.zone:Asia/Shanghai}`。

**为什么不复用 `yichen.billing.zone` / `yichen.payment.zone` / `yichen.reconciliation.zone`**：那几个是
**业务时区**——一笔钱算哪一天、账期从哪一刻切、月度对账单的月边界在哪。触发时区是**运维语义**：
「这批后台任务在北京时间凌晨跑」。两者今天同值（都是 `Asia/Shanghai`）是巧合，将来业务按 UTC 结算
但仍希望凌晨本地跑时，混用一个键就只能二选一。分开后，业务时区保持原样，不改既有语义。

### 2. 固定间隔任务不带 `zone`

4 个 `fixedDelayString` 任务（Webhook 投递轮询、积压检查、退款补偿、Outbox 清理）与时区无关：
间隔是相对的。给它们写 `zone` 不会改变行为，只会让人误以为「时区配错了会导致间隔漂移」。
守卫反过来断言它们**不得**带 `zone`。

### 3. 容器基础时区显式声明

`Dockerfile` 运行阶段加 `ENV TZ=Asia/Shanghai`（在 `WORKDIR` 之前，对所有后续层与容器生效；
`eclipse-temurin:21-jre` 基于 Ubuntu，自带 tzdata）。

这一条不只是为了让日志好看，而是**兜底**：只要容器默认时区与业务时区一致，将来有人写下
`LocalDate.now()`（很自然的一句）也不会把业务日算错一天。当前 `yichen-pay-app/src/main` 里
`ZoneId.systemDefault()` / `TimeZone.getDefault()` / 空参的 `LocalDate.now()` / `LocalTime.now()` /
`LocalDateTime.now()` / `new Date()` 一次都没有出现（时间一律经注入的 `Clock` + 配置的 `ZoneId`），
但这条纪律此前没有任何守卫。

实测过程中有一处差点被误判：`ConsoleReconciliationController` 与 `ConsoleStatsController` 各有一行
`LocalDate.now(reconciliationZone)` / `LocalDate.now(statsZone)`——**带参**形式显式传了配置的时区，
是正确写法。守卫因此只认**空参**：把 `now(zone)` 也算违规，只会逼人绕道去写更难读的等价代码。

**不给 compose 的 app 服务加 `TZ`**：`check_compose_env`（ADR 0145）要求 compose 设的每个变量都能在
`application*.yml` 里找到 `${NAME}` 占位符，而 `TZ` 是 JVM 级环境变量、不该出现在 Spring 配置里。
`Dockerfile` 的 `ENV` 会进入容器环境，`docker compose up` 一样拿到 `TZ`，不必在 compose 里重复一遍。

### 4. 守卫：`check_schedule_zone.py`（第 43 个脚本）

| 段 | 判什么 | 反例 |
|---|---|---|
| R1 cron 必带 zone | 每个 cron 型 `@Scheduled` 的 `zone` 必须逐字等于 `${yichen.schedule.zone:Asia/Shanghai}` | 新加一个任务忘了写 `zone` |
| R2 配置声明 | yml 必须声明 `yichen.schedule.zone`，默认值与 R1 的字面量一致 | 注解写 `/Asia/Shanghai` 而 yml 写 `UTC` |
| R3 容器时区一致 | `Dockerfile` 必须有 `ENV TZ=`，且值等于 R2 的默认值 | 镜像默认 UTC，注解却按北京时间 |
| R4 固定间隔不带 zone | `fixedDelay` / `fixedRate` 型不得出现 `zone` 属性 | 给相对间隔写 zone，误导后来人 |
| R5 禁止隐式时区 API | `yichen-pay-app/src/main` 不得出现空参的 `ZoneId.systemDefault()` / `TimeZone.getDefault()` / `LocalDate.now()` / `LocalTime.now()` / `LocalDateTime.now()` / `new Date()` | 有人图省事写 `LocalDate.now()` |
| R6 自证计数 | cron 型 ≥ 9、fixedDelay 型 ≥ 3、涉及文件 ≥ 5 | 正则失效后静默全绿（ADR 0165） |

R1 要求**逐字一致**而不是「非空」：非空只挡住「忘了写」，挡不住「写了另一个键」。今天 7 个任务
分散在两个键上，正是「非空也过」的产物。

配套测试 `ScheduleZoneTest` 从另一侧咬同一个事实：它遍历 `target/classes` 下的**全部**已编译类再反射读
`@Scheduled`（不看容器扫描的结果，否则「某个包没被扫到」就等于空真），断言 cron 型逐字相等、固定间隔型
`zone` 为空、yml 与 `Dockerfile` 的 `ENV TZ` 同值。第一版用 `ClassPathScanningCandidateComponentProvider`
只扫到 6 个任务里的 2 个 cron，计数断言当场把它拦下来了——**这就是 R6 存在的理由**。

## 取舍

- **不用 `spring.task.scheduling.time-zone`。** Spring Boot 有这个属性，但它只作用于
  `ThreadPoolTaskScheduler` 自己创建的调度器；`@Scheduled` 的 `zone` 属性优先级更高，两者并存时
  「哪一个生效」要看有没有自定义 `TaskScheduler` Bean——又一个要靠人记的两处真相。
  统一在注解上写死字面量，是「读代码就知道它按哪个时区跑」。
- **不把 cron 表达式集中到一个类。** cron 与任务的业务含义绑在一起，集中后每个任务要跨文件对照；
  ADR 0163 已定的「键在 yml、默认值在注解」不变，本期只统一 `zone`。
- **不改 `yichen.billing.zone` 等业务时区的既有语义。** 账期与业务日口径是 M30–M34 反复校准过的，
  本期只改「什么时候跑」。
- **不引入 `TimeZone.setDefault()`。** 全局改 JVM 时区会连带影响 `Instant.toString()` 之外的本地化行为
  与第三方库，且它藏在启动代码里，比一行 `ENV TZ` 更难被发现。

## 已知限制

- 脚本只静态核对注解字面量与三处配置；「时区真的生效」只能靠容器实跑验证（本期用 Dockerfile 断言
  + 一条 `docker run` 手工核对 `date` 兜住，不进 CI）。
- `ZoneOffset` / `OffsetDateTime` 之类显式偏移的写法不在 R5 禁止范围：它们本身就把偏移写明了。
- 反代与外部系统约定时区（如渠道账单按 UTC 出）不在本期：那属于渠道适配器自己的口径，已在
  `ChannelStatementPort` 的实现里各自处理。
- 业务时区三键（`payment` / `billing` / `reconciliation`）默认值目前同为 `Asia/Shanghai`，但**允许**
  运维分别设置；「三者必须同值」不是本期的判据（分开是有意的）。

## 反向验证

八段逐条 mutate 后跑 `check_schedule_zone.py`，必须按段红、基线绿、恢复后绿（实测 8/8 MISMATCH=0）：

| 段 | mutate | 脚本回声 |
|---|---|---|
| R1a | `ReconciliationScheduler` 删掉 `zone`（回到容器按 UTC 触发的原状） | `[FAIL] R1 … 的 cron 任务没有 zone：会按 JVM 默认时区触发，容器里是 UTC` |
| R1b | 计费调度改回业务时区键 `yichen.billing.zone` | `[FAIL] R1 … 的 zone 是 ${yichen.billing.zone:…}，必须逐字等于 ${yichen.schedule.zone:…}` |
| R2a | yml 的 `schedule.zone` 默认值改成 `UTC` | `[FAIL] R2 yml 里 … 默认值是 UTC，与注解字面量里的 Asia/Shanghai 不一致` |
| R2b | 删掉 yml 的 `schedule.zone` 声明 | `[FAIL] R2 application.yml 没有声明 yichen.schedule.zone` |
| R3 | `Dockerfile` 的 `ENV TZ` 改成 `UTC` | `[FAIL] R3 Dockerfile 的 ENV TZ=UTC 与 … 默认值 Asia/Shanghai 不一致` |
| R4 | 给 `WebhookScheduler`（固定间隔）写上 `zone` | `[FAIL] R4 … 是固定间隔任务却写了 zone=…` |
| R5 | 控制台里插一句空参 `LocalDate.now()` | `[FAIL] R5 … 用了 LocalDate.now()：隐式时区在容器里是 UTC` |
| R6 | 脚本里 `MIN_CRON` 抬到 500 | `[FAIL] R6 只解析到 10 个 cron 任务（下限 500）：正则没咬住，不许报 OK` |

R1b 是这期的核心反例：「非空」这条判据对它完全无效——`yichen.billing.zone` 是个合法的非空时区，
注解看上去毫无问题，但它**不跟随** `YICHEN_SCHEDULE_ZONE`：运维要统一改触发时区时，这 6 个任务
留在原地，多出来的差异没有任何人去核对。这正是本期要收掉的「两处本该一致、无人检查」。
