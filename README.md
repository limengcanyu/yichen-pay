# 易宸 Yichen Pay

> 开源支付编排与账务内核，让「钱对得上」成为默认行为。

## 这是什么

易宸（Yichen Pay）是面向 SaaS 收款场景的开源支付基础设施，包含三块能力：

- **支付编排**：多渠道统一接入、路由、重试与降级，业务代码不感知渠道差异
- **账务内核**：复式记账，每笔资金变动借贷必相等
- **对账能力**：业务单、渠道单、资金流水三方核对，差错有独立处理流程

## 合规声明

本项目是**技术中间件**，不提供支付业务，不涉及资金存管、清算与备付金。
接入方须自行取得所在地要求的支付业务资质，并独立承担合规责任。
项目作者不对任何接入方的业务行为负责。

## 架构

```
接入层    API 网关 / 收银台 / 商户 SDK / Webhook
应用层    支付单 / 退款单 / 分账 / 对账任务
领域层    状态机 / 幂等控制 / 路由策略 / 风控规则
渠道适配  Stripe / 支付宝 / 微信支付 / 银联
账务核心  复式账本 / 账户余额 / 清结算 / 差错处理
```

请求自上而下，渠道回调反向回流。

## 模块

| 模块 | 职责 | 依赖 |
|---|---|---|
| `yichen-pay-core` | 领域模型、状态机、端口定义，无框架依赖 | 无 |
| `yichen-pay-ledger` | 复式记账模型 | core |
| `yichen-pay-app` | 应用服务（用例编排） | core、ledger、adapter-stripe |
| `yichen-pay-adapter-stripe` | Stripe 渠道适配器 | core |
| `yichen-pay-sdk` | Java 客户端与 Webhook 验签工具 | 无 |

## 当前状态

**M1 完成**：支付单创建、查询、退款、渠道回调全链路可跑，支持 `fake` 与 `stripe` 两种渠道。
Stripe 真实联调需提供测试密钥；当前不对外暴露 `client_secret`，前端收银台属于后续阶段。

**M2 完成**：复式记账凭证、乐观锁与并发退款保护、日终对账与差错工单，以及订阅与账单领域建模。

**M3 完成**：多渠道注册与首选路由、下单失败重试降级、基于 Outbox 的出站 Webhook
（HMAC-SHA256 签名、指数退避与 DEAD 状态）。

**M4 完成**：可观测性（Actuator + Micrometer/Prometheus、健康检查、结构化日志）、
退款两阶段事务、Outbox `SENDING` 自动回收、Docker Compose 一键部署、k6 压测基线与安全审计。
遗留安全项与部署约束见 [安全审计](docs/security-audit.md)。

**M5 完成**：API 契约（OpenAPI 3）、MkDocs Material 文档站（GitHub Pages）、Java SDK
与社区治理（CI、贡献指南、行为准则、安全策略、Issue/PR 模板）已交付。

**M6 完成**：API Key 鉴权、单实例限流与请求体限制、Actuator 运维密钥保护、CI 镜像扫描，
以及标签驱动的 GHCR 镜像与 GitHub Release 发布流程已交付。

**M7 完成**：渠道流水持久化与导入、Stripe 余额流水接入、对账自动调度与差错闭环。

**M8 完成**：Vue3 商户控制台（登录、商户与账号管理、支付/退款/对账查询），数据按登录商户隔离。

**M9 完成**：多商户 API Key 签发与吊销，开放 API 按密钥归属写入支付单，跨商户读写隔离。

**M10 完成**：对账明细补充商户归属，控制台对账批次与明细按登录商户隔离。

**M11 完成**：Webhook 商户化，商户级端点与签名密钥，事件按商户归属路由，投递日志按商户隔离。

**M12 完成**：控制台对账运营闭环，平台管理员可重跑批次、处理差错工单，登录用户可导出明细 CSV。

**M13 完成**：控制台对账运营补完，平台管理员可手动触发对账、查看与导入渠道流水。

**M14 完成**：操作审计日志覆盖重跑、工单、密钥、Webhook 与流水导入，仅平台管理员可查询。

**M15 完成**：商户可停用/恢复，停用后其 API Key 调用开放接口立即被拒；密钥支持过期时间与轮换。

**M16 完成**：商户可自助查看、轮换与吊销本商户 API Key（签发仍由平台管理员执行）。

**M17 完成**：支持按商户维度的每分钟调用配额，只约束商户密钥，超限返回 429；平台全局密钥豁免。

**M18 完成**：控制台可重试投递失败（DEAD）的 Webhook 事件，重置为待投递并清零尝试次数，操作写入审计。

**M19 完成**：Webhook 投递页新增积压概览（按状态计数与最老待投递时间），数据按登录商户切片。

## Roadmap

- [x] M0 规划与骨架
- [x] M1 单渠道端到端（Stripe 测试模式）：创建 → 支付 → 回调 → 查询 → 退款
- [x] M2 复式账本与日终对账
- [x] M3 多渠道路由、重试降级与出站 Webhook
- [x] M4 可观测性、压测、安全审计、一键部署
  - [x] 可观测性（Actuator / Micrometer / Prometheus / 结构化日志）
  - [x] 技术债：退款两阶段事务、Outbox 卡单回收
  - [x] 一键部署（多阶段 Dockerfile + Docker Compose）
  - [x] 压测（k6 全链路基线）
  - [x] 安全审计（`docs/security-audit.md`）
- [x] M5 文档站、SDK、社区治理
  - [x] API 契约（OpenAPI 3）
  - [x] 文档站（MkDocs Material + GitHub Pages）
  - [x] Java SDK
  - [x] 社区治理（CI、贡献指南、行为准则、安全策略）
- [x] M6 生产加固与发布
  - [x] 最小 API Key 鉴权
  - [x] 限流与请求体大小限制
  - [x] Actuator 保护与依赖漏洞扫描
  - [x] 发布工程（CHANGELOG、Release 与镜像发布）
- [x] M7 对账真实化
  - [x] 渠道流水持久化与导入接口
  - [x] Stripe Balance Transactions 流水接入
  - [x] 对账自动调度与差错闭环
- [x] M8 商户控制台与多租户隔离
  - [x] 控制台会话认证与 CSRF 保护
  - [x] 商户与账号管理
  - [x] 支付、退款、对账查询视图
- [x] M9 多商户 API Key
  - [x] 商户密钥签发与吊销（仅存 SHA-256 摘要）
  - [x] 开放 API 写入租户归属与跨商户读写隔离
  - [x] 控制台密钥管理界面
- [x] M10 对账数据商户化
  - [x] 对账明细记录商户归属并建立索引
  - [x] 控制台对账批次与明细按商户隔离，汇总按商户重算
  - [x] 商户用户可查看本商户对账结果
- [x] M11 Webhook 商户化
  - [x] 商户级端点与签名密钥，事件按商户路由并保留全局回退
  - [x] 控制台 Webhook 配置与投递日志（按商户隔离）
- [x] M12 对账运营闭环
  - [x] 控制台重跑批次与处理差错工单（仅平台管理员）
  - [x] 对账明细 CSV 导出（商户按租户切片）
- [x] M13 对账运营补完
  - [x] 控制台手动触发指定业务日对账（仅平台管理员）
  - [x] 渠道流水查看与 JSON 导入（幂等，仅平台管理员）
- [x] M14 操作审计日志
  - [x] 重跑、工单、密钥、Webhook 与流水导入留痕
  - [x] 控制台审计查询（仅平台管理员，可按操作人/动作/商户过滤）
- [x] M15 商户与密钥治理
  - [x] 商户停用/恢复，停用后开放 API 立即拒绝（仅平台管理员）
  - [x] API Key 过期时间与轮换，旧密钥轮换后立即失效
- [x] M16 商户自助密钥治理
  - [x] 商户用户查看本商户 API Key（仅前缀、状态与过期时间）
  - [x] 商户用户自助轮换与吊销，越权按不存在处理，签发仍由管理员执行
- [x] M17 商户维度限流配额
  - [x] 按商户令牌桶计数，仅约束商户密钥，超限 429 + `Retry-After`
  - [x] 独立开关与指标，平台全局密钥、控制台接口不受影响
- [x] M18 Webhook 死信重试
  - [x] 控制台可将 DEAD 事件重置为待投递并清零尝试次数
  - [x] 商户用户只能重试本商户事件，越权按不存在处理，操作写入审计
- [x] M19 Webhook 投递积压概览
  - [x] 按状态返回投递计数与最老待投递时间，按登录商户切片
  - [x] 投递页顶部展示概览，配合单条重试定位积压
- [x] M20 商户配额按商户配置
  - [x] 平台管理员可按商户设置每分钟配额，空值或 0 跟随全局
  - [x] 配额变更即时生效并写入审计，控制台商户列表展示与编辑
- [x] M21 Webhook 积压告警
  - [x] 定时检查最老 PENDING 等待时间与 DEAD 数量，达到阈值写日志并置指标
  - [x] 控制台投递概览返回告警状态并展示提示，不自动重发
- [x] M22 控制台随包构建与 SPA 深链
  - [x] 前端构建接入 Maven，全新 checkout 直接产出带控制台的 jar
  - [x] SPA 深链刷新回退到 `index.html`，开放接口与 Actuator 路径仍 404
- [x] M23 支付创建预占与回调并发
  - [x] 先落 `CREATED` 预占幂等键再调渠道，并发同键只产生一条支付单
  - [x] 渠道回调可从 `CREATED` 推进，重复回调按有界重试收敛
- [x] M24 控制台登录失败限制
  - [x] 按来源 IP 统计失败次数，超限返回 429 并附 `Retry-After`
  - [x] 登录成功清零，阈值与窗口可配置
- [x] M25 审计日志保留
  - [x] 每天分批删除超过保留期的审计记录，删除量计入指标
  - [x] `days<=0` 永久保留，批大小与批次上限可调
- [x] M26 控制台控制器拆分
  - [x] 按认证、支付查询、对账、商户、Webhook、审计拆为独立控制器
  - [x] 路径与契约不变，共享登录与审计支持
- [x] M27 控制台会话加固
  - [x] 登录后换发会话 ID，Cookie 显式 `HttpOnly` / `SameSite` / `Secure`
  - [x] 会话超时默认 30 分钟，可按环境调整
- [x] M28 镜像安全基线与 CI 修复
  - [x] 运行镜像升级 Ubuntu 安全补丁，移除基础镜像自带的 `pebble`
  - [x] 文档站链接改为站外绝对地址，CI 四个任务全绿
- [x] M29 可观测性闭环
  - [x] 设计文档与运维手册：ADR 0029、`docs/operations.md`
  - [x] 补齐退款卡单、对账工单四个积压指标
  - [x] compose `observability` profile：Prometheus 9 条告警规则与 Grafana 总览面板
- [x] M30 订阅计费
  - [x] M30-1 订阅与账单落库及生命周期 API：创建/查询/激活/取消/手动出账
  - [x] M30-2 计费任务：等长账期推进、自动出账、到期取消生效
  - [x] M30-3 账单收款与逾期：账单创建支付单、支付成功回写 `PAID`、逾期转 `PAST_DUE`
- [x] M31 订阅自动扣款
  - [x] M31-1 支付方式落库与绑定 / 查询 / 解绑 API
  - [x] M31-2 渠道 token 扣款与订阅扣款任务、重试阶梯
  - [x] M31-3 控制台扣款尝试与手动重扣
- [x] M32 扣款结果收口
  - [x] M32-1 结果未知扣款的自动收口：原幂等键重放、10 分钟安静期、24 小时重放窗口
  - [x] M32-2 渠道只读回查收口：按 `metadata.orderNo` 反查渠道结果，覆盖窗口外与缺支付方式的单
- [x] M33 订阅商户化
  - [x] M33-1 订阅归属商户，账单与扣款单沿订阅继承
  - [x] M33-2 商户密钥只能访问本商户的订阅子树，控制台扣款尝试按商户切片
- [x] M34 订阅逾期收口
  - [x] M34-1 逾期超过宽限期的订阅自动取消，账单保持待支付可人工收款
- [x] M35 控制台订阅与账单
  - [x] M35-1 控制台新增订阅与账单只读列表，按登录商户切片
- [x] M36 控制台订阅写操作
  - [x] M36-1 控制台取消订阅、结束试用与按账期手动出账
  - [x] M36-2 控制台账单作废：原因必填、在途支付单拒绝、作废后退出逾期扫描
- [x] M37 套餐主数据
  - [x] M37-1 套餐落库、开放 API 与按套餐建订阅（价格快照、等长账期）
  - [x] M37-2 控制台套餐列表、创建与归档（越权 404，写审计）
  - [x] M37-3 控制台套餐页面：列表、新建与归档，侧边菜单入口
- [x] M38 控制台详情与运营下钻
  - [x] M38-1 订阅与账单详情只读聚合（支付方式脱敏、账单统计、扣款尝试链，越权 404）
  - [x] M38-2 订阅与账单详情页（列表可点入、尝试链展示、支付方式脱敏）
- [x] M39 套餐价目版本化
  - [x] M39-1 价目版本表与改价接口：改价不动存量订阅，订阅记价目来源
  - [x] M39-2 控制台价目历史与改价入口
- [x] M40 存量订阅迁移到新价目
  - [x] M40-1 迁移用例与批次台账：只改订阅快照，账单不重开，逾期与取消不迁移
  - [x] M40-2 控制台迁移入口与批次历史：价目抽屉内「迁移到在售价」按钮 + 迁移批次列表
- [x] M41 订阅支付方式换卡与账期精细化
  - [x] M41-1 控制台换卡入口：详情页「换卡」对话框，绑定即替换、token 手工录入
  - [x] M41-2 自然月账期：账期单位化（`DAY` / `MONTH`）+ 锚定日，存量订阅保持等长平移
- [x] M42 订阅变更收口
  - [x] M42-1 试用到期自动出账：有卡交给自动扣款，无卡宽限 14 天后转逾期
  - [x] M42-2 订阅换套餐：试用期立即生效、正常计费期末生效，不折算不退款
  - [x] M42-3 升级立即生效：按剩余时间折算补差、生成独立补差账单，降级仍期末生效
- [x] M43 订阅变更撤销
  - [x] M43-1 撤销待生效的换套餐登记：不改金额与账期，无登记 409，控制台留痕
- [x] M44 订阅变更资金闭环
  - [x] M44-1 降级立即生效并退差价：当期账单已支付才立即降级，按剩余时间退款，未支付仍期末生效
- [x] M46 订阅暂停与恢复
  - [x] M46-1 订阅暂停与恢复：`PAUSED` 状态冻结账期与出账，恢复按暂停时长整体顺延，控制台提供暂停/恢复入口
  - [x] M46-2 暂停期间的扣款冻结：暂停不扣款、不消耗扣款阶梯、不转逾期，恢复后按剩余阶梯继续
- [x] M47 暂停运营可见性
  - [x] M47-1 扣款尝试透出订阅状态：暂停行标「暂停冻结」、不给重扣入口，订阅详情提示恢复前不扣款
  - [x] M47-2 扣款停滞原因归因：一张待收账单是「等自动重试」还是「必须人工介入」，页面直接给出原因
- [x] M48 停滞原因动作闭环
  - [x] M48-1 看到原因就能动手：暂停行直接「恢复订阅」、缺卡行直接「去绑卡」（token 仍人工输入）
  - [x] M48-2 先看分布再动手：扣款尝试页顶部按待收账单聚合「全部停滞 / 暂停 / 缺卡 / 已耗尽 / 等待 / 在途」
- [x] M49 账本一致性
  - [x] M49-1 账本一致性巡检：`GET /api/console/billing/ledger-integrity` 按凭证号比对最近 N 条成功单据，
    报凭证缺失、借贷不平、金额不符三类差异（只读、只报错，只给平台管理员）
  - [x] M49-2 账本巡检页面：控制台「账本巡检」先看覆盖面与三类差异数量，再看逐单明细，单号可点入详情
- [x] M50 退款可观测性
  - [x] M50-1 退款单详情页：退款列表单号可点入详情，一次看全退款本体、来源支付单与记账凭证，
    巡检差异的退款单也直跳这里
  - [x] M50-2 支付详情补退款记录：一笔支付退过哪几次、成没成功、失败原因，在支付详情里直读，
    退款单号点进去看凭证，与退款详情互相可达
  - [x] M50-3 退款列表按支付单过滤：支付详情一键跳到「仅看这笔支付」的退款列表，
    记录被 200 条上限截断时也能看全
- [x] M51 支付与退款按日趋势
  - [x] M51-1 按日趋势：支付页顶部看近 7 / 30 天实收、失败、退款的日走势与合计，
    空日补 0、日界与日终对账同一时区
  - [x] M51-2 趋势下钻与日期过滤：点柱子直接进当天的支付或退款列表，列表支持按业务日区间收窄，
    与状态、订单号、支付单锁定可组合
- [x] M52 对账差异趋势
  - [x] M52-1 对账差异按日趋势：一屏看近 7 / 30 天每天的批次数与四类差异条数，
    按业务日归日、零差异批次也出现、未处理工单是当前快照
  - [x] M52-2 趋势下钻：点某天的柱子直接锁定该业务日的批次列表，关闭标签回到全部批次
- [x] M53 差异工单
  - [x] M53-1 差异工单独立列表：跨批次看未处理的差异，待处理优先排序，商户只看本商户明细
  - [x] M53-2 差异工单批量处理：勾选当前页一次处理，逐条独立部分成功，备注必填，逐条审计；
    批量端点显式声明平台管理员权限（修掉精确路径漏配的权限缺口）
- [x] M54 对账差错处置闭环
  - [x] M54-1 工单账龄与积压：待处理按四档账龄给条数与金额，四档固定全量返回，最老等待用 null 表「没有」
- [x] M55 差异工单详情与追溯
  - [x] M55-1 工单详情与处置时间线：一次返回工单、来源批次与按时间正序的处置记录，商户越权统一 404
  - [x] M55-2 工单回指本地单据：按渠道单号 + 渠道 + 商户反查本地支付单/退款单，本地无单显示「渠道独有」
- [x] M56 控制台运营总览
  - [x] M56-1 运营总览首页：一个只读端点聚合今日收付、对账积压、账本巡检、Webhook 积压与扣款停滞，
    六块复用各列表页同一口径，商户按本商户切片
  - [x] M56-2 概览下钻：六块跳列表时带上让数字对得上的筛选（今日带 `from/to`、工单带 `OPEN`、
    Webhook 先待投递再死信、扣款带 `FAILED`），目标页只在初始化读一次 URL
- [x] M57 对账重跑对比
  - [x] M57-1 重跑前后差异对比：闭合、新开、类型变化、未变四组，两条恒等式对得上两个差异总数；
    旧项消失（`toDiffType=null`）不算已修好，开放 API 契约不变
  - [x] M57-2 重跑历史留痕：只增不改的 `recon_rerun_log` 记四组计数与操作人，批次号不加外键，
    批次详情页「重跑记录」按业务日倒序可查
  - [x] M57-3 差异工单处置留痕：`resolved_by` / `resolved_at` 与 `updated_at` 解耦，历史处理人从审计回填，
    工单列表按处理人精确筛选、详情页显示处理人与处置时间
  - [x] M57-4 批次按渠道筛选：`provider` 与业务日相乘定位单批，未知渠道返回 0 条，控制台筛选条常驻渠道输入框
- [x] M58 支付单关单
  - [x] M58-1 关单后端：`POST /api/payments/{id}/close`，先渠道后本地、幂等，迟到回调不复活单据
  - [x] M58-2 控制台关单入口：商户自助、越权 404、每次动作写审计 `PAYMENT_CLOSE`，列表仅对未支付行给按钮
- [x] M59 依赖与漏洞巡检常态化
  - [x] M59-1 Dependabot 四生态（maven / npm / github-actions / docker）分链分组，定时 Trivy 出 SARIF 到 Code scanning，巡检只发现不阻断
  - [x] M59-2 集成测试共享一个 PostgreSQL 容器：每方法前按 `information_schema` truncate 并重放平台种子，容器启动 73 次降到 1 次
  - [x] M59-3 首批 Dependabot PR 验收：12 个 PR 合并（CI actions、Maven 插件、Spring Boot 4.2.1、Jackson 2.23.1、前端补丁），
    两个 Docker 基础镜像改为人工升级（JDK 基线 + digest 固定），前端大版本组留作里程碑
  - [x] M59-4 第二批 Dependabot：`codeql-action/upload-sarif` 4、`archunit-junit5` 1.5.1、`prettier` 3.10.3
  - [x] M59-5 `spotless-maven-plugin` 2.44.2 → 3.12.0：格式化内核 `palantirJavaFormat` 仍固定 2.50.0，
    格式基线零变化
- [x] M60 前端依赖主版本升级（分层推进，ADR 0087）
  - [x] M60-1 构建与测试栈：`vite` 8、`@vitejs/plugin-vue` 6、`vitest` 5、`jsdom` 31；CI Node 升到 22
  - [x] M60-2 Vue 运行时与类型检查：`vue` 3.5.48、`vue-router` 5、`pinia` 4、`vue-tsc` 3（零业务代码改动）
  - [x] M60-3 lint 与 TypeScript minor：`eslint` 10、`eslint-plugin-vue` 10、`vue-eslint-parser` 10、`typescript` 5.9.3
- [x] M61 账本巡检：定时化、告警、孤儿凭证、全账试算平衡、商户净额（ADR 0088、0089、0090、0091）
  - [x] M61-1 `LedgerIntegrityMonitor` 每天 04:40 跑 M49 巡检（复用同一 SQL），产出
        `findings` / `scanned` / `alerting` / `enabled` 四个快照与三条计数器，差异达阈值时状态切换告警；
        只发现不处置；`alerts.yml` 补 `YichenLedgerIntegrityFindings` 与 `YichenLedgerIntegrityBlind`
  - [x] M61-2 反向补 `ORPHAN_ENTRY`：从凭证号剥出单号 `LEFT JOIN` 业务单，业务单不存在即孤儿；
        视图加 `checkedEntries`，孤儿不参与商户切片、前端只给文本单号
  - [x] M61-3 全账试算平衡：逐币种校验全表借贷相等 + 全表不平凭证 + 科目净额（首个余额视图），
        `limit` 只限制明细条数；并入巡检页，不新增路由
  - [x] M61-4 商户待结算净额：凭证号反查商户，一行给收款/退款/净额/凭证数；孤儿归不了商户，
        差异行就地显示该商户净额
- [x] M62 结算单（ADR 0092）
  - [x] M62-1 结算批次：`settlement_batch` + 逐凭证明细，按商户 + 币种 + 业务日半开区间从账本生成；
        凭证 `entry_no` 部分唯一索引挡重复结算，作废释放凭证但仍保留明细；只到「已确认」，不写出账凭证、
        不打款；控制台新增 `/settlements` 页
  - [x] M62-2 结算出账：`CONFIRMED → SETTLED` 写 `JE-SETTLE-<批次号>` 凭证（借 2201 / 贷 1101），
        不调渠道打款、只登记线下划账；负净额拒绝、净额为零无凭证；商户净额投影扣掉已出账
  - [x] M62-3 结算链进巡检：`JE-SETTLE-<批次号>` 凭证与批次净额逐笔比对，复用既有四类差异，孤儿扫描加第三段、
        覆盖面只数净额大于 0 的已出账批次（ADR 0094）
  - [x] M62-4 结算冲红：`SETTLED → REVERSED` 写 `JE-UNSETTLE-<批次号>` 反向凭证（借 1101 / 贷 2201），
        原因必填、金额固定取净额；冲红释放凭证占用，同区间可重新生成再出账；冲红凭证同样进巡检（ADR 0095）
- [x] M63 结算交付物
  - [x] M63-1 结算对账单：`settlement_statement` + 逐笔明细两张只增不改的快照表，生成后批次冲红也不会改动；
        只对已确认/已出账/已冲红批次出单，CSV 一行一条明细带 BOM，商户自助、越权 404（ADR 0096）
  - [x] M63-2 出账前对账差异闸门：同商户同币种同业务日区间内还有 OPEN 差异工单时拒绝出账，
        报文带条数与类型；默认硬拦、可配只告警，批次详情先给 `blockers`（ADR 0097）
  - [x] M63-3 结算差异事后复核：账本巡检多一类 `SETTLED_WITH_DIFFS`，已出账批次的期间里还有未闭合差异
        就报一条并在 `detail` 写明条数与类型，口径与闸门一致（ADR 0098）
- [x] M64 结算月报与月度对账单
  - [x] M64-1 跨批次月度汇总：`GET /api/console/settlements/monthly` 与 `/monthly/export.csv` 按资金发生时间
    归月（出账计 `settled_at`、冲红计 `reversed_at`），按币种给净出账与事件流；纯查询不落快照，
    月份边界取 `yichen.reconciliation.zone`，净额为 0 的批次不进报表（ADR 0099）
  - [x] M64-2 月度对账单：`settlement_month_statement` + 明细只增不改，把某月某币种的口径冻结成发给商户的
    定稿；口径复用月报同一段 SQL，事件指纹幂等（内容没变返回既有那份），空月份 409 不出全零空单，
    控制台月报抽屉内生成/查看/下载 CSV（ADR 0100）
- [x] M65 月度对账单批量出单与打包下载
  - [x] M65-1 批量出单：`POST /api/console/settlements/monthly/statements/batch` 一次给「这个月该发的」全部
    商户出单，不传商户号即按月报同一段 SQL 枚举当月有资金流的商户；逐户 `CREATED`/`REUSED`/`SKIPPED`/`FAILED`
    四态、整批不因某一家失败而失败，逐户一个事务；只给平台管理员、上限 500 户、不引入批次表（ADR 0101）
  - [x] M65-2 打包下载：`GET /api/console/settlements/monthly/statements/export.zip` 一个 zip 带走这个月该发
    的全部对账单（`index.csv` 索引 + 每单一 CSV，单份与单独下载逐字节一致）；同商户只放最新一份、币种必填不混币、
    空集 404 达到 200 份 400，商户用户按登录态切片，只读但记一条审计（ADR 0102）

- [x] M66 月度对账单出单覆盖概览与动作闭环
  - [x] M66-1 出单覆盖：`GET /api/console/settlements/monthly/statements/coverage` 把「该出的单」（月报归月 SQL）
    与「已出的单」（单据列表）对齐成一张表，四态 `MISSING`/`MULTI_VERSION`/`EXTRA`/`COVERED`、异常优先排序；
    只给平台管理员，空集 200 计数全 0、上限 200 户标 `truncated`，不落快照不写审计（ADR 0103）
  - [x] M66-2 覆盖表动作闭环：缺失行「补出单」单户走批量端点，`skipped` 当口径漂移告警、动作后覆盖表与
    单据列表一起重拉；有单的行「看版本」就地展开该户该月该币种的单据，不跳页不动月报筛选器；
    不新增端点、不给冲红作废（ADR 0104）

