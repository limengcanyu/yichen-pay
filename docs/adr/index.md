# 架构决策记录

记录影响架构走向的关键决策及取舍。新增决策使用 `docs/adr/NNNN-短标题.md` 命名。

| 编号 | 标题 | 状态 |
|---|---|---|
| [0001](0001-tech-stack.md) | 技术栈选择 Java 21 + Spring Boot 3 | 已采纳 |
| [0002](0002-m3-routing-fallback-webhook.md) | M3 多渠道路由、失败降级与出站 Webhook | 已采纳 |
| [0003](0003-m4-refund-two-phase-and-outbox-recovery.md) | 退款两阶段事务与 Outbox 卡单回收 | 已采纳 |
| [0004](0004-m6-api-key-authentication.md) | M6 可选 API Key 鉴权 | 已采纳 |
| [0005](0005-m6-rate-limit-and-body-limit.md) | M6 单实例限流与请求体上限 | 已采纳 |
| [0006](0006-m6-actuator-security-and-trivy.md) | M6 Actuator 运维鉴权与镜像漏洞扫描 | 已采纳 |
| [0007](0007-m6-tag-release-channels.md) | M6 标签驱动的版本与发布渠道 | 已采纳 |
| [0008](0008-upgrade-spring-boot-4.md) | 升级 Spring Boot 4 以清除高危依赖漏洞 | 已采纳 |
| [0009](0009-m8-console-authentication-and-tenant-isolation.md) | M8 控制台认证与多商户隔离 | 已采纳 |
| [0010](0010-merchant-api-keys.md) | 多商户 API Key 与写入租户隔离 | 已采纳 |
| [0011](0011-merchant-scoped-reconciliation.md) | 对账数据商户化 | 已采纳 |
| [0012](0012-merchant-scoped-webhook.md) | Webhook 商户化 | 已采纳 |
| [0013](0013-console-reconciliation-operations.md) | 控制台对账运营闭环 | 已采纳 |
| [0014](0014-console-reconciliation-statements.md) | 控制台对账运营补完 | 已采纳 |
| [0015](0015-audit-log.md) | 操作审计日志 | 已采纳 |
| [0016](0016-merchant-suspension-and-key-lifecycle.md) | 商户停用与 API Key 生命周期 | 已采纳 |
| [0017](0017-merchant-self-service-api-keys.md) | 商户自助管理 API Key | 已采纳 |
| [0018](0018-merchant-rate-limit-quota.md) | 商户维度限流配额 | 已采纳 |
| [0019](0019-webhook-dead-letter-retry.md) | Webhook 死信重试 | 已采纳 |
| [0020](0020-webhook-delivery-backlog.md) | Webhook 投递积压概览 | 已采纳 |
| [0021](0021-per-merchant-quota.md) | 商户配额按商户配置 | 已采纳 |
| [0022](0022-webhook-backlog-alert.md) | Webhook 积压告警 | 已采纳 |
| [0023](0023-console-build-and-spa-fallback.md) | 控制台构建接入与 SPA 深链回退 | 已采纳 |
| [0024](0024-payment-creation-reservation-and-callback-retry.md) | 支付创建的本地预占与回调并发处理 | 已采纳 |
| [0025](0025-console-login-failure-limit.md) | 控制台登录失败次数限制 | 已采纳 |
| [0026](0026-audit-log-retention.md) | 审计日志保留与清理 | 已采纳 |
| [0027](0027-console-controller-split.md) | 控制台接口按职责拆分控制器 | 已采纳 |
| [0028](0028-console-session-hardening.md) | 控制台会话加固 | 已采纳 |
| [0029](0029-observability-alerting.md) | 可观测性闭环：指标、抓取与告警 | 已采纳 |
| [0030](0030-subscription-billing-scope.md) | 订阅计费范围与分期 | 已采纳 |
| [0031](0031-subscription-billing-job.md) | 订阅计费任务：等长账期推进与可重跑出账 | 已采纳 |
| [0032](0032-invoice-payment-and-overdue.md) | 账单收款、支付回写与逾期判定 | 已采纳 |
| [0033](0033-subscription-payment-method-and-auto-charge.md) | 订阅支付方式与自动扣款（M31 三期） | 已采纳 |
| [0034](0034-charge-attempt-console-and-manual-retry.md) | 扣款尝试读模型与控制台手动重扣（M31-3） | 已采纳 |
| [0035](0035-charge-unknown-resolution.md) | 扣款结果未知的自动收口：原幂等键重放（M32-1） | 已采纳 |
| [0036](0036-charge-lookup-recovery.md) | 扣款结果未知的只读回查收口（M32-2） | 已采纳 |
| [0037](0037-subscription-merchant-ownership.md) | 订阅与账单的商户归属（M33-1） | 已采纳 |
| [0038](0038-subscription-merchant-scope.md) | 订阅子树的商户级隔离与控制台切片（M33-2） | 已采纳 |
| [0039](0039-past-due-closure.md) | 逾期订阅宽限期收口：超期转取消、账单不作废（M34-1） | 已采纳 |
| [0040](0040-console-billing-lists.md) | 控制台订阅与账单只读列表（M35-1） | 已采纳 |
| [0041](0041-console-subscription-actions.md) | 控制台订阅写操作：取消、结束试用与手动出账（M36-1） | 已采纳 |
| [0042](0042-invoice-void.md) | 控制台账单作废：原因必填、在途单拒绝（M36-2） | 已采纳 |
| [0043](0043-plan-catalog.md) | 套餐主数据：价格快照、等长账期、按套餐建订阅（M37-1） | 已采纳 |
| [0044](0044-console-plan-admin.md) | 控制台套餐管理：列表、创建与归档（M37-2） | 已采纳 |
| [0045](0045-console-billing-detail.md) | 控制台订阅与账单详情（M38-1） | 已采纳 |
| [0046](0046-plan-price-versioning.md) | 套餐价目版本化：改价不影响存量订阅（M39-1） | 已采纳 |
| [0047](0047-plan-price-migration.md) | 存量订阅迁移到新价目：只改快照、不动账单（M40-1） | 已采纳 |
| [0048](0048-console-payment-method-rebind.md) | 控制台换卡入口：只绑定不解绑，token 手工录入（M41-1） | 已采纳 |
| [0049](0049-natural-month-billing-period.md) | 自然月账期：单位化账期 + 锚定日，存量订阅保持等长平移（M41-2） | 已采纳 |
| [0050](0050-trial-expiry-closure.md) | 试用到期收口：自动出账、交给扣款任务，无卡宽限后转逾期（M42-1） | 已采纳 |
| [0051](0051-subscription-plan-change.md) | 订阅换套餐：试用期立即生效、正常计费期末生效，不折算不退款（M42-2） | 已采纳 |
| [0052](0052-upgrade-proration.md) | 升级立即生效并按剩余时间补差（M42-3） | 已采纳 |
| [0053](0053-cancel-pending-plan-change.md) | 撤销待生效的换套餐登记（M43-1） | 已采纳 |
| [0054](0054-downgrade-refund.md) | 降级立即生效并按剩余时间退差价（M44-1） | 已采纳 |
| [0055](0055-invoice-kind-filter.md) | 账单按类型过滤（M45-1） | 已采纳 |
| [0056](0056-invoice-summary.md) | 账单金额概览：一次聚合、按状态与类型分桶（M45-2） | 已采纳 |
| [0057](0057-subscription-pause.md) | 订阅暂停与恢复：暂停冻结账期、恢复按暂停时长顺延（M46-1，决策 2 被 0058 修订） | 已采纳 |
| [0058](0058-pause-charge-freeze.md) | 暂停期间的扣款冻结：不扣、不消耗阶梯、不转逾期（M46-2） | 已采纳 |
| [0059](0059-pause-visibility.md) | 暂停状态的运营可见性：扣款尝试带订阅状态（M47-1） | 已采纳 |
| [0060](0060-charge-stall-reason.md) | 扣款停滞原因归因：一张待收账单为什么停着（M47-2） | 已采纳 |
| [0061](0061-stall-reason-action.md) | 停滞原因到动作的闭环：恢复/绑卡直达（M48-1） | 已采纳 |
| [0062](0062-charge-stall-summary.md) | 扣款停滞概览：按账单去重、按原因分桶（M48-2） | 已采纳 |
| [0063](0063-ledger-integrity-check.md) | 账单与账本一致性巡检：凭证缺失、不平、金额不符（M49-1） | 已采纳 |
| [0064](0064-ledger-integrity-view.md) | 账本巡检的控制台页面：只读、只报差异、只给管理员（M49-2） | 已采纳 |
| [0065](0065-refund-detail.md) | 退款单详情页：本体 + 来源支付单 + 凭证摘要（M50-1） | 已采纳 |
| [0066](0066-payment-detail-refunds.md) | 支付详情补退款记录：兼容扩展 `refunds`，与退款列表共用投影（M50-2） | 已采纳 |
| [0067](0067-refund-list-by-payment.md) | 退款列表按支付单过滤：`paymentId` 等值条件 + 锁定上下文（M50-3） | 已采纳 |
| [0068](0068-daily-stats.md) | 支付与退款按日趋势：一个聚合端点、日界同对账、空日补 0、纯 CSS 柱图（M51-1） | 已采纳 |
| [0069](0069-list-date-range.md) | 列表日期区间过滤与趋势下钻：含端点、日界同源、锁定标签（M51-2） | 已采纳 |
| [0070](0070-reconciliation-daily.md) | 对账差异按日趋势：按业务日归日、零差异批次也出现、工单是快照（M52-1） | 已采纳 |
| [0071](0071-reconciliation-drilldown.md) | 对账趋势下钻：批次按单日过滤、空柱不可点、只锁日期一维（M52-2） | 已采纳 |
| [0072](0072-recon-ticket-list.md) | 差异工单独立列表：OPEN 优先、商户按明细切片、路由顺序约束（M53-1） | 已采纳 |
| [0073](0073-recon-ticket-batch-resolve.md) | 差异工单批量处理：部分成功三段返回、备注必填、逐条审计、权限显式声明（M53-2） | 已采纳 |
| [0074](0074-recon-ticket-aging.md) | 工单账龄与积压：四档全量、服务端时钟、单侧金额、商户切片（M54-1） | 已采纳 |
| [0075](0075-recon-ticket-detail.md) | 工单详情与处置时间线：三查询组装、审计时间线正序、越权统一 404、详情页不放动作（M55-1） | 已采纳 |
| [0076](0076-recon-ticket-local-order.md) | 工单回指本地单据：按渠道号+渠道+商户反查、本地无单为 null、只回最小字段（M55-2） | 已采纳 |
| [0077](0077-console-overview.md) | 控制台运营总览：一个只读端点聚合六区块、复用既有口径、今日由注入 Clock 算、只给跳转不给动作（M56-1） | 已采纳 |
| [0078](0078-overview-drilldown.md) | 运营总览的下钻：每块只带能对齐数字的一个维度、今日用具体日期、目标页只读一次 query 不回写 URL、Webhook 按 PENDING 优先、不跨页比对数字（M56-2） | 已采纳 |
| [0079](0079-recon-rerun-comparison.md) | 对账批次重跑前的差异对比：内存快照四组、两条恒等式、闭合与不在范围分开、明细截断但计数真实、开放 API 契约不变（M57-1） | 已采纳 |
| [0080](0080-recon-rerun-log.md) | 重跑对比的历史留痕：只增不改的 `recon_rerun_log`、两个批次号不加外键、只存计数不存明细、写入与重跑同事务、按业务日查（M57-2） | 已采纳 |
| [0081](0081-recon-ticket-resolution-trail.md) | 差异工单的处置留痕：`resolved_by` / `resolved_at` 与 `updated_at` 解耦、迁移从 `audit_log` 回填历史处理人、只在 OPEN→RESOLVED 那一次写入、操作人由调用方传入、列表按处理人精确筛选（M57-3） | 已采纳 |
| [0082](0082-console-recon-batch-provider-filter.md) | 批次按渠道筛选：`provider` 等值可选、与 `bizDate` 相乘定位单批、未知渠道返回 0 条而非 400、条件不拼 `WHERE`、不加索引、前端用输入框并把筛选写进地址栏（M57-4） | 已采纳 |
| [0083](0083-payment-order-close.md) | 未支付支付单的关单：先渠道后本地、`CREATED`/`PAYING` 之外拒绝、幂等、关单后迟到回调只观测不复活（M58-1） | 已采纳 |
| [0084](0084-console-payment-close.md) | 控制台关单入口：同一用例不复制逻辑、商户自助 `authenticated()`、每次动作一条 `PAYMENT_CLOSE` 审计、只在未支付行给按钮（M58-2） | 已采纳 |
| [0085](0085-dependency-vulnerability-surveillance.md) | 依赖与漏洞巡检常态化：Dependabot 四生态分链分组不开 auto-merge、定时 Trivy 出 SARIF、巡检只发现不阻断、SARIF 上传允许失败（M59-1） | 已采纳 |
| [0086](0086-shared-postgres-test-container.md) | 集成测试共享一个 PostgreSQL 容器：单例由 Ryuk 回收、每方法前按 `information_schema` 动态 truncate、重放默认商户与管理员种子、只共享容器不共享上下文（M59-2） | 已采纳 |
| [0087](0087-frontend-dependency-upgrade-route.md) | 前端依赖主版本升级分三层（构建与测试栈 → Vue 运行时 → lint），TypeScript 主版本暂不升并由 Dependabot 忽略：`typescript-eslint` peer 上限 `<6.1.0`、`vue-router 5` 要求 `vite >=7`（M60） | 已采纳 |
| [0088](0088-ledger-integrity-monitor.md) | 账本一致性巡检定时化：复用 M49 扫描、Gauge/Counter 双轨指标、状态切换才告警、只发现不处置（M61-1） | 已采纳 |
| [0089](0089-orphan-ledger-entry.md) | 巡检反向补「孤儿凭证」：从凭证号剥单号 LEFT JOIN 业务单，`ORPHAN_ENTRY` 排第四、不参与商户切片、前端不可点（M61-2） | 已采纳 |
| [0090](0090-ledger-trial-balance.md) | 全账试算平衡：按币种校验全表借贷相等、全表不平凭证、科目净额（首个余额视图），独立端点并入巡检页（M61-3） | 已采纳 |
| [0091](0091-merchant-settlement-balance.md) | 商户待结算净额：凭证号反查商户，一行给收款/退款/净额/凭证数，孤儿不进商户、差异行带出净额（M61-4） | 已采纳 |
| [0092](0092-settlement-batch.md) | 结算批次：批次+逐凭证明细，`entry_no` 全局唯一挡重复结算，期间用业务日半开区间，净额可负，只到「已确认」不动钱（M62-1） | 已采纳 |
| [0093](0093-settlement-payout.md) | 结算出账：借 2201 / 贷 1101、凭证号由批次号推导、只允许 CONFIRMED→SETTLED、不打款只登记、负净额拒绝/零额无凭证、商户净额扣已出账（M62-2） | 已采纳 |
| [0094](0094-settlement-ledger-integrity.md) | 结算链进巡检：加第三条链不新增差异类型、只数净额>0 的已出账批次、应记金额取批次净额、孤儿扫描加第三段 UNION（M62-3） | 已采纳 |
| [0095](0095-settlement-reversal.md) | 结算冲红：独立前缀 `JE-UNSETTLE-`、借 1101/贷 2201、`SETTLED→REVERSED` 终态、释放区间可重生成、净额按科目方向算、冲红入巡检（M62-4） | 已采纳 |
| [0096](0096-settlement-statement.md) | 结算对账单：快照而非视图（只增不改）、只对 CONFIRMED/SETTLED/REVERSED 出单、CSV 一行一条明细、商户自助越权 404（M63-1） | 已采纳 |
| [0097](0097-settlement-diff-gate.md) | 出账前对账差异闸门：只拦 settle、按商户+币种+业务日区间数 OPEN 工单、默认硬拦可配告警、差异数暴露在批次详情（M63-2） | 已采纳 |
| [0098](0098-settled-with-diffs-audit.md) | 结算对账差异事后复核：进账本一致性巡检新增 `SETTLED_WITH_DIFFS`、只报已出账批次、口径与闸门一致、finding 加可选 `detail`（M63-3） | 已采纳 |
| [0099](0099-settlement-monthly-report.md) | 结算月报：跨批次按资金发生时间归月、查询不落快照、净额>0 才统计、月份边界取 `yichen.reconciliation.zone`、币种不折算（M64-1） | 已采纳 |
| [0100](0100-settlement-month-statement.md) | 月度对账单：商户 × 币种 × 月份的快照，口径复用月报查询、事件指纹幂等、空月份不出单、管理员必须指名商户（M64-2） | 已采纳 |
| [0101](0101-settlement-month-statement-batch.md) | 月度对账单批量出单：只编排不重写口径、不传商户号即枚举当月有资金流的全部商户、逐户四态（新建/复用/跳过/失败）、部分成功、上限 500、审计记一条（M65-1） | 已采纳 |
| [0102](0102-settlement-month-statement-export-bundle.md) | 月度对账单批量打包：一个 zip 一份索引 + 每单一 CSV、每商户只打最新一份、币种必填不混币、空集 404 超量 400、只读但记审计（M65-2） | 已采纳 |
| [0103](0103-settlement-month-statement-coverage.md) | 出单覆盖概览：应当出的单与已出的单并列比对、四态（缺失/多版本/额外/已覆盖）、异常优先排序、复用月报归月 SQL、空集 200 不 404、只读不审计（M66-1） | 已采纳 |
| [0104](0104-coverage-actions.md) | 覆盖表动作闭环：不新增端点复用 batch 与 list、补出单按 `statementCount=0` 分配、SKIPPED 当口径漂移告警、看版本行内展开不跳页、不给冲红作废（M66-2） | 已采纳 |
| [0105](0105-month-statement-drift.md) | 月度对账单漂移自检：三态 MATCH/DRIFT/GONE、六项逐项比对只列不一致、复用归月 SQL、月份边界取快照时区取当前配置、只读不修正快照（M67-1） | 已采纳 |
| [0106](0106-statement-drift-console.md) | 漂移自检的控制台呈现：入口挂单据行、一次一份不做批量、用对话框、三态各自呈现、差异两列并排不判方向、不给重新出单（M67-2） | 已采纳 |
| [0107](0107-month-statement-drift-scan.md) | 整月漂移体检：一个端点扫整月、只返回不一致的行、只扫已出单不碰该出未出、同商户多版本共享一次重算、抽出 compare 复用、GONE 优先、仅平台管理员、不定时化（M68-1） | 已采纳 |
| [0108](0108-drift-scan-console.md) | 整月漂移体检的控制台呈现：入口与「出单覆盖」并列仅管理员、沿用月报月份币种不另设筛选器、对话框顶部四块计数正文只列异常、行内「自检」关体检开自检不叠两层、截断显式提示、打开即查关闭即清（M68-2） | 已采纳 |
| [0109](0109-image-build-download-resilience.md) | 镜像构建里依赖下载的韧性：去掉 npm 缓存挂载（gha 缓存里的 tarball 损坏只能重跑）、npm 放宽重试并关掉 audit/fund、Maven 显式重试参数、CI 缓存策略不动（M69-0） | 已采纳 |
| [0110](0110-drift-scan-repair.md) | 体检到补发的动作闭环：只在 `DRIFT` 行给「补发」、复用单户生成端点、用返回单号是否变化区分新建与复用、二次确认说明旧单原样保留、动作后重拉体检（M70-1） | 已采纳 |
| [0111](0111-month-statement-versions.md) | 多版本月度对账单的版本标识：版本是派生值不落库、分组键 `(merchant_id, month, currency)`、相关子查询替代窗口函数、列表与详情同口径、`versionCount==1` 不出徽标（M70-2） | 已采纳 |
| [0112](0112-payment-parked-recovery.md) | 普通支付单悬置的渠道回查收口：只回查不重放（普通支付渠道创建无幂等键）、与扣款收口按 `invoice_id` 互斥、24 小时安静期 + 7 天窗口、不回写 `updated_at`、独立开关不挂计费调度（M71-1） | 已采纳 |
| [0113](0113-payment-stalled-console.md) | 悬置支付单的控制台可见面与手动回查：复用支付列表加 `stalled` 不新建端点、筛选与任务候选查询逐字一致、阈值随响应回带、摘要分「等自动/须人工」两个数、手动回查对商户开放且只读不改钱、不做批量回查（M71-2） | 已采纳 |
| [0114](0114-parked-alerts.md) | 悬置量的告警闭环：两条 parked 都告警且阈值取 `> 0`、规则必须带 `enabled` 前置（关开关只停调度、Gauge 会停在旧值），为此补两个 `enabled` Gauge、`for: 30m`、severity 取 warning、不加「任务未启用」告警、不动 Grafana 面板（M72） | 已采纳 |
| [0115](0115-overview-parked.md) | 把三类悬置并进运营总览：加第七区块 `parked`，只数自动机制已放弃的部分（支付/扣款超窗口、退款超处理超时），三数不合并、窗口内不计，阈值在控制器算好传给仓储，三个数字各自下钻（支付 `stalled=1`、扣款 `status=PAYING`、退款 `status=PROCESSING`），不新建列表页或筛选端点（M73） | 已采纳 |
| [0116](0116-charge-manual-recover.md) | 扣款未知单的手动回查：端点挂在扣款尝试上并复用 `recoverUnknownCharge`、存在性校验借用扣款投影（普通支付单天然 404）、对商户开放因为不动钱、审计 `CHARGE_RECOVER` 与 `PAYMENT_RECOVER` 分开、前端只给 `PAYING` 行按钮、不做批量回查（M74） | 已采纳 |
| [0117](0117-refund-manual-replay.md) | 退款卡单的手动重放：新 `replayRefund` 而不复用按超时过滤的 `recoverStaleRefunds`、会写钱但对商户开放（渠道按退款单号幂等）、复用 `doCompleteRefund` 的终态守卫收敛重复点击、四态 outcome（`STILL_PROCESSING` 不等于失败）、审计 `REFUND_REPLAY` 与 `yichen.refund.manual_replay`、前端只给 `PROCESSING` 行按钮、不做批量重放（M75） | 已采纳 |
| [0118](0118-manual-action-effect.md) | 人工介入的效果回看：数据取审计表而非新建表/计数器、三类各返回次数/单据数/仍未收敛三数、未收敛按当前状态判定不套时间阈值、并进悬置区块不加第八区块、窗口可配且商户切片沿单据归属而非审计的 `merchant_id`、只读不下钻（M76） | 已采纳 |
| [0119](0119-manual-review-mark.md) | 人工结案标记：结案不改单据状态（改状态会释放账单在途名额与退款额度）、新增 `manual_review` 表只进 app 层不进 core 端口、客观量 Gauge 保留而告警与总览切到 `unreviewed`、前置条件为仍在未完成状态否则 409、撤销留痕不物理删、四值结论与 512 字备注、商户自助不动钱（M77） | 已采纳 |
| [0120](0120-manual-review-log.md) | 人工结案台账：按结案记录而非按单据组织、`stillStuck` 服务端算、汇总用 `activeStuck`/`activeSettled` 表达「结案有没有用」、`status` 专指结案有效性、商户归属沿单据不冗余列、只读但行内保留撤销、不写审计不做导出（M78） | 已采纳 |
| [0121](0121-terminal-review-stops-retry.md) | 终局结案退出自动重放：按结论分级（`CHANNEL_ABSENT` / `MANUAL_SETTLED` 终局），四条重放/回查候选 SQL 加 `NOT EXISTS`、撤销即恢复、不落 `stop_retry` 列、积压计数口径不跟着变、台账给 `stopsRetry`（M79） | 已采纳 |
| [0122](0122-settled-unbooked.md) | 线下已了结的账本留痕核对：只核 `MANUAL_SETTLED`（唯一声称资金动过的结论），台账加 `hasLedgerEntry` / `unbooked` 过滤 / 汇总 `settledUnbooked`，凭证号复用记账端前缀常量、与 M49 巡检同源，只回答「有没有」不自动补账（M80） | 已采纳 |
| [0123](0123-manual-ledger-entry.md) | 线下已结的补账凭证：只接受 `MANUAL_SETTLED`，金额科目方向照抄单据、请求体无参数，凭证号 `JE-MANUAL-<单号>` 独立前缀，已有凭证即 409，仅平台管理员、审计 `MANUAL_ENTRY_POST`，不做红冲（M81） | 已采纳 |
| [0124](0124-ledger-entry-reversal.md) | 补账凭证的红冲：只冲 `JE-MANUAL-`、追加 `JE-REVERSAL-<原凭证号>` 反向凭证、原凭证不删不改、一张只能冲一次、不改变缺口口径（避免重补静默失败）、仅平台管理员、审计 `MANUAL_ENTRY_REVERSE`；`entry_no` 扩到 128（M82） | 已采纳 |
| [0125](0125-ledger-integrity-manual-entries.md) | 账本巡检承认人工凭证与红冲：单据的凭证候选变成集合（`JE-PAY-`/`JE-REFUND-`/`JE-MANUAL-`/各自 `JE-REVERSAL-`）、判定改成「净借方」、新增 `REVERSED_ENTRY` 排在金额不符之前、商户净额同样认人工与红冲、孤儿扫描留到 M83-2（M83-1） | 已采纳 |
| [0126](0126-auto-posting-avoid-manual-entry.md) | 自动记账避让已生效的补账凭证：`LedgerPort` 增加 `exists(entryNo)`、回调成功分支先判「人工凭证存在且未被红冲」才跳过记账、状态推进与 Outbox 照常、红冲后允许自动记账（净额口径与 ADR 0125 一致）、支付与退款两处都改、`yichen.ledger.posting_skipped{reason}`；补账与回调并发窗口留作后续（M83-2） | 已采纳 |
| [0127](0127-manual-entry-and-callback-serialization.md) | 补账与回调按业务单行串行化：两个仓储端口加 `findByIdForUpdate`（`SELECT … FOR UPDATE`）、回调侧读取单据即取锁、补账侧改事务方法且**先锁后判** `hasAnyEntry`、锁顺序固定为「业务单行 → 凭证」、不做锁等待超时；红冲与回调的并发留作后续（M83-3） | 已采纳 |
| [0128](0128-journal-subject-no-and-manual-reentry.md) | 凭证按业务单号归集与补账重新入账：`journal_entry` 加 `subject_no`（V36 回填 + 部分索引），凭证身份不再靠凭证号 `LIKE`/`substring` 反推；人工凭证序号化 `JE-MANUAL-<单号>#<n>`（`#` 避免与单号里的 `-` 歧义，序号在业务单行锁内推 max+1）；补账判定拆成「自动链精确 + 人工链存在未被红冲」，全红冲后允许重补；台账取最新一张（LATERAL）且 `has_ledger_entry` 改「存在未红冲」；巡检按 `#` 边界取人工链序号族、商户净额改取 `subject_no`（M83-4） | 已采纳 |
| [0129](0129-orphan-scan-manual-and-reversal-entries.md) | 孤儿扫描覆盖人工补账与红冲：新增 `JE-MANUAL-` 支以 `subject_no` 为单号（不 `substring` 剥凭证号，`#n` 会把单号带歪）、一单一条且两边都 join 支付/退款表；新增 `JE-REVERSAL-` 支只判「原凭证在不在」，不继承原凭证的孤儿判定以免同一件事报两行；`order_type` 加 `MANUAL` / `REVERSAL`，不新增 `LedgerIntegrityIssue` 枚举值、不动 `checked*` 计数（M83-5） | 已采纳 |
| [0130](0130-duplicate-entry-detection.md) | 账本巡检识别重复入账：新增 `DUPLICATE_ENTRY`（第七值，追加末尾），判据收紧到「自动链与人工补账链各记一次全额」，判多/判少仍归 `AMOUNT_MISMATCH`；判定顺序插在「已红冲」之后、「金额不符」之前，否则 2 倍净额永远落不到重复上；多余固定是人工那张（自动凭证是回调事实），finding 加可空 `redundantEntryNo` 供页面一键红冲，不新增动作接口、不自动修正历史双记（M84-1） | 已采纳 |
| [0131](0131-ledger-integrity-entry-drilldown.md) | 巡检行的凭证下钻：finding 加 `entryNos`（六支巡检 SQL 各自 `STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no)`，空值给空列表）、新增批量 `GET /api/console/ledger/entries?entryNos=`（1–50 张，参数必须整体 URL 编码——补账重补号带 `#`，不编码会被当 fragment 丢掉）、返回分录明细与 `reversible`（服务端判 `JE-MANUAL-` 且未红冲，与红冲接口同一规则）、前端用 `el-table` 行展开而非抽屉；修正 ADR 0129 引用的单张端点从未存在（M84-2） | 已采纳 |
| [0132](0132-settlement-entry-subject-no.md) | 结算凭证纳入 `subject_no`：`SettlementPosting` 出账与冲红改用带归属的构造，值是批次号，`findEntryNosBySubject` 对结算批次也能取回一正一反两张；语义放宽为「凭证归属的单据号」，类型仍由凭证号前缀判断，不加 `subject_type`（会引入一份必须与前缀同步的冗余枚举）；V37 只回填 `subject_no IS NULL` 的行，可重复执行；孤儿扫描的结算两支改 `COALESCE(je.subject_no, substring(...))`，`settlement_batch.journal_entry_no` 仍是出账事实来源，两套口径刻意并存（M84-3） | 已采纳 |
| [0133](0133-reversal-participates-target-lock.md) | 红冲参与业务单行锁：抽出 `LedgerTargetLock`（补账与红冲共用一把锁，`lockByOrderNo` 按「支付单 → 退款单」尝试、都找不到返回 false 让孤儿照常冲）、红冲改 `@Transactional` 且顺序固定「业务单行 → 凭证行」、凭证行锁职责收窄到「孤儿凭证」；补上 ADR 0127 限制 4 留的漏记窗口——回调曾在红冲未提交时读到旧状态而白跳过 `JE-PAY-`（M85） | 已采纳 |
| [0134](0134-manual-entry-lock-timeout.md) | 控制台人工入口的等锁上限：补账与红冲在任何加锁语句前执行 `SET LOCAL lock_timeout`（默认 3000ms，`<=0` 关闭），等锁超时与死锁按 SQLState `55P03` / `40P01` 翻成 409「该单据正被另一个操作占用」，不自动重试；回调路径不加（等待语义该由渠道超时决定）；推翻 ADR 0127 / 0133 的「不做锁等待超时」（M86） | 已采纳 |
| [0135](0135-refund-replay-lock-timeout.md) | 退款卡单重放的等锁上限：抽 `app.lock.StatementLockTimeout` + `LockTimeoutException`（`LedgerTargetLock` 改委托），退款结果回写锁退款单行前 `SET LOCAL lock_timeout`（`yichen.refund.lock-timeout-ms` 默认 3000），`recoverStaleRefunds` 跳过被占单不中断整批、手动重放交 409；立判据「上限加在谁在等这一侧，看有没有上游超时兜底」，并撤回「结算出账也持行锁」的猜测（M87） | 已采纳 |
| [0136](0136-lock-timeout-metrics.md) | 锁等待超时的计数与告警：计数器 `yichen.lock.timeouts` 带两个标签——`zone`（`api` / `console` / `recovery`，按驱动方分因处置不同）与 `target`（`payment` / `refund` / `unknown`，红冲按「支付单 → 退款单」试时类型未知不猜），基数固定 5 种组合；计数点放在 `StatementLockTimeout.translate` （所有上限都从这里过，将来第四处自动带上），只在命中 SQLState `55P03` / `40P01` 时计数；告警 `increase(yichen_lock_timeouts_total[10m]) > 20`、`for: 5m`、warning；不记录「谁在占着」（需 `pg_locks` 联查，属运维视角）；已知限制四条（进程内累计重启归零、只统计放弃不统计慢等、多实例各自求和、阈值不区分 zone）（M88） | 已采纳 |
| [0137](0137-lock-timeout-panel.md) | 锁超时上总览面板：加在既有 `yichen-pay-overview.json`（第 9 个面板）而不新开仪表盘，A 查询 `sum by (zone) (increase(yichen_lock_timeouts_total[10m]))` 与 `YichenLockTimeouts` 语义完全一致、阈值线 20；用 `increase` 不用原始计数器（重启归零会让曲线掉 0 像「自己好了」）；只按 zone 拆不按 target 拆（三条线一屏可扫，`recovery` 长期非零＝卡单不收敛；五条线会让人先数颜色）；已知限制：多实例求和、不区分 target、阈值在两处各写一遍、面板只在 observability profile 下可见。附带：`AbstractPostgresIntegrationTest` 容器加 `io.yichen.project=yichen-pay` 标签，清理只按该标签过滤，不再用全机级 `label=org.testcontainers=true`（M89） | 已采纳 |
| [0138](0138-lock-timeout-recording-rule.md) | 锁超时口径收敛到记录规则、规则可被测试：新增记录规则 `yichen:lock_timeouts:10m = sum by (zone) (increase(yichen_lock_timeouts_total[10m]))`，告警改判 `yichen:lock_timeouts:10m > 20`、面板改画同一序列，**窗口与聚合只剩一处**；阈值仍在两处（告警判定 20、面板参考线 20），但面板线降级为纯视觉参考，判定唯一来源仍是 `alerts.yml`（编码成 0/1 越线指标能让数值只剩一处，代价是表达式读不出「超过多少」，不划算）；另一半是规则文件从未被测试——`promtool check rules` 只校语法，窗口写错、阈值少个 0、`for` 变 0m 都能过，新增 `alerts_test.yml` 用 `promtool test rules` 断言记录规则增量与告警触发/`for` 生效/`zone` 标签，不测 20-21 边界（`increase()` 外推让边界取决于样本相位）；CI `docs` 任务加「语法 + 语义」两步并固定 `prom/prometheus:v3.17.0`（M90） | 已采纳 |
| [0139](0139-threshold-recording-rule-and-full-rule-tests.md) | 阈值也是记录规则、告警规则测试全覆盖：新增 `yichen:lock_timeouts:threshold = vector(20)`，告警改判 `> scalar(yichen:lock_timeouts:threshold)`、面板 B 读同一条序列——**窗口、聚合、阈值都只剩一处**，剩下的一处是面板上色（Grafana 阈值不能引用查询结果，只决定颜色）。`scalar()` 不是随手写的：左边带 `zone`、阈值无标签，直接比较按标签全等匹配得到空集（**告警永远不响**）、`on()` 会把结果标签裁剪成 on 列表（`zone` 丢失、无法定位）、`ignoring(zone)` 撞 many-to-one 加载即报错，四种写法都实测过。测试从 1 条样例扩到 14 条全覆盖，每条至少「不触发 + 过 `for` 后触发」两个断言，按形态分四组（`for` 持续时间 / `enabled` 前置 / 秒数阈值 / `increase` 窗口与阈值）；`for: 26h` 的巡检盲区规则单独放`alerts_test_long_for.yml`，因为 test case 级 `interval` 不改采样间隔（实测），只能靠文件级 `evaluation_interval: 1h`；代价是 14 条文案钉进 `exp_annotations`，改文案必须同步改测试（M91） | 已采纳 |
| [0140](0140-alert-coverage-self-check.md) | 告警规则、语义测试与运维文档的一致性自检：一条告警有四处落点（`alerts.yml` 规则、`alerts_test*.yml` 语义断言、`docs/operations.md` 处置表、面板 JSON 的 `yichen:` 引用），全靠人工同步；`promtool check rules` 只看语法、`promtool test rules` 只看已写了的规则，都不会因为「新增告警没写测试 / 删告警没改文档 / 改名只改一半」失败。新增 `scripts/check_alert_coverage.py`（无第三方依赖、行首窄正则、不引 YAML 解析）校验五类关系：每条 `alert` 有 `alertname` 断言、在处置表里有一行；每条 `record` 在记录规则表里有一行；面板引用的 `yichen:` 序列都真实存在；以及反向的多余名字。**只做名字级覆盖**——「有没有被覆盖」归脚本，「覆盖得对不对」归 `promtool test rules`；不校验文案与「触发条件」的自然语言一致性（会逼文档复述表达式）。文档表格靠 `Yichen` / `yichen:` 两套命名约定区分，不靠表格位置。CI docs job 在 promtool 之后加一步；反向验证五处全红（含一个如实记录的无效验证：只改单个 case 的 `alertname` 时脚本仍报 OK，因为同告警还有其他断言）（M92） | 已采纳 |
| [0141](0141-metric-name-traceability.md) | 告警与面板引用的指标名可溯源到注册点：PromQL 对不存在的指标不报错、只返回空集——指标在 Java 侧改名或删除后**告警静默不响**、面板画空线，而 `promtool check rules`（只校语法）、`promtool test rules`（用的是测试文件里**伪造的序列**）、`mkdocs build` 与任何 Java 测试都不会失败；M88 的 `yichen.lock.timeouts` → `yichen_lock_timeouts_total` 这层 Micrometer → Prometheus 映射此前全靠人脑。新增 `scripts/check_metric_names.py`：扫源码里 `Counter`/`Gauge`/`Timer`/`DistributionSummary.builder("字面量")` 当指标字典（`re.DOTALL`，`BacklogMetrics` 有把名字挪到下一行的写法），要求 `alerts.yml` 与面板 `expr` 里每个 `yichen_*` 都能溯源。**归一化反着做——剥 `_total`/`_created`/`_sum`/`_count`/`_bucket` 等后缀而不是正向展开**：正向展开要先判断类型，而 PromQL 本来就允许裸名查 Counter（`yichen_payments` 匹配 `yichen_payments_total`/`_created`），剥后缀让脚本不必理解类型。只扫 `expr` 与非注释行、只查「引用必须存在」一个方向（67 个注册指标里只用了 17 + 9 个，反向校验会逼每个指标都上告警）；不并入 M92 的脚本（一个查名字是否对齐、一个查名字是否真实存在）。反向验证四处全红，含最关键一条：Java 侧 `yichen.lock.timeouts`→`yichen.locks.timeouts` 立刻让告警引用失配；另记一条无效验证（改 `alerts.yml` 的 `yichen_refunds_total` 仍 OK，因它只在注释与面板里）（M93） | 已采纳 |
| [0142](0142-console-api-path-contract.md) | 控制台前端调用的接口路径必须命中契约：`OpenApiContractTest` 从 M5-1 起守「控制器映射 ↔ 契约」双向相等，但**前端这一跳没人守**——`console.ts` 里 103 处 `http.get/post/...` 路径是手写字面量，前端 270 例单测全部 mock 了 `http`，后端改了路径而前端没跟，`test`/`docs`/`console`/`docker` 四个 job 全绿、上线才在浏览器里 404。新增 `scripts/check_console_api_paths.py`：**前缀从 `http.ts` 的 `baseURL` 读**（不写死）、扫 `src/api/*.ts` 全部 `http.<verb>(...)` 首参、把 `${encodeURIComponent(id)}` 与 `{invoiceId}` 都归一化成 `{}`、要求拼上前缀后命中 `docs/openapi.yaml` 的 `paths`（yaml 行级窄正则，不引解析器）。**第一版正则 `<[^>]*>` 遇到 `PageResult<T>` 的 `>>` 回溯失败，103 处只抓 91 处、12 个分页接口全部静默漏检且输出 [OK]**——改成「吃到第一个左括号」后全抓，并给脚本加了「一个都没扫到 / 一个都没解析到即 FAIL」的空集守卫；只做「前端 → 契约」单向（契约里 92 条控制台路径不必都被前端用到）；不校验方法与路径的搭配、不校验查询参数与 body 字段、不做语义（改成另一个真实存在的路径仍 OK，已验证并如实记为无效验证）。反向验证四处全红（前端拼错、契约侧改名、改 baseURL 后 103 处全红、两条空集守卫）（M94） | 已采纳 |
| [0143](0143-config-key-traceability.md) | application.yml 里的每个配置项都必须有代码读它：Spring 对「yml 写了没人读」完全沉默——键名拼错后 `@Value` 的默认值接管、`@ConfigurationProperties`（未加 `@Validated`、`ignoreUnknownFields` 默认 true）让字段停在 Java 侧默认值，运维改了 yml、重启、行为没变且没有任何日志；`mkdocs`/Java 测试/`spotless` 都不覆盖这一跳（M92–M94 同一类问题的第四例）。新增 `scripts/check_config_keys.py`，**只做 yml → 代码一个方向**（63 个占位符键里多数在 yml 中不出现，靠默认值活着，反向会逼抄第二份真相），要求 `yichen.` 前缀的每个叶子键能被三种形态之一解释：任意位置的 `${yichen.x}` 占位符（覆盖 `@Value`/`@Scheduled`，嵌套 `${a:${b:c}}` 逐次命中）、`@ConditionalOnProperty`（`prefix`+`name` 拼接）、`@ConfigurationProperties(prefix)` 下逐段对字段。**两边都做 camelCase → kebab 归一化**（relaxed binding 两种写法都合法），并沿用 M94 的空集守卫：yml 扫不到、Java 扫不到都直接 FAIL。当前 61 个 yichen 叶子键全部可溯源、零孤儿，属防回归门禁而非修 bug；不查反向、不校验值类型与单位、不引 YAML 解析器、不覆盖 `application-test.yml`。反向验证六处：yml 拼错、yml 新增孤儿键、**Java 侧键改名而 yml 没跟**（最有价值）、两条空集守卫全红；camelCase 正向通过；另如实记一条无效验证（`@ConfigurationProperties` 的层级错误查不出，字段集合是平铺的）。首轮还踩了「先用正则取走引号内值、再用带引号正则二次提取必然为空」的坑，与 ADR 0142 的 `>>` 同型（M95） | 已采纳 |
| [0144](0144-required-placeholder-keys.md) | 无默认值的占位符必须在 `application.yml` 里有定义：ADR 0143 刻意不查反向，但 `${yichen.x}` 这类**没写默认值**的占位符在 yml 缺定义时不是「静默失效」而是**启动直接崩**（`Could not resolve placeholder`），且失败点在起上下文/起容器时、报错不带「该在哪个 yml、怎么绑环境变量」的线索。在同一个 `scripts/check_config_keys.py` 里补一条窄化反向：扫占位符时多看一个字符，匹配结束紧跟 `}` 说明没默认值，这类键必须出现在 yml 的叶子键里（叶子才可能有值）；`${yichen.x:}` 的空默认值**算已定义**，因为键已在 application context 里、启动不会崩，环境变量只管取值。共用一个脚本、一条 CI 步骤（两条检查读同一份 yml 与同一批 Java 文件，拆开只是多扫一遍），但失败信息分两条——孤儿键修法是删 yml 或加读取点，裸键修法是补 yml 定义。当前只有 `yichen.stripe.secret-key` 与 `yichen.stripe.webhook-secret` 两个裸键，都绑到 `${STRIPE_*:}`，**零既存问题、属提前量**。反向验证三处两红一绿：改 `@Value` 键名并去默认值报出具体键、删 yml 的 `secret-key` 行报出精确键名、给裸键补空默认值后裸键计数从 2 变 1（证明判据是「有没有写默认值」而不是「键名是否出现过」）（M96） | 已采纳 |
| [0145](0145-compose-env-traceability.md) | docker-compose.yml 给 app 设的每个环境变量都必须在 `application.yml` 里被读到：一条配置穿过 `yml 的 ${NAME:默认值}` → `compose 的 environment` → `容器进程环境` 三跳，前两跳已由 ADR 0143/0144 守住，**中间这跳没人守**。compose 把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` 后容器照常启动、health 照常 UP、yml 的占位符取到空默认值——**API 鉴权被静默关闭**。新增 `scripts/check_compose_env.py`：只取 `app` 服务的 `environment`（`postgres` 的 `POSTGRES_*`、`observability` profile 的变量不进 Spring 环境，要求它们可溯源只会误报），每个变量名必须作为 `${NAME}` 出现在 `application*.yml`；**只做 compose → yml 单向**（yml 声明 `${NAME:默认值}` 而 compose 没设，是本地 spring-boot:run / docker run / k8s 的正常形态）。解析用缩进、不引 YAML 解析器，映射与 `- NAME=value` 列表两种写法都认；三条空集守卫（找不到 `app` 服务、environment 解析到 0 个变量、yml 里 0 个占位符）。当前 18 个变量全部命中 68 个占位符，**零既存问题**。反向验证四处三红一绿：拼错 `YICHEN_API_KYE`（行号直指要改的行）、新增孤儿变量、列表写法仍 OK、服务改名触发守卫；不校验两边默认值是否一致、不查反向、不覆盖 env_file 与 k8s manifest（M97） | 已采纳 |
| [0146](0146-compose-default-parity.md) | compose 与 `application.yml` 的默认值必须一致：ADR 0145 守住「compose 设的变量能被读到」，但同一条配置在两处各写一遍默认值后若不一致，`spring-boot:run` 与 `compose up` 行为不同、两边测试都绿，问题只在「本地复现不出来」时暴露。在 `scripts/check_compose_env.py` 加第二段：只比较「compose 是 `${同一变量:-默认值}` 且 yml 有 `${同名:默认值}`」这一种形态（15 个），字面量（`DB_URL` 等，容器内主机名本就不同）与 `${OTHER:-x}` 只计数不比较；**嵌套默认值先用括号配对扫描 + 递归展开再比**（首版正则会在第一个 `}` 截断、把 `YICHEN_GATEWAYS` 误报成漂移，同 ADR 0142/0143 的「第一版解析器总漏东西」）；故意的差异必须在上一行写 `# compose-default-ok: 理由`，理由为空不算豁免，**标了豁免但两边其实一致要报「多余的标记」**（防标记腐烂）。首跑即抓出真实的那一处：`YICHEN_DEV_ENDPOINTS_ENABLED` yml `false` / compose `true`（本地演示需要 `/api/dev`）。反向验证五处全红：yml 改 120→121、删豁免、空理由、给一致项加豁免、嵌套改 `prod`（证明展开真的生效）（M98） | 已采纳 |
| [0147](0147-console-api-method-path-pairing.md) | 控制台前端调用的「方法 + 路径」必须一起命中契约：ADR 0142 只查了路径存在性，`http.get` 打到一个只声明了 `post` 的路径上时前端单测（全 mock `http`）、`lint`/`format:check`/`build`、契约守卫、后端 `OpenApiContractTest`（比的是「控制器映射 ↔ 契约」，两边都是 POST）四道关卡全绿，真机点页面 405。`scripts/check_console_api_paths.py` 从「路径集合」升级为「(方法, 路径) 二元组集合」：契约侧按行扫描 `^  (/api/…):$` 与 `^    (get|post|put|patch|delete):$` 建 `{路径: {方法}}`，前端 `http.<verb>` 的 verb 与大写后配对；路径命中但方法不在集合里报「只声明了 GET」，路径不存在仍走原分支。**新增「每条路径至少一个方法」守卫**：实测把 `^    get:` 的缩进改掉会得到 56 处「只声明了 （空）」，等于把解析器的锅甩给前端。这条不是理论缺口——`/api/console/plans`、`.../plans/{id}/prices`、`.../settlements` 都是 GET/POST 成对出现，误用不是「换个接口」而是「把写操作当读」。首跑 `103 处调用 / 103 个二元组 / 91 个路径 / 契约里控制台 104 个操作`，零误报。反向验证四处全红（前端 get→post、路径拼错仍走原分支、契约侧方法键失效被空方法守卫抓住、全部 GET 缩进改错报 51 个空路径）。不做：查询参数与 body 字段、语义、契约 → 前端反向、OPTIONS/HEAD（M99） | 已采纳 |
| [0148](0148-observability-wiring.md) | 观测栈内部的六处引用必须互相咬得上：`deploy/observability/` 与 `docker-compose.yml` 之间全靠字符串引用（面板 `datasource.uid` → provisioning 的 uid；数据源 `url` 的 `host:port` → compose 该服务的容器端口；面板供给 `path` → grafana 卷挂载 + 宿主 JSON；`--config.file` 与 `rule_files` → prometheus 卷挂载 + 宿主文件；`prometheus.yml` 的 `${ENV}` → 该服务的 `environment`；`job="…"` → 抓取 `job_name`）。写错任一处都是静默的：`compose --profile observability up` 成功、两个容器都 Up、`promtool check rules` 只看语法、`test rules` 用的是**测试文件里伪造的序列**（job 标签由测试自己写）、`mkdocs` 与 Java 测试都不碰这层——表现只有「面板一片空白」或「应用真的挂了而 `up{job=…} == 0` 永不触发」。新增 `scripts/check_observability_wiring.py`（纯 stdlib：行级解析 compose/provisioning + `json` 读面板），六条判定 各报「哪处咬不上、后果是什么」，另有五条守卫（服务解析不到、面板 target 为 0、provisioning uid 空、`job_name` 空、`environment` 空）。开发中踩到第六次同型坑：`environment:` 子项缩进是 6 空格，首版按 4 空格解析，判定 5 误报。反向验证十处：九红一处无效（面板 `datasource` 是**多行 JSON**，单行 `sed` 没命中，改用 python 改后才红）（M100） | 已采纳 |
| [0149](0149-release-coordinates.md) | 发布坐标必须一致（仓库 / workflow / Dockerfile / 文档）：同一条发布链路把名字手抄四五遍——镜像地址（`release.yml` 用 `ghcr.io/${GITHUB_REPOSITORY,,}` 动态推导、`README.md` 手写 `ghcr.io/<owner>/yichen-pay`）、`Dockerfile` 的 `ARG APP_VERSION` 与根 pom 版本、`release.yml` 的 `build-args` 与 `versions:set`、Release 资产名（`shasum` 与 `files:` **两处**）、`SECURITY.md` 的漏洞报告入口。写错全是静默的：CI 四 job 与 Release 照常绿，只有用户 `docker pull` 404、或安全报告落到不存在的页面（仓库改名后 GHCR 与文档都不会自动跟）。**首跑即抓到两处真实缺陷**：README 写 `ghcr.io/rock/…`、SECURITY.md 写 `github.com/rock/…`，而本仓库是 `limengcanyu/yichen-pay`（M6-4 手抄后一直没校验点）。新增 `scripts/check_release_coordinates.py`：**期望值从 `git remote get-url origin` 取而不是写死 owner**——写死会让仓库再用改名时脚本与文档一起错、依然全绿；校验五件事 + 四条守卫，`ghcr.io` 与 `github.com` 里的占位符写法（`<owner>`/`*`/`$`）跳过，`github.com` 只收repo 名等于本仓库的链接以免误伤外部仓库。反向验证四处全红（Dockerfile 默认版本改错、删 build-args、sdk 加 `finalName`、文档无真实镜像坐标）。开发中修掉自己的解析错误：sdk pom 的**第一个** `<artifactId>` 是 `<parent>` 里的父 POM 名，首版据此把 release.yml 的正确路径判成失配（同 ADR 0142/0143/0146/0148 的「第一版解析器漏东西」）（M101） | 已采纳 |
| [0150](0150-adr-index-parity.md) | ADR 索引与 ADR 文件双向一致：`docs/adr/index.md` 是 ADR 的唯一导航入口（单篇不塞 nav），`mkdocs build --strict` 只校验 nav、未进 nav 的 ADR 只是 INFO 且 exit 0——「写了 ADR 忘加索引行」「索引行指向的文件名写错」「表格顺序乱」「编号断号」「正文 1180 处 `ADR NNNN` 交叉引用失效」全都不影响构建，只是那篇决策在文档站里没人能找到。**首跑抓到真实缺陷**：149 行里 10 处乱序——0092 排在 0093 之后、0127–0136 整段倒序堆在 0145–0149 之后、0120 掉到最后一行，都是历次插行位置算错留下的。新增 `scripts/check_adr_index.py` 判定六件事（文件↔索引双向、行内编号==文件名前四位、编号 0001 起连续无空洞无重复、表格行严格升序、状态在四种声明值内、交叉引用可溯源）+ 三条守卫；**只报不自动修**——排序能自动做，但「编号空洞」只有人知道缺的是索引行还是 ADR 文件；一次性把 10 处乱序按编号重排（只动表格行）。反向验证五处全红（删索引行、把 0150 提到最前、把 0148 改成 0147、临时写一个不存在的编号 `0999`、临时建一篇 `0999-tmp.md`）（M102） | 已采纳 |
| [0151](0151-console-types-contract.md) | 控制台前端类型与控制台响应契约的**字段**必须双向一致：`types.ts` 123 个 interface 与契约 171 个 schema 的字段名全靠人肉对齐——前端 270 例单测把 `http` 全量 mock，返回的是测试自己按类型手写的对象；`vue-tsc` 只管前端自洽；`OpenApiContractTest` 与 M94 / M99 只比「路径 + 方法」。于是「后端返回了契约没写」「契约写了前端没写」「前端靠 `extends` 带上后端不返回的字段」三种漂移一路全绿、线上取字段拿到 `undefined`。**首跑抓到 3 处真实缺陷**：`Invoice` 缺 `kind`、`LedgerIntegrityFinding` 缺 `redundantEntryNo` + `entryNos`、`PaymentDetail` 契约缺 `refunds` / `merchantId` 且前端 `extends ConsolePayment` 多出后端不返回的 `manualReview`（前端 `PaymentDetail` 改显式 12 字段、不再继承）。新增 `scripts/check_console_types_contract.py`：契约侧只在 `properties:` 块内取缩进 8 的字段（**兼容 `name: {type: string}` 行内 flow**，首版只认独占一行、误报 20 处）、前端侧 `extends` 递归合并后逐个结构双向差集、两类差异分开措辞，三条守卫（schema ≥ 100 / interface ≥ 80 / 同名 ≥ 70）防解析器静默退化。**只比同名结构**（`Refund` ↔ `ConsoleRefund` 自动配对不可靠）、只比字段名不比类型（M103） | 已采纳 |
| [0152](0152-console-request-bodies.md) | 控制台写操作的**请求体**必须三方一致：`@RequestBody` 绑定 record 时 Spring 对不认识的键**直接忽略**——前端把 `reason` 写成 `note`、契约写 `reason` 而后端叫 `note`，HTTP 全绿、页面提示成功、后端字段是 `null`；而前端 270 例单测全 mock `http`、`vue-tsc` 只保证前端自洽、`OpenApiContractTest` 只比路径与方法。以「方法 + 路径」为唯一锚点对齐三方（不猜类型名：`ConsoleLoginRequest` ↔ `LoginRequest`、同一 `AddPlanPriceRequest` ↔ 两个不同 record 都真实存在）：前端取 `http.post/put/patch` 第二实参（字面量取键、标识符回溯形参类型、`X[]` 查元素、`get`/`delete` 第二参是 axios config 不算体），契约取 `requestBody` schema 的 `properties`（含数组 `items`、`required: false`），后端取 `@RequestBody Type` 的 record 组件；三方两两相等 + 形态一致，四条约 20 起的解析守卫，豁免写进 `ALLOWED_FRONTEND_OMIT` 且**未命中差异即报失效**。首跑 3 处核完为 0 缺陷：rotate 是 `required: false`（通用规则支持）、plans 的 `periodDays` 是 ADR 0046 后的旧字段兼容（显式豁免）；自修两处解析器错（GET 的 config 被当体、换行分隔的对象类型只取首键）。反向验证六处全红（M104） | 已采纳 |
| [0153](0153-config-properties-binding.md) | `@ConfigurationProperties` 的字段必须与 application.yml 的键成对。ADR 0143 只守「yml → 代码」，反方向（字段 → yml）没人看：字段没有对应键时 Spring 拿初始化器（或 Java 隐式默认值）活着、**不报任何错**——`yichen.ledger.integrity.*` 就是这样，`docs/operations.md` 写着「巡检默认关闭（`yichen.ledger.integrity.enabled=false`）」，而 yml 里连 `yichen.ledger` 这段都没有，运维照文档改 yml 改不动；字段默认值与 yml `${ENV:默认}` 的默认值是两份独立真相，改一处忘另一处时「yml 有键」与「键被 profile 覆盖/删除」两条路径行为不同，只有后者静默生效；同前缀若有两个配置类，不属于自己的键按 `ignoreUnknownFields` 静默丢弃。按注解前缀递归展开字段（嵌套静态类按字段类型展开，`List`/`Map`/枚举/`Duration` 当叶子），做三件事：字段 → yml 键存在；默认值一致（字段有初始化器、或 boolean/整型按隐式 `false`/`0`；`String`/对象无初始化器跳过 `null` 与空串的比较）；同前缀只许一个类。前缀下不属于字段的键（`@Value` 读，如 `yichen.webhook.poll-interval-ms`）合法，但必须都能被 `@Value` 精确读到——与 ADR 0143 的口径咬合。守卫 4 类 / 20 键 / 50 叶子键；豁免 `ALLOWED_MISSING` 必须写理由且未命中即报失效。首跑报 3 条（`ledger.integrity` 三个键全缺），补 yml 后 22 个键、22 组默认值全对齐；反向验证六处全红（M105） | 已采纳 |
| [0154](0154-metric-label-traceability.md) | 告警与面板用的 **label 名**必须注册在对应的指标上。ADR 0141 守住了 PromQL 里的指标名，但 selector 的 label 名没人看，而 PromQL 对不存在的 label **同样不报错、只返回空集**：面板写 `{state="DEAD"}` 而代码注册的是 `.tags("status", status)` → 面板永远空白；告警写 `retriable="true"`（少个 `a`）→ 告警永远不响；反方向把代码 tag 改名，面板里的旧 label 也不会让任何构建失败；`sum by (provider, retryable)` 里写错则把结果聚成空组。新增 `scripts/check_metric_labels.py`：从 `Counter|Gauge|Timer|DistributionSummary.builder("yichen.x.y")` 到同一条语句的 `;` 之间取 `.tag(...)`/`.tags(...)`，按 Micrometer 键值交替约定取偶数位作 label 名（同名多注册点取并集，指标名沿用 ADR 0141 的类型后缀归一化）；**按指标逐个**校验 `metric{label=…}`，聚合子句按「同一表达式里的本仓指标并集」校验；白名单只放抓取/合成标签 `job`/`instance`/`le`/`quantile`/`__name__`。守卫 50 指标 / 3 带 tag / 3 selector / 1 聚合。首跑 65 个注册指标、9 个带 tag、6 个 selector、2 个聚合、9 个 label 引用全部可溯源；反向验证六处全红（M106） | 已采纳 |
| [0155](0155-status-label-traceability.md) | 后端状态取值与前端状态标签必须双向对上。状态值有两种存在形式（枚举与字符串常量），控制台只有一张 `STATUS_LABELS` 加若干页面局部标签表；后端新增一个状态、前端忘了加键，页面就把 `PAST_DUE` 原始值印出来；前端写错键（`PAYED`）标签永远匹配不上；页面局部表只写一部分状态，其余状态裸奔；`STATUS_CLASSES` 有标签表没有的键则颜色永不生效——四种都属于类型检查过、构建绿、只有人看界面才发现。新增 `scripts/check_status_labels.py`：维护状态域注册表（9 个枚举域 + 字符串常量域，`enum`/`literals` 两种提取规则），四条规则——前端键必须溯源到后端域、`required` 域每个取值必须有中文标签、以 `LABEL(S)` 命名的局部表不许只覆盖某域一部分（按该域独有取值判定归属）、颜色映射键必须都在标签表内；`exclude` 豁免逐条写理由且失效即报错。守卫 14 域 / 40 值 / 50 前端键 / 5 局部表。首跑 19 域 47 个 `required` 取值、61 个前端键全部对齐；反向验证七处全红（M107） | 已采纳 |
| [0156](0156-contract-status-enums.md) | 契约里的状态枚举必须等于后端状态域。`docs/openapi.yaml` 是 SDK、文档站与第三方对接的唯一承诺，给 `status` 写了 `enum` 就是在声明「只有这些取值」，但 `OpenApiContractTest` 只校验路径与 HTTP 方法——后端加状态而契约没跟上，SDK 反序列化直接抛未知值、第三方按契约写的分支落到 default；契约里某个 status 干脆只写 `type: string`，使用方看到的是无约束自由字符串。新增 `scripts/check_contract_enums.py`，直接 `import check_status_labels` 复用 ADR 0155 的状态域（补一个 `SettlementItemKind`），只用「取值来源精确」的域比对：相等即认领、真子集即漏值（有意只开放一部分须在 `EXEMPT` 里按取值集合写理由，豁免不命中即失效）、每个 `required` 域必须在契约里至少有一处完整枚举。归属域靠「该域独有取值」，`ACTIVE` 这类五域共有值只报「多个域的子集」不硬指。首跑抓到真缺口：退款状态在契约里完全没有 enum，补 `RefundStatus` schema 并收紧 `Refund` / `RefundDetail`（顺带 `PaymentBrief.status`），另修掉 `MerchantStatus` 混入 `API_KEY_REVOKE`；六处反向验证全红（M108） | 已采纳 |
| [0157](0157-contract-required-optionality.md) | 契约的 `required` 必须等于前端类型的「可缺性」。契约的 `required` 说「这个键一定在」（对 SDK 与第三方的承诺），前端 `field?` 说「这个键可能不在」（对自己的承诺），两者必须一致但无人比对：契约必填而前端标可选，前端到处 `?.` 与 `|| '-'`，上游真坏了页面显示占位符；契约可缺而前端当必填，真机一缺字段就是 `TypeError`，而单测全部 mock 掉 http、lint / build / 契约守卫四道关卡全绿。新增 `scripts/check_contract_required.py`，沿用 ADR 0151 的「只比同名结构」，把 `required`/`nullable` 与 `?`/`| null` 当四个维度分别判定（`| null` 是「键在、值可 null」，`?` 是「键可能不在」，混成一个宽松标志就判不准）；只比显式声明了 `required` 的结构，避免「契约没表态」被当成「全都可缺」的 24 处噪音。首跑修掉契约漏列 required 16 处、契约缺 nullable 3 处、前端过保守 1 处；六处反向验证全红（M109） | 已采纳 |
| [0158](0158-console-route-guard.md) | 控制台菜单入口、路由门禁与后端角色必须三方一致。同一个「只给平台管理员」的判断写在三个互不相识的地方：路由的 `meta: { admin: true }`、`ConsoleLayout.vue` 的三组菜单（`tradeNav` / `accessNav` 商户可见、`adminNav` 仅管理员）、以及 `ConsoleSecurityConfig` 的规则序列。三处任意一处挪动而另两处不动，构建全绿、线上失效：菜单把管理员页面放进商户可见组，商户点了地址栏闪一下被静默弹回；页面挂在商户可见路由上却调用管理员专属接口，商户填完表单提交才看到「无权访问」。新增 `scripts/check_console_route_guard.py` 分三段判定：R1 商户可见菜单项不得指向带门禁的路由、R2 管理员菜单项与门禁双向对齐、R3 商户可见页面里每个「后端判定为 PLATFORM_ADMIN」的接口调用必须有 `isAdmin` 守卫（函数体内硬守卫或触发按钮）。关键取舍：必须按顺序取第一条命中的规则（末尾 `/api/console/**` 的 `authenticated()` 兜底会让「出现过就判开放」彻底失效）、自带 Spring 的 `*`/`**` 路径段匹配、守卫只认 `isAdmin`、不追模板事件链。首跑报 8 处缺口、共 5 个页面的 8 个函数，其中差异工单页的批量处理是商户真能点到的越权体验（入口按钮漏了 `v-if="isAdmin"`），八处统一补函数体首行硬守卫，另补 2 例 spec；七处反向验证全红（M110） | 已采纳 |
| [0159](0159-query-param-consistency.md) | GET 的 query 参数必须三方一致。ADR 0152 只守住了写操作的请求体，GET 的过滤条件走 query 参数、一直没人比：同一个过滤条件写在契约的 `parameters`（对 SDK 与第三方的承诺）、后端 `@RequestParam`（真被读取的名字）、前端 `http.get` 的 `params` 键（真发出去的名字）三处。三种漂移都不让构建失败：后端单方面改名而契约与前端不动，Spring 认不出来、静默回落到默认值，分页永远停在 20 条；前端拼错一个键，翻页永远停在第一页；必填性不一致则接入方被文档逼着多传或漏传，第一次调用就 400。新增 `scripts/check_contract_query_params.py` 分三段判定：R1 契约 ↔ 后端名字与必填性双向相等、R2 契约声明的 query 参数必须真有人读（与「路径就对不上」分开报）、R3 前端发出的键必须落在契约里且契约必填的一个不漏。关键取舍：不比类型（`format: date` 与 `LocalDate` 无可靠映射）、路径变量名归一化（`{id}` vs `{subscriptionId}`）、`defaultValue` 等价于「可不传」、`@RequestParam` 后跟 `@DateTimeFormat` 时须剥掉注解再取变量名、三元 `params: flag ? {...} : undefined` 只取会发出去的那一支、解析退化的下限（35 操作 / 90 参数 / 45 前端调用）。首跑契约 43 个操作 119 个参数、后端 43 个方法、前端 55 个 GET 调用三处已完全一致，存量零改动；修的是解析器自己的四类假差异（叠注解漏读、`defaultValue` 误当参数名、三元 params、内联类型跨行键）。五段反向验证全红（M111） | 已采纳 |

## 约定

- 只记录「需要解释为什么」的决策，日常实现细节写进代码注释或 README
- 决策被推翻时保留原文档，新增 ADR 说明替代关系
- 状态取值：提议 / 已采纳 / 已废弃 / 被替代
- 新增 ADR 必须**同时**在本表按编号升序加一行（编号 = 文件名前四位，从 0001 起连续）；
  `scripts/check_adr_index.py` 会校验文件与表格双向一致、顺序、断号、状态取值与正文 `ADR NNNN` 交叉引用
  （ADR 0150）