- [x] M67 月度对账单与当期口径的漂移自检
  - [x] M67-1 单据漂移自检：`GET /api/console/month-statements/{statementId}/drift` 用快照里的月份区间重算当期同口径，
    与快照比六项，三态 `MATCH`/`DRIFT`/`GONE`，只列不一致项；只读、不回写快照、不写审计；权限与单份详情一致（ADR 0105）
  - [x] M67-2 自检的控制台呈现：单据行「自检」开「口径自检」对话框，一次一份、打开即查关闭即清；
    `MATCH` 只给成功条，`DRIFT` 出「项目/单据/当期」差异表并按币种格式化，`GONE` 红色警示；不放写按钮（ADR 0106）

- [x] M68 整月漂移体检
  - [x] M68-1 整月体检端点：`GET /api/console/settlements/monthly/statements/drift-scan` 一次扫完整月已出的单，
    返回 `scanned`/`matched`/`drifted`/`gone` 与只含异常的行，`GONE` 排在 `DRIFT` 前；同一商户多版本单共享一次
    重算、比对逻辑与单份自检共用一份实现；仅平台管理员、只读、不做定时任务（ADR 0107）
  - [x] M68-2 体检的控制台呈现：月报抽屉按钮条「漂移体检」与「出单覆盖」并列（仅管理员），
    顶部四块计数、正文只列异常行、差异报前三个字段名加总数；行内「自检」先关体检再开自检不叠两层；
    `truncated` 显式提示、打开即查关闭即清（ADR 0108）

- [x] M69 工程债：镜像构建韧性与依赖 PR 收尾
  - [x] M69-0 镜像构建的依赖下载韧性：`Dockerfile` 去掉 `/root/.npm` 缓存挂载（gha 缓存里的 tarball 损坏会让
    `npm ci` 稳定失败、只能靠重跑），npm 放宽重试到 5 次并关掉 audit/fund，Maven 显式重试参数；
    CI 缓存策略不动（ADR 0109）
  - [x] M69-1 依赖 PR 收尾：Dependabot 开的 5 个版本 PR（jacoco、maven-surefire、swagger-parser、
    archunit、spotless）内容都已随升级验收进了 `main`，PR 分支反而落后于 `main`，逐个 Close 并说明
    「已包含在主线升级中」；不合并，避免把旧基线回灌

- [x] M70 体检到补发的动作闭环与版本标识
  - [x] M70-1 体检行的「补发」：只在 `DRIFT` 行就地按当期口径追加一份新的月度对账单（复用单户生成端点，
    商户号/月份/币种取自该行，旧单保持原样、二次确认说明发给商户只发新的那份）；返回同一单号时只提示
    「先重新体检」不谎报成功，`GONE` 行不给按钮；动作后重拉体检与单据列表（ADR 0110）
  - [x] M70-2 多版本单据的版本标识：版本是派生值不落库，分组键 `(merchant_id, month, currency)` 按
    `(generated_at, id)` 升序编号；列表与详情都带 `versionNo` / `versionCount`，月报历史表在
    `versionCount > 1` 时标 `v2 最新` / `v1 旧版`，单版本不出徽标（ADR 0111）

- [x] M71 支付悬置收口
  - [x] M71-1 普通支付单悬置的渠道回查：`invoice_id` 为空的 `PAYING` 单（普通支付，无幂等键可重放）
    在安静 24 小时后按订单号只读回查渠道，确认成功即补记账本与事件、确认失败即关单；超 7 天窗口只计入
    指标交人工核对，独立开关与独立 cron，不挂在订阅计费调度上（ADR 0112）
  - [x] M71-2 悬置单的控制台可见面与手动回查：支付列表加「仅看悬置」（筛选条件与任务候选查询逐字一致），
    摘要分「窗口内等自动 / 超窗口须人工」两个数；行内「立即回查」只读查渠道、不动钱，对商户开放（ADR 0113）

- [x] M72 悬置量告警闭环
  - [x] M72 两条 `parked` Gauge 补告警：阈值取 `> 0`、规则带 `enabled` 前置（关开关只停调度，
    Gauge 会停在旧值），为此补两个 `enabled` 指标；不加「任务未启用」告警（默认关闭会一直响）（ADR 0114）

- [x] M73 悬置并进运营总览
  - [x] M73 总览加第七区块「悬置未收口」：支付/扣款只数超窗口、退款只数超处理超时，三个数不合并，
    各自下钻到同一口径的列表页（ADR 0115）

- [x] M74 扣款未知单的手动回查
  - [x] M74 扣款尝试页对结果未知的单给「立即回查」：复用只读回查用例、不动钱、商户自助，
    与「重扣」共用操作列但权限不同（ADR 0116）

- [x] M75 退款卡单的手动重放
  - [x] M75 退款单页对 `PROCESSING` 的行给「立即重放」：按原退款单号重调渠道（渠道幂等、不会退两次钱），
    与补偿任务同一条执行路径、只省掉 60 秒等待，商户自助（ADR 0117）

- [x] M76 人工介入的效果回看
  - [x] M76 总览「悬置未收口」多一行近 24h 人工介入统计：三类动作各给次数与仍未收敛数，
    数据取自审计表，回答「点了按钮有没有用」（ADR 0118）

- [x] M83 账本视图承认人工凭证
  - [x] M83-1 巡检按「净借方」判定：凭证候选含 `JE-MANUAL-` 与红冲，新增 `REVERSED_ENTRY`；商户净额同口径（ADR 0125）
  - [x] M83-2 回调避让：补账生效后渠道再回调成功不再写第二张自动凭证，红冲后允许补回（ADR 0126）
  - [x] M83-3 补账与回调按业务单行加排他锁串行化，避让判断不再靠时序（ADR 0127）
  - [x] M83-4 凭证按业务单号归集（`journal_entry.subject_no`），红冲后可重新补账（`JE-MANUAL-<单号>#2`，ADR 0128）
  - [x] M83-5 孤儿扫描覆盖人工补账与业务红冲：按 `subject_no` 归集、一单一条，无源红冲单独报出（ADR 0129）
- [x] M89 锁超时上总览面板、测试容器归属标签
  - [x] M89 面板第 9 格按 `zone` 画 10 分钟增量并与告警同口径；测试容器打 `io.yichen.project` 标签，清理只按标签（ADR 0137）
- [x] M90 锁超时口径收敛到记录规则、规则可被测试
  - [x] M90 窗口与聚合收敛进 `yichen:lock_timeouts:10m`，告警与面板读同一序列；`promtool test rules` 覆盖语义并进 CI（ADR 0138）
- [x] M91 阈值也是记录规则、告警规则测试全覆盖
  - [x] M91 阈值收敛进 `yichen:lock_timeouts:threshold`，告警用 `scalar()` 取它；14 条告警规则全部纳入 `promtool test rules`（ADR 0139）
- [x] M92 告警规则、语义测试与运维文档的一致性自检
  - [x] M92 新增 `scripts/check_alert_coverage.py`：规则、测试、`docs/operations.md` 处置表、面板引用四者的名字必须对齐，反向也查，进 CI docs job（ADR 0140）
- [x] M93 告警与面板引用的指标名可溯源到注册点
  - [x] M93 新增 `scripts/check_metric_names.py`：扫源码的 `Counter`/`Gauge` 注册点当指标字典，`alerts.yml` 与面板 `expr` 里的每个 `yichen_*` 都要溯源得到，拦住「指标改名后告警静默不响」（ADR 0141）
- [x] M94 控制台前端调用的接口路径必须命中契约
  - [x] M94 新增 `scripts/check_console_api_paths.py`：前缀从 `http.ts` 的 `baseURL` 读，扫 `src/api/*.ts` 全部 `http.<verb>(...)` 调用，归一化后必须命中 `docs/openapi.yaml` 的 `paths`，拦住「后端改路径、前端没跟、四个 job 全绿却上线 404」；进 CI `console` job（ADR 0142）
- [x] M95 application.yml 里的每个配置项都必须有代码读它
  - [x] M95 新增 `scripts/check_config_keys.py`：`yichen.*` 叶子键必须能被 `${…}` 占位符、`@ConditionalOnProperty` 或 `@ConfigurationProperties` 字段解释，两边都做 camel→kebab 归一化，拦住「yml 改了没生效、`@Value` 默认值接管」；进 CI `docs` job（ADR 0143）
- [x] M96 无默认值的占位符必须在 application.yml 里有定义
  - [x] M96 同一个 `scripts/check_config_keys.py` 加窄化反向：`${yichen.x}` 没写默认值时 yml 缺定义会让应用启动直接崩，这类键必须是 yml 叶子键；`${yichen.x:}` 的空默认值算已定义。当前 2 个裸键（stripe 两个密钥）都在 yml 里有定义；CI 步骤不变（ADR 0144）
- [x] M97 docker-compose.yml 给 app 设的环境变量必须被配置读到
  - [x] M97 新增 `scripts/check_compose_env.py`：`app` 服务的每个 `environment` 变量名必须作为 `${NAME}` 出现在 `application*.yml`，只查 compose → yml 单向；compose 把 `YICHEN_API_KEY` 拼错时容器照样起、鉴权被静默关闭，四个 job 全绿（ADR 0145）
- [x] M98 compose 与 application.yml 的默认值必须一致
  - [x] M98 同一脚本加第二段：只比「compose `${同名:-默认值}` ↔ yml `${同名:默认值}`」，嵌套默认值递归展开，故意差异写明 `# compose-default-ok: 理由`，多余的豁免标记也报错；首跑即抓出 `YICHEN_DEV_ENDPOINTS_ENABLED` 的真实差异（ADR 0146）
- [x] M99 控制台前端调用的「方法 + 路径」必须一起命中契约
  - [x] M99 同一个 `scripts/check_console_api_paths.py` 从路径集合升级为「(方法, 路径) 二元组」：契约侧解析 `paths` 下的 `get:`/`post:` 等方法键，前端 `http.<verb>` 与路径配对；路径存在但方法不对时单独报「只声明了 GET」，并加「每条路径至少一个方法」的解析守卫，拦住「方法写错、四个 job 全绿却上线 405」（ADR 0147）
- [x] M100 观测栈内部的六处引用必须互相咬得上
  - [x] M100 新增 `scripts/check_observability_wiring.py`：面板数据源 uid、数据源 url 的 host:port、面板供给 path、Prometheus 的配置与规则文件、`${ENV}`、`job` 选择器，六处引用必须指向 compose 与 provisioning 里真实存在的目标；抓取 job 改名而告警没跟时 `up{job=…}` 永不触发，而 `promtool test rules` 用的是伪造序列（ADR 0148）
- [x] M106 告警与面板用的 label 名可溯源到注册点
  - [x] M106 新增 `scripts/check_metric_labels.py`：ADR 0141 只管指标名，label 名写错时 PromQL 同样只返回空集——面板空白、告警不响、构建全绿。脚本按指标收集注册时的 tag 键，逐个校验 `metric{label=…}` 与 `by/without/on (...)` 里的 label，白名单只放抓取与合成标签；首跑 9 个带 tag 指标、6 个 selector、2 个聚合共 9 个 label 引用全部可溯源（ADR 0154）
- [x] M107 后端状态取值与前端状态标签双向一致
  - [x] M107 新增 `scripts/check_status_labels.py`：后端状态有枚举与字符串常量两种形式，控制台只有一张标签表——加状态漏加键就把原始值印在页面上，键拼错标签永不匹配，都是构建绿的静默失效。脚本按状态域注册表双向校验（`required` 域每个取值要有中文标签、前端每个键要能溯源）、以 `LABEL(S)` 命名的局部表不许只覆盖某域一部分、颜色映射键必须在标签表内；首跑 19 域 47 个 `required` 取值与 61 个前端键全部对齐，反向验证七处全红（ADR 0155）
- [x] M108 契约里的状态枚举与后端状态域一致
  - [x] M108 新增 `scripts/check_contract_enums.py`：契约是 SDK 与第三方对接的唯一承诺，后端加状态而契约没跟上、或某字段只写 `type: string`，都不会让任何构建失败。脚本复用 M107 的状态域只比对来源精确的域：相等即认领、真子集即漏值（有意只开放一部分须写明理由且豁免失效即报错）、每个 `required` 域必须在契约里有完整枚举；首跑抓到退款状态在契约里没有任何 enum，补 `RefundStatus` schema 并收紧三处 `status` 字段，六处反向验证全红（ADR 0156）
- [x] M109 契约必填与前端类型可选性一致
- [x] M110 控制台菜单、路由门禁与后端角色三方一致
  - [x] M110 新增 `scripts/check_console_route_guard.py`：「只给平台管理员」写在路由 `meta.admin`、侧边菜单分组与 `ConsoleSecurityConfig` 三处，任一处挪动另两处不动就是「点了被静默弹回」或「填完表单才 403」。R1 商户可见菜单项不得指向带门禁的路由、R2 管理员菜单与门禁双向对齐、R3 商户可见页面的管理员专属接口调用必须有 `isAdmin` 守卫；按顺序取第一条命中规则（末尾 `/api/console/**` 兜底会让「出现过就判开放」失效），自带 Spring `*`/`**` 段匹配；首跑报 8 处缺口，差异工单页的批量处理是商户真能点到的，八处补函数体硬守卫并补 2 例 spec，七处反向验证全红（ADR 0158）
- [x] M111 GET query 参数在契约、后端、前端三方一致
  - [x] M111 新增 `scripts/check_contract_query_params.py`：ADR 0152 只守住写操作的请求体，GET 的过滤条件走 query 参数、一直没人比——契约的 `parameters`、后端 `@RequestParam`、前端 `http.get` 的 `params` 键三处任一处单方面改名，Spring 都静默丢弃并回落默认值，分页永远停在 20 条、翻页永远停在第一页，而页面不报错。R1 契约 ↔ 后端名字与必填性双向相等（`defaultValue` 等价于「可不传」）、R2 契约声明的参数必须真有人读、R3 前端发出的键必须落在契约里且必填的一个不漏；不比类型（`format: date` 与 `LocalDate` 无可靠映射），路径变量名归一化，`@RequestParam` 后跟 `@DateTimeFormat` 时剥掉注解再取变量名，三元 `params` 只取会发出的那一支；首跑存量三处已完全一致、零改动，修的是解析器自己的四类假差异，五段反向验证全红（ADR 0159）
- [x] M112 路径变量在契约与后端同名同序
  - [x] M112 新增 `scripts/check_path_variables.py`：ADR 0147 与 ADR 0159 在比对前都把路径模板 `{xxx}` 抹成 `{}`，位置对了、名字没人管——契约 `{id}` 与后端 `{subscriptionId}` 各自自洽、调用都通，但同一份契约里 `{id}` 覆盖支付单 / 退款单 / 订阅三种对象，且 79 处 `@PathVariable` 全凭「Java 变量名 == 模板变量名」绑定，谁照契约改名就是线上 500。R1 后端内部模板 ↔ `@PathVariable` 一一对应、R2 契约 ↔ 后端变量名序列相等（顺序也管）、R3 契约内部模板 ↔ `in: path`（`$ref` 要展开）；不做前端占位个数判定（归一化路径相等即段数相等，判定恒等，永真的守卫比不写更糟）；首跑修掉 2 处真缺口，四段反向验证全红（ADR 0160）
- [x] M113 路径变量按业务对象命名、`@PathVariable` 显式绑定
  - [x] M113 收尾 ADR 0160 明说「留给独立一期」的那一半：契约里 `{id}` 出现 30 次、覆盖十种业务对象，读的人只能靠路径前缀反推；79 处 `@PathVariable` 全无参写法，绑定依赖 `maven.compiler.parameters=true` 一个开关，关掉后启动照旧成功、第一个请求才 500。只改模板变量名、**不动 URL 形状**（客户端零感知），29 个方法按业务对象改名 `orderNo` / `refundNo` / `invoiceId` / `subscriptionId` / `planId` / `paymentMethodId` / `keyId` / `deliveryId` / `reviewId`，`components/parameters` 两个复用定义同步；79 个 `@PathVariable` 改显式命名；脚本新增 R4（契约路径变量命中黑名单 `{id}` 即红——R2 只管「两边一致」，两边都写 `{id}` 它照样绿，这正是 30 处 `{id}` 长期存活的原因）。前端 102 处调用、测试、e2e、SDK 零改动；`docs/api.md` 按契约原文归一化回查对齐，顺带修掉 46 处文档与契约不符；踩坑：`\bid\b` 误伤 `revoked.id()`，编译期即拦下，机械替换后必须立刻编译；四段反向验证全红（ADR 0161）
- [x] M136 SDK 数据模型与契约 schema 必须双向一致
  - [x] ADR 0183 守住了 SDK 的端点与协议字面量，但没管**数据形状**：`yichen-pay-sdk` 的四个 record 与契约 `components.schemas` 是两处独立手抄，而 `YichenPayClient` 的 `ObjectMapper` 显式关掉 `FAIL_ON_UNKNOWN_PROPERTIES`（服务端加字段不该炸老客户端，取舍是对的），代价是字段改名或缺失完全静默——`amountMinor` 被改成 `amount`，接入方的 `long amountMinor` 就是 `0`，然后按 0 记账；请求方向反着，SDK 多送字段被后端 400、少送 `idempotencyKey` 幂等直接失效。实测三处真缺口：契约 `PaymentDetail` 被开放 API 三端点引用而三处真实返回只有 10 字段（多承诺 `merchantId` 与 `refunds`）、契约 `ConsolePaymentDetail` 用 `allOf` 把列表行才有的 `manualReview` 也承诺给详情、前端 `types.ts` 的 `PaymentDetail` interface 只因与开放 API 的 schema 同名同字段集而被 `check_console_types_contract` 巧合比对成功（它实际描述的是控制台详情）。决策：新增第 29 个脚本 `check_sdk_models.py`——R1 字段名双向、R2 基本类型字段必须在契约 required 里（反向不做，`String` 本就可空）、R3 类型映射且**表外组合直接报红**、R4 两侧都必须真实抽到、R5 登记表与 `model/` 目录双向，并显式拒绝 `allOf`/`oneOf`/`anyOf`（按顶层 properties 解析组合 schema 会得到 0 个字段、看上去像空 schema）。同一期修正契约：新建 `OpenPaymentDetail`（10 字段）给三个返回开放支付单详情的端点，删除 `ConsolePaymentDetail`，控制台详情改引用 `PaymentDetail`（12 字段），于是前端那个 interface 的对齐从巧合变成真的。七段反向验证全红且文案各自指向该处（ADR 0184）
- [x] M140 分页容器的元素类型三方一致
  - [x] `scripts/check_page_items_contract.py`：ADR 0186 把 `PageResult<T>` 与 12 个 `XxxPage` 配了对，但比的是**容器**（`items/total/page/size` 四个字段是否相等），从没问过容器里装的是什么。装的东西是两处手抄：契约 `PaymentPage.items.items.$ref` 与前端 `http.get<PageResult<ConsolePayment>>`，中间没有任何守卫。静默双向——契约把元素改成 `ConsoleRefund`，`OpenApiContractTest` 只校验 `$ref` 可解析、不校验语义，前端单测 mock 掉 `http`，列表每行字段全 `undefined`、金额列显示「-」；前端省略 `http.get` 的泛型，axios 返回 `any`，`PageResult` 直接蒸发、`items` 变 `any[]`，`tsc` 不报错，守卫悄悄失效。校验链条四段：契约 Page 的 `items.items.$ref` → 契约 `GET` 200 响应用哪个 Page → 前端 `http.get<PageResult<X>>('/path')` 声明装什么 → 路径拼 `baseURL` 命中端点，要求两端元素配对；4 组名字不同的走显式别名表（`ChannelStatementRow→ChannelStatement`、`PlanDetail→Plan`、`Refund→ConsoleRefund`、`BatchSummary→ReconBatch`，多登记与少登记都红）；Page 块内 `$ref` 必须恰好一处且指向真实存在的 schema；自证计数（≥12 个 Page、≥12 处调用点，扫到 0 条不报 OK，ADR 0165）。取舍：不引 `openapi-typescript` 生成前端类型——那会一次性消灭这类洞，但 ADR 0151/0185/0186 那套字段级守卫守的正是手抄一致性，生成之后全部失效。八段反向验证七红一绿（ADR 0188）
- [x] M141 查询参数的契约区间必须显式拒绝
  - [x] 契约里带 `minimum` / `maximum` 的 query 参数实测 **41 个条目**（70 行约束），后端分成四种处理、没有一种是显式拒绝：`ConsoleSupport.pageSize` 的 `Math.min(Math.max(size, 1), 100)` 静默钳制（`?size=500` 返回 200 + 100 条且 `size` 字段也报 100，客户端只能靠自己比对请求值与响应值才发现少了数据）；账本三处 `limit` 同样钳制；结算月报的 `clamp` 对负数**回落默认值**（`limit=-5` 拿到一份看起来正常的 200 条报表）；`manual-reviews` 自写一份上限 200 而非 100 的钳制；其余 12 处一个值都不判直接透传。第三个证据在测试里：`ConsolePlanIntegrationTest` 两处 `?size=200` 越过契约上限却一直全绿。决策：新增 public 的 `app.support.QueryRanges.requireRange`（控制台与开放 API 共用，越界抛 `IllegalArgumentException` 由 `ApiExceptionHandler.badRequest` 映射成 400 且错误体带 `message`——第一版用 `ResponseStatusException` 落到 `/error` 只回一句 `Bad Request`，400 成立却说不清哪个参数越界，新测试四例当场抓到）；`page` / `pageSize` 与 17 处 `limit` 全部换成显式拒绝，`NO_UPPER_BOUND` 常量对应「只有下界」的契约形态；开放 API 五处只有上界的 `limit` 补 `minimum: 1`；`manual-reviews` 的 `size` 描述里早写着「1–200」而 `schema` 没有区间，补齐让它进入管辖。新增第 32 个校验脚本 `check_query_ranges.py`：契约侧展开 `$ref` 取带区间的 query 参数，后端侧认 `@GetMapping("/x")` 与无参 `@GetMapping`、括号配平截方法体、取 `int` 型 `@RequestParam`，判「有 `requireRange` 且实参与契约字面相等」为绿、「被 `Math.min/max` 包住」为红「静默钳制」、「都没有」为红「未做边界校验」。七段反向验证全红 + 一段回归（ADR 0189）
- [x] M142 契约的鉴权声明必须逐操作显式
  - [x] `docs/openapi.yaml` 第 19 行有一条全局 `security: [{ApiKeyAuth: []}]`，136 个操作里 21 个显式 `ApiKeyAuth`、102 个显式 `ConsoleSession`、3 个显式 `security: []`，剩下 **10 个（支付 4 个、对账 5 个、调试 1 个）省略 `security` 键**、靠继承全局工作——现状是对的，但正确性挂在一行全局声明上，且没有任何东西检查。四个静默方向：`security: []`（显式公开）与「不写」（继承全局）只差几个字符、语义相反；删掉全局那四行，10 个端点当场从「需要 key」变「无需鉴权」而 `OpenApiContractTest` 与 `mkdocs --strict` 全绿，文档说公开、运行时 401；`PROTECTED_PREFIXES` 把 `/api/plans` 写成 `/api/plan`，21 个操作运行时裸奔、契约照旧说「要 key」；控制台 permitAll（login / csrf）与契约那两处 `security: []` 是两处独立手抄。决策：① 每个操作必须显式声明 `security`，全局保留但不许任何操作依赖它（改成显式后删掉全局不再改变任何端点语义）；② 公开集必须精确等于后端放行集（七个保护前缀 → `ApiKeyAuth`；未命中非控制台 → 空声明；控制台 permitAll → 空声明；其余控制台 → `ConsoleSession`）；③ 每个保护前缀必须真被契约操作命中（拼错时两侧同时报红指向同一处）；④ 新增第 33 个脚本 `check_contract_security.py` 六段判定 + 自证计数（操作 ≥ 100 / 控制台 ≥ 50 / permitAll ≥ 2 / 前缀 ≥ 5）；⑤ 新增 `ContractSecurityIntegrationTest` 把清单与真实请求对上，31 个 `ApiKeyAuth` 操作不带凭据必须被过滤器拦下、1 个公开操作不得被拦，判定看响应体是否含 `API Key 缺失或无效` 而不看状态码（公开端点的适配器验签失败同样是 401）。同轮给 10 处补 `security: - ApiKeyAuth: []`，136/136 全部显式。八段反向验证全红 + 一段回归；第三重验证（契约与保护前缀一起删掉 `/api/payments`）脚本绿、集成测试红，证明两层守卫不重叠（ADR 0190）
- [x] M143 错误响应的 message 必须由所有出口真实返回，429 / 413 必须显式声明
  - [x] 契约 `ErrorResponse` 把 `message` 列为必填（366 个错误响应条目里 356 个引用它），而运行时有两类出口不给：**29 处 `new ResponseStatusException(...)`** 与 Spring 兜底（未映射 404、方法不支持 405、CSRF 403、未捕获 500）都落到 `/error`，body 是 `{timestamp,status,error,path}`；前端 `errorMessage()` 按契约读 `data.message`，读不到就退化成 axios 的英文串（M141 已在 `requireRange` 上踩过一次）。第二处是状态码集合：限流返回 429、请求体上限返回 413，契约里两者各 0 条、`Retry-After` 零声明；另查出 14 个错误响应只写 description、没有 `application/json` schema。决策：新增 `@ExceptionHandler(ResponseStatusException.class)`（状态码沿用、message 取 reason、为空按状态码给中文默认）与 `ApiErrorAttributes extends DefaultErrorAttributes`（Spring Boot 4 的包是 `org.springframework.boot.webmvc.error`）让兜底 `/error` 也带 message；契约新增 `RateLimited`（429 + `Retry-After`）与 `PayloadTooLarge`（413）复用响应，31 个 `ApiKeyAuth` 操作补 429、11 个带 body 的补 413，14 处无形状的错误响应补 `ErrorResponse`；新增第 34 个脚本 `check_error_responses.py` 七段判定（含 R4 必须**写入** message、R5 401 个非 2xx 全部追到 `required [message]`、R7 自证计数）与 `ErrorResponseShapeIntegrationTest` 四例。踩坑：R4 第一版判「类里含 `"message"` 字符串」，被 `attributes.get("message")` 命中，收紧成 `put\(\s*"message"`；兜底 404 不能用 `/nope`（SPA 深链回退成 200），要用 `/api/` 前缀。八段反向验证 8/8 + 第三重验证（兜底 message 写成空串：脚本绿、集成测试 2 例红）（ADR 0191）
- [x] M139 契约属性两种写法与解析器自证不漏
  - [x] ADR 0168 的枚举溯源守卫靠缩进切属性，`PROP_KEY` 要求冒号后只有空白，只认 block 写法；同一结构写成等价的 flow mapping（`periodUnit: {type: string, enum: [DAY, MONTH]}`）就完全不认识。实测契约 214 处 flow 属性、9 处带 `enum`：5 处 `status` 归 ADR 0156（全文正则，看得见），4 处 `periodUnit` 完全逃出管辖。更糟的是污染邻居：flow 行不更新当前属性，`enum` 值被并进上一个 block 属性——混写最小 schema 实测三个字段被揉成一条 `['A','B','DAY','MONTH','OFF','ON']`。真实契约里的活案例是 `InvoiceDetail.kind`：真实只有两值，紧随其后的 flow 写法 `status` 四个值被并进来，于是 `REASONS` 里那条「合并展示口径」正是照着假值域写的人话，R5（白名单不得是伪装的 domain）因此一直沉默。决策：属性边界按「名字 + 冒号」切、再按冒号后内容判形态（block / flow 都是边界，`items: {…}` 同样处理，跨行 flow 直接报红）；解析器自证不漏（统计辖区 `components.schemas` 内所有属性级 `enum:` 行与归属行数比对，不等即红并打印行号）；4 处 `periodUnit` 保留 flow 写法并补 `x-enum-source: enum:PeriodUnit`（改回 block 等于把刚修的路径重新弃用）；`MIN_FIELDS` 30 → 47。同修 `InvoiceDetail.kind` 为 `enum:InvoiceKind`、删 `REASONS` 假理由、`MIN_CONTRACT` 3 → 2。七段反向验证全红 + 一段混写 schema 回归（ADR 0187）
- [x] M138 未配对结构的显式裁决：一对多别名与豁免清单
  - [x] ADR 0151 的守卫按同名取交集、ADR 0185 补了别名，但合起来仍是「不配对等于不守且毫无声音」：契约 172 个「schema」、`types.ts` 123 个 interface，同名 80、别名 1，剩下 91 与 42 个落在无人区，里面混着真该守却从未比过的（`SettlementView` ↔ `Settlement`、`PlanDetail` ↔ `Plan`、`PageResult<T>` ↔ 12 个 `XxxPage`）、天然不该配的（错误体、单值 schema、已由 ADR 0152/0159 守的请求体与 query）以及看起来不该配其实是缺口的。还查出解析器自己在骗人：`spec_schemas()` 原实现「全文件找 4 空格缩进的键」，把 `paths` 的 get/post/put/delete 与 `components.securitySchemes`/`parameters`/`responses` 里的定义都当成 schema，「契约共 172 个 schema」一直虚高 15。决策：解析器只认 `components.schemas`（172 → 157）；`ALIASES` 支持一对多（`PageResult` ↔ 12 个 `XxxPage`，每个都要字段集相等）；新增 `UNPAIRED_SCHEMAS`/`UNPAIRED_TS` 双向豁免表（未配对集合必须恰好等于豁免键集合，少登记即红、僵尸豁免也红）。铺开后别名 1 → 28 组 / 39 对、豁免 38 + 15、参与比对的字段 550 + 550 → **833 + 833**，并立刻挖出两处真缺口（都是契约漏抄、后端与前端是对的）：`InvoiceDetailView` 漏 `kind`（后端 `Objects.requireNonNull` 即永远非空、前端也非可选，外部按契约分不清按期账单与升级补差账单）、`SubscriptionDetailView` 漏 `periodUnit`/`periodLength`/`periodAnchorDay`/`pendingPlanCode`/`pendingAmountMinor`/`pendingEffectiveAt` 六个字段（后端 24 组件、前端 24 字段都在，契约只写 18）。八段反向验证全红 + 一段假阳性回归（ADR 0186）
- [x] M137 退款形状三方一致：显式别名配对与后端视图登记表
  - [x] 退款这一条结构有三处独立手抄——契约 `Refund`（12 属性、8 必填）、后端 `ConsoleViews.RefundRow`（12 组件，控制台退款表每行的真实来源）、前端 `types.ts` 的 `ConsoleRefund`（12 字段），被 `PaymentDetail.refunds` 与 `RefundPage.items` 两处契约引用、被开放 API 与控制台同时消费。三处都没有守卫：`check_console_types_contract`（ADR 0151）按同名取交集，`ConsoleRefund` 与 `Refund` 名字不同直接落在交集外，而 ADR 0151 当时把这件事写成取舍「名字不同时无法可靠自动配对，硬配会误报；命名约定由评审守住」——评审守不住，`ConsoleRefund` 从 M103 落地至今没有任何脚本比对过一次；后端 `RefundRow` 这一侧更从来没人守。静默两个方向：后端改名而契约没改，按契约写代码的调用方拿不到该字段、控制台那列空白；契约改了而后端没改，契约承诺一个永不返回的字段。决策：① 给 ADR 0151 的守卫加**显式别名** `ALIASES`（本期登记 `ConsoleRefund → Refund`），配对集合同名 ∪ 别名一样逐字段双向比，并上四条反证——目标 schema 必须存在、两侧名字必须不同、TS interface 必须存在、不得与同名配对撞车；② 新增第 30 个脚本 `check_console_view_shapes.py` 守后端视图 record ↔ 契约 schema，`VIEW_FOR_SCHEMA` 登记表本期只登记 `RefundRow → Refund`，R1 字段名双向、R2 标量类型映射（表外组合直接报红）、R3 record 用基本类型的字段必须在 required 里、R4 两侧必须真实抽到。不改前端 interface 名（要动两处 `api/console.ts`、组件与 spec，别名只需一行登记且可反证）；后端视图只登记一组（上百个 record 逐个判断会把一期变成重构契约层）；复合形状（`allOf` + nullable 的 `manualReview`）只判存在不比类型（逐层展开会让脚本变成第二个契约解析器）。六段反向验证全红且文案各自指向该处（ADR 0185）
- [x] M135 SDK 与后端之间的协议常量必须两侧一致
  - [x] `yichen-pay-sdk` 是接入方唯一会碰的代码，它把与服务端的协议手抄了一遍：三个端点（`execute("POST", "/api/payments", …)` 等拼接字符串）、API Key 头名（SDK `API_KEY_HEADER` 与后端 `ApiKeyFilter.HEADER_NAME`）、Webhook 签名前缀（SDK `PREFIX = "v1="` 与 dispatcher 里 `.header("X-Yichen-Signature", "v1=" + signature)`）、HMAC 算法（两侧各写一遍 `Mac.getInstance("HmacSHA256")`）。两侧都是字符串字面量、无一处比对，而 SDK 的 11 个测试用本地 `HttpServer` 桩、桩对任意路径与头名都返回 200——漂移在 SDK 侧完全不可见：端点漂移是接入方全部 404、头名漂移是全部 401（后端读不到头按未带密钥处理）、签名前缀或算法漂移是验签全部失败而通常只记一条日志，等于把防重放与防伪造悄悄关掉。决策：新增第 28 个脚本 `check_sdk_protocol.py`——R1 解析 `execute("METHOD", <expr>, …)` 把表达式渲染成路径模板（字符串字面量原样、标识符与方法调用一律 `{}`）后按「方法 + 归一化路径」命中契约、R2 三组字面量对逐组相等、R3 每一对的两侧都必须真实抽到（抽不到是「解析口径失效」而非「一致」，同 ADR 0165）、结构守卫 execute 数 ≥ 3 与端点集合 ≥ 3。切 `execute(` 的参数必须用括号平衡扫描——第三个参数 `new TypeReference<IdResponse>() {}` 带泛型尖括号与匿名类花括号，非贪婪正则会切错；首个参数不是字符串字面量的是方法定义本身，跳过而不计入。刻意留着两件事另开一期：SDK 响应模型字段与契约 schema 的双向比对、签名互通的跨模块行为测试。六段反向验证全红且文案各自指向具体那一处（ADR 0183）
- [x] M134 e2e 脚本调用的端点必须命中契约
  - [x] `scripts/e2e.sh` 是发布前唯一的端到端验收（19 处 `request` 调用、10 个端点），路径是手抄契约的字面量；ADR 0142 / 0147 守的是控制台前端 TS 的调用、ADR 0181 守的是文档表格，shell 两头都不覆盖。而 e2e 只在 `docker compose up` 之后与发布前跑：方法写错是 405、路径少一段是 404、query 键改名（`?provider=` 写成 `?channel=`）是「Spring 静默丢弃并回落默认值」——对账会跑在错渠道上却全绿；`bash -n` 全都通过，失败信息 `期望 200，实际 404` 看起来像环境没起来，不像脚本自身与契约脱节。决策：新增第 27 个脚本 `check_e2e_endpoints.py`——R1「方法 + 归一化路径（`$VAR`/`${VAR}`/`$((…))` 抹成 `{}`）」命中契约、R2 query 键是契约参数子集、R3 运行面端点（`/actuator/health`）进白名单且每条写理由并**必须真被调用**（僵尸白名单会盖住真实端点缺失，同 ADR 0178）、R4 不许绕过 `request()`：除函数体内那行 `curl "${args[@]}"`、`require curl` 与注释外，任何带 `/api/` 或 `$BASE_URL` 的 curl 都报红；结构守卫要求 `request()` 定义存在、调用数 ≥ 15、端点数 ≥ 8（现状 19 / 10）。变量归一化必须放在切 query 之前，否则值里带 `=`/`&` 会把键切错。刻意不做「每个开放 API 都必须被 e2e 覆盖」——32 个开放端点里 e2e 只走主链路 9 个，强制覆盖要么长期红、要么养白名单，两条路都把守卫养成摆设。六段反向验证全红且各自独立（ADR 0182）
- [x] M133 docs/api.md 的端点表格必须与契约双向一致
  - [x] `docs/api.md` 是文档站的 API 参考，正文写着「契约以 openapi.yaml 为唯一事实来源」，但它是**手抄**副本——一张 `| 方法 | 路径（含 query 示例） | 说明 |` 表格。M113 手工对齐过一次、修掉 46 处，修完之后仍无任何守卫：`mkdocs build --strict` 只查链接与导航，`OpenApiContractTest` 反射控制器、不比文档，`check_console_api_paths` 比的是前端代码。四种漂移全部静默：路径写错一个字母（读者打到 404）、契约新增开放 API 而文档没补、文档多写一个契约没有的 query 键（Spring 静默丢弃并回落默认值，读者以为筛选生效）、契约按业务对象改名路径变量而文档停在旧名（复制粘贴即 404）。实测现状为绿：69 行全部命中契约、32 个开放 API 全覆盖、控制台 104 个只列 37 个作索引，缺的是守卫。决策：新增第 26 个脚本 `check_api_doc_contract.py`，R1 文档「方法 + 归一化路径」命中契约、R2 契约里非 `/api/console/` 的操作必须都在文档（控制台不强制全列，但出现的必须命中）、R3 文档 query 键必须是契约该操作查询参数的子集（可省 `page`/`size`，不可造名字）、R4 归一化命中后再比 `{var}` 名字序列；**R1 用归一化路径而非字面路径**是这一版的关键取舍——精确匹配时变量名一变 R1 先报「没有这个操作」，R4 永不触发，就成了永真判定；另加格式守卫（第二列以 `/` 开头而方法列不是五种动词即报「这一行没被解析到」，脚本不许安静少读行）与三条下限（69/32/136 现状）防空真。六段反向验证全红且各自独立（ADR 0181）
- [x] M132 CHECK_COLUMNS 必须与迁移双向对齐，解析器不得依赖这张词表
  - [x] `CHECK_COLUMNS` 是 10 个列名的手写集合，却同时是解析器的输入：两处 `if col not in CHECK_COLUMNS: continue` 过滤掉词表外的列，`COLUMN_ALT` 由它拼出、`COLUMN_DEF` / `ALTER_ADD_COLUMN` 再从 `COLUMN_ALT` 派生——「漏收一列」不是少守一点，而是这一列在 `live` 与 `has_column` 里同时不存在，R1 的定义侧与 R1b 的缺约束侧一起看不见，而词表只靠 docstring 一句约定维护。实测发现漏收「已登记列」会被 R6 与状态的空域守卫间接抓住，真正静默的是**全新列**：新增一列带 CHECK、只加迁移不加词表，脚本原地 `[OK]`。决策：解析器去掉两处列过滤、返回迁移里全部带 CHECK 的 (表, 列)，词表退化为「关注范围」；新增 R8 双向对账（漏收 / 僵尸各报一条，必须在 `MIN_DOMAINS` 之前返回，否则被切掉的 stray 列会让下限检查以「读错结构」exit 2 盖住真错）；`MIN_CHECK_COLUMN_NAMES=8` 防解析读空；刻意不让 `COLUMN_DEF` 脱离词表（那会要求每个 VARCHAR 列都写 CHECK）。五段突变全红 + 两段对照证明旧行为静默（ADR 0180）
- [x] M131 列守卫的枚举名必须能对上状态域，对不上的要显式豁免
  - [x] M131 ADR 0178 补的是「域声明的列必须被列守卫看见」（域 → 列），反方向「列引用的枚举是不是某个域」仍是空白：`ENUM_BY_COLUMN` 的 19 条映射与 `check_status_labels.DOMAINS` 的 12 个 enum 域各自完整却无一处比对。实测 15 个被引用的枚举里 6 个在域表找不到同名域——`ReconTicketStatus`↔`TicketStatus`、`ReconciliationDiffType`↔`DiffType` 是同一份 `.java` 在两个脚本里各叫一个名字，两边取值恰好相等所以谁都不报，只改一侧的 `source` 或枚举名就会各自漂移；`Direction`、`ItemKind`、`Kind`、`PeriodUnit` 根本没有域，于是 `journal_line.direction` 这类被 CHECK 与后端枚举双重上锁的列，前端标签与契约溯源都不覆盖。决策：每个被引用枚举必须落到同名 enum 域、经 `DOMAIN_ALIAS` 解析到域（并要求源枚举取值与域相等）、或登记进 `NO_DOMAIN`；别名只记录「同一份枚举的两个名字」而不改域表名（域名已被契约 `domain:Xxx` 与多篇 ADR 引用）；四个分类型枚举进 `NO_DOMAIN` 且值必须 `free:<理由>`，并加三条反证——键必须真被引用、理由不少于十字、取值集合不得等于任何 enum 域（相等说明它其实是该域的另一名字）；新增 `MIN_DOMAIN_LINKED=11` 防空真。七段反向验证全红且各自独立（ADR 0179）
- [x] M130 白名单必须给出取值域来源、域绑定的列必须被列守卫看见
  - [x] M129 清掉 `check_enum_sources` 的自由文本白名单后，同一形状的问题在 `check_column_domains` 还剩三处且互相看不见：`NO_ENUM` / `NO_CHECK` 两本白名单的准入条件只是「(表,列) 在迁移里存在」，值是自由文本；M129 建的 6 个读建表 CHECK 的状态域读的正是列守卫守的那几列，两边集合必然相等却无一处比对，域的 `check:` 写错列名会读到另一列 CHECK 照样通过；域还能声明列守卫根本不认识的列——`OutboxAggregateType` 绑定 `outbox_event.aggregate_type`，该列既不在 `CHECK_COLUMNS` 也不在 `ENUM_BY_COLUMN`，域守着它、列守卫看不见它，而 `has_column` 只收关注列会让它先报一条「迁移里找不到这一列」的假错、把真错盖住。决策：两本白名单的值必须是 `domain:<域名>`（域存在、绑定同一列、有 CHECK 时集合相等）或 `free:<理由>`（并反查该列确实没有域绑定）；`NO_ENUM` 10 条里 6 条改 domain（正好是那 6 个 check 域）、4 条保留 free，`NO_CHECK` 1 条 free 加新增 1 条 domain，合计 7 处指向域并加 `MIN_DOMAIN_BOUND=7`；域绑定的列必须真实存在且必须出现在列守卫的某本登记里；新增全列解析 `all_columns()` 把「列不存在」与「列没人认」分开报（踩到 `statements()` 把整条语句压成一行的坑，列名不能用行首锚点）。七段反向验证全红且各自独立（ADR 0178）
- [x] M129 契约枚举溯源到状态域、白名单不得是伪装的自定义
  - [x] `x-enum-source: contract` 的语义是「这里没人守，只靠一句人话说明」，而脚本只做「有条目就不报」的单向检查。M128 落地后 12 条白名单里 10 条并非「后端没有单一来源」，而是来源存在却没接上：账龄四档对应 `AgingBucket` 域、角色对应 `app_user.role` 建表 CHECK、三处结案对象对应 `manual_review.target_type`、三处结案结论对应 `manual_review.conclusion`、聚合类型对应 outbox 聚合取值。域与契约各自漂移时（CHECK 新增一个结论值、前端角色表加第三种角色），契约、前端标签、后端 CHECK 三处再无任何脚本比对，全绿而使用方把新值当未知值。决策：新增第五种溯源 `domain:Name`（按名取状态域、要求集合相等并分方向报错，防空真下限 8）；新增 R5——标 `contract` 而取值恰好等于某状态域即报错并给出应写的 `domain:Xxx`，白名单 12 条清到 3 条、`MIN_CONTRACT` 4→3；聚合类型与结案对象取值都是 PAYMENT/REFUND 但语义不同（ADR 0175 踩过同名不同域），不开 R5 例外清单而是新建 `OutboxAggregateType` 显式域（域按名引用、同值不冲突）；连带补 `UserRole` 与 `ManualReviewTargetType` 两个缺失的域，加域后立刻报出 `UserListView.vue` 的角色三元只有两个分支（后端加角色会一律显示成商户用户），提成 `ROLE_LABELS` / `ROLE_CLASSES` 标签表。域 20→23、契约 10 处改 domain、六段反向验证全红且恢复后回绿（ADR 0177）
- [x] M128 字面量状态域的取值必须显式声明
  - [x] `check_status_labels` 里 7 个域标着 `rule: literals`——把源文件（或整个目录）里所有大写蛇形串扫出来当域，于是域随文件里任何无关内容漂移，而下游三条守卫（前端标签、契约枚举、前端字面量联合）都拿这个漂移过的集合当权威。四个缺口：`ReconBatchStatus` 扫出 `{COMPLETED,SUCCEEDED}` 而建表 CHECK 是 `{COMPLETED,FAILED}`——缺 `FAILED`、多出同文件里支付回调的 `SUCCEEDED`；`ReconStatementStatus` 的 source 是目录、扫的是整个目录大写词的并集，而 `recon_statement` 表不存在，域是凭空的；`MonthStatementStatus` 把漂移结论、出单覆盖、重跑结果三种语义混成 11 元域；`AgingBucket` 扫含全部 SQL 的大文件，域里混进 `JOIN`/`DEBIT`/`CREDIT`/`PAYMENT`/`REFUND`/`SETTLEMENT`。决策：域只有三种定义方式——`enum`、`check`（读建表 CHECK，复用 `check_column_domains`，单一来源在迁移）、`explicit`（显式 values + reason），`literals` 废除；`check`/`explicit` 的 `source` 降级为存在性反证（清单里的值必须真被用过，代码里多出的词不进域）；CHECK 里代码当前不写的预留值登记成 `reserved` 并双向校验（必须在域里、且必须真的没被写入，一旦写入即失效）；四个域改读 CHECK、删一个凭空域、拆 `MonthStatementStatus`、`AgingBucket` 改 explicit、补一个从未有名字的真实域 `MonthBatchOutcome`；`check_contract_enums` 改为直接调 `load_domains()`，不再自己遍历 DOMAINS（它的 `rule == "enum"` 分流把新规则全降级成扫描）；契约侧判定范围从 56 处枚举扩到 69 处、豁免从 4 条增到 6 条（差异类型真子集此前因范围、批次 `[COMPLETED]` 因脏域而看不见）。六段反向验证全红且各自独立（ADR 0176）
- [x] M127 枚举列的值域从 `status` 扩到全部带 CHECK 的列
  - [x] ADR 0174 的守卫只认一个列名，而迁移里以 `CHECK (col IN (...))` 上锁的列有 10 个：`kind`（4 张表）、`direction`（2 张）、`period_unit`（2 张）、`invoice_kind`、`diff_type`（2 张）、`conclusion`、`role`、`target_type`、`batch_status`（2 张）都没人守。三处真缺口：`channel_statement.kind` 写进第三个值会让 `(provider, kind, biz_no)` 唯一键多出一条永远匹配不上的流水、对账变 CHANNEL_ONLY；`recon_diff_ticket.diff_type` 抄错一个字母则工单照建、差异面板却查不到；`journal_line.direction` 的 40 处字面量写成 `'SETTLE'`（另一个同名域的取值）仍合法但那一项恒 0。决策：V39 给三列补 `ck_channel_statement_kind` / `ck_recon_ticket_diff` / `ck_settlement_month_statement_item_batch_status`（月报行取 SETTLED/REVERSED 的运行时子集，不用 NOT VALID）；脚本改名为 `check_column_domains.py`，域键从「表」改成 (表, 列)——`direction` 在 `journal_line` 是 DEBIT/CREDIT、在 `settlement_month_statement_item` 是 SETTLE/REVERSE，`target_type` 在 `manual_review` 是 PAYMENT/REFUND、在 `audit_log` 是任意资源名，按列名掛到底必然错配；规则三条：R1 定义侧（CREATE 内联、ALTER ADD、可空列 `col IS NULL OR col IN (...)`、DROP 按约束名反查），R1b 缺约束侧（有枚举列却没 CHECK 必须进 NO_CHECK，正是它第一次运行就报出那三列），R2 引用侧；CTE 名 / 派生表别名 / 聚合投影伪列必须逐条登记进 NON_TABLE_SCOPE 且登记必须命中。实测 29 组域、19 组有枚举、178 处字面量、16 处登记命中、0 处未解析；六段反向验证全红且各自独立（ADR 0175）
- [x] M126 状态列的值域以建表 CHECK 为单一来源
  - [x] 状态取值有三份口径：建表 `CHECK (status IN (...))`（11 张表有）、后端状态枚举（9 个）、SQL 里 `'SUCCEEDED'` 之类的字面量（100 处、22 个取值，其中 60 处不带别名）。只有枚举被守过（ADR 0164 守文档、0155 守前端标签、0156/0168 守契约），另两份无人比对：`payment_order` / `refund_order` 是 V1 元老表、状态列裸着没有 CHECK，最贵的两张反而能写任意字符串——写进 `'SUCCESS'`（少一个 D）后 `PaymentStatus.valueOf` 抛 500，或按 `= 'SUCCEEDED'` 过滤的运营面板查不到它、单据从视图里「消失」但钱和凭证都在；而 V26/V30/V31 用 `DROP CONSTRAINT` 后同名 `ADD` 重建约束，「最后一次 ADD 才是有效域」成了隐式约定。决策：V38 给两张元老表补 `ck_payment_status` / `ck_refund_status`（刻意不用 NOT VALID，历史脏值应让迁移失败）；新增第 25 个脚本 `check_status_literals.py`，R1 按版本顺序解析有效域并要求与后端枚举双向相等（无枚举的表进 NO_ENUM 白名单逐条写理由、命中不到算失效），R2 校验字面量落在所属表域内（作用域优先取所在 Java 字符串字面量、再退方法体、最后 1 条豁免清单；无别名的 60 处靠字面量内最近表解析），防空真下限 12 表 / 80 处 / 8 枚举、未解析必须为 0。踩到的坑：表定义正则原强制「表名 + 别名」，`UPDATE outbox_event SET ...` 这种写法整张表没被登记，导致 22 处 outbox 状态错配给 `merchant_webhook_config`、5 处支付单状态错配给 `manual_review`；方法级作用域跨多条 SQL 也会错配。六段反向验证全红（ADR 0174）
- [x] M125 审计动作的引用侧纳入守卫
  - [x] ADR 0171 把动作收进枚举后写入侧有了编译期保证，但动作名还有两处引用点不在调用点上：契约里同一个枚举出现两次（响应字段 42 值被 R3 守着，而 `GET /api/console/audit-logs` 的 `action` 查询参数停在 13 值——另外 29 个动作按契约永远筛不出来且返回空列表不报错）；三条运营总览统计 SQL 与 V28 迁移写死了动作名，枚举改名时编译不报、运行时恒 0。决策：查询参数 enum 补齐 42 值并加 `x-enum-source`；SQL 改参数绑定 `AuditAction.X.name()`；脚本新增 R9（契约查询参数枚举必须等于后端且带溯源）与 R10（主代码禁止动作字面量、迁移字面量必须命中枚举）；`OpenApiContractTest` 加一例在 test job 再守一遍。五段反向验证全红（ADR 0173）
- [x] M124 审计落库失败的可见化与列宽守卫
  - [x] 审计写入刻意 `catch (RuntimeException)` 只打一行 ERROR（主流程已成功，不能因留痕失败改判失败），代价是**审计丢失完全静默**。而 `audit_log.target_type` 是 `VARCHAR(32)`，现有最长资源名 `SETTLEMENT_MONTH_STATEMENT_BATCH` 正好 32 字符**零余量**：再长一格数据库抛 `value too long` 被 catch 吞掉，这条审计就没了，而 `target_type` 是审计查询的主维度。决策：列宽只从 Flyway 建表语句解析，脚本新增 R7（枚举名 ≤ action 列宽、静态资源名 ≤ target_type 列宽、解析不出列宽即报错）与 R8（recorder 列宽常量必须等于 SQL）；recorder 写前按列宽截断并累加 `yichen.audit.truncated{column}`——宁可留截断审计也不让 DB 抛掉整条；`catch` 分支加 `yichen.audit.write_failed` 计数器与告警 `YichenAuditWriteFailures`。四段反向验证全红；单测 13 例（ADR 0172）
- [x] M123 审计动作收敛成枚举、动作与资源的配对可校验
  - [x] 控制台 42 个审计动作全是 44 个调用点上的裸字符串：拼错编译通过、测试大概率通过，审计只多一条谁都不认识的动作，前端标签表没有它界面直接印原始值；动作与 `targetType` 的配对没有约束，而 `target_type` 是审计查询的主维度（`VARCHAR(32)`），拼错等于这条审计在按资源过滤时消失；契约两个 `action` 字段（`AuditLogRow`、`ReconTicketTimelineEntry`）仍是 `contract` 豁免，靠人工承诺。决策：新增 `app.console.AuditAction`（42 常量、各带一行 javadoc），`ConsoleAuditRecorder` 加按枚举接收的重载（内部取 `name()`），44 个调用点全改传枚举；**动作与资源刻意不做一对一**（实测 42 动作共 43 对，`MANUAL_REVIEW_MARK` 按单据类型分叉、`MANUAL_REVIEW_REVOKE` 的资源运行期取自被撤销的记录），改成「除这两条白名单外不许跨资源」；脚本新增 R5（枚举常量与调用点引用双向相等）与 R6，契约两处改标 `enum:AuditAction`、`REASONS` 删两条。七段反向验证全红；新增 9 例单测（ADR 0171）
- [x] M122 差异工单状态建成枚举并纳入状态机文档
  - [x] 工单状态 `OPEN` / `RESOLVED` 在后端是两个散落的字符串常量（`ReconciliationServiceImpl` 一份、`BacklogMetrics.TICKET_STATUSES` 手抄一份），契约里有 enum、**状态机文档里根本没有这一节**。`OPEN → RESOLVED` 是单向的（ADR 0073 批量处理时已解决的算 skipped），但只体现在两处 `if (RESOLVED.equals(…))` 分支里，没有白名单承载，写一个「重开」路径不会有任何东西拦；监控口径另抄一份，新增状态时指标静默少一类。决策：新增 `core.reconciliation.ReconTicketStatus`（`OPEN → RESOLVED`，`RESOLVED` 终态），服务删两个常量改枚举 `.name()`，`BacklogMetrics` 状态列表改成枚举派生；`docs/state-machine.md` 加「差异工单」一节并进 `SECTION_ENUM`；`check_status_labels` 的 `TicketStatus` 域从字面量改到枚举。批次状态只有一个取值，本期不建模（写进已知限制）。六段反向验证全红（ADR 0170）
- [x] M121 差异类型收敛成枚举、契约子集必须写明理由
  - [x] ADR 0168 的 21 处 `contract` 里差异类型占 6 处，是最大一块人工承诺：后端只有一个 `private static final String MATCHED`，其余四值散在 `ReconciliationServiceImpl` 的字面量与 `ConsoleQueryRepository` 的 `i.diff_type = '…'` 过滤条件里，而这个口径同时被对账页、差异工单、结算出账闸门使用——改错一个字符串，计数少一类、工单不生成、闸门放过带差异的批次，全都不报错。决策：新增 `core.reconciliation.ReconciliationDiffType` 五值枚举，`diffType(...)` 返回枚举、三处 `new ReconItem` 传 `.name()`；`ReconItem.diffType` 保持 String（JSON 形状）、SQL 里仍是数据库字面量，两者一致由对账集成测试兜；契约六处改标 `enum:ReconciliationDiffType`，四处业务上正确的真子集（工单只记真实差异、重跑只列变化组）用新属性 `x-enum-subset` 写明理由；脚本加两段——真子集不写理由报错、写了理由却不是子集报豁免失效，`REASONS` 删六条、`MIN_CONTRACT` 15 → 12；`check_status_labels` 的 `DiffType` 域从 literals 改到枚举（否则守卫自己失效）。七段反向验证全红（ADR 0169）
- [x] M120 契约枚举必须溯源到取值域（`x-enum-source`）
  - [x] 契约 61 个带 `enum` 的字段里有 38 个不是状态字段，ADR 0156 把它们「交给别的检查」，而那个检查并不存在。首跑抓到 `LedgerIntegrityFinding.issue` / `LedgerIntegrityBucket.issue`：后端 `LedgerIntegrityIssue` 有七个常量（`DUPLICATE_ENTRY` 是同一笔钱被独立记了两次，ADR 0130 决策 5），前端联合、标签与一键红冲按钮都有，只有对外契约停在六个值。同批修掉两个 `outcome` 只有一个 `example`、`ReconTicketTimelineEntry.action` 与 `AuditLogRow.action` 同源却无约束。决策：每个非状态 `enum` 字段必须标 `x-enum-source`，取 `enum:类型名`（值集合等于后端 Java 枚举常量集合）、`sql:列名`（等于后端 SQL 字面量集合）或 `contract`（进白名单逐条写理由与守卫）。七段反向验证各自独立全红（ADR 0168）
- [x] M119 前端字面量联合与契约字段 enum 双向一致
  - [x] 同一个取值域四处声明（后端枚举、契约 enum、前端字面量联合、前端标签表），前三处各有守卫，唯独字面量联合的取值集合没人比：ADR 0151 只比字段名。首跑抓到 `LedgerIntegrityFinding.orderType` 契约只声明 `PAYMENT / REFUND / SETTLEMENT`，后端巡检 SQL 还有 `MANUAL`（人工补账）与 `REVERSAL`（无源红冲），前端写对五个、契约漏两个——按契约写 switch 的外部调用方会把「账对不上要人介入」的单据当未知值。四段校验：前端联合 → 契约必须有 enum、取值集合相等（差异按方向说后果）、宽类型只计数、四个下限防空真；契约三种 enum 写法（单行 / flow / 块状数组）都认。六段反向验证各自独立全红（ADR 0167）
- [x] M118 错误码表与后端异常映射双向一致
  - [x] 错误码表承诺两层事实：哪些码会出现、响应体长什么样，两层都没人核对。首跑抓到 403 整行缺失（商户停用 / Key 无权 / 控制台越权三个出口）、409 的示例 `支付单已被并发修改` 在仓库里一处都不存在（真实是 `支付单并发冲突，请重试: PO-xxx`）、502 的示例 `所有渠道下单失败: ...` 是内部异常文案且被 handler 刻意替换成固定脱敏文案。四段校验：文档码 → 后端出口、后端码 → 文档行、示例必须命中「写死文案 / 原样回传的异常构造字符串 / 异常类 `super("…")`」池、以及表行数 / 示例数 / 池大小下限；六段反向验证各自独立全红（ADR 0166）
- [x] M117 校验脚本的空真：一侧扫到 0 条不得报 OK
  - [x] M117 反向验证一直是人肉做的，只证明「这一期改坏的那处会被抓到」，不证明「解析器退化到一条都扫不到时会不会红」；而脚本比的都是两个集合，集合为空时「A 的每个元素都在 B 里」永远成立。用统一变异（`re.compile` 的 pattern 全换成 `(?!x)x`，临时副本运行）体检 21 个脚本，再对语法错误的 7 个单常量精筛，确证 3 处退出码 0：`check_metric_names` 引用侧（0 处时输出「alerts.yml 的 0 个、面板的 0 个引用全部可溯源」）、`check_adr_index` 交叉引用侧（两种写法共用一个累加器，任一失配被另一侧掩盖：1318 或 109 都像正常值）、`check_release_coordinates` 仓库链接侧（同段代码镜像坐标有检查、这一侧漏了）。补 5 个下限并拆开计数；体检方法与结论写进 `docs/operations.md`；五段反向验证各自独立全红（ADR 0165）
- [x] M116 状态机文档的迁移表与后端白名单双向一致
  - [x] M116 新增 `scripts/check_state_machine_doc.py`：`docs/state-machine.md` 自己写着「文档与代码不一致时以代码为准，并立即修正文档」，却没有东西检查「立刻」有没有发生；状态迁移是白名单实现（`Map<X, Set<X>> ALLOWED`，未列出即 400），文档那张表是同一份事实的手抄件，漂了构建全绿、文档站照常发布，读者按它做就会 400。R1 文档每条迁移必须在该域 `ALLOWED` 里、R2 `ALLOWED` 每条迁移必须在文档表格里、R3「终态：」必须恰好等于出边为空的状态集合、R4 每个带 `ALLOWED` 的枚举都要有映射与章节。首跑抓到两处真实缺口：订阅文档只有 7 条迁移、缺 `PAUSED` 的 3 条（M46-1 的暂停/恢复从没进文档），结算单整章缺失（5 条迁移只在代码里），其余 5 域零差异。修法只动文档；`PaymentMethodStatus` 无 `ALLOWED` 表列为例外但例外必须自证（枚举存在、确实无 `ALLOWED`、文档有章节）；六段反向验证各自独立全红（ADR 0164）
- [x] M115 定时任务的键在 application.yml 有定义、默认值一致、文档覆盖
  - [x] M115 新增 `scripts/check_timing_config.py`：ADR 0143 只守「yml → 代码」，ADR 0144 只守**没写默认值**的占位符，`${yichen.billing.charge-cron:0 5 * * * *}` 两边都放过——20 个定时键里 7 个在 yml 里完全没定义，运维想改扣款频率得读 Java 源码猜环境变量名；同一默认值还写在注解与 yml 两处，只改一边时行为取决于键最终有没有被定义；11 个键在 `docs/operations.md` 里没有任何记录。R1 注解引用的键在 yml 有定义、R2 注解默认值 == yml `${ENV:value}`、R3 形状（cron 6 段、`*-ms` 正整数、zone 形如 `Area/City`）、R4 文档覆盖且写出取值须与 yml 一致。yml 补 7 个键、文档加「定时任务清单」20 行表格；五段反向验证各自独立全红（ADR 0163）
- [x] M114 审计动作名在后端、前端、契约三方一致
  - [x] M114 新增 `scripts/check_audit_actions.py`：审计日志是唯一「事后追责」的凭据，动作名却是裸字符串，三处各自独立地提到它——后端 44 个 `ConsoleAuditRecorder.record(...)` 调用点（42 个动作）、前端 `AuditLogView.vue` 的 `ACTION_OPTIONS`（同时当筛选下拉与表格中文标签）、契约 `AuditLogRow.action`（`type: string` + 一个 example）。前端只有 7 个标签，**其余 35 个动作在审计页显示原始串**；更实质的是 `el-select` 是固定选项，**下拉里没有的动作根本筛不出来**；反过来前端写了后端没有的动作就是死选项，选中永远返回空列表而页面不报错。R1 后端每个动作必须有中文标签、R2 前端不许有死选项、R3 契约 `action` enum 与后端集合相等、R4 动作名形状 `^[A-Z][A-Z0-9_]*$`。首跑报 36 处真实缺口，补前端 42 项分组标签并加 `filterable`、契约加 42 值 enum，后端零改动；四段反向验证各自独立全红；新增 `AuditLogView.spec.ts` 3 例（ADR 0162）
  - [x] M109 新增 `scripts/check_contract_required.py`：契约的 `required` 说「键一定在」、前端 `field?` 说「键可能不在」，不一致时一边页面显示占位符、一边真机 `TypeError`，而单测全 mock、lint 与 build 全绿。只比同名结构，把 `required`/`nullable` 与 `?`/`| null` 当两维分别判；首跑修掉契约漏列 required 16 处、缺 nullable 3 处、前端过保守 1 处，六处反向验证全红（ADR 0157）
- [x] M105 配置类字段与 application.yml 的键成对
  - [x] M105 新增 `scripts/check_config_properties.py`：ADR 0143 只守「yml → 代码」，反方向没人看——配置类字段在 yml 里没有对应键时 Spring 静默拿代码默认值。脚本按注解前缀递归展开字段，校验「字段 → yml 键存在」「字段默认值 ↔ yml `${ENV:默认}` 一致」「同前缀只许一个配置类」；首跑抓出 `yichen.ledger.integrity` 三个键全缺（而 `docs/operations.md` 早已承诺该开关），补 yml 后 22 个键 22 组默认值全对齐（ADR 0153）
- [x] M104 控制台写操作请求体三方一致
  - [x] M104 新增 `scripts/check_console_request_fields.py`：以「方法 + 路径」为锚点，前端 `http.post/put/patch` 的第二实参（字面量取键 / 标识符回溯形参类型 / `X[]` 取元素）、契约 `requestBody` 的 schema `properties`、后端 `@RequestBody` 的 record 组件三方两两相等 + 形态一致；`@RequestBody` 对不认识的键静默忽略，写错一个键名页面照样提示成功；首跑 3 处核完为 0 缺陷（rotate 是 `required: false`、plans 的 `periodDays` 是旧字段兼容并落显式豁免）（ADR 0152）
- [x] M103 控制台前端类型与响应契约字段双向一致
  - [x] M103 新增 `scripts/check_console_types_contract.py`：`docs/openapi.yaml` 的同名 schema 与 `yichen-pay-console/src/api/types.ts` 的同名 interface 字段集合必须双向相等（TS 侧 `extends` 递归合并）；首跑抓出 `Invoice` 缺 `kind`、`LedgerIntegrityFinding` 缺 `redundantEntryNo`/`entryNos`、`PaymentDetail` 缺 `refunds`/`merchantId` 且前端多出后端不返回的 `manualReview`；只比同名结构、只比字段名（ADR 0151）
- [x] M102 ADR 索引与 ADR 文件双向一致
  - [x] M102 新增 `scripts/check_adr_index.py`：ADR 文件与 `docs/adr/index.md` 双向一致、行内编号 == 文件名前四位、编号 0001 起连续升序、状态取值合法、正文 `ADR NNNN` 交叉引用可溯源；首跑抓出索引 10 处乱序（0127–0136 倒序、0120 掉到末行）并重排（ADR 0150）
- [x] M101 发布坐标必须一致
  - [x] M101 新增 `scripts/check_release_coordinates.py`：`Dockerfile` 的 `APP_VERSION` 默认值 == 根 pom 版本、`release.yml` 必须把标签版本传进去、sdk 派生的 jar 名与 Release 资产两处一致、文档里的 `ghcr.io` 与 `github.com/*/yichen-pay` 必须等于 remote 解析出的仓库；首跑抓出 README 镜像地址与 SECURITY.md 报告入口都写成 `rock` 的真实缺陷（ADR 0149）
- [x] M88 锁等待超时计数与告警
  - [x] M88 计数器 `yichen.lock.timeouts{zone,target}` 落在 `StatementLockTimeout.translate`，超 20 次/10 分钟告警（ADR 0136）
- [x] M87 退款重放等锁上限
  - [x] M87 抽 `StatementLockTimeout` 复用组件，退款卡单重放锁退款单行加 3s 上限、跳过被占单不中断整批（ADR 0135）
- [x] M86 人工入口锁等待上限
  - [x] M86 控制台补账 / 红冲加语句级 `lock_timeout`，等锁超时回 409 而不是无限挂住（ADR 0134）
- [x] M85 红冲与回调并发串行化
  - [x] M85 红冲参与业务单行锁：抽 `LedgerTargetLock`、红冲改事务内「业务单行 → 凭证行」，
    补上 ADR 0127 限制 4 留的漏记窗口（ADR 0133）
- [x] M84 账本差异可处置
  - [x] M84-1 重复入账识别：自动凭证与等额补账并存时报 `DUPLICATE_ENTRY` 并给出多余那张，页面一键红冲（ADR 0130）
  - [x] M84-2 巡检行凭证下钻：每行带出 `entryNos`，展开按凭证号批量取回分录与借贷合计，人工凭证可就地红冲（ADR 0131）
  - [x] M84-3 结算凭证纳入 `subject_no`：出账与冲红写批次号、V37 回填存量，按单取家族对结算批次可用，
    孤儿扫描的结算两支改「列优先、剥号兜底」（ADR 0132）
- [x] M82 补账凭证的红冲
  - [x] M82 「补错了不能撤」的出口：撤销结案语义反了、删库绕过审计且让余额凭空变化（ADR 0124）
  - [x] M82 追加 `JE-REVERSAL-<原凭证号>`，分录照抄后借贷互换，原凭证不删不改；只冲 `JE-MANUAL-`
    （自动凭证记的是渠道事实），一张只能冲一次
  - [x] M82 红冲不改变缺口口径：补账凭证号幂等，把红清算回「未入账」会让重补静默失败；台账新增
    `ledgerEntryNo` / `entryReversed`，界面分开显示「有落点」与「已红冲」

- [x] M81 线下已结的补账凭证
  - [x] M81 缺口从「只能看」到「能收口」：M80 只让缺口可见，撤销结案语义反了，补账原来只能直接写库
    绕过校验与审计（ADR 0123）
  - [x] M81 补账只接受 `MANUAL_SETTLED`，金额/科目/方向全部照抄单据、请求体无参数；凭证号
    `JE-MANUAL-<单号>` 独立前缀，账上已有凭证（含渠道回调写的 `JE-PAY-`）即 409；仅平台管理员
  - [x] M81 台账行给「补账」按钮，确认框写明凭证号与两个科目；补完 `hasLedgerEntry` 转 true、
    `settledUnbooked` 减一；不做红冲

- [x] M80 线下已了结的账本留痕核对
  - [x] M80 缺口定位：M49 巡检只扫成功单，M77 结案的单都停在 `PAYING` / `PROCESSING`，M79 之后又退出
    全部自动重放——「人说资金已在系统外处理完、账上一个分录都没有」可以完全静默（ADR 0122）
  - [x] M80 只核 `MANUAL_SETTLED`：台账每行 `hasLedgerEntry`（`JE-PAY-<单号>` / `JE-REFUND-<单号>`，
    前缀引用记账端常量）、`unbooked=true` 只看缺口、汇总多一格 `settledUnbooked`；
    `CHANNEL_ABSENT` 天然无凭证不算缺口
  - [x] M80 只回答「有没有」：不生成调整凭证、不自动平账，补账与否由人决定

- [x] M79 终局结案退出自动重放
  - [x] M79 结案按结论分级：`CHANNEL_ABSENT` / `MANUAL_SETTLED` 是终局，四条重放/回查候选
    （退款卡单、扣款未知窗口内外、普通支付悬置）各加 `NOT EXISTS`，人判定过的单不再被 Job 捡回去
    重放（`MANUAL_SETTLED` 原本可能被用原单号再扣/再退一次）；`CHANNEL_CONFIRMED` / `OTHER` 保留重放，
    撤销结案即恢复（ADR 0121）
  - [x] M79 不改表、不加列：终局与否是结论的函数；积压计数口径不跟着变（`countUnknownChargesBefore`
    仍度量「还有多少单在等」）
  - [x] M79 可见性：台账每行多 `stopsRetry`（「已停自动重放 / 参与自动重放」徽标），结案对话框
    逐个结论写明对自动重放的影响

- [x] M78 人工结案台账
  - [x] M78 `GET /api/console/manual-reviews` 按结案记录分页：一行带出单据现状（`stillStuck` 服务端算）、
    撤销信息与商户归属，支持类型/结论/结案状态/时间区间过滤（ADR 0120）
  - [x] M78 `GET /api/console/manual-reviews/summary` 四数汇总：`activeStuck` 与 `activeSettled`
    回答「结案到底有没有用」
  - [x] M78 前端 `/manual-reviews`：汇总四格 + 台账表 + 行内撤销，单号跳支付/退款详情

- [x] M77 悬置单的人工结案标记
  - [x] M77 `manual_review`（V34）+ 三个端点：支付单与卡单退款可「标记已核对」，**不改单据状态**
    （改状态会释放账单在途名额与退款额度）；四值结论 + 备注、撤销留痕不物理删，审计
    `MANUAL_REVIEW_MARK` / `MANUAL_REVIEW_REVOKE`（ADR 0119）
  - [x] M77 客观量与动作量分层：原三个 parked Gauge 语义不变，新增 `unreviewed` 系列并让
    `alerts.yml` 三条悬置告警切到 unreviewed；悬置摘要多 `unreviewed`，总览 `parked` 每类多 `reviewed*`
  - [x] M77 前端：`ManualReviewAction.vue` 复用组件，支付/退款/扣款尝试三张列表加「人工结案」列
    （徽标 + 撤销），总览与悬置摘要显示「还要人管几张 / 已结案几张」

- [x] M45 账单查询与运营视角
  - [x] M45-1 账单按类型过滤：开放 API 与控制台列表支持 `kind`，控制台账单页加类型列与筛选
  - [x] M45-2 账单金额概览：服务端一次聚合按状态与类型分桶，控制台账单页顶部展示全部/待支付/已支付/补差

- [x] M144 请求体文本的列宽上限必须显式拒绝
  - [x] 契约 79 个请求体文本属性里只有 5 个声明了 `maxLength`，后端各聚合的 `requireText` 只判「非空」，
    长度上限的唯一执行者是数据库 `VARCHAR(n)`；`ApiExceptionHandler` 里没有 `DataIntegrityViolationException`
    处理器，于是 65 字商户订单号、65 字客户号、256 字 token 都在 `INSERT` 那一刻被 PostgreSQL 拒绝，
    冒到 `/error` 变成 500——调用方看到的是「服务端故障」，真实原因是「多了一个字符」，重试永远不成功。
    另外两处：`recon_diff_ticket.remark` 控制台侧校验 200 字而开放 API 侧一个字都不判（513 字撞列宽），
    请求体 `limit` 被静默钳制（`price-migrations` 把 0 当默认、把 5000 截成 1000，与契约 `1..1000` 矛盾）。
    决策：新增 `app.support.ColumnWidths`（`表名.列名` 为键、唯一入口 `requireWithin`，只判上限、`null` 放行，
    超宽 400 且消息带列名与实收长度）；契约 26 个请求体属性补 `maxLength`（默认等于列宽，`remark` 两入口统一
    更严的 200）；请求体 `limit` 越界一律 400 且判定**先于查库**；不做全局 `DataIntegrityViolationException`
    兜底（会掩盖下一条漏判并回显列名）。新增第 35 个脚本 `check_body_lengths.py` 六段判定（DDL↔登记表、
    契约↔登记表含不超过列宽、登记表↔运行时宽度与调用点、反向未登记、请求体区间不许钳制、自证计数）
    与 `ColumnWidthsTest` / `RequestBodyLengthIntegrationTest` 共十例（每对字段都验「多一字符 400」与
    「恰好等宽通过」，只测 400 分不清「判对了」与「判太严」）。十段反向验证 10/10，第三重验证把
    `requireWithin` 改成返回截断值——6 例集成测试红 4 例，其中两例直接复现原来的 500（ADR 0192）

- [x] M145 「商户不存在」只有一个出口，且是 404
  - [x] 同一条件在 9 个按商户写的控制台入口上给出三种结果：`createUser` / `createApiKey` 抛
    `IllegalArgumentException`（400）、Webhook 与结算/月度出单抛 `NoSuchElementException`（404）、
    `POST /api/console/plans` 一处不判（`plan.merchant_id` 外键违约 → 500 + `/error`）。判定被手抄五种形态
    （两份私有 `requireMerchant`、五处内联 `merchantExists`、两处「`UPDATE` 影响 0 行」），且只有批量出单
    对 `merchantIds` 做 `trim()`，其余入口不 trim——同一个 `" MRC-DEFAULT "` 在一处能过、在另一处 404
  - [x] 决策：新增 `ConsoleSupport.requireMerchant` 作唯一入口（`null`/空白/查不到统一
    `NoSuchElementException` → 404 + `{"message":"商户不存在: MRC-xxx"}`，**返回 `trim()` 归一化后的 id
    且调用方必须使用返回值**）；9 个写入口第一段调用它，两个私有 helper 删除，`createApiKey` / `createUser`
    由 400 改判 404，`updateMerchantStatus` / `updateMerchantQuota` 的「影响 0 行」降级为
    `IllegalStateException`；契约补 3 处 404；不做全局 `DataIntegrityViolationException` 兜底
    （会把每处漏判包装成看起来正常的 404）
  - [x] 新增第 36 个脚本 `check_console_merchant_guard.py` 六段判定（单点实现、结构覆盖、反向不漏、
    出口形态、契约 404、自证计数）与 `ConsoleMerchantGuardIntegrationTest` 六例（路径变量 4 个入口、
    建用户、结算与月度出单、建套餐由 500 改 404、带空格归一化后 201、正常商户照旧 201）；
    六段反向验证全红、不动文件为绿（ADR 0193）

- [x] M146 CI 必须真的把构建产物起起来跑一遍
  - [x] 现状：`docker` job 构建出 `yichen-pay:ci` 并用 Trivy 扫过，但**从未 `docker run` 它**；
    `scripts/e2e.sh` 的 30 项断言只在开发者机器上跑过，`check_e2e_endpoints.py` 保证的是
    「脚本里的 URL 都在契约里」，不是「服务能起来」。Flyway 在空库跑不通、`/actuator/health` 被改名、
    非 root uid 对 jar 没权限、ENTRYPOINT 丢掉 `exec` 导致信号转发失效、`/api/dev` 因开关默认关闭
    而不注册——每一条都能让「构建绿 + 漏洞扫描绿」成立，第一次暴露是在某个人的服务器上
  - [x] 新增 `scripts/smoke.sh`：起 PostgreSQL（与 `docker-compose.yml` 同一个 pinned digest）+
    应用容器，等 `/actuator/health` 返回 `UP`（`HEALTH_TIMEOUT` 默认 120 秒，容器提前退出立即失败），
    再以 `BASE_URL` 指向该端口跑 `scripts/e2e.sh`，退出码原样透传；失败先 dump app 容器最后 200 行日志。
    容器与网络名固定 `yichen-pay-smoke-{db,app,net}` 并带 `io.yichen.project=yichen-pay` 标签，
    清理一律按精确名，不做全机级过滤
  - [x] `ci.yml` 的 `docker` job 在「汇总漏洞并阻断发布」之后加「启动镜像并跑端到端冒烟」；不复用
    compose（`app` 服务带 `build:` 会二次构建，项目名与卷又与本地开发共用、CI 里清理不干净），
    也不把 k6 压测塞进 CI（共享 runner 上 p95 阈值会抖）
  - [x] 新增第 37 个脚本 `check_smoke_wiring.py` 六段判定（冒烟步骤在构建之后、真调 e2e 且传
    `BASE_URL`、不吞退出码、不许 `continue-on-error`、清理不许全机级过滤、变量后跟中文必须是
    `${VAR}`）+ 自证计数；六段反向验证全红，另做一次真跑红态（把 e2e 的「创建支付单」期望码
    从 201 改成 200）证明冒烟不是空转——日志里能看到 ❌ 与容器日志，退出后无残留容器（ADR 0194）
  - [x] 控制台 47 个写映射里有 4 个一条审计都不写（建商户、建用户、登录、登出）：审计表是唯一的事后
    追责凭据，而既有守卫只守「已登记的动作用得对不对」、不问「这个写入口登记了没有」，于是账号生命
    周期最敏感的两个入口与「谁在什么时候进过控制台」全部静默；审计页筛「新建商户」只有空结果，看的
    人会得出「这段时间没人建过」。新增 `MERCHANT_CREATE` / `CONSOLE_USER_CREATE` / `CONSOLE_LOGIN` /
    `CONSOLE_LOGOUT` 四个动作（共 46 个）并同步前端标签表与契约三处 enum；登出必须在
    `clearContext()` 之前取 `Authentication`，未登录的登出不写没有 actor 的审计；建用户的 detail
    只写用户名与角色，明文密码绝不进审计。新增第 38 个脚本 `check_console_write_audit.py` 六段
    （覆盖、动作必须是枚举、一个方法只记一条、豁免表必须写理由且命中、自证计数、引用动作必须已声明）
    + `ConsoleWriteAuditIntegrationTest` 五例；七段反向验证全红（ADR 0195）

- [x] M157 控制台的写入口必须按登录商户收口，归属判定只有一处
  - [x] 现状盘点：读侧有「切片与门禁成对」（ADR 0196）、写侧上一轮只补了「谁能进」（ADR 0204），
    中间那格「进来后改的是不是自己商户的数据」没有任何静态检查；26 个需归属的 `AUTH` 写端点里
    24 个走 `tenantScope`、2 个走 `ConsoleMerchantController` 私有的 `requireKeyOwner`
    （`tenantScope` 的重复实现），且「未绑商户」在两处得到 403 与 404 两种答案
  - [x] 收敛：`requireKeyOwner` 搬进 `ConsoleSupport` 改名 `requireOwnedApiKey`，内部只经 `tenantScope`
    取范围——管理员放行、商户只能动自己商户、越权 404（与不存在不可区分）；未绑商户统一 403
  - [x] 守卫：第 48 个脚本 `check_console_write_scope.py` 六段（归属覆盖、反向成对、切片被消费、
    单点实现、越权出口是 404、自证计数），解析器复用租户切片守卫；`ConsoleWriteScopeIntegrationTest`
    三例（越权 404 / 管理员 200 / 未绑商户 403）；八段反向验证全红（ADR 0205）

- [x] M156 控制台的写入口必须自己有一条门禁，兜底只承载读
  - [x] 现状盘点：`ConsoleSecurityConfig` 末尾的 `/api/console/**` → `authenticated()` 是 catch-all，
    47 个写端点里 10 个（登出、支付回查、套餐四件、结算确认 + 单份出单 + 单批快照、Webhook 死信重试）
    没有自己的 matcher、只靠它活着；另 12 个被「精确 `authenticated`」与宽 `billing/**` 的 `hasRole`
    双重覆盖，语义全由声明顺序决定
  - [x] 兜底拆成「读」与「其余」：`GET` / `HEAD` → `authenticated()`，无方法 catch-all → `denyAll()`，
    失败方向从「静默对所有登录用户开放」翻成 403；10 个写端点补显式 matcher 并注释为何对商户开放
  - [x] 守卫：第 47 个脚本 `check_console_write_guard.py` 六段（显式门禁、公开写端点恰好一条、兜底结构、
    写 matcher 必活、**精确度优先**、自证计数），解析器复用租户切片守卫；`ConsoleWriteGuardIntegrationTest`
    三例证明 PATCH / DELETE 只读路径得到 403 而非 405、商户自助未被误伤；八段反向验证全红（ADR 0204）

- [x] M155 契约声明的拒绝响应必须覆盖代码里真实存在的拒绝出口
  - [x] 现状盘点：ADR 0191 的 R6 把「429 / 413 必须声明」绑在「声明了 `ApiKeyAuth` 的操作」上，而
    `RequestBodyLimitFilter` 的 `shouldNotFilter` 只判 `maxBytes <= 0`（任何带请求体的请求都可能 413）、
    登录端点的限流根本不在 `ApiPaths.PROTECTED` 里
  - [x] 实测缺口：带请求体的 38 个操作里 27 个没声明 413、登录端点缺 429、10 个最核心的开放 API
    声明了 429 却没声明 401（调用方看不出要带 `X-API-Key`）；136 个操作 / 413 声明 11 / 401 声明 124
  - [x] 契约补齐 76 行，全部 `$ref` 到既有组件（401 ×10、413 ×27、429 ×1），补后 38 / 32 / 134 缺口归零
  - [x] 守卫：第 46 个脚本 `check_reject_coverage.py` 六段（带 body 必须 413、限流前缀与登录端点必须 429、
    `ApiKeyAuth` 必须 401、出口清单与真实文件双向比对、三组件 `$ref` `ErrorResponse`、自证计数），
    出口判据只认「真的写出状态」的四种形态（`StatusMessages` 文案表不误判），十段反向验证全红（ADR 0203）

- [x] M154 自研过滤器判请求路径必须与 Spring Security 同一域（剥掉 context-path）
  - [x] 现状盘点：`getRequestURI()` 含 context-path，`requestMatchers` 是 servletPath 域；四个过滤器五处判定
    全用前者（`ApiKeyFilter` 两处、`RateLimitFilter`、`MerchantRateLimitFilter`、`ActuatorSecurityFilter`），
    而 `context-path` 在 yml 里 0 条，两个口径今天同值纯属巧合
  - [x] 失败方向：`shouldNotFilter` 判不中即返回 `true` 整个跳过；`/api/**` 本就不在 Security 管辖
    （尾部 `anyRequest().permitAll()`）、Actuator 非 health 全靠该过滤器 —— 四道守卫同时静默关闭
  - [x] 运行时证据：`/pay/api/payments` 无 Key 401 → **404**、`/pay/actuator/prometheus` 无密钥 401 → **200**
  - [x] 修复：`RequestPaths` 唯一剥离点（按路径段剥、不带前缀原样返回）+ 五处判定改造 + yml 显式声明默认空
  - [x] 守卫：第 45 个脚本六段 + `RequestPathsTest` 6 例 + `ContextPathScopeIntegrationTest` 5 例，
    八段反向验证全红（ADR 0202）

- [x] M153 Java 读的配置键必须在 yml 里有定义，默认值两侧必须一致
  - [x] 现状盘点：配置守卫只做一个方向。ADR 0143 的 `check_config_keys.py` docstring 明写「只做
    yml → 代码」，ADR 0144 的窄化反向只收「没写默认值」的占位符（那种缺键会让启动就崩），
    `${yichen.x:默认值}` 完全豁免
  - [x] 真缺口：豁免下积累了 16 个「只活在注解默认值里、yml 根本没有那一行」的键，其中 6 个已被
    `docs/operations.md` / `docs/api.md` / `docs/state-machine.md` 当成可配置项写出来（扣款重试阶梯、
    逾期宽限、试用宽限、悬置回查开关、结算差异闸门、运营总览人工窗口）。运维照文档改 yml 只能凭记忆
    新增，层级写错时 Spring 对未知键不报错——改了配置没生效，日志、指标、健康检查全都正常
  - [x] 修法：yml 补齐 16 个键（值 == 原注解默认值，按 `billing.charge` / `billing.past-due` /
    `payment.recover` / `settlement` / `console.overview` 归段），`docs/operations.md` 新增「配置参考」
    整章（87 个 `yichen.*` 键逐键列默认值与说明，是 ADR 0163 定时任务清单的超集）
  - [x] 新增第 44 个脚本 `check_config_defaults.py` 六段（键必须在 yml 有定义 / 注解默认值与 yml 默认值
    逐键相同、同一键多处注解默认值不同也报红 / 文档覆盖 / 文档取值 / 表无死键 / 自证计数）；九段反向
    验证全红（ADR 0201）

- [x] M152 定时任务的触发时区必须单一来源，容器基础时区不得靠镜像默认
  - [x] 现状盘点：14 个 `@Scheduled` = 10 个 `cron` + 4 个 `fixedDelayString`；`cron` 的语义是本地时间，
    取 JVM 默认时区，而镜像 `eclipse-temurin:21-jre`（Ubuntu）默认 `TZ=UTC`、`Dockerfile` 从未写 `ENV TZ`
  - [x] 真缺口：3 个 cron 完全没写 `zone`，正好是最重的三个——`ReconciliationScheduler`（对前一业务日
    对账）、`LedgerIntegrityMonitor`（全账试算平衡）、`AuditLogRetentionJob`（批量删超期审计）。容器里按
    UTC 触发，换算北京时间为 09:30 / 12:40 / 11:30，全部落在营业时段：对账与回调、退款重放争同一批行锁，
    全表巡检白天借走 IO，审计批量 `DELETE` 与审计写入互斥。`ReconciliationScheduler` 更是同一个类里两套
    时区：算业务日注入了 `yichen.reconciliation.zone`（算得对），触发却走 JVM 默认
  - [x] 为什么构建全绿：测试直接调 `runOnce()`，`@Scheduled` 不真触发；本机是 `Asia/Shanghai`、本地
    compose 看到的也是「凌晨跑」；ADR 0163 只看「键有定义 + 默认值一致 + 文档覆盖」不看 `zone` 属性；
    ADR 0143 只认「多了个键」不认「少了个属性」，两头都不在判据里
  - [x] 修法：yml 新增 `yichen.schedule.zone`（`${YICHEN_SCHEDULE_ZONE:Asia/Shanghai}`），10 个 cron 注解
    的 `zone` 逐字统一为同一字面量，4 个固定间隔任务明确**不带** zone；`Dockerfile` 加
    `ENV TZ=Asia/Shanghai` 兜底；删掉失去读者的 `yichen.payment.zone`——触发时区（任务何时跑）与业务时区
    （一笔钱算哪一天）是两件事，不混用一个键
  - [x] 新增第 43 个脚本 `check_schedule_zone.py` 六段（cron 逐字同源 / yml 默认值 / `ENV TZ` 同值 /
    固定间隔不带 zone / 禁止空参隐式时区 API / 自证计数）+ `ScheduleZoneTest` 五例（遍历 `target/classes`
    下全部已编译类反射读 `@Scheduled`，不看容器扫描结果）；八段反向验证全红（ADR 0200）

- [x] M151 Actuator 的对外路径必须由 `management.endpoints.web.base-path` 单一来源派生
  - [x] 现状盘点：`/actuator` 前缀硬编码九处——安全三处（`ActuatorSecurityFilter` 的前缀判定与
    health 豁免、`ConsoleSecurityConfig` 的 CSRF 放行与 `permitAll`、`SpaFallbackResourceResolver`
    的「不进 SPA 回退」）、部署四处（compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、
    `e2e.sh`）、文档两处；而 yml 从来没写过 `management.endpoints.web.base-path`，靠 Spring 默认值活着
  - [x] 真缺口：运维加一行 `base-path: /manage` 就同时静默失效——过滤器判 `startsWith("/actuator/")`
    不命中，**含商户维度指标的 `/manage/prometheus` 绕过运维密钥**；该路径不在后端前缀里，被 SPA
    回退成 `index.html`（**200 + HTML**）；compose healthcheck 与 `smoke.sh` 打 404 → unhealthy；
    Prometheus 抓 404 → `up == 0` 误报。这四件在 `./mvnw verify` 里全隐形
  - [x] 修法：yml 显式声明 `base-path: ${YICHEN_ACTUATOR_BASE_PATH:/actuator}`，新增 `ActuatorPaths`
    从同一个键取值（`base/health/isHealth/matches/spaPrefix`，按路径段匹配），安全侧三个消费者全部改派生
  - [x] 关键取舍：**历史默认前缀 `actuator/` 永远算后端路径**——改 base-path 后旧地址必须稳定 404，
    不能变成 200 的首页（先写集成测试才发现首轮返回 200）
  - [x] 部署四处保持字面量（运行时读不到应用 yml），由新增的第 42 个脚本 `check_actuator_path.py`
    六段守一致性；八段反向验证全红
  - [x] 连带修掉：`check_console_tenant_scope.py` 与 `check_console_route_guard.py` 把
    `actuatorPaths.health() + "/**"` 里的 `"/**"` 当成完整路径，那条 `permitAll` 变成「匹配一切」，
    控制台 44 个 GET 的门禁当场全塌——改为「纯字符串字面量才算路径」，动态参数单独计数
  - [x] `ActuatorBasePathIntegrationTest` 五例（`/manage/health` 200、`/actuator/health` 404 且非
    HTML、`/manage/prometheus` 无密钥 401 / 带密钥 200 + `text/plain`、`/actuator/prometheus` 404）
- [x] M150 开放 API 的路径清单必须单一来源，四个消费者不得各列一遍
  - [x] 现状：一条开放 API 路径要在四处清单里生效——`ApiKeyFilter` 决定要不要验 API Key、
    `RateLimitFilter` 决定要不要按 IP 限流、`MerchantRateLimitFilter` 决定要不要计入商户配额、
    `ConsoleSecurityConfig` 决定要不要放行 CSRF。四处各自列一遍字面量：7 / 7 / 6 / 8
  - [x] 真缺口：`/api/plans`（M37-1）抄全了三处、**商户配额那处漏了**——商户密钥打 `/api/plans**`
    完全不受商户配额约束，同一请求打到 `/api/subscriptions` 立刻 429（默认配额关闭所以线上无感）
  - [x] 修法：新增 `ApiPaths`（`PROTECTED` / `MERCHANT_ALLOWED` / `PUBLIC` + 按路径段匹配的
    `matches`），四个消费者全部改派生；`ConsoleSecurityConfig` 的 CSRF 放行走 `csrfFreePaths()`，
    `permitAll` 那条匿名可达清单也换成 `publicPaths()`
  - [x] 守卫：新增第 41 个脚本 `check_api_prefix_lists.py` 六段（单一来源、集合关系、端点覆盖、
    死前缀、公开端点必须验签、自证计数），八段反向验证全红
  - [x] 运行时证据：`MerchantRateLimitIntegrationTest` 增两例——商户密钥连打 `/api/plans?limit=1`
    四次第 4 次必须 429，同一密钥打 `/api/reconciliation/batches` 仍 403
  - [x] 验收：41 个校验脚本全部 `[OK]`、全量 `./mvnw verify`、mkdocs strict、promtool 两行 SUCCESS、CI 四 job 全绿

- [x] M149 开放 API 的商户范围必须统一经 ApiMerchantScope，平台密钥不得被误限成默认商户
  - [x] 现状：`ApiKeyFilter` 对平台全局密钥也会写入默认商户，只有商户密钥才额外写
    `MERCHANT_KEY_ATTRIBUTE`，所以「要不要按商户限制」必须看后者。控制器里两种写法只差一个实参——
    `ApiMerchantScope.of(merchantKey, merchantId)` 让平台密钥不受限，直接传 `merchantId` 把平台
    密钥钉在默认商户上，语义差一整档
  - [x] 真缺口：`/api/payments` 的建单、查询、退款、关单四个端点全用第二种写法，而 `queryPayment`
    的语义是「跨商户按不存在处理」——平台密钥查别家商户的支付单拿到 404，退款与关单同样 404：
    超级密钥做不到的事商户密钥反而做得到，且 404 看着就是「这单不存在」
  - [x] 第 40 个校验脚本 `check_api_merchant_scope.py` 六段：前缀诚实（拼错/死前缀报红）、
    范围覆盖（每个商户可调端点必须有 `ApiMerchantScope.of`）、禁止裸用 `merchantId`、
    实参口径（必须依次是 `merchantKey`、`merchantId`）、白名单诚实、自证计数（含 `of` 定义唯一）
  - [x] 修法：三处控制器改走同一口径——支付四端点是行为修复（平台密钥不再被限），建单与建套餐
    行为不变（`null` 与默认商户落点相同），`#createFromPlan` 的归属与范围收敛成一个 `scope` 变量；
    `ApiMerchantScope.of` 在商户密钥缺商户标识时抛异常，不静默放开成全平台
  - [x] 运行时：`ApiMerchantScopeIntegrationTest` 三例（平台密钥跨商户查/退/关可用、商户密钥 404、
    建单归属）+ `ApiMerchantScopeTest` 三例；八段反向验证全红，把 `PaymentController#get` 改回裸用
    后同一条集成测试立刻 200 → 404
- [x] M148 控制台读接口必须真的按租户切片，且切片与角色门禁必须成对
  - [x] 现状：控制台两条防线各管一件事——`ConsoleSecurityConfig` 的 matcher 决定「谁能进路径」、
    方法体里的 `ConsoleSupport.tenantScope(user)` 决定「看到哪些商户的数据」，组合才正确，但无人检查
    这个组合。ADR 0158 守前端菜单/路由与角色三方一致、ADR 0190 守契约 `security` 声明，都只问角色。
    三个拆法构建全绿也能发生：GET 忘切片（管理员 `tenantScope` 返回 null，集成测试大多用管理员账号，
    切片与否结果一样）、按商户切的 GET 被挪进管理员门禁（商户 403、切片变死代码）、matcher 路径拼错
    （端点静默落 `/api/console/**` 的 `authenticated()`）
  - [x] 守卫一建就抓出两处真缺口，都是跨商户运营视图把门禁写在方法体里、配置里没有对应 matcher：
    `GET /api/console/settlements/monthly/statements/coverage`（ADR 0103 决策 2）被错列在
    `HttpMethod.POST` 那组管理员 matcher 里，GET 从未命中；`GET
    /api/console/settlements/monthly/statements/drift-scan`（ADR 0107）压根没有 matcher，javadoc 明写
    「安全配置不加新规则，由这里按 403 拒绝」。两条改为一条 `HttpMethod.GET` 管理员 matcher，
    方法体判断保留作纵深防御
  - [x] 新增第 39 个脚本 `check_console_tenant_scope.py` 六段判定（GET 必须有切片或显式管理员门禁；
    把 `tenantScope` 当切片用的 GET 不得被管理员门禁覆盖；matcher 必须命中控制器映射；白名单写理由
    且必须命中；切片结果必须被消费；自证计数 GET ≥ 50 / `authenticated()` ≥ 40 / 管理员 ≥ 8 /
    matcher 命中 ≥ 20），并把 `tenantScope` 的「切片」与「反向门禁」两种用法分开判，否则纵深防御会被
    自己误报
  - [x] 新增 `ConsoleTenantScopeIntegrationTest` 四例：商户列表只剩本商户、传别家 `?merchantId=`
    不能放宽、coverage 与 drift-scan 与 `GET /api/console/merchants` 对商户 403 对管理员 200、
    管理员看到两个商户且可传 `merchantId` 收窄。七段反向验证全红；把 `listSubscriptions` 的切片去掉后
    脚本绿（`tenantScope` 五个字还在）而集成测试两例红，证明「有没有写」与「写了是否生效」是两层守卫
- [x] M159 控制台按钮的可见状态集合必须等于状态机迁移的源集合
  - [x] 现状：状态域有四处已经有人守——建表 `CHECK`（ADR 0174/0175）、后端 `ALLOWED` 白名单
    （ADR 0164）、契约 enum（ADR 0168）、控制台状态标签（ADR 0155）。第五处是**按钮的 `v-if`**：
    「这个状态能不能做这个动作」的运营入口，由前端独立决定，与后端白名单是同一份事实的两次手写，
    而没有任何东西比对
  - [x] 两个方向都不会红：前端多给一个状态 → 运营点了按钮，后端 400（用户看到报错、运维以为是
    数据坏了，e2e 只点「应该能点」的那一行）；前端少给一个状态 → 该状态的行上根本没有按钮，
    **没有错误、没有日志**，运营会以为「这个状态就是不能做这件事」（`InvoiceStatus.DRAFT` 的作废
    按钮漏写 `DRAFT` 时草稿账单永远作废不掉，而前端用例只断言 `PAID` 没有按钮）
  - [x] 守卫：第 50 个脚本 `check_console_button_states.py` 五段——正向（可见集合必须是迁移源集合的
    子集）、完备（同一目标的按钮并集必须**等于**源集合）、值域（每处 `.status === 'X'` 必须落在已
    登记状态域里，拼错一个字母按钮就永不出现）、显式登记（新按钮不许静默绕过）、反证（登记表自己
    失效也要红）；数据来源沿用 `backend_allowed()` 与 `load_domains()`，不新增词表（ADR 0207）
  - [x] 本期首跑没有已存在的漂移（14 个状态推进按钮与 13 条人工迁移逐一相等），价值在让下一次
    「只改一边」必须红：九段反向验证全红（账单作废漏 `DRAFT`、结算确认多给 `PAID`、归档换成未登记
    handler、`PAUSED` 拼成 `PAUSE`、死信重试 `v-if` 改 `false`、清空豁免理由、`MANUAL` 删一条被
    引用的迁移、`MANUAL` 塞一条不存在的迁移、`MIN_LITERALS` 抬到 999）
- [x] M160 定时任务的每轮失败必须被计数
  - [x] 现状：14 个 `@Scheduled` 方法（9 个类）全部写成 `try { runOnce(); } catch (RuntimeException ex)
    { log.warn(…); }`。吞异常是对的——一个任务崩一次不能带倒其它任务（ADR 0163）——但失败本身没有
    任何出口：日志走 stdout 会被宿主机轮转，`up` 与 `/actuator/health` 都还是绿的，`alerts.yml` 的
    15 条告警没有一条盯「任务没跑成」。账本巡检连续失败两周，面板上与「一切正常」长得一样
  - [x] 后果按任务分并不均匀，其中四条是钱/账：`ledger-integrity`（全账试算平衡没跑，`alerting` 停在
    上一轮的值，看着是干净的）、`reconciliation`（前一业务日没对账，「差异数为 0」与「压根没跑」在
    面板上一样）、`billing-charge` / `charge-resolve`（到期账单不扣、未知扣款不收敛）；`webhook-backlog`
    更是「告警的检查器自己死了」，积压与死信都不会再叫醒人
  - [x] 修法：新增 `ScheduledJobMetrics`，`yichen.scheduled.failures{task="…"}` 记每轮失败；14 处
    `catch` 各加一行 `jobMetrics.failed("<任务名>")`，任务名逐条手写、两两不同。标签用 `task` 而不用
    `job`——`job` 是 Prometheus 抓取配置的标签，label 守卫把它当外部白名单跳过，用了就没人校验
    （ADR 0154）
  - [x] 可见性：告警 `YichenScheduledJobFailures`（`increase(…[1h]) > 0`，`for 1m`，窗口对每 2 秒一轮
    的投递与每天一轮的对账都够用）、面板第 10 项「定时任务失败（1 小时增量）」（`sum by (task)`）、
    promtool 语义测试一条（ADR 0208）
  - [x] 守卫：第 51 个脚本 `check_scheduled_failures.py` 五段——逐方法（每个方法体恰好一次计数，
    0 次是漏了、2 次是一次失败涨两份）、名字唯一（任务名两两不同且总数等于方法数，否则分不清谁挂了）、
    注册点（指标名必须是 `Counter.builder` 字面量，写成常量就溯源不到）、告警接线（规则与语义测试都要
    接上，有指标没告警等于面板看得到、没人被叫醒）、自证计数（方法 ≥ 12、任务名 ≥ 12、文件 ≥ 6）
  - [x] 九段反向验证全红（删对账的计数、把计数挪进辅助方法、两个任务同名、指标名改成单数、删规则、
    删语义断言、新增任务不计数、`MIN_METHODS` 抬到 99、注释掉全部 `@Scheduled`）+ 基线绿 + 恢复后绿
    （14 个方法 / 9 个文件 / 14 个任务名）
- [x] M211 控制台写操作前端请求体字段类型与必填性必须被契约接受（ADR 0259）
  - [x] 现状：M152 / ADR 0152 只守请求体字段名集合与数组形态，M206 守后端 record 标量类型与必填，
    M208 / M209 守响应 interface，M210 守响应泛型；前端输入 interface、形参内联对象与调用点对象
    字面量的字段类型 / 必填 / 可空 / 枚举 / 数组元素仍无人核对（枚举写宽 `string` / 必填写成可选 /
    不可空写成 `| null` / 数组元素换类型全绿）
  - [x] 修法：新增第 87 个脚本 `check_console_request_types.py`（CI console job，总数 86→87、
    console 47→48），覆盖 25 个带请求体写操作 / 64 个字段，方向「前端可提交类型 ⊆ 契约接受」：
    契约必填不得可选、不可空不得放 null、标量族同族、契约 enum 前端只能子集且不得写宽 string、
    数组元素递归核对、前端多字段 / 缺必填字段报红，前端更严格不报红；复用 M209 `ts_shape` /
    `contract_shape`；自证下限八项
  - [x] 首跑抓到 2 处同源真实漂移（`MarkManualReviewInput.conclusion` 前端 `string` 而契约 4 值
    enum，支付 / 退款人工结案两处；新增 `ManualReviewConclusion` 别名并收窄字段，`ManualReviewAction.vue`
    选项与 ref 同步标注）并修正；基线零漂移（25 写操作 / 64 字段：标量 62 / 数组 2 / enum 5 /
    字面量联合 5），基线 + 复位 + 10 正对照 + 28 变异 + 15 退化 55/55
- [x] M210 控制台 API 客户端调用声明的响应类型必须与契约成功响应接线（ADR 0258）
  - [x] 现状：M94 / M99 只守「方法 + 路径」命中契约、M140 只守分页 GET 元素、M103 / M208 / M209 守
    `types.ts` 类型定义形状、M205 / M206 守后端 ↔ 契约；`console.ts` 每个 `http.<method><T>` 的
    泛型 `T` 无人核对（换错类型 / 省略泛型变 `any` / 分页元素与下载写错 / 204 误写泛型全绿）
  - [x] 修法：新增第 86 个脚本 `check_console_response_types.py`（CI console job，总数 85→86、
    console 46→47），复用 M103 配对表反查（121 对：同名 82 + 别名 39）逐调用核对契约唯一 2xx 成功
    响应：对象 `$ref` / 数组 `items.$ref` / 分页 `PageResult<X>` / 下载 `Blob` / 无响应体不得写泛型；
    自证下限十一项
  - [x] 首跑抓到 1 处真实漂移（`closePayment` 写 `ConsolePayment` 而契约返回 `OpenPaymentDetail`，
    新增 TS 接口并从 M103 未配对豁免移除）并修正；基线零漂移（102 函数 / 102 调用：对象 72 /
    数组 10 / 分页 12 / 下载 5 / 无响应体 3），基线 + 复位 + 6 正对照 + 26 变异 + 20 退化 54/54
- [x] M209 控制台前端字段类型形状必须与契约 schema 一致（ADR 0257）
  - [x] 现状：M103 守字段名、M109 / M208 守 `required` / `nullable` ↔ `?` / `| null`、M119 只守
    inline 字面量联合；字段类型形状（`integer` 写成 `string`、数组换元素类型、对象引用换 schema、
    nullable 反向、命名类型别名展开后不一致）无人核对
  - [x] 修法：新增第 85 个脚本 `check_console_type_shapes.py`（CI console job，总数 84→85、
    console 45→46），复用 M103 `ALIASES` 120 对 / 849 字段，逐字段核对标量族、字面量集合（含
    命名类型别名展开）、对象引用、数组元素与 nullable；泛型 `PageResult<T>.items: T[]` 元素须为
    `$ref`；自证下限十二项
  - [x] 首跑抓到 2 处真实漂移（`LedgerIntegrityFinding.merchantId` 契约漏 `nullable: true`、
    `PlanPriceMigrationBatch.merchantId` 契约漏 required 且 TS 写成 `? | null`）并修正；基线
    零漂移（120 对 / 849 字段：标量 739 / 字面量 28 / 对象引用 32 / 数组 50 含泛型 12 /
    nullable 155），基线 + 17 组变异 + 11 组退化 + 4 组正对照 + 复位 34/34
- [x] M208 契约必填与前端可选性的守卫覆盖显式别名（ADR 0256）
  - [x] 现状：M103 / ADR 0186 的 `ALIASES` 已覆盖字段名，但 M109 / ADR 0157 只比同名结构；别名结构
    上的 `required` / `nullable` ↔ 前端 `field?` / `| null` 从未核对，整张 schema 漏 `required`
    也被放过；`PaymentBrief` 因注释与声明同行被两个解析器漏掉
  - [x] 修法：扩展既有 `check_contract_required.py`（不新增脚本，总数仍 84）；配对集合同名 81 ∪
    M103 `ALIASES` 39 对共 120 对，配对响应 schema 必须显式声明 `required`，逐字段核对 684 个必填
    字段与 16 个 required+nullable 字段；`IFACE` 兼容同行注释并删 `PaymentBrief` 过时豁免
  - [x] 首跑抓到 4 条真实不一致（`SubscriptionPaymentMethod` 漏 required、`Plan.merchantId`
    TS 可选可空、`Refund` / `RefundDetail` 漏 `merchantOrderNo`）并修正；基线零漂移，基线 +
    11 组变异 + 4 组下限退化 + 2 组正对照 + 复位反向验证 19/19
- [x] M207 record 的嵌套对象与数组元素与契约 schema 接线（ADR 0255）
  - [x] 现状：M203 / M204 / M206 只守 record 顶层字段名与标量类型；对象字段与数组元素指向哪个
    schema / record 无人核对，换一个已有 schema、改错数组元素或标量数组 items 类型都全绿
  - [x] 修法：新增第 84 个脚本 `check_nested_record_wiring.py` 进 console job；以已配对 record
    并集递归展开嵌套 record，核对对象字段 `$ref` / 单 `$ref` 的 `allOf`、数组 `List<T>` / `T[]`
    的 `items.$ref` 与标量数组类型 / format，别名三表合并冲突 exit 2；五类自证下限
  - [x] 首跑零漂移：146 个 record / 72 个非标量字段（32 对象、33 record 数组、7 标量数组），
    基线 + 19 组变异 + 5 组正对照 + 复位反向验证 24/24
- [x] M206 每个 OpenAPI 操作的请求体 record 与契约 requestBody schema 逐端点接线（ADR 0254）
  - [x] 现状：响应侧 M203 / M204 / M205 已闭合，请求侧只有 M152 覆盖控制台字段名；开放 API
    请求体、标量类型、基本类型 required 与 `requestBody.required` 都无人核对
  - [x] 修法：新增第 83 个脚本 `check_request_body_shapes.py` 进 console job，按「方法 + 归一化
    路径」双向核对 38 个请求体操作；原始报文白名单、结构化请求体 `application/json`、record /
    `List<record>` ↔ `$ref` / 数组 items、别名与限定名消歧、字段名 / 标量类型 / 数组容器 /
    基本类型 required / `requestBody.required` 逐项核对；自证下限覆盖七类计数
  - [x] 首跑抓到 `ConsoleSettlementController.reverse` 契约 required=true 而控制器
    `@RequestBody(required = false)`，已对齐；基线零漂移（38 请求体操作 / 37 结构化含 2 数组 /
    1 原始报文 / 111 字段 / 109 标量），基线 + 29 组变异 + 5 组正对照 + 复位反向验证 36/36
- [x] M205 每个 OpenAPI 操作的成功响应 schema 与控制器返回类型逐端点接线（ADR 0253）
  - [x] 现状：M203 / M204 只比 record ↔ schema 形状，`OpenApiContractTest` 只看路径与方法，
    端点 2xx 指向哪个 schema 无人核对——改 `$ref`、换数组 / 分页元素或把下载声明成 JSON 全绿
  - [x] 修法：新增第 82 个脚本 `check_operation_response_schemas.py` 进 console job，按
    「方法 + 归一化路径」双向核对 24 个控制器 / 136 个操作、每操作唯一 2xx；逐类校验
    void / `ResponseEntity<byte[]>` / `List<T>` / `PageResponse<T>` / 直接 record 的成功响应
    接线，别名复用 M203 / M204 两张表，未识别返回类型直接报红；自证下限覆盖七类计数
  - [x] 首跑抓到 `GET /api/console/statements/{statementId}/export.csv` 的 `text/csv` schema
    漏 `format: binary`，已补齐；修完基线零漂移（96 record / 15 数组 / 12 分页 / 5 下载 / 8 无响应体），
    基线 + 23 组变异 + 4 组正对照 + 复位反向验证全通过
- [x] M204 控制器返回的 service record 与契约 schema 全量配对（ADR 0252）
  - [x] 现状：M203 只守 `ConsoleViews.java` 的 117 个视图 record，控制台包外的开放 API /
    对账 / 计费 / 套餐响应 record（20 个）无守卫；`OpenApiContractTest` 只看路径与方法、
    前端类型守卫只看 TS ↔ 契约，后端多字段 / 改名全绿
  - [x] 修法：新增第 81 个脚本 `check_controller_response_shapes.py` 进 console job，从
    24 个控制器 / 136 个映射方法的返回类型递归展开响应 record 闭包，闭包内全部配对契约
    schema（同名自动 + 7 组 `ALIASES`），字段名双向 / 标量类型族 / 基本类型 required /
    自证下限；首跑抓到 `ReconTicket` 多返回 `resolvedBy` / `resolvedAt` 而契约与前端类型
    漏写，已补可选可空字段；基线零漂移，基线 + 复位 + 18 组反向验证全通过
- [x] M203 控制台视图 record 与契约 schema 全量配对（ADR 0251）
  - [x] 现状：`check_console_view_shapes.py` 只登记退款一组，`ConsoleViews.java` 117 个 record 里
    116 个没人看；`OpenApiContractTest` 只看路径与方法、前端守卫只看 TS ↔ 契约，后端改名全绿
  - [x] 修法：117 个 record 全量配对（同名自动 + 24 组 `ALIASES`），字段名双向 / 标量类型族 /
    基本类型 required / 自证下限；首跑挖出 `Subscription` 漏 5 个后端字段与 6 个月报 schema 漏
    `required`（21 个基本类型字段被写成可选），契约与前端 `types.ts` 已同步补齐；基线零漂移，
    反向验证基线 + 复位 + 17 组全通过
- [x] M202 现行文档点名的验证测试类必须真实存在（ADR 0250）
  - [x] 现状：`docs/security-audit.md` / `docs/operations.md` / `docs/api.md` / `docs/code-style.md` /
    `CONTRIBUTING.md` 用反引号点名测试类作为「已验证」证据（12 篇现行文档 16 处 / 11 个唯一）；
    测试改名 / 删除后文档仍指着不存在的类，构建与静态守卫全绿
  - [x] 修法：新增第 80 个脚本 `check_doc_test_refs.py` 进 docs job，反引号 `XxxTest` / `XxxIT`
    必须在 `src/test/java` 有同名 `.java`；测试类 ≥ 100、文档 ≥ 6 / 引用 ≥ 8 / 唯一 ≥ 8 自证下限；
    只扫现行文档，不含 README Roadmap 与 ADR 历史；14 段反向验证全通过
- [x] M201 会话 Cookie 加固声明必须与 yml 和 CSRF 装配一致（ADR 0249）
  - [x] 现状：`docs/security-audit.md` 写着会话 Cookie 显式 `HttpOnly`、`SameSite=Lax`、CSRF Cookie
    复用同一组 `SameSite` / `Secure` 配置且保持 `HttpOnly=false`；R7 只守 Secure 默认关闭与超时
    30 分钟，`server.servlet.session.*` 不是 `yichen.*` 键，R2 看不到 `@Value` 默认值漂移
  - [x] 修法：扩展 `check_config_defaults.py` 加 R8，审计锚点与 yml、`ConsoleSecurityConfig` 的
    `@Value` 默认值、`withHttpOnlyFalse()` 与 CookieCustomizer 装配互证；SameSite 支持
    `Lax` / `Strict` / `None` 不写死；19 段反向验证全通过
- [x] M200 README 运行时承诺必须与适配器和脚本一致（ADR 0248）
  - [x] 现状：README 手抄 Stripe 通知容忍窗口 5 分钟、冒烟健康检查上限 120 秒、压测失败率
    1% / p95 800 ms；它们分别来自 `StripePaymentGateway` 的 `Duration.ofSeconds(300)`、
    `scripts/smoke.sh` 与 `scripts/load-test.js`，不经过 application.yml，改代码后 README 仍写
    旧值而 R6 / 配置守卫都看不到
  - [x] 修法：扩展 `check_readme_examples.py` 加 R7，三个 README 锚点与对应代码 / 脚本来源各恰好
    1 次，按秒 / 百分比 / 容差比较并补 3 锚点 4 取值自证下限；20 段反向验证全通过
- [x] M199 安全审计报告里的默认值必须与 application.yml 一致（ADR 0247）
  - [x] 现状：`docs/security-audit.md` 手抄调试端点默认关闭、请求体 1 MiB（两处）、Outbox 每小时
    清理与 SENT 7 天 / DEAD 30 天 / PENDING 30 天、会话 Secure 默认关闭且超时 30 分钟、登录失败
    10 次 / 5 分钟；ADR 0201 只守配置参考表、ADR 0245 只守 README 使用章节，改 yml 默认值后
    审计报告仍写旧值而构建全绿
  - [x] 修法：扩展 `check_config_defaults.py` 加 R7，审计 11 处安全默认值逐项对 yml（MiB 按字节、
    会话超时按秒、登录窗口按秒、清理间隔按小时毫秒），锚点各恰好 1 次并补 11 处自证下限；
    23 段反向验证全通过
- [x] M198 SDK 默认参数必须与 Javadoc 和文档一致（ADR 0246）
  - [x] 现状：`YichenPayClient.Builder` 的请求超时 / 最大重试 / 退避基数在字段初始化定义一次，
    Javadoc、`docs/sdk.md`、README 各自手抄；改默认值不会让编译或测试失败，现有 SDK 协议守卫
    只守端点与协议字面量
  - [x] 修法：扩展 `check_sdk_protocol.py` 加 R4，Builder 字段初始化与 Javadoc、docs/sdk.md、
    README 四处逐项一致，Duration 统一毫秒比较，锚点各恰好 1 次并补字段 / 文档自证下限；
    19 段反向验证全通过
- [x] M197 README 使用说明里的配置默认值必须与 application.yml 一致（ADR 0245）
  - [x] 现状：README「## 开发」到「## 发布」之间手抄着数值 `export` 样例、ENV 默认断言、请求体
    1 MiB 文案与默认开关 / 默认 `fake` 渠道措辞；ADR 0227 只守 ENV 名字、ADR 0201 只守
    operations 配置参考表、ADR 0222 / 0225 只守 `docs/api.md`，改 yml 默认值后 README 仍教人
    照抄旧值而构建全绿
  - [x] 修法：扩展 `check_readme_examples.py` 加 R6，四类默认值声明逐项对 application.yml 默认值，
    锚点各恰好 1 次并补四类自证下限；只扫使用章节不扫 Roadmap 历史段，不新增脚本；21 段反向
    验证全通过
- [x] M196 文档站首页的模块表必须与 README 同源并与 Maven 依赖一致（ADR 0244）
  - [x] 现状：M172 只修了 README 的 `yichen-pay-app` 依赖，`docs/index.md` 同一张「## 模块」表
    仍写「依赖 core」（实际直接依赖 core、ledger、adapter-stripe）；两张表的「职责」列也各自
    手抄，改一边 CI 全绿而文档站首页把读者带向错误依赖图
  - [x] 修法：扩展 `check_module_dependencies.py` 同时校验 README 与 `docs/index.md` 两张表，
    依赖列分别与模块 pom 双向一致、职责列两表逐字一致，补两表行数与职责配对自证下限；修正
    `docs/index.md` 的 app 依赖；20 段反向验证全通过
- [x] M195 SDK 文档的 Maven 依赖示例坐标必须与项目当前版本一致（ADR 0243）
  - [x] 现状：`docs/sdk.md` 的安装示例手抄 `io.github.rock:yichen-pay-sdk:0.1.0-SNAPSHOT`，根
    `pom.xml` 改版本后 CI 全绿但照抄示例会解析不到本地安装的 SDK，groupId / artifactId 写错也
    无人核对；README 只有安装命令无依赖片段，OpenAPI `info.version` 属契约版本元数据不纳入
  - [x] 修法：复用 `check_release_coordinates.py` 新增第 9 项，校验 `docs/sdk.md` 的
    `<dependency>` 块恰好 1 处，`<groupId>` / `<artifactId>` / `<version>` 各恰好 1 处且分别等于
    根 pom groupId、sdk 模块 artifactId、根 pom version，自证下限 3；14 段反向验证全通过
- [x] M194 安全审计报告的镜像 tag 复述必须跟部署坐标同步（ADR 0242）
  - [x] 现状：`docs/security-audit.md` L-3 复述的 `maven` / `eclipse-temurin` / `postgres`
    镜像 tag 不在 ADR 0232 守卫内；升级任一基础镜像后守卫仍绿但审计报告仍写旧 tag，旧 tag 残留
    或重复也无人核对
  - [x] 修法：扩展 `check_image_coordinates.py` 加 R5，从 Dockerfile `FROM` 与 compose
    `postgres.image` 派生 tag 集合并做双向对账（各恰好 1 次、无旧 tag 残留），`MIN_DOC_IMAGE_TAGS = 3`
    并入自证下限；首跑零漂移，15 段反向验证全通过
- [x] M193 仓库与文档站元数据坐标必须与 remote 一致（ADR 0241）
  - [x] 现状：ADR 0149 的 `check_release_coordinates.py` 只扫文档，`mkdocs.yml` 的 `site_url` /
    `repo_url` / `repo_name` / `edit_uri`、根 `pom.xml` 项目级 `<url>`、Issue 模板安全报告与文档站
    链接仍写 `rock/yichen-pay` 与 `master`（实际 `limengcanyu/yichen-pay` / `main`），CI 全绿但
    仓库按钮、编辑链接与安全披露入口均指向错地址
  - [x] 修法：复用 `check_release_coordinates.py` 扩展第 6–8 项，期望值从 origin slug 与
    `docs.yml` 唯一推送分支派生，元数据下限 7；修正 7 处 stale 坐标；15 段反向验证全通过
- [x] M192 静态守卫必须读取全部告警规则文件（ADR 0240）
  - [x] 现状：ADR 0239 只收敛规则文件接线，11 个内容型守卫仍硬编码
    `ALERTS = ROOT / "deploy/observability/alerts.yml"`；新增第二个规则文件后，新文件里的告警名 /
    注解阈值 / 指标名 / label 取值 / 抓取选择器 / `app:端口` 全部逃过守卫且 CI 全绿
  - [x] 修法：抽共享模块 `scripts/observability_rule_files.py`（不是 `check_*.py`，脚本总数仍 79），
    11 个守卫全部改按 `alerts*.yml`（排除 `alerts_test*`）读取；`check_alert_rule_files.py` 加 R7
    扫描 `scripts/check_*.py` 赋值语句禁止单规则文件路径常量
  - [x] 31 段反向验证（12 基线 + V1–V16 变异与正对照）全通过（31/31）
- [x] M191 告警规则文件清单必须单一来源（ADR 0239）
  - [x] 现状：规则文件清单被 `prometheus.yml` 的 `rule_files`、CI `check rules`、
    `docs/operations.md` 本地命令与每个 `alerts_test*.yml` 的 `rule_files` 四处各自手抄；新增
    第二个规则文件只放进目录时任何现有检查都不失败，Prometheus 正常启动但新规则永远不评估
  - [x] 守卫：新增第 79 个脚本 `check_alert_rule_files.py` 六段，以 `alerts*.yml`（排除
    `alerts_test*`）目录 glob 为唯一清单，核对 prometheus、CI、文档与测试文件的规则文件引用
  - [x] 33 段反向验证（基线 + V1–V27 红或解析退化 + P1–P3 正对照绿 + T1 下限抬高红 + 复位）
    全通过（33/33）
- [x] M190 告警语义测试文件清单必须单一来源（ADR 0238）
  - [x] 现状：`alerts_test*.yml` 的清单被 CI `docs` job、`docs/operations.md`、`alerts_test.yml`
    文件头与 4 个静态守卫各自手抄；新增第三个测试文件只放进目录时不会被执行也不会被扫到，
    文件头注释还漏掉了 `alerts_test_long_for.yml`
  - [x] 守卫：4 个既有守卫改为 `alerts_test*.yml` 目录 glob；新增第 78 个脚本
    `check_alert_test_wiring.py` 五段，CI / 运维文档 / 文件头三处调用清单与目录清单一致（文档与
    文件头逐项等于 CI 命令），同步改正文件头注释
  - [x] 24 段反向验证（基线 + V1–V19 红或解析退化 + P1–P2 正对照绿 + T1 下限抬高红 + 复位）
    全通过（24/24）
- [x] M189 e2e 断言条数必须单一来源（ADR 0237）
  - [x] 现状：`README.md`「共 N 项检查」与 `docs/operations.md`「（N 项断言）」各自手抄 e2e 断言
    数，`check_smoke_wiring.py` 只把它当下限（≥ 20）不比对文档；两处都写 30 项，脚本实际 29 处
    （一条带缩进的 `expect_jq` 容易漏数）
  - [x] 守卫：不新增脚本，扩展第 37 个 `check_smoke_wiring.py` 加 R7——复用 `count_asserts()`，
    两处精确锚点各恰好 1 次且等于实际断言数，空白宽容；同步把两处文档改正为 29
  - [x] 17 段反向验证（基线 + V1–V12 红 + P1–P2 正对照绿 + T1 下限抬高红 + 复位）全通过（17/17）
- [x] M188 观测栈运行参数必须单一来源（ADR 0236）
  - [x] 现状：compose `prometheus` / `grafana` 的 profile、`prometheus.yml` 抓取与评估间隔、Grafana
    匿名只读开关 / `Viewer` 角色 / 管理员默认口令变量与默认值，与 `docs/operations.md` 的命令 /
    抓取间隔 / 匿名只读 / 管理员默认口令句各自手抄；改任一处漏改其余不会让构建失败
  - [x] 守卫：第 77 个脚本 `check_observability_params.py` 五段——profile 单源（2 服务 + 3 处文档
    锚点）、Prometheus 抓取间隔按有理数秒与文档对齐、Grafana 匿名只读 `Viewer`、管理员默认口令
    变量与默认值、自证下限（2 / 3 / 7 / 6）
  - [x] 首跑零既有漂移（profile=observability；抓取与评估 15s、文档 15 秒；匿名只读 Viewer；默认
    口令 admin / GRAFANA_ADMIN_PASSWORD）；47 段反向验证（V1–V38 红或解析退化、P1–P3 三组正对照绿、
    T1–T4 下限抬高 exit 2）+ 基线 / 复位（47/47）
- [x] M187 本地辅助服务端口必须单一来源（ADR 0235）
  - [x] 现状：PostgreSQL 5432 / Prometheus 9090 / Grafana 3000 分别手抄在 compose 三服务映射与
    `127.0.0.1` 绑定、`application.yml` 默认连接串、compose / smoke `DB_URL`、Grafana 数据源与
    `docs/operations.md` 的配置行 / 本地启动表 / 排障句里；改任一处漏改其余不会让构建失败
  - [x] 守卫：第 76 个脚本 `check_local_service_ports.py` 五段——compose 三服务 `127.0.0.1` 1:1
    映射与绑定范围、PostgreSQL 三处连接串、Grafana 数据源、运维文档四个精确锚点、自证下限
  - [x] 首跑零既有漂移（postgres 5432 / prometheus 9090 / grafana 3000；3 个绑定 / 8 处消费者）；
    34 段反向验证（V1–V25 不一致或解析退化、P1–P3 三组端口同步正对照绿、T1–T4 下限抬高 exit 2）+
    基线 / 复位（34/34）；同步修正 `docs/operations.md` 开头把应用端口算进「只绑 127.0.0.1」的文案
- [x] M186 应用端口剩余手抄面必须单一来源
  - [x] 现状：ADR 0231 把控制台开发端口 5173 留在判据外；`vite.config.ts` 的 `server.port` 与
    `/api` 代理 target、`load-test.js` 默认 `BASE_URL`、README / quickstart / security-audit 的
    端口文案仍各自手抄；`check_actuator_path.py` / `check_context_path.py` 的 compose 正则写死 8080
  - [x] 守卫：扩展第 74 个脚本 `check_server_port.py` 加 R7——Vite `server.port` 单源、代理 target 与
    load-test 默认地址等于 `server.port`、7 个文档锚点与自证下限；两个路径守卫的 compose 正则改为
    捕获任意端口且只取路径组
  - [x] 首跑零既有漂移（server.port=8080、vite=5173；开发端口 3 处 / 应用端口消费者 9 处）；
    29 段反向验证 + P1 / P2 正对照 + 基线 / 复位（29/29）
- [x] M185 Webhook 签名服务端与 SDK 必须用跨模块测试锁定互通
  - [x] 现状：服务端 `WebhookSigner` 与 SDK `WebhookSignatureVerifier` 各自实现签名原文，
    `check_sdk_protocol.py` 不比对拼接方式；两侧现有测试各自用自己的 `sign()` 生成再自己 `verify()`，
    一侧把 `.` 改成 `:` 时两个模块单测与静态守卫仍全绿，真实回调验签全部失败；ADR 0183 留有该待办
  - [x] 测试：app 增加 SDK 的 `test` 作用域依赖（运行时依赖不变），新增 `WebhookSignatureInteropTest`
    四用例——服务端签名通过 SDK 验签、两侧签名逐字相等、篡改报文被拒、超时间窗被拒，并共享已知向量
  - [x] 首跑 4 例通过（app 测试 692 → 696）；4 段代码变异（服务端拼接、SDK 拼接、两侧同步改拼接、
    SDK 前缀改 `v2=`）+ 基线 / 复位（6/6）
- [x] M184 镜像坐标必须单一来源
  - [x] 现状：compose 与 `smoke.sh` 各写一份 PostgreSQL 固定 digest；`prom/prometheus:v3.17.0`
    出现在 compose、CI 两次 promtool、运维文档两条命令与告警测试注释；Dockerfile 两个基镜像与
    compose 三个外部镜像承诺固定 digest，但去掉 digest 或写浮动 tag 无人拦
  - [x] 守卫：第 75 个脚本 `check_image_coordinates.py`——R1 PostgreSQL digest 逐字一致、R2 Prometheus
    tag 四处一致、R3 Dockerfile `FROM` 与 compose 外部服务全部固定 64 位 sha256、R4 自证下限；
    接进 CI console job
  - [x] 首跑零既有漂移（PostgreSQL 2 处 / Prometheus 6 处 / 5 个固定 digest 镜像）；25 段反向变异 +
    正对照同步升级 digest / tag + 5 段下限抬高 + 基线 / 复位（33/33）
- [x] M183 服务监听端口必须只有 `server.port` 一份来源
  - [x] 现状：`application.yml` 的 `server.port: 8080` 被手抄到 `Dockerfile` `EXPOSE`、
    `docker-compose.yml` 端口映射与 healthcheck、Prometheus target 与告警文案 `app:8080`、
    `smoke.sh` / `e2e.sh` 默认地址、OpenAPI `servers` 与运维 / README / SDK / 安全审计文档；
    改端口时漏改任何一处都不会让构建失败，而是流量进错端口、healthcheck 卡住、抓取失败只表现成
    `ServiceDown`、文档引到旧端口
  - [x] 守卫：第 74 个脚本 `check_server_port.py`——R1 取 `server.port` 为唯一期望端口、R2 镜像与
    compose、R3 观测栈、R4 smoke / e2e 默认值、R5 OpenAPI 与 11 个文档锚点 + 安全审计、R6 自证下限；
    接进 CI docs job
  - [x] 首跑零既有漂移（server.port=8080；Dockerfile 1 处 / compose 3 项 / 观测 3 处 / 脚本 3 处 /
    文档 13 处 / OpenAPI 1 处 / 安全审计 3 处）；30 段反向变异 + 13 工件同步改 8081 正对照 + 7 段
    下限抬高 + 基线 / 复位（40/40）
- [x] M182 契约请求体字段的默认值必须与后端实际兜底行为一致
  - [x] 现状：`docs/openapi.yaml` 的 5 个请求体 schema 共 7 处 `default`（`enabled: true`、
    `periodUnit: DAY` / `trialDays: 14` 各两处、批量出单 `limit: 500`、价目迁移 `limit: 200`）；
    真正生效的是后端兜底表达式与同文件 `static final` 常量，两边可各自漂移；M178 只比 query 参数，
    M181 只看 `default` 自身约束
  - [x] 守卫：第 73 个脚本 `check_request_body_defaults.py`——R1 契约与登记表双向、R2 兜底表达式
    恰好命中 1 次、R3 默认值严格相等 + DTO record 字段存在、R4 自证下限；接进 CI console job
  - [x] 首跑零既有漂移（7 个默认值 / 5 个 schema / 7 条兜底一致 / 5 个后端文件 / 5 个 record /
    35 个请求体操作）；20 段反向变异 + 正对照 + 7 段下限抬高 + 基线 / 复位（30/30）
- [x] M181 契约 schema 的默认值必须满足自身声明的约束
  - [x] 现状：`docs/openapi.yaml` 48 处 `default`（41 query + 7 body）与同一 schema 的
    `type` / `minimum` / `maximum` / `enum` 是紧挨着的两份声明，默认值落在非法区间、不在枚举里
    或类型不符时按文档省略字段会拿到与承诺不符的结果；M178 只比 query 默认值与后端注解
  - [x] 守卫：第 72 个脚本 `check_contract_defaults.py`——R1 类型、R2 区间（含 exclusive 与倒置）、
    R3 枚举与长度 / 正则、R4 自证下限；接进 CI console job
  - [x] 首跑零既有漂移（48 处 default / 41 query / 7 body / 47 带约束）；二十一段反向验证
    （V1–V11 红、V12 正对照绿、V13–V21 exit 2）+ 基线绿 + 复位后绿
- [x] M180 API 文档端点说明里的审计动作必须与后端实际记录一致
  - [x] 现状：`docs/api.md` 端点表「说明」列手写着「写审计 `PAYMENT_CLOSE`」「写 `PLAN_REPRICE`」
    这类动作承诺，与控制器 `auditRecorder.record(..., AuditAction.X, ...)` 是两份独立事实；
    M114 三方枚举守卫与 M147 留痕守卫都不比对文档，换成另一个合法动作或拼错都不报错
  - [x] 守卫：第 71 个脚本 `check_api_doc_audit_actions.py`——R1 端点表逐行声明集合 ↔ 实际记录
    集合双向一致、R2 全篇动作名溯源 `AuditAction` 枚举、R3 自证下限；接进 CI console job
  - [x] 首跑抓到 7 行文档端点缺实际审计动作并已补；补后 69 行端点 / 37 个匹配 / 15 个带动作端点 /
    15 条表格声明 / 21 处全篇声明 / 46 个枚举 / 104 个映射全部一致；十六段反向验证（V1–V7 红、
    V8 正对照绿、V9–V16 exit 2）+ 基线绿 + 复位后绿
- [x] M179 用户文档里的环境变量名必须命中 `application.yml` 占位符
  - [x] 现状：`README.md`、`docs/*.md` 里的 `YICHEN_*` / `STRIPE_*` 是部署时照抄的名字，
    Spring 对拼错或 yml 里不存在的占位符不报错、静默用默认值；ADR 0182 / 0211 / 0212 只覆盖
    README、quickstart 与 compose，`docs/operations.md`、`docs/api.md`、`docs/sdk.md`、
    `docs/security-audit.md` 里的 ENV 名无人比对
  - [x] 守卫：第 70 个脚本 `check_docs_env_names.py`——R1 文档 → yml 占位符、R2 故意拼错反例
    恰好出现 1 次、R3 自证下限（含 ENV 文档 ≥ 5 / 出现 ≥ 80 / 唯一名 ≥ 30 / yml 占位符 ≥ 60）；
    接进 CI docs job
  - [x] 首跑零既有漂移（6 个文件 / 104 处 / 35 个唯一名，含 1 个反例豁免 / 92 个 yml 占位符）；
    十四段反向验证（V1–V7 红、V8 正对照绿、V9–V14 exit 2）+ 基线绿 + 复位后绿
- [x] M178 契约 query 参数默认值必须与后端 `@RequestParam(defaultValue)` 一致
  - [x] 现状：`check_contract_query_params.py` 只比参数名与 `required`，不比对契约 `schema.default`
    与后端 `defaultValue`；契约写 20 后端写 50、或一边有一边没写都不让构建失败
  - [x] 守卫：第 69 个脚本 `check_query_param_defaults.py`——R1 契约 → 后端、R2 后端 → 契约、R3 参数
    存在性双向一致、R4 自证下限（参数 ≥ 100 / 操作 ≥ 35 / 默认值配对 ≥ 35）；复用 query 参数路径
    规范化与注解解析，默认值按标量字符串比较；接进 CI console job
  - [x] 首跑零既有漂移（119 个参数 / 43 个操作 / 41 处默认值）；十六段反向验证（V1–V10 红、V11–V16
    exit 2）+ 基线绿 + 复位后绿
- [x] M177 API 文档其余限额与配置默认值必须与配置和代码常量一致
  - [x] 现状：`docs/api.md` 除 ADR 0222 守住的八组之外，还手写着人工结案备注 0–512 字 / 撤销原因
    1–512 字、等锁上限 3000ms 两处、总览人工介入窗口 24 小时、账本巡检默认 200 / 上限 1000、批量工单
    ids 与 remark 各 1..200、重跑对比明细 200 条、逾期宽限 7 天；与 yml 嵌套默认值、Java 常量、
    控制器注解与 `requireRange` 是两份独立事实
  - [x] 守卫：第 68 个脚本 `check_api_doc_remaining_limits.py` 九段——锚点各恰好 1 次 + 自证下限
    （解析退化 exit 2、业务不一致 exit 1）；yml 按嵌套路径解析、控制器方法体按结束大括号截断；接进
    CI docs job
  - [x] 首跑零既有漂移（9 组 / 11 个数字）；十八段反向验证（V1–V13 红、V14–V18 exit 2）+ 基线绿 +
    复位后绿
- [x] M176 告警测试 `input_series` 里的指标名必须可溯源到注册指标
  - [x] 现状：`alerts_test.yml` / `alerts_test_long_for.yml` 的 `input_series` 手写指标名喂 promtool，
    `check_metric_names.py` 只扫 `alerts.yml` 与面板、label 守卫只看 label，测试序列名无人比对；
    promtool 对不存在的指标名不报错，期望「不触发」的用例写错名等于喂空集、测试假绿
  - [x] 守卫：第 67 个脚本 `check_alert_test_series.py` 三段——R1 指标名 `yichen_*` 归一化后命中注册点
    （`up` 白名单）、R2 外部指标判红、R3 自证下限（文件 ≥ 2 且含 `input_series:`、序列 ≥ 20、唯一名 ≥ 15、
    注册指标 ≥ 50；解析退化 / 低于下限 exit 2，不可溯源 exit 1）；接进 CI docs job
  - [x] 首跑零既有漂移（2 个文件 / 27 条序列 / 20 个唯一指标名 / 71 个注册指标）；十五段反向验证
    （V1–V5、V8–V10 红，V6 / V7 正对照绿，V11–V15 exit 2）+ 基线绿 + 复位后绿
- [x] M175 API 文档里复述的控制台路径守卫输出必须与实跑一致
  - [x] 现状：`docs/api.md` 末尾整段抄了 `check_console_api_paths.py` 的 `[OK]` 输出，下一条 bullet
    又复述「契约里有 104 个控制台操作」；前端加删调用、契约增删控制台操作后路径守卫自己会红或输出
    变了，文档原地不动
  - [x] 守卫：第 66 个脚本 `check_api_doc_outputs.py` 两段——R1 整段「当前 `[OK] …`」（去空白与
    反引号）等于路径守卫实跑输出整行；R2 bullet 操作数等于实跑「契约里控制台的 M 个操作」；句式各
    恰好 1 次 + 自证下限（依赖失败 / 解析退化 / 低于下限 exit 2，不一致或锚点不对 exit 1）；接进
    CI docs job
  - [x] 首跑零既有漂移（103 处调用 / 103 个「方法 + 路径」 / 91 个路径 / 104 个操作）；十五段反向
    验证（V10 换行正对照绿，V13–V15 exit 2，其余红）+ 基线绿 + 复位后绿
- [x] M174 API 文档里的限流、请求体与区间 / 分页上限必须与配置和代码常量一致
  - [x] 现状：`docs/api.md` 的限流默认 120 次/分钟、请求体默认 1 MiB、商户配额默认 0 关闭、趋势默认
    7 天 / 上限 92 天两处、退款明细最多 200 条、重跑历史默认 20 / 上限 200、价目迁移默认 20，与
    `application.yml` 默认值、`ConsoleSupport` / `ConsoleQueryRepository` 常量、控制器注解与
    `requireRange` 上限是两份独立事实；只改配置或只改代码文档不跟着变
  - [x] 守卫：第 65 个脚本 `check_api_doc_limits.py` 八段——R1 限流默认、R2 请求体默认（按字节换算）、
    R3 商户配额默认、R4 支付趋势区间、R5 对账趋势区间、R6 退款明细上限、R7 重跑历史分页、R8 价目
    迁移历史分页；锚点各恰好 1 次 + 自证下限（解析退化 exit 2、业务不一致 exit 1）；接进 CI docs job
  - [x] 首跑零既有漂移（8 组 / 11 个数字）；十八段反向验证（V4 1 MiB→1024 KiB 正对照绿，其余红或
    exit 2）+ 基线绿 + 复位后绿
- [x] M173 告警注解里的阈值、窗口与持续时间必须与规则一致
  - [x] 现状：`alerts.yml` 的 `annotations.summary` / `description` 是值班第一眼看到的话，写着阈值、窗口、
    持续时间，与规则文件 / `application.yml` 默认值是两份独立事实；ADR 0218 只守运维文档告警表，
    `promtool test rules` 只验规则语义，改规则不会让注解跟着变
  - [x] 守卫：第 64 个脚本 `check_alert_annotation_facts.py` 四段——R1 summary 数字按秒等价或数字比对
    规则窗口 / `for` / 业务阈值（含 `scalar(记录规则)` 的 `vector(N)`）；R2 description「连续 X 时长」
    等于 `for`；R3「默认超时 A 秒的 B 倍」A 等于退款超时配置默认值且乘积等于规则阈值；R4 双注解非空
    + 自证下限（解析退化 exit 2、业务不一致 exit 1）；接进 CI docs job 紧随 `check_alert_doc_facts.py`
  - [x] 首跑零既有漂移（16 条告警 / 8 条数字 summary / 12 处断言）；十七段反向验证（V1–V11 红、
    V12 等价时长正对照绿、V13–V17 exit 2）+ 基线绿 + 复位后绿
- [x] M172 README 的模块依赖表必须与 Maven 模块实际依赖一致
  - [x] 现状：README「## 模块」表「依赖」列与根 `pom.xml` `<modules>`、各模块 `pom.xml` 内依赖
    是两份独立事实；依赖变了表不跟着变构建照常通过
  - [x] 首跑抓到 2 处漂移：`yichen-pay-app` 的 pom 直接依赖 core、ledger、adapter-stripe，
    README 只写 `core`，漏 `ledger` 与 `adapter-stripe`
  - [x] 修法：第 63 个脚本 `check_module_dependencies.py` 四段——R1 模块集合双向且每模块一行；
    R2 表内依赖 token 必须是已知模块且 pom 确有该非 test 内依赖；R3 每条内依赖反向必须在表里；
    R4 自证下限（模块 ≥ 5 / 表行 ≥ 5 / 内依赖边 ≥ 4；解析退化 exit 2）；接进 CI docs job
    紧随 `check_toolchain_versions.py`
  - [x] 同轮修法：README `yichen-pay-app` 依赖改 `core、ledger、adapter-stripe`
  - [x] 十五段反向验证全红/全绿 + 基线绿 + 复位后绿（5 模块 / 5 行 / 5 条内依赖边）
- [x] M171 文档声明的基础工具链版本必须与仓库真实配置一致
  - [x] 现状：README、quickstart、code-style 里手写着「`./mvnw` 固定 X」「JDK N」「JRE N」等
    环境声明，与 `.mvn/wrapper/maven-wrapper.properties`、根 `pom.xml` `<java.version>`、
    `Dockerfile` 两阶段基镜像、CI `java-version` / `node-version`、`<nodeVersion>` 是两份独立事实
  - [x] 首跑抓到 3 处漂移：M59 已把 Maven Wrapper 升到 `3.10.3`，`README.md`、
    `docs/quickstart.md`、`docs/code-style.md` 仍写旧版本 3.9.9
  - [x] 修法：第 62 个脚本 `check_toolchain_versions.py` 四段——R1 Wrapper 解析版本 == 文档
    「固定 X」；R2 根 pom `<java.version>` == Dockerfile 构建/运行 temurin == CI `java-version`
    == 文档「JDK N」、README「JRE N」；R3 插件 `<nodeVersion>` 主版本 == CI `node-version`；
    R4 自证下限（Wrapper 文档 ≥ 3 / JDK 文档 ≥ 3 / JRE 文档 ≥ 1；解析退化 exit 2）；接进 CI
    docs job 紧随 `check_alert_doc_facts.py`
  - [x] 同轮修法：三份文档 3.9.9 → 3.10.3
  - [x] 十八段反向验证全红 + 基线绿 + 复位后绿（3 处 Wrapper 声明 / JDK 21 / Node 主版本 22）
- [x] M170 运维文档告警表的触发条件必须与 `alerts.yml` 一致
  - [x] 现状：`docs/operations.md`「告警与处置」表第二列手写着每条告警的阈值、聚合窗口与持续时间，
    与规则文件是两份独立事实；ADR 0140 只查告警名在表里有一行不看内容，`promtool test rules` 不读
    文档，ADR 0215 只比面板阈值与告警阈值。改规则阈值 / `for` / 窗口后文档可能停在旧口径，任何
    构建都不会失败
  - [x] 实测漂移 6 行：`YichenAppDown`（`for: 2m`）、`YichenOutboxPendingStuck`（`for: 5m`，同时漏
    `max_over_time` 的 5 分钟窗口）、`YichenOutboxDeadBacklog`（`10m`）、
    `YichenWebhookBacklogAlerting`（`5m`）、`YichenRefundProcessingStuck`（`10m`）、
    `YichenReconciliationTicketsOpen`（`10m`）均漏写持续时长
  - [x] 修法：第 61 个脚本 `check_alert_doc_facts.py` 五段——R1 展开记录规则后 expr 的每个
    `[N单位]` 窗口必须出现在文档该行（中文「10 分钟」与 `10m` 都认，按秒比较）；R2 有 `for` 必须
    恰好声明一次「持续 X」且按秒相等，无 `for` 禁止声明；R3 业务阈值（`> N` / `>= N` / `== N` 等，
    0 / 1 是开关边界不算）与 `> scalar(记录规则)` 的 `vector(N)` 必须出现，原数字或等价时长均可
    （86400 写成「24 小时」）；R4 每条告警恰好一行、表内不得有规则里没有的告警名；R5 自证下限
    （告警 ≥ 14、表行 ≥ 14、带 `for` ≥ 12、带窗口 ≥ 6、业务阈值 ≥ 6），解析退化 exit 2，业务不一致
    exit 1；接进 CI 的 docs job 紧随 `check_ops_doc_outputs.py`
  - [x] 同轮修法：6 行触发条件补「（持续 …）」
  - [x] 十九段反向验证全红（文档阈值 / 窗口 / 持续 / 记录规则名 / 删持续 / 无 for 加持续 / 重复行，
    规则阈值 / for / 窗口 / `vector(20)`，删 expr 解析退化 exit 2）+ 基线绿 + 复位后绿（16 告警 /
    16 行 / 窗口 7 处 / for 13 条 / 阈值 8 个）
- [x] M169 运维文档里复述的校验脚本输出必须与实跑一致
  - [x] 现状：`docs/operations.md` 多处把某个 `scripts/check_*.py` 的 `[OK]` 输出或「当前实测」数字
    抄进正文——配置叶子键 / 占位符 / 前缀 / 无默认值占位符、compose 变量数与 `${NAME}` 占位符数、默认值
    比对行、配置键三方一致的叶子数、控制台按钮与状态字面量六个计数、脚本登记簿的总数 / job 分布 / 序号
    区间 / 退役条数。源数据、脚本或 CI 接线一改，脚本自己会红、文档不会跟着变，也没有构建会失败
  - [x] 实测漂移 4 处：「yml 共 68 个占位符」实跑 96（`check_compose_env.py`）；「共 101 个叶子」实跑
    102（`check_config_defaults.py`）；登记簿「`docs` job 22 个 + `console` job 37 个」实际 23 + 36
    （本期新脚本进 docs job 后 24 + 36）；「序号 25–59 连续」实际现役从 26 起（25 属已退役
    `check_status_literals`），新脚本后 26–60
  - [x] 修法：第 60 个脚本 `check_ops_doc_outputs.py` 八段——R1 配置键 `[OK]` 整段（去空白与反引号）
    == `check_config_keys.py` 实跑输出；R2 compose 变量数与占位符数 == `check_compose_env.py` 第一段
    输出；R3 贴出的默认值比对行 == 第二段输出；R4 贴出的配置键三方一致整段（跨行压平）==
    `check_config_defaults.py` 输出；R5 按钮状态六个数 == `check_console_button_states.py` 输出；R6 登记簿
    九个数 == `check_script_registry.py` 输出 + 它的 `ci_jobs` / `ORDINAL` / `RETIRED`，并反查序号连续、
    `docs + console == 总数`、点名 == 总数、CI 调用数 == 总数；R7 六个句式各命中恰好一次；R8 自证下限 +
    依赖脚本必须返回 0（解析退化 exit 2，业务不一致 exit 1）；接进 CI 的 docs job 紧随 `check_ops_doc_counts.py`
  - [x] 同轮修法：正文 68→96、101→102、登记簿分布 24 / 36、序号 26–60；脚本总数 59→60
  - [x] 十六段反向验证全红（配置键 87→86、compose 变量 18→17、占位符 96→68、比对行 14→13、叶子
    102→101、按钮 154→153、状态域 23→22、docs 分布 24→23、console 分布 36→35、序号 26–60→26–59、
    退役 1→0、前端加按钮、句式改中文数字命中 0 次、复制一份 `[OK]` 行命中 2 次、依赖脚本输出改坏
    exit 2、CI 挪脚本造成分布漂移）+ 基线绿 + 复位后绿（60 个脚本 / docs 24 + console 36 / 序号 26–60 /
    1 条退役）
- [x] M168 运维文档与告警测试注释里写死的数量必须对得上单一来源
  - [x] 现状：`docs/operations.md` 与 `alerts_test.yml` 文件头里写着一批手抄的「现在有多少」——方法数 /
    类数 / task 数 / 默认三态 / cron 与 fixedDelay 注解数 / 定时配置键数 / 覆盖告警数 / 每条断言数。源码与
    规则一改它们不会跟着变，也没有任何构建会失败：新增一条告警测试照写、头里仍写旧条数；某条告警只写
    「会触发」没写「不触发」、头里却写「每条至少两个断言」；加一个 `@Scheduled` 方法文档仍写「14 个方法
    （9 个类）」；定时配置键表加了一行句子里仍是「20 个」
  - [x] 实测漂移 3 处：文档写「`alerts_test.yml`（13 条短 for 规则）」实际 15 条（`alerts.yml` 共 16 条，
    另 1 条 `for: 26h` 的巡检盲区规则在 `alerts_test_long_for.yml`）；文件头写「覆盖全部 14 条告警」实际
    15 条；文件头写「每条至少两个断言：条件未满足时不触发、满足且经过 for 之后触发」，而
    `YichenChannelErrors` 与 `YichenLockTimeouts` 各只有一条「触发」断言、没有「不触发」断言（只写会响
    挡不住永远响：阈值或 `for` 写错仍全绿）
  - [x] 修法：第 59 个脚本 `check_ops_doc_counts.py` 八段——R1 方法数与类数 == 去注释后 `@Scheduled`
    注解数与文件数；R2 task 字面量数与「方法体里的字面量」数 == `jobMetrics.failed("…")` 不同 task 数
    与 `@Scheduled` 方法数；R3 默认三态（在跑 / 总数 / 被 `@ConditionalOnProperty` 关掉 / 首句 `return`
    早退）== 复用 ADR 0210 `expected_state()` 推导的「跑 4 / 不装配 8 / 早退 2」；R4 cron 注解数与
    fixedDelay 任务数各自对上且和 == 方法数；R5 定时配置键句 == 紧随清单表行数、行键不重复、都在 yml 有
    定义、`@Scheduled` 引用的键全部在表里；R6 短 for 规则数 == 该文件不同 `alertname` 数、两测试文件并集
    == `alerts.yml` 告警集；R7 文件头「覆盖 N 条」「每条至少 M 个断言」== 实际且在每条告警上成立，同一
    条告警必须同时有「不触发」（`exp_alerts: []`）与「触发」断言；R8 自证下限 + 七个数字句式各命中恰好
    一次（0 次措辞被改、2 次复制了一份）；接进 CI 的 docs job 紧随 `check_dashboard_facts.py`
  - [x] 同轮修法：文档 13→15；文件头改「覆盖 15 条告警（第 16 条 `for: 26h` 的巡检盲区规则在
    `alerts_test_long_for.yml`）」「每条至少 2 个断言：条件未满足时不触发、满足后触发（有 for 的经过 for
    之后触发）」；给 `YichenChannelErrors`（每分钟 +1、10 分钟增量 10、规则 `> 10`）与 `YichenLockTimeouts`
    （单个 zone 每分钟 +1、增量 10、阈值 `vector(20)`）各补一条 `exp_alerts: []` 断言，`promtool test rules`
    实跑通过
  - [x] 十七段反向验证全红（方法 14→15、类 9→8、task 14→13、在跑 4→3、关掉 8→7、早退 2→1、cron 10→9、
    fixedDelay 4→3、配置键 20→19、短 for 15→13、覆盖 15→14、断言 2→3、删不触发断言、`alerts.yml` 改一条
    告警名、源码加 `@Scheduled`、句式改成中文数字命中 0 次、测试文件无 `alertname` exit 2）+ 基线绿 +
    复位后绿（14 方法 / 9 类 / 14 task / 16 告警 / 15 条短 for / 20 个定时键）
- [x] M167 Grafana 面板里手写的数字、图例与引用必须对得上单一来源
  - [x] 现状：ADR 0141 / 0154 / 0213 守的都是查询 expr 里的指标名 / label 名 / label 取值，面板 JSON
    里还有一层手写的第二事实无人看——标题「应装 14」不跟着 `@Scheduled` 方法数走、标题「10 分钟增量」
    与查询窗口 / 记录规则不一致、阈值记录规则 `vector(20)` 改了面板红虚线还停在 20（ADR 0139 明说
    面板上色是唯一允许的第二份手写）、`legendFormat: {{status}}` 的 label 改名后图例渲染成空、
    文档与告警里引用的面板名找不到对应标题、重复 panel id / title / 重叠格子 / 空 expr 的 target
  - [x] 修法：第 58 个脚本 `check_dashboard_facts.py`，只读面板 JSON + alerts.yml + operations.md +
    Java 源码——R1 标题「应装 N」== 去注释后 `@Scheduled` 方法数（14）、「N 分钟/小时增量」== target
    与展开记录规则后的全部查询窗口；R2 有数字阈值步骤的面板按序列名唯一关联告警：`> scalar(记录规则)`
    取 `vector(N)` 且 red，`> N` / `== N` 取 `N+1`（`>` red、`==` green）；R3 `legendFormat` 的
    `{{label}}` 必须在查询结果可用标签集里（`by` 只保留列出的、`without` 从注册 tag 减，否则注册 tag
    并集 + 抓取标签，tag 复用 `check_metric_labels.registered_tags()`）；R4 文档与告警里的面板名引用
    精确命中唯一标题；R5 文档「面板上色的 N」命中面板阈值集合；R6 panel id / title / refId 唯一、expr 与
    datasource.uid 非空、gridPos 不重叠；R7 自证下限（11 面板 / 14 方法 / 3 个阈值面板 / 7 个
    legend target / 4 处面板名引用 / 1 处阈值上色句），解析不到下限 exit 2
  - [x] 首跑零既有漂移；十四段反向验证全红（标题应装 14→15、窗口 10 分钟→5 分钟、窗口 1 小时→2 小时、
    阈值 20→30、阈值 1→2、颜色 green→red、legend status→state、聚合后 legend 加 instance、文档面板名
    写错、文档上色数 20→30、重复 panel id、格子重叠、新增 `@Scheduled` 方法、panels 置空 exit 2）+
    基线绿 + 复位后绿
- [x] M166 运维文档的指标字典必须覆盖全部注册指标、类型一致且不残留旧行
  - [x] 现状：ADR 0141 / 0154 / 0213 守的都是引用侧（写出来的指标名 / label 名 / 取值能否溯源），
    反过来「字典是不是注册点的完整镜像」没人看——漏列（照字典查认为「没这个指标」）、类型列写反
    （Counter/Gauge 互换，`rate()` 用在 Gauge 上得数看着像样的错）、改名后残留旧行（查它永远空集）
  - [x] 实测漂移：71 个注册指标里 62 个有指标行，缺 **9 个**——`past_due_*` 5 个（ADR 0039）、
    `yichen_payments_late_callbacks`（ADR 0083）、两个悬置告警的启用门 `recover_enabled` /
    `charge_unknown_enabled`（告警 expr 里就写着它、字典里查不到）、`yichen_scheduled_enabled`
    （ADR 0210 只在 prose 提过、没有带类型的一行）
  - [x] 修法：第 57 个脚本 `check_metrics_dictionary.py`，与 ADR 0201 配置参考表同形做观测侧对偶——
    R1 每个注册指标（builder 归一化）在指标表至少一行、R2 每行类型等于注册类型、R3 每行必须命中
    注册点（防残留旧行）、R4 Counter 行以 `_total` 结尾且 Gauge 不得以 `_total` 结尾；文档行只认
    「首列反引号 `yichen_...`、次列类型词」形态；缺行报错直接带代码 `description` 与注册位置；
    自证下限 + 注册侧解析不到下限 exit 2（ADR 0165）
  - [x] 已修指标字典补 9 行（修后 71 个注册指标全部有行、75 行类型逐一相等）；九段反向验证全红
    （删行、类型写反、残留旧名、Counter 缺 `_total`、Gauge 多 `_total`、代码新增不补文档、代码改类型、
    代码改名、注册侧解析退化 exit 2）+ 基线绿 + 复位后绿
- [x] M165 告警 / 面板 / 告警测试 / 指标字典里写死的 label 取值必须能溯源到代码取值域
  - [x] 现状：ADR 0154 守住了 label 名（`{state="DEAD"}` 立刻红），label 值没人看——PromQL 对不存在的取值
    同样只返回空集不报错：`alerts.yml` 的 `yichen_outbox_events{status="DEAD"} > 50` 在状态改名后永不响、
    面板 `yichen_payments_total{result="succeeded"}` 改名后永远空白；`alerts_test.yml` 是最大盲点（喂的是手写
    的同一套值，规则与测试一起写错时语义测试反而把错误钉死）；指标字典写出来的取值也没人核对
  - [x] 实测漂移 1 处：`PayMetrics` 的 `counter(registry, "closed")` 在 `docs/operations.md` 指标字典漏列
    （`created/succeeded/failed` 三行里没有 `closed`），本期补一行 `yichen_payments_total{result="closed"}`
  - [x] 修法：第 56 个脚本 `check_metric_label_values.py`，每个等值 matcher 按 (指标, label) 找代码取值域——
    `result` ← `PayMetrics` 的 `counter/refundCounter(registry, "…")` 实参、Outbox `status` ← `OUTBOX_STATUSES`、
    工单 `status` ← `ReconTicketStatus`、`zone`/`target` ← `LockScope`（成对写时校验是一组合法组合）、
    `provider` ← 各 `provider()` 返回字面量、`task` ← `jobMetrics.failed("…")`、`job` ← `prometheus.yml` 的
    `job_name`；扫 `alerts.yml` / 两个告警测试 / 面板 expr 与指标字典（`label="v1|v2"` 按 `|` 拆值）；四组
    穷举域（支付/退款 `result`、Outbox/工单 `status`）双向一致，其余只查文档值不越界；未登记取值域直接红；
    `exp_labels` 不重复查（promtool 强一致于 `input_series`）；三项自证下限 + 域解析为空即 exit 2（ADR 0165）
  - [x] 十三段反向验证全红（9 段取值越界/漏列、1 段未登记域、1 段域解析为空、2 段解析退化到退出码 2）
    + 基线绿 + 复位后绿（观测配置 18 个等值 matcher 含 2 组 zone+target、指标字典 14 个取值、4 组穷举域双向一致）
- [x] M164 README 的示例必须与 quickstart 同源并命中契约
  - [x] 现状：M163 把 `docs/quickstart.md` 的示例钉到契约与 yml 上，但明写了「README 暂不纳入」。README 才是
    GitHub 第一页，它上面四个事实没人核对：演示流程代码块是 quickstart「演示请求」的逐字复制第二份（**M163 只改了
    quickstart 的 3 处 `<id>`，README 那 3 处没动**——两份 15 行演示块只差这 3 行）、README 自己那条带 API Key 的
    `/api/payments/PO-xxx` 示例、带路径的 `localhost:8080` 8 处、24 个 `YICHEN_*` / `STRIPE_*` ENV 名
    （写错一个字母是静默的：Spring 对未知环境变量不报错不告警，读配置取默认值）
  - [x] 修法：第 55 个脚本 `check_readme_examples.py` 五段——R1 同源（两侧含「# 1. 创建支付」的 fenced bash 块逐行
    相同、各恰好 1 块）、R2 README 全文 curl 的 `/api` 路径命中契约（`{x}` 段允许同名占位符 `<x>` 或具体样例值
    `PO-xxx`）、R3 内联 body 键是 `properties` 子集且 `required` 不缺、R4 带路径的 `localhost:PORT` == `server.port`、
    R5 ENV 名必须在 yml 有 `${ENV:...}`；另加五项自证下限（ADR 0165）；契约解析与 curl 折行复用
    `check_quickstart_contract`（ADR 0211）
  - [x] 实测修前后：修前 4 处判红（R1 第 7 行起不同 + R2 占位符 `<id>` 3 处）→ 修后 8 条 curl / 5 条 `/api` 命中契约 /
    2 处 body / 8 处端口 = 8080 / 24 个 ENV 名全在 yml，基线绿
  - [x] 十二段反向验证全红（占位符改回 `<id>`、body 加键、body 删必填、路径写错、占位符改名、方法改 GET、端口改
    9090、加假 ENV、只动 quickstart 一行、删演示块标记、把 `localhost` 写坏、ENV 前缀全改名致解析退化为退出码 2）
    + 基线绿 + 复位后绿
- [x] M163 quickstart 的示例必须命中契约
  - [x] 现状：`docs/quickstart.md` 手写了四个事实的第二份——示例 `curl` 的「方法 + 路径」、内联 JSON body
    的字段、「常用配置」表 13 行的默认值、示例里的端口——而现有守卫一个都不看它（ADR 0181 守
    `docs/api.md`、0182 守 `scripts/e2e.sh`、0152 守控制台请求体、0201 守 `docs/operations.md`、
    0202 守 context-path）。契约把 `amountMinor` 改名，读者照抄示例拿到 400 却看不出缺哪个字段；
    yml 调了默认值，表里还是旧数。`mkdocs build --strict` 只查链接与语法，示例里的字段名对它完全合法
  - [x] 实测：`/api` 请求 4 个全部命中契约；body 2 处与契约逐字一致；配置表 13 行值与 yml 全一致；
    带路径的 `localhost:8080` 6 处等于 `server.port`。**唯一真实漂移是占位符写 `<id>`（3 处），
    契约是 `{orderNo}`**——与 ADR 0161 的口径不合，本期修掉
  - [x] 修法：第 54 个脚本 `check_quickstart_contract.py` 五段——R1 `curl` 的「方法 + 路径」命中契约
    （只认 `/api` 前缀，`{x}` 与 `<x>` 都算一格）、R2 占位符名等于契约路径变量名、R3 内联 body 键是
    `requestBody` schema 的 `properties` 子集且 `required` 一个不缺、R4 配置表 ENV 在 yml 有
    `${ENV:def}` 且默认值相等（承认 `空` 与 `同 X` 两种写法）、R5 带路径的 `localhost:PORT` 等于
    `server.port`；另加五项自证下限（ADR 0165）
  - [x] 十段反向验证全红（路径改错、方法改错、占位符改回 `<id>`、body 加键、body 删必填、配置默认值写错、
    配置表加假 ENV、端口改 9090、删空 `/api` 示例、解析器正则改坏）+ 基线绿 + 恢复后绿，
    并抓出两处判据错：下限检查写在 problems 之前会把业务缺口吞成退出码 2；「取不到 URL」是解析器坏、
    不该算文档写错，改计入 `unparsed` 落进下限
- [x] M162 定时任务的启用矩阵必须可见
  - [x] 现状：14 个 `@Scheduled` 方法（9 个类）里，**默认部署只有 4 个真的会跑**。8 个类上有
    `@ConditionalOnProperty` 且开关默认 false（订阅计费 6 个、悬置回查、日终对账）——bean 不存在，
    `yichen.scheduled.failures` 连序列都没有；另 2 个 bean 在但方法体第一句就 `return`
    （账本巡检、Outbox 投递）——失败恒 0。PromQL 对不存在的序列返回空集、不报错，于是
    「默认部署的账本巡检没跑」与「跑得很顺」在面板上一模一样，而默认不跑的正是钱与账
  - [x] 修法：统一 Gauge `yichen.scheduled.enabled{task="…"}`，1 会跑 / 0 装了早退 / 序列缺失＝未装配；
    14 处注册（2 处传真实开关、12 处传 `true`）。不新增 `installed` 指标——`count()` 是装配数、
    `sum()` 是启用数，够用了。也不把 `@ConditionalOnProperty` 改成方法体早退：那会改变 bean 的
    生命周期语义（从「不存在」变成「存在但空转」），本期只要看得见、不改行为
  - [x] 可见性：面板第 11 项「定时任务：装配 / 启用（应装 14）」两条 query；不带阈值配色——装配 6 /
    启用 4 是默认部署的正常值，配条 14 的红线只会让人从第一天起就忽略它。运维文档的 task 表加
    「默认」列三态（跑 / 不装配 / 早退）并写清五个开关键对应的 ENV
  - [x] 测试：`ScheduledJobRegistryIntegrationTest` 锁死默认矩阵（装配 6、跑 4、早退 2、8 个无序列、
    `count=6` / `sum=4`）；改开关、改默认值、换形态三种改动都会红
  - [x] 守卫：第 53 个脚本 `check_scheduled_registry.py` 七段——failed 与 enabled 双向相等、
    文档表首列 ↔ 代码 task 名双向、文档三态 == 代码推导（`@ConditionalOnProperty` + yml 默认值 /
    `isEnabled()` 首句早退）、非「跑」的必须写键且键在 yml 有定义、面板引用该指标的 target ≥ 2、
    Gauge 名必须是字面量、自证下限
  - [x] 九段反向验证全红，**且第一轮抓出三处脚本自身的判据错**：「解析下限」把 R1 的业务缺口吞成
    退出码 2；R4 的「默认值不为 true」不可达（R3 已经隐含）；R5 按整份文本计数时被自己 description
    里的 PromQL 骗过、改成只数 `targets[].expr` 后又被 `…_enabled_typo` 的子串命中骗过——最终加
    标识符边界并改成「target ≥ 2」才真的红
- [x] M161 校验脚本的登记簿必须完整
  - [x] 现状：到 M160 已有 51 个校验脚本，它们是这个仓库唯一的质量基础设施，但「谁设计的、在哪跑、
    序号是几、一共几个」没有单一登记簿。实测三处已漂：`check_page_items_contract.py` 的 docstring 写着
    「（ADR 0188）」而 0188 正文一次没写它的名字；ADR 0198 / 0199 写「进 CI 的 `test` job」，实际两个
    都在 `console` job——按文档去 `test` 的日志里找永远找不到，最自然的结论是「它没跑」；
    `docs/operations.md` 的总数停在 50，真实 51
  - [x] 修法：ADR 0188 补「脚本落点」段；0198 / 0199 的 `test` 改 `console` 并注明按实测修正；
    `operations.md` 改这 52 个脚本
  - [x] 守卫：第 52 个脚本 `check_script_registry.py` 七段——引入 ADR 点名（docstring **首个** `ADR NNNN`
    指向的那篇正文必须点名该脚本，取任意等于废掉守卫）、CI 恰好一次并解析所在 job、ADR 编号存在、
    文档同行 job 声明等于实测、现在时总数等于脚本总数、序号两两不同且 max 等于总数（退役走 `RETIRED`
    双向登记）、自证下限（ADR 0209）
  - [x] 八段反向验证全红（删首个 ADR 编号——守卫把点名依据挪到下一篇仍红、ADR 正文删脚本名、CI 删一行、
    CI 重复一行、job 声明改 docker、总数改 50、序号改 53、`MIN_SCRIPTS` 抬到 99）+ 基线绿 + 恢复后绿
    （52 个脚本 / `docs` 16 + `console` 36 / 点名 52/52 / 序号 25–52）
- [x] M158 里程碑表与 README Roadmap 必须双向一致，表格行必须按编号升序
  - [x] 现状：`AGENTS.md` 在这张表下写着「README 中的 Roadmap 与本表保持一致」，但这条规则没有任何
    守卫。实测两侧差一期——**M147 只写进了 AGENTS 表，README Roadmap 没有这一行**（对外读者按 README
    读项目会以为写入口留痕没做）；AGENTS 表尾连续三期插入位置前移，形成
    `M154 → M157 → M156 → M155` 的逆序；表行内 87 处 `ADR NNNN` 引用没有任何脚本核对是否指向存在的 ADR
  - [x] 修法：README 补 M147 行，AGENTS 表尾三行按编号升序重排
  - [x] 守卫：第 49 个脚本 `check_milestone_tables.py` 六段（双向覆盖、编号连续、行序升序、
    ADR 溯源、CHANGELOG 覆盖最近 30 期、自证计数）；八段反向验证全红（ADR 0206）
- [x] M147 控制台每个写入口都必须留痕（建商户、建用户已留痕，登录与登出补审计），审计落库失败必须可见

## API 契约

HTTP 契约以 [docs/openapi.yaml](docs/openapi.yaml) 为唯一事实来源，覆盖支付、退款、通知、对账、套餐、订阅与账单、
调试端点，可直接导入 Swagger Editor、Postman 或 Apifox 调试。`OpenApiContractTest` 会校验契约的
路径与 HTTP 方法同控制器映射一致，接口改动未同步文档时测试会失败。

- 金额一律为最小货币单位（分）的整数，字段名以 `Minor` 结尾
- 错误响应统一为 `{"message": "..."}`：参数错误 400、鉴权失败 401、资源不存在 404、并发冲突 409、请求体过大 413、限流 429、渠道错误 502
- 可选 API Key：配置 `YICHEN_API_KEY` 后业务接口要求 `X-API-Key`，并映射到默认商户；
  控制台签发的商户密钥同样使用 `X-API-Key`，只能访问 `/api/payments**` 且数据归属签发商户。
  两者都未配置时保持开放模式，仅适合本地开发

## Java SDK

`yichen-pay-sdk` 是基于 JDK `HttpClient` 的轻量客户端，只额外依赖 Jackson：

```java
YichenPayClient client = YichenPayClient.builder()
        .baseUrl("http://localhost:8080")
        .apiKey("your-secret") // 服务端配置 YICHEN_API_KEY 时设置
        .build();

String paymentId = client.createPayment(
        new CreatePaymentRequest("M-1001", 9900, "CNY", "Pro 订阅", "idem-1001"));
PaymentDetail detail = client.getPayment(paymentId);
String refundId = client.refund(paymentId,
        new RefundRequest(9900, "CNY", "refund-1", "取消"));
```

- 网络异常与 5xx 默认重试 2 次；4xx 直接抛 `YichenPayException`（含 HTTP 状态码与服务端 message）
- `WebhookSignatureVerifier` 校验出站 Webhook 的 `X-Yichen-Signature`（HMAC + 时间窗口）
- 安装到本地仓库：`./mvnw -pl yichen-pay-sdk install`；尚未发布到中央仓库

## 文档站

文档站基于 MkDocs Material，入口为 [docs/index.md](docs/index.md)：

```bash
python3 -m venv .venv-docs
.venv-docs/bin/pip install -r requirements-docs.txt
.venv-docs/bin/mkdocs serve        # 本地预览 http://127.0.0.1:8000
.venv-docs/bin/mkdocs build --strict
```

推送 `main` 后由 [.github/workflows/docs.yml](.github/workflows/docs.yml) 构建并发布到 GitHub Pages。

## 开发

需要 JDK 21 + Maven 3.9+。仓库自带 Maven Wrapper（`./mvnw` 固定 3.10.3），本机无需另装 Maven。

```bash
./mvnw test          # 运行单元测试与集成测试
./mvnw package       # 编译打包
```

控制台（`yichen-pay-console`）由 Maven 在 `generate-resources` 阶段自动构建，Node 由
`frontend-maven-plugin` 下载到模块 `target/`，构建机无需预装 Node；只跑后端时可加
`-Dskip.console=true` 跳过。单独开发前端：

```bash
cd yichen-pay-console
npm ci
npm run dev       # http://localhost:5173，/api 代理到 8080
```

打包后的控制台由应用直接托管，启动后访问 `http://localhost:8080`，首次登录需设置
`YICHEN_ADMIN_PASSWORD`（未设置时跳过管理员初始化）。

### 本地运行

```bash
docker compose up -d
export YICHEN_DEV_ENDPOINTS_ENABLED=true   # 演示接口 /api/dev/... 默认关闭
./mvnw -DskipTests install
./mvnw -pl yichen-pay-app spring-boot:run
```

### 一键部署（Docker Compose）

```bash
docker compose up --build -d
curl -s localhost:8080/actuator/health   # 等到 status 为 UP
```

镜像分两阶段构建（Maven 打包 → JRE 21 运行），容器以非 root 用户启动；
`app` 服务会等 PostgreSQL 健康检查通过后再启动。需要替换渠道密钥时直接在 shell 覆盖环境变量：

```bash
YICHEN_GATEWAY=stripe STRIPE_SECRET_KEY=sk_test_xxx docker compose up --build -d
```

停止服务用 `docker compose down`，加 `-v` 会同时删除数据库数据卷。

> 这套 Compose 面向本地演示：默认使用 `fake` 渠道并开启 `/api/dev` 模拟回调端点，
> 8080 直接对外暴露。生产部署请设置 `YICHEN_DEV_ENDPOINTS_ENABLED=false`、配置高强度
> `YICHEN_API_KEY` 与独立的 `YICHEN_ACTUATOR_API_KEY`、开启 `YICHEN_RATE_LIMIT_ENABLED=true`、
> 经 TLS 暴露时设置 `YICHEN_SESSION_COOKIE_SECURE=true`、按合规要求调整
> `YICHEN_AUDIT_RETENTION_DAYS`（默认 180 天，`<=0` 永久保留）、
> 改用真实渠道，并置于带全局限流与 TLS 的 API 网关 / 反向代理之后。
> 详细结论见 [安全审计](docs/security-audit.md)。

演示流程（fake 渠道，不涉及真实资金）：

`<orderNo>` 是第 1 步响应里的支付单号（`orderNo` 字段），照抄时替换掉尖括号本身。

```bash
# 1. 创建支付
curl -s -X POST localhost:8080/api/payments \
  -H 'Content-Type: application/json' \
  -d '{"merchantOrderNo":"M-1001","amountMinor":9900,"currency":"CNY","subject":"Pro 订阅","idempotencyKey":"idem-1001"}'

# 2. 查询支付单
curl -s localhost:8080/api/payments/<orderNo>

# 3. 模拟渠道回调成功
curl -s -X POST localhost:8080/api/dev/payments/<orderNo>/pay

# 4. 全额退款
curl -s -X POST localhost:8080/api/payments/<orderNo>/refunds \
  -H 'Content-Type: application/json' \
  -d '{"amountMinor":9900,"currency":"CNY","idempotencyKey":"refund-1","reason":"取消"}'
```

### 切换到 Stripe 渠道

```bash
export YICHEN_GATEWAY=stripe
export STRIPE_SECRET_KEY=sk_test_xxx
export STRIPE_WEBHOOK_SECRET=whsec_xxx
./mvnw -pl yichen-pay-app spring-boot:run
```

Webhook 地址填 `https://你的域名/api/notifications/stripe`。
适配器会用 `Stripe-Signature` 验签，超过 5 分钟的通知会被拒绝。

### 多渠道路由与降级

```bash
# 同时启用 fake 与 stripe，默认走 fake
export YICHEN_GATEWAYS=fake,stripe
export YICHEN_GATEWAY=fake
```

- `YICHEN_GATEWAYS`：启用的渠道集合，逗号分隔。
- `YICHEN_GATEWAY`：默认路由渠道，必须包含在启用集合中。
- 创建支付时按「默认渠道优先」的顺序尝试；渠道返回可重试错误时自动降级到下一个渠道。
- 退款与回调按支付单记录的 `provider` 精确回到原渠道，不会重新路由。

### 出站 Webhook

多商户场景在控制台「商户管理 → Webhook」为每个商户配置独立投递地址与签名密钥；
未配置、停用或字段不完整的商户回退全局配置，适合单商户部署：

```bash
export YICHEN_WEBHOOK_ENABLED=true
export YICHEN_WEBHOOK_ENDPOINT=https://your-app.example.com/yichen/webhook
export YICHEN_WEBHOOK_SECRET=whsec_your_signing_secret
```

支付/退款事件先写入 `outbox_event`（含 `merchant_id`），再由后台投递器按事件归属商户选择
端点与密钥异步发送。请求体包含 `merchantId` 字段，接收方可据此校验事件归属。请求头：

| Header | 含义 |
|---|---|
| `X-Yichen-Event-Id` | 事件号，接收方用于幂等 |
| `X-Yichen-Event-Type` | 事件类型，如 `payment.succeeded` |
| `X-Yichen-Timestamp` | Unix 秒级时间戳 |
| `X-Yichen-Signature` | `v1=<hex(HMAC-SHA256(secret, timestamp + "." + body))>` |

接收方应校验签名与时间戳窗口，并对非 2xx 响应返回失败以触发指数退避重试。
控制台「Webhook 投递」页可按登录商户查看投递状态与失败原因；超过最大投递次数的 `DEAD`
事件可在该页重试，重置为待投递并清零尝试次数，投递器下一轮按当前配置重新发送。
页面顶部同时展示各状态计数与最老待投递时间，便于判断是否积压。

### API Key 鉴权（M6）

```bash
export YICHEN_API_KEY=replace-with-a-long-random-secret
curl -s localhost:8080/api/payments/PO-xxx -H "X-API-Key: $YICHEN_API_KEY"
```

- 配置非空时保护 `/api/payments`、`/api/reconciliation`、`/api/dev`；缺失或错误密钥返回 401
- 渠道通知 `/api/notifications/{provider}` 保持公开，由适配器验签；`/actuator/health` 保持公开
- 密钥比较使用常量时间算法；未配置时关闭鉴权以保持本地开发兼容，生产必须显式配置
- 这是单一共享密钥，不包含用户、商户或 RBAC；设计取舍见 [ADR 0004](docs/adr/0004-m6-api-key-authentication.md)

### 限流与请求体限制（M6）

```bash
export YICHEN_RATE_LIMIT_ENABLED=true
export YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE=120  # 单实例、每来源 IP 的额度
export YICHEN_RATE_LIMIT_MAX_CLIENTS=10000       # 客户端表上限，空闲桶自动清理
export YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE=0  # 每商户配额，<=0 关闭
export YICHEN_MAX_REQUEST_BODY_BYTES=1048576      # 默认 1 MiB，<=0 关闭
```

- 限流默认关闭，仅作用于支付、退款、对账与调试接口；超限返回 `429`、`Retry-After` 与固定错误体
- 商户配额独立开关，只约束控制台签发的商户密钥；平台全局密钥与控制台接口不受影响
- 商户可在商户表配置独立配额（控制台「商户管理 → 配额」），为空或 0 时回退全局值；
  变更即时生效并写入审计 `MERCHANT_QUOTA_UPDATE`
- 使用单实例内存令牌桶，多实例总额度会随副本数放大；生产全局限流仍应在网关实施
- 所有接口的请求体默认限制 1 MiB，同时覆盖 `Content-Length` 与 chunked 请求，超限返回 `413`
- 限流指标：`yichen_rate_limit_rejected_total`、`yichen_merchant_rate_limit_rejected_total`；
  取舍见 [ADR 0005](docs/adr/0005-m6-rate-limit-and-body-limit.md)、
  [ADR 0018](docs/adr/0018-merchant-rate-limit-quota.md) 与
  [ADR 0021](docs/adr/0021-per-merchant-quota.md)

### 可观测性

```bash
export YICHEN_ACTUATOR_API_KEY=replace-with-a-separate-ops-secret
curl -s localhost:8080/actuator/health      # 健康检查保持公开
curl -s localhost:8080/actuator/prometheus \
  -H "X-Actuator-Key: $YICHEN_ACTUATOR_API_KEY"
```

- `YICHEN_ACTUATOR_API_KEY` 非空时保护除健康检查外的 Actuator 端点；缺失或错误密钥返回 401
- 运维密钥与业务 API Key 独立；未配置时保持本地开发兼容，生产必须配置并建议仅内网暴露
- CI 在构建 Docker 镜像后使用 Trivy 扫描实际运行镜像，有修复版本的 HIGH / CRITICAL 漏洞会阻断构建
- 详细取舍见 [ADR 0006](docs/adr/0006-m6-actuator-security-and-trivy.md)

- 支付：`yichen_payments_total{result="created|succeeded|failed"}`
- 退款：`yichen_refunds_total{result="succeeded|failed"}`
- 渠道异常：`yichen_channel_errors_total{provider,retryable}`
- Outbox 积压：`yichen_outbox_events{status}`、`yichen_outbox_oldest_pending_seconds`
- Webhook 积压告警：`yichen_webhook_backlog_alerting`（1/0）、`yichen_webhook_backlog_alerts_total`

积压告警阈值通过 `YICHEN_WEBHOOK_ALERT_PENDING_SECONDS`（默认 900 秒）与
`YICHEN_WEBHOOK_ALERT_DEAD_THRESHOLD`（默认 50）配置，`<=0` 关闭对应条件；
取舍见 [ADR 0022](docs/adr/0022-webhook-backlog-alert.md)。

以 `--spring.profiles.active=json-logs` 启动时输出 JSON 结构化日志。

### 压测

```bash
docker run --rm -i \
  -e BASE_URL=http://host.docker.internal:8080 \
  -e VUS=20 -e DURATION=30s \
  grafana/k6 run - < scripts/load-test.js
```

脚本跑完整链路：创建支付 → 模拟渠道回调 → 查询 → 全额退款，
阈值要求失败率低于 1%、p95 低于 800 ms。Docker Desktop 用 `host.docker.internal`
指回宿主机；Linux 可加 `--network host` 并把 `BASE_URL` 改为 `http://localhost:8080`。
服务端开启 API Key 时追加 `-e YICHEN_API_KEY=你的密钥`；开启低额度限流时压测会按预期出现 429。

本机基线（macOS + Docker Desktop，fake 渠道，服务与 PostgreSQL 同机容器，20 VU × 30s）：

| 指标 | 值 |
|---|---|
| HTTP 吞吐 | 约 2,000 req/s |
| 完整支付链路 | 约 520 单/s |
| p95 延迟 | 18 ms |
| 失败率 | 0% |

结果只用于本机回归对比，不代表生产容量。注意 `YICHEN_WEBHOOK_ENABLED=false` 时事件会一直停留在
`outbox_event` 的 `PENDING`；压测后可用 `docker compose down -v` 重置数据，或开启 Webhook 让投递器消费。

### 端到端验收

服务启动后（`docker compose up -d --build`，默认 fake 渠道并开启 `/api/dev` 调试端点）执行：

```bash
./scripts/e2e.sh                                   # 默认 http://localhost:8080
BASE_URL=http://localhost:18080 ./scripts/e2e.sh   # 指定地址
```

脚本依赖 `curl` 与 `jq`，共 29 项检查：健康检查、创建支付与幂等、模拟回调、支付查询、
部分退款与 `PARTIALLY_REFUNDED`、超额退款被拒、退款幂等、全额退款、渠道流水导入、
对账触发与重跑、渠道独有差异识别、差错工单生成与关闭。每次运行生成独立商户单号，
可重复执行；库中已有生效商户密钥时需传 `YICHEN_API_KEY=你的密钥`。

### 退款卡单补偿

退款先落库为 `PROCESSING`，再在事务外调用渠道，最后写结果、账本与 Outbox。
进程在两步之间崩溃时，后台任务会扫描超时的 `PROCESSING` 退款单并以同一退款单号重放：

```bash
export YICHEN_REFUND_PROCESSING_TIMEOUT_SECONDS=60   # 超过该秒数视为卡单
export YICHEN_REFUND_RECOVERY_INTERVAL_MS=60000      # 补偿扫描间隔
```

渠道必须按退款单号幂等：Stripe 适配器发送 `Idempotency-Key`，假渠道按退款单号缓存结果，
因此重复补偿不会重复退款。

## 发布（维护者）

1. 将 [CHANGELOG.md](CHANGELOG.md) 的 `Unreleased` 内容整理到目标版本，并合入 `main`
2. 创建并推送语义化版本标签：

```bash
git tag v0.1.0
git push origin v0.1.0
```

[release.yml](.github/workflows/release.yml) 会校验标签、临时设置 Maven 版本、执行全量测试，
扫描镜像后发布：

- GHCR：`ghcr.io/limengcanyu/yichen-pay:<版本>`（不自动更新 `latest`）
- GitHub Release：自动变更说明、`yichen-pay-sdk-<版本>.jar` 与 `SHA256SUMS`
- 预发布标签（如 `v0.2.0-rc.1`）会标记为 prerelease

主分支 Maven 版本保持 `SNAPSHOT`；SDK 尚未发布 Maven Central。发布渠道取舍见
[ADR 0007](docs/adr/0007-m6-tag-release-channels.md)。远端 GHCR 权限与 Release 创建需在首次推送标签时验证。

## 设计约定

1. 金额一律以最小货币单位（分）的整数表示，禁止浮点
2. 状态只能按状态机白名单迁移，非法迁移直接抛异常
3. 所有写操作必须带幂等键，数据库唯一索引兜底
4. 所有金额变动必须落复式记账凭证

详见 [领域模型](docs/domain-model.md) 与 [状态机](docs/state-machine.md)；编码风格、测试与评审清单见
[代码规范](docs/code-style.md)。

## 参与贡献

- 贡献指南：[CONTRIBUTING.md](CONTRIBUTING.md)（开发环境、提交规范、测试要求）
- 代码规范：[docs/code-style.md](docs/code-style.md)（Java / 前端风格、自动化检查、评审清单）
- 行为准则：[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- 安全问题：[SECURITY.md](SECURITY.md)（请通过 GitHub 私密报告，勿公开 Issue）
- CI 覆盖全量测试、Docker 镜像构建、Trivy 镜像扫描与文档站构建，见 `.github/workflows/ci.yml`

## License

Apache-2.0
