# AGENTS.md

本文件是本项目的 AI 协作入口。任何 AI 编码工具在修改代码前，应先完整阅读本文件。

## 项目是什么

易宸（Yichen Pay，仓库 `yichen-pay`）是一个开源支付编排与账务内核，面向自建 SaaS 收款能力的中小团队。

- **支付编排**：多渠道统一接入、路由、重试与降级
- **账务内核**：复式记账，每笔资金变动借贷必须平衡
- **对账**：业务单、渠道单、资金流水三方核对

一句话：本项目解决的是「钱不能算错」，不是「把支付接口调通」。

## 功能范围

**要做**

- 支付单：创建、查询、关单
- 退款：部分退款、全额退款、退款重试
- 渠道适配：统一端口 + 可插拔适配器（Stripe 优先）
- 账务：复式记账凭证、账户余额
- 一致性：幂等键、状态机、审计日志、Outbox
- 对账：日终对账与差错处理

**不做（至少 M5 前不做）**

- 订阅计费引擎的扣款实现（M1 仅建模）
- 收银台 UI（只提供最小 Demo 页面）
- 分账结算给第三方商户（涉及二清）
- 多租户、权限体系、后台管理（规划为企业版）
- 风控决策引擎（只保留扩展点）

## 项目规划

| 阶段 | 内容 | 状态 |
|---|---|---|
| M0 | Maven 骨架、领域模型、状态机、文档 | ✅ 已完成 |
| M1 | 单渠道端到端：Spring Boot + PostgreSQL + Stripe 测试模式 | ✅ 已完成 |
| M2 | 复式账本、日终对账、差错处理 | ✅ 已完成 |
| M3 | 多渠道路由、重试降级、出站 Webhook | ✅ 已完成 |
| M4 | 可观测性、压测、安全审计、一键部署 | ✅ 已完成（遗留安全项见 `docs/security-audit.md`） |
| M5 | 文档站、SDK、社区治理 | ✅ 已完成 |
| M6 | 生产加固与发布 | ✅ 已完成 |
| M7 | 对账真实化 | ✅ 已完成 |
| M8 | 商户控制台与多租户隔离 | ✅ 已完成 |
| M9 | 多商户 API Key | ✅ 已完成 |
| M10 | 对账数据商户化 | ✅ 已完成 |
| M11 | Webhook 商户化 | ✅ 已完成 |
| M12 | 对账运营闭环 | ✅ 已完成 |
| M13 | 对账运营补完 | ✅ 已完成 |
| M14 | 操作审计日志 | ✅ 已完成 |
| M15 | 商户与密钥治理 | ✅ 已完成 |
| M16 | 商户自助密钥治理 | ✅ 已完成 |
| M17 | 商户维度限流配额 | ✅ 已完成 |
| M18 | Webhook 死信重试 | ✅ 已完成 |
| M19 | Webhook 投递积压概览 | ✅ 已完成 |
| M20 | 商户配额按商户配置 | ✅ 已完成 |
| M21 | Webhook 积压告警 | ✅ 已完成 |
| M22 | 控制台随包构建与 SPA 深链 | ✅ 已完成 |
| M23 | 支付创建预占与回调并发 | ✅ 已完成 |
| M24 | 控制台登录失败限制 | ✅ 已完成 |
| M25 | 审计日志保留 | ✅ 已完成 |
| M26 | 控制台控制器拆分 | ✅ 已完成 |
| M27 | 控制台会话加固 | ✅ 已完成 |
| M28 | 镜像安全基线与 CI 修复 | ✅ 已完成 |
| M29 | 可观测性闭环：指标补齐、抓取与告警 | ✅ 已完成 |
| M30 | 订阅计费：落库与生命周期 API、计费任务、账单收款 | ✅ 已完成 |
| M31 | 订阅自动扣款：支付方式、token 扣款、重试阶梯、控制台重扣 | ✅ 已完成 |
| M32 | 扣款结果收口：结果未知单自动重放、只读回查、悬置暴露 | ✅ 已完成 |
| M33 | 订阅商户化：归属、继承与商户级隔离 | ✅ 已完成 |
| M34 | 订阅逾期收口：宽限期取消、账单不作废 | ✅ 已完成 |
| M35 | 控制台订阅与账单只读列表 | ✅ 已完成 |
| M36 | 控制台订阅写操作 | ✅ 已完成 |
| M37 | 套餐主数据 | ✅ 已完成 |
| M38 | 控制台详情与运营下钻 | ✅ 已完成 |
| M39 | 套餐价目版本化 | ✅ 已完成 |
| M40 | 存量订阅迁移到新价目 | ✅ 已完成 |
| M41 | 订阅支付方式换卡与账期精细化 | ✅ 已完成 |
| M42 | 订阅变更收口 | ✅ 已完成（M42-1、M42-2、M42-3） |
| M43 | 订阅变更撤销 | ✅ 已完成（M43-1） |
| M44 | 订阅变更资金闭环 | ✅ 已完成（M44-1） |
| M45 | 账单查询与运营视角 | ✅ 已完成（M45-1、M45-2） |
| M46 | 订阅暂停与恢复 | ✅ 已完成（M46-1、M46-2） |
| M47 | 暂停运营可见性 | ✅ 已完成（M47-1、M47-2） |
| M48 | 停滞原因动作闭环 | ✅ 已完成（M48-1、M48-2） |
| M49 | 账本一致性 | ✅ 已完成（M49-1、M49-2） |
| M50 | 退款可观测性 | ✅ 已完成（M50-1、M50-2、M50-3） |
| M51 | 支付与退款按日趋势 | ✅ 已完成（M51-1、M51-2） |
| M52 | 对账差异趋势 | ✅ 已完成（M52-1、M52-2） |
| M53 | 差异工单 | ✅ 已完成（M53-1、M53-2） |
| M54 | 对账差错处置闭环 | ✅ 已完成（M54-1） |
| M55 | 差异工单详情与追溯 | ✅ 已完成（M55-1、M55-2） |
| M56 | 控制台运营总览 | ✅ 已完成（M56-1、M56-2） |
| M57 | 对账重跑对比 | ✅ 已完成（M57-1、M57-2、M57-3、M57-4） |
| M58 | 支付单关单 | ✅ 已完成（M58-1、M58-2） |
| M59 | 依赖与漏洞巡检常态化、集成测试共享容器、依赖升级验收 | ✅ 已完成（M59-1 … M59-5） |
| M60 | 前端依赖主版本升级（分层推进） | ✅ 已完成（M60-1、M60-2、M60-3） |
| M61 | 账本巡检：定时化、告警、孤儿凭证、全账试算平衡、商户净额 | ✅ 已完成（M61-1 … M61-4） |
| M62 | 结算单：批次建模、生成、确认、出账、冲红、作废、结算链巡检 | ✅ 已完成（M62-1 … M62-4） |
| M63 | 结算交付物：对账快照、CSV 导出、出账前对账差异闸门、差异事后复核 | ✅ 已完成（M63-1 … M63-3） |
| M64 | 结算月报与月度对账单 | ✅ 已完成（M64-1、M64-2） |
| M65 | 月度对账单批量出单与打包下载 | ✅ 已完成（M65-1、M65-2） |
| M66 | 月度对账单出单覆盖概览与动作闭环 | ✅ 已完成（M66-1、M66-2） |
| M67 | 月度对账单与当期口径的漂移自检 | ✅ 已完成（M67-1、M67-2） |
| M68 | 整月漂移体检 | ✅ 已完成（M68-1、M68-2） |
| M69 | 工程债：镜像构建韧性与依赖 PR 收尾 | ✅ 已完成（M69-0、M69-1） |
| M70 | 体检到补发的动作闭环与版本标识 | ✅ 已完成（M70-1、M70-2） |
| M71 | 支付悬置收口 | ✅ 已完成（M71-1、M71-2） |
| M72 | 悬置量告警闭环 | ✅ 已完成（M72） |
| M73 | 悬置并进运营总览 | ✅ 已完成（M73） |
| M74 | 扣款未知单的手动回查 | ✅ 已完成（M74） |
| M75 | 退款卡单的手动重放 | ✅ 已完成（M75） |
| M76 | 人工介入的效果回看 | ✅ 已完成（M76） |
| M77 | 悬置单的人工结案标记 | ✅ 已完成（M77） |
| M78 | 人工结案台账 | ✅ 已完成（M78） |
| M79 | 终局结案退出自动重放 | ✅ 已完成（M79） |
| M80 | 线下已了结的账本留痕核对 | ✅ 已完成（M80） |
| M81 | 线下已结的补账凭证 | ✅ 已完成（M81） |
| M82 | 补账凭证的红冲 | ✅ 已完成（M82） |
| M83 | 账本视图承认人工凭证 | ✅ 已完成（M83-1 ADR 0125、M83-2 ADR 0126、M83-3 ADR 0127、M83-4 ADR 0128、M83-5 ADR 0129） |
| M84 | 账本差异可处置 | ✅ 已完成（M84-1 ADR 0130、M84-2 ADR 0131、M84-3 ADR 0132） |
| M85 | 红冲与回调并发串行化 | ✅ 已完成（M85 ADR 0133） |
| M86 | 人工入口锁等待上限 | ✅ 已完成（M86 ADR 0134） |
| M87 | 退款重放等锁上限 | ✅ 已完成（M87 ADR 0135） |
| M88 | 锁等待超时计数与告警 | ✅ 已完成（M88 ADR 0136） |
| M89 | 锁超时上总览面板、测试容器归属标签 | ✅ 已完成（M89 ADR 0137） |
| M90 | 锁超时口径收敛到记录规则、规则可被测试 | ✅ 已完成（M90 ADR 0138） |
| M91 | 阈值也是记录规则、告警规则测试全覆盖 | ✅ 已完成（M91 ADR 0139） |
| M92 | 告警规则、语义测试与运维文档的一致性自检 | ✅ 已完成（M92 ADR 0140） |
| M93 | 告警与面板引用的指标名可溯源到注册点 | ✅ 已完成（M93 ADR 0141） |
| M94 | 控制台前端调用的接口路径必须命中契约 | ✅ 已完成（M94 ADR 0142） |
| M95 | application.yml 里的每个配置项都必须有代码读它 | ✅ 已完成（M95 ADR 0143） |
| M96 | 无默认值的占位符必须在 application.yml 里有定义 | ✅ 已完成（M96 ADR 0144） |
| M97 | docker-compose.yml 给 app 设的环境变量必须被配置读到 | ✅ 已完成（M97 ADR 0145） |
| M98 | compose 与 application.yml 的默认值必须一致 | ✅ 已完成（M98 ADR 0146） |
| M99 | 控制台前端调用的「方法 + 路径」必须一起命中契约 | ✅ 已完成（M99 ADR 0147） |
| M100 | 观测栈内部的六处引用必须互相咬得上 | ✅ 已完成（M100 ADR 0148） |
| M101 | 发布坐标必须一致（仓库 / workflow / Dockerfile / 文档） | ✅ 已完成（M101 ADR 0149） |
| M102 | ADR 索引与 ADR 文件双向一致 | ✅ 已完成（M102 ADR 0150） |
| M103 | 控制台前端类型与响应契约字段双向一致 | ✅ 已完成（M103 ADR 0151） |
| M104 | 控制台写操作请求体三方一致 | ✅ 已完成（M104 ADR 0152） |
| M105 | 配置类字段与 application.yml 的键成对 | ✅ 已完成（M105 ADR 0153） |
| M106 | 告警与面板用的 label 名可溯源到注册点 | ✅ 已完成（M106 ADR 0154） |
| M107 | 后端状态取值与前端状态标签双向一致 | ✅ 已完成（M107 ADR 0155） |
| M108 | 契约里的状态枚举与后端状态域一致 | ✅ 已完成（M108 ADR 0156） |
| M109 | 契约必填与前端类型可选性一致 | ✅ 已完成（M109 ADR 0157） |
| M110 | 控制台菜单、路由门禁与后端角色三方一致 | ✅ 已完成（M110 ADR 0158） |
| M111 | GET query 参数在契约、后端、前端三方一致 | ✅ 已完成（M111 ADR 0159） |
| M112 | 路径变量在契约与后端同名同序 | ✅ 已完成（M112 ADR 0160） |
| M113 | 路径变量按业务对象命名、`@PathVariable` 显式绑定 | ✅ 已完成（M113 ADR 0161） |
| M114 | 审计动作名在后端、前端、契约三方一致 | ✅ 已完成（M114 ADR 0162） |
| M115 | 定时任务的键在 yml 有定义、默认值一致、文档覆盖 | ✅ 已完成（M115 ADR 0163） |
| M116 | 状态机文档的迁移表与后端白名单双向一致 | ✅ 已完成（M116 ADR 0164） |
| M117 | 校验脚本的空真：一侧扫到 0 条不得报 OK | ✅ 已完成（M117 ADR 0165） |
| M118 | 错误码表与后端异常映射双向一致 | ✅ 已完成（M118 ADR 0166） |
| M119 | 前端字面量联合与契约字段 enum 双向一致 | ✅ 已完成（M119 ADR 0167） |
| M120 | 契约枚举必须溯源到取值域（`x-enum-source`） | ✅ 已完成（M120 ADR 0168） |
| M121 | 差异类型收敛成枚举、契约子集必须写明理由 | ✅ 已完成（M121 ADR 0169） |
| M122 | 差异工单状态建成枚举并纳入状态机文档 | ✅ 已完成（M122 ADR 0170） |
| M123 | 审计动作收敛成枚举、动作与资源的配对可校验 | ✅ 已完成（M123 ADR 0171） |
| M124 | 审计落库失败的可见化与列宽守卫 | ✅ 已完成（M124 ADR 0172） |
| M125 | 审计动作的引用侧纳入守卫（契约查询参数、SQL 字面量） | ✅ 已完成（M125 ADR 0173） |
| M126 | 状态列的值域以建表 CHECK 为单一来源（DDL 上锁、SQL 字面量校验） | ✅ 已完成（M126 ADR 0174） |
| M127 | 枚举列的值域从 `status` 扩到全部带 CHECK 的列 | ✅ 已完成（M127 ADR 0175） |
| M128 | 字面量状态域的取值必须显式声明、扫描降级为存在性反证 | ✅ 已完成（M128 ADR 0176） |
| M129 | 契约枚举溯源到状态域、白名单不得是伪装的自定义 | ✅ 已完成（M129 ADR 0177） |
| M130 | 白名单必须给出取值域来源、域绑定的列必须被列守卫看见 | ✅ 已完成（M130 ADR 0178） |
| M131 | 列守卫的枚举名必须能对上状态域，对不上的要显式豁免 | ✅ 已完成（M131 ADR 0179） |
| M132 | CHECK_COLUMNS 必须与迁移双向对齐，解析器不得依赖词表 | ✅ 已完成（M132 ADR 0180） |
| M133 | docs/api.md 的端点表格必须与契约双向一致 | ✅ 已完成（M133 ADR 0181） |
| M134 | e2e 脚本调用的端点必须命中契约 | ✅ 已完成（M134 ADR 0182） |
| M135 | SDK 与后端之间的协议常量必须两侧一致 | ✅ 已完成（M135 ADR 0183） |
| M136 | SDK 数据模型与契约 schema 必须双向一致 | ✅ 已完成（M136 ADR 0184） |
| M137 | 退款形状三方一致：显式别名配对与后端视图登记表 | ✅ 已完成（M137 ADR 0185） |
| M138 | 未配对结构的显式裁决：一对多别名与豁免清单 | ✅ 已完成（M138 ADR 0186） |
| M139 | 契约属性两种写法与解析器自证不漏 | ✅ 已完成（M139 ADR 0187） |
| M140 | 分页容器的元素类型三方一致 | ✅ 已完成（M140 ADR 0188） |
| M141 | 查询参数的契约区间必须显式拒绝 | ✅ 已完成（M141 ADR 0189） |
| M142 | 契约的鉴权声明必须逐操作显式 | ✅ 已完成（M142 ADR 0190） |
| M143 | 错误响应的 message 必须由所有出口真实返回 | ✅ 已完成（M143 ADR 0191） |
| M144 | 请求体文本的列宽上限必须显式拒绝 | ✅ 已完成（M144 ADR 0192） |
| M145 | 「商户不存在」只有一个出口，且是 404 | ✅ 已完成（M145 ADR 0193） |
| M146 | CI 必须真的把构建产物起起来跑一遍（镜像冒烟 + e2e） | ✅ 已完成（M146 ADR 0194） |
| M147 | 控制台每个写入口都必须留痕（建商户/建用户/登录/登出补审计） | ✅ 已完成（M147 ADR 0195） |
| M148 | 控制台读接口必须按租户切片，切片与角色门禁必须成对 | ✅ 已完成（M148 ADR 0196） |
| M149 | 开放 API 商户范围统一经 ApiMerchantScope，平台密钥不得被误限 | ✅ 已完成（M149 ADR 0197） |
| M150 | 开放 API 路径清单单一来源（四处消费者不得各列一遍，商户配额曾漏 `/api/plans`） | ✅ 已完成（M150 ADR 0198） |
| M151 | Actuator 对外路径必须由 `management.endpoints.web.base-path` 单一来源派生（改 base-path 会让运维密钥保护、SPA 回退、healthcheck、抓取同时静默失效） | ✅ 已完成（M151 ADR 0199） |
| M152 | 定时任务触发时区单一来源、容器基础时区不得靠镜像默认（3 个重任务按 UTC 触发 = 北京 09:30 / 12:40 / 11:30） | ✅ 已完成（M152 ADR 0200） |
| M153 | 配置键必须在 yml 有定义、默认值两侧一致（16 个键只活在注解默认值里，6 个已被文档当可配置项写出） | ✅ 已完成（M153 ADR 0201） |
| M154 | 请求路径口径单一来源（context-path 剥离；挂到 `/pay` 下四道守卫曾同时静默放行，`/pay/api/payments` 401→404、`/pay/actuator/prometheus` 401→200） | ✅ 已完成（M154 ADR 0202） |
| M155 | 契约声明的拒绝响应必须覆盖真实出口（10 个开放 API 声明 429 却无 401、27 个带 body 操作无 413、登录端点无 429） | ✅ 已完成（M155 ADR 0203） |
| M156 | 控制台写入口必须自己有一条门禁、兜底只承载读（10 个写端点只靠 catch-all 的 `authenticated()` 活着，12 个被宽/精确规则双重覆盖） | ✅ 已完成（M156 ADR 0204） |
| M157 | 控制台写入口必须按登录商户收口、归属判定只有一处（`requireKeyOwner` 是 `tenantScope` 的重复实现，未绑商户两处给出 403 / 404 两种答案） | ✅ 已完成（M157 ADR 0205） |
| M158 | 里程碑表与 README Roadmap 必须双向一致、表格行必须按编号升序（M147 只写进 AGENTS 表、README 漏行；表尾 M154→M157→M156→M155 逆序；87 处 ADR 引用无人溯源） | ✅ 已完成（M158 ADR 0206） |
| M159 | 控制台按钮的可见状态集合必须等于状态机迁移的源集合（「这个状态能不能点」是状态域的第五处呈现，与后端白名单两次手写、无人比对；多给一个状态点了 400，少给一个状态按钮永不出现且毫无报错） | ✅ 已完成（M159 ADR 0207） |
| M160 | 定时任务的每轮失败必须被计数（14 个 `@Scheduled` 入口全部只 log.warn；日志走 stdout 会被轮转、up 与健康检查仍是绿的，账本巡检/日终对账连续失败两周面板上与「一切正常」一样） | ✅ 已完成（M160 ADR 0208） |
| M161 | 校验脚本的登记簿必须完整（51 个脚本的「谁设计的、在哪跑、序号是几、一共几个」无单一登记簿：18 引入 ADR 不点名、0198/0199 说的 test job 实际在 console、operations.md 总数停在 50；序号是隐式主键却无人核对） | ✅ 已完成（M161 ADR 0209） |
| M162 | 定时任务的启用矩阵必须可见（默认部署 14 个 `@Scheduled` 任务只有 4 个真跑：8 个 `@ConditionalOnProperty` 关掉连失败序列都没有、2 个 early return 恒 0，PromQL 对不存在的序列返回空集不报错；默认不跑的正是账本巡检、日终对账、订阅扣款、悬置回查） | ✅ 已完成（M162 ADR 0210） |
| M163 | quickstart 的示例必须命中契约（`docs/quickstart.md` 手写四份第二事实：curl 的「方法 + 路径」、内联 body 字段、配置表 13 行默认值、示例端口，而现有守卫一个都不看它；实测唯一漂移是占位符写 `<id>` 3 处、契约是 `{orderNo}`；`mkdocs --strict` 只查链接与语法） | ✅ 已完成（M163 ADR 0211） |
| M164 | README 的示例必须与 quickstart 同源并命中契约（README 演示流程块是 quickstart「演示请求」的逐字复制，M163 只修了 quickstart 的 3 处 `<id>`、README 那 3 处没动；README 另有自己的 `/api/payments/PO-xxx`、带路径 `localhost:8080` 8 处、24 个 `YICHEN_*`/`STRIPE_*` ENV 名；新增 `check_readme_examples.py` 五段 + 五项自证下限） | ✅ 已完成（M164 ADR 0212） |
| M165 | 告警/面板/告警测试/指标字典里写死的 PromQL label 取值必须能溯源到代码取值域（ADR 0154 只守 label 名不守值；PromQL 对不存在的取值返回空集不报错，`alerts_test.yml` 喂的是手写同一套值是最大盲点；实测漂移：指标字典漏列 `yichen_payments_total{result="closed"}`；新增 `check_metric_label_values.py` 按 (指标, label) 溯源 + 四组穷举域双向 + 十三段反验） | ✅ 已完成（M165 ADR 0213） |
| M166 | 运维文档的指标字典必须覆盖全部注册指标、类型与注册点一致、不残留旧行（引用侧有守卫但字典本身是否完整没人看：漏列 9 个实证——`past_due_*` 5 个、`late_callbacks`、两个告警启用门 `*_enabled`、`scheduled_enabled`；类型写反、残留旧行同样静默；新增 `check_metrics_dictionary.py` R1 覆盖 / R2 类型 / R3 反方向 / R4 `_total` 后缀 + 九段反验） | ✅ 已完成（M166 ADR 0214） |
| M167 | Grafana 面板里手写的数字、图例与引用必须对得上单一来源（标题「应装 14」↔ `@Scheduled` 方法数、标题增量窗口 ↔ 查询窗口含记录规则、数字阈值与配色 ↔ 关联告警/`vector(N)`/边界 N+1、`legendFormat {{label}}` ↔ 查询可用标签、文档与告警的面板名引用 ↔ 唯一标题、文档阈值上色句 ↔ 面板阈值、panel id/title/refId 唯一与 gridPos 不重叠、expr 与 datasource.uid 非空；新增 `check_dashboard_facts.py` 七段 R1–R7 + 十四段反验，首跑零漂移） | ✅ 已完成（M167 ADR 0215） |
| M168 | 运维文档与告警测试注释里写死的数量必须对得上单一来源（`docs/operations.md` 的「N 个 `@Scheduled` 方法（M 个类）」「N 个 task 名」「默认在跑 N / 关掉 M / 早退 K」「cron 注解与 `fixedDelayString` 任务数」「N 个定时配置键全部列在这里」、`alerts_test.yml` 头的「覆盖 N 条告警」「每条至少 M 个断言」；首跑抓到 3 处既有漂移：文档 13 条短 for 规则实际 15、测试头覆盖 14 实际 15、两条告警只有「会触发」没有「不触发」断言；新增 `check_ops_doc_counts.py` 八段 R1–R8 + 补两条反方向断言 + 十七段反验） | ✅ 已完成（M168 ADR 0216） |
| M169 | 运维文档里复述的校验脚本「当前输出 / 当前实测」必须与脚本实跑一致（六个句式：配置键 `[OK]` 整段 / compose 变量与 `${NAME}` 占位符 / 默认值比对行 / 配置键三方一致整段 / 控制台按钮状态六个数 / 脚本登记簿九个数；首跑抓到 4 处既有漂移：占位符 68→96、叶子 101→102、docs/console 分布 22/37→24/36、现役序号 25→26 起；新增 `check_ops_doc_outputs.py` 八段 R1–R8 + 十六段反验） | ✅ 已完成（M169 ADR 0217） |
| M170 | 运维文档告警表的触发条件必须与 `alerts.yml` 一致（展开记录规则后的 `[N单位]` 窗口 / `for` 持续时长 / 业务阈值与 `vector(N)`；首跑抓到 6 行漏写持续时间，其中 `YichenOutboxPendingStuck` 同时漏 5 分钟窗口；新增 `check_alert_doc_facts.py` 五段 R1–R5 + 十九段反验） | ✅ 已完成（M170 ADR 0218） |
| M171 | 文档声明的基础工具链版本必须与仓库真实配置一致（`./mvnw` 固定 Maven / 根 pom `java.version` ↔ Dockerfile 两阶段基镜像 ↔ CI `java-version` / 文档 JDK、JRE / 插件 `nodeVersion` ↔ CI `node-version`；首跑抓到三份文档仍写 Maven Wrapper 固定 3.9.9，实际已升到 3.10.3；新增 `check_toolchain_versions.py` 四段 R1–R4 + 十八段反验） | ✅ 已完成（M171 ADR 0219） |
| M172 | README 的模块依赖表必须与 Maven 模块实际依赖一致（根 pom `<modules>` ↔ README「## 模块」表 / 各模块 pom 非 test 内依赖 ↔ 表「依赖」列；首跑抓到 `yichen-pay-app` 漏写 ledger 与 adapter-stripe 两条直接依赖；新增 `check_module_dependencies.py` 四段 R1–R4 + 十五段反验） | ✅ 已完成（M172 ADR 0220） |
| M173 | 告警注解里的阈值、窗口与持续时间必须与规则一致（summary 数字 ↔ 规则窗口 / `for` / 业务阈值含 `vector(N)`；description「连续 X 时长」↔ `for`、「默认超时 A 秒的 B 倍」↔ 退款超时默认值 × 倍数 = 规则阈值；首跑零漂移 16 条告警；新增 `check_alert_annotation_facts.py` 四段 R1–R4 + 十七段反验） | ✅ 已完成（M173 ADR 0221） |
| M174 | API 文档里的限流、请求体与区间 / 分页上限必须与配置和代码常量一致（限流默认 120/分钟、请求体 1 MiB、商户配额默认 0、趋势 7/92 天两处、退款明细 200、重跑 20/200、价目迁移 20；首跑零漂移 8 组 / 11 个数字；新增 `check_api_doc_limits.py` 八段 R1–R8 + 十八段反验） | ✅ 已完成（M174 ADR 0222） |
| M175 | API 文档里复述的控制台路径守卫输出必须与实跑一致（整段 `[OK]` 引用 + bullet 契约操作数 104；依赖 `check_console_api_paths.py` 实跑输出；首跑零漂移 103 处调用 / 91 个路径 / 104 个操作；新增 `check_api_doc_outputs.py` 两段 R1–R2 + 十五段反验，V15 抓到下限比较元组字典序 bug） | ✅ 已完成（M175 ADR 0223） |
| M176 | 告警测试 `input_series` 里的指标名必须可溯源到注册指标（`check_metric_names.py` 只扫 `alerts.yml` 与面板、promtool 对不存在的序列名不报错，期望不触发的用例写错名等于喂空集、测试假绿；首跑零漂移 2 个文件 / 27 条序列 / 20 个唯一指标名 / 71 个注册指标；新增 `check_alert_test_series.py` 三段 R1–R3 + 十五段反验） | ✅ 已完成（M176 ADR 0224） |
| M177 | API 文档其余限额与配置默认值必须与配置和代码常量一致（人工结案 0–512 / 撤销 1–512、等锁上限 3000/3000ms、人工窗口 24h、账本巡检 200/1000、批量工单 200/200、重跑明细 200、逾期宽限 7 天；首跑零漂移 9 组 / 11 个数字；新增 `check_api_doc_remaining_limits.py` 九段 R1–R9 + 十八段反验） | ✅ 已完成（M177 ADR 0225） |
| M178 | 契约 query 参数默认值必须与后端 `@RequestParam(defaultValue)` 一致（`schema.default` 与注解双向比对 + 参数存在性；首跑零漂移 119 个参数 / 43 个操作 / 41 处默认值；新增 `check_query_param_defaults.py` 四段 R1–R4 + 十六段反验） | ✅ 已完成（M178 ADR 0226） |
| M179 | 用户文档里的环境变量名必须命中 `application.yml` 占位符（`README.md`、`docs/*.md` 的 `YICHEN_*` / `STRIPE_*` 与 yml `${ENV:...}` 比对，`docs/operations.md` 的故意反例 `YICHEN_API_KYE` 恰好出现 1 次；首跑零漂移 6 个文件 / 104 处 / 35 个唯一名 / 92 个占位符；新增 `check_docs_env_names.py` 三段 R1–R3 + 十四段反验） | ✅ 已完成（M179 ADR 0227） |
| M180 | API 文档端点说明里的审计动作必须与后端实际记录一致（`docs/api.md` 端点表 `写 / 写审计` 声明集合 ↔ 控制台实际 `auditRecorder.record` 双向一致，全篇动作名溯源 `AuditAction` 枚举；首跑抓到 7 行文档端点缺动作并已补；新增 `check_api_doc_audit_actions.py` 三段 R1–R3 + 十六段反验） | ✅ 已完成（M180 ADR 0228） |
| M181 | 契约 schema 的默认值必须满足自身声明的约束（`docs/openapi.yaml` 48 处 `default` 对同一 schema 的 `type` / `minimum` / `maximum` / `exclusive*` / `enum` / `minLength` / `maxLength` / `pattern` / `minItems` / `maxItems`；首跑零既有漂移 48 处 / 41 query / 7 body；新增 `check_contract_defaults.py` 四段 R1–R4 + 二十一段反验） | ✅ 已完成（M181 ADR 0229） |
| M182 | 契约请求体字段的默认值必须与后端实际兜底行为一致（5 个请求体 schema 共 7 处 `default` 对后端兜底表达式 / 同文件常量；首跑零既有漂移 7 默认值 / 5 schema / 5 文件 / 5 record / 35 请求体操作；新增 `check_request_body_defaults.py` 四段 R1–R4 + 二十段反验） | ✅ 已完成（M182 ADR 0230） |
| M183 | 服务监听端口必须只有 `server.port` 一份来源（镜像 `EXPOSE` / compose 端口映射与 healthcheck / Prometheus target 与告警文案 / `smoke.sh` 与 `e2e.sh` 默认地址 / OpenAPI `servers` / 运维、README、SDK、安全审计文档共 13 个工件；首跑零既有漂移 1 处 / 3 项 / 3 处 / 3 处 / 13 处 / 1 处 / 3 处；新增 `check_server_port.py` 六段 R1–R6 + 四十段反验） | ✅ 已完成（M183 ADR 0231） |
| M184 | 镜像坐标必须单一来源（PostgreSQL digest 在 compose 与 smoke 一致、Prometheus tag 在 compose / CI / 运维文档 / 告警测试注释一致、Dockerfile 与 compose 外部镜像全部固定 64 位 sha256 digest；首跑零既有漂移 2 处 / 6 处 / 5 个；新增 `check_image_coordinates.py` 四段 R1–R4 + 三十三段反验） | ✅ 已完成（M184 ADR 0232） |
| M185 | Webhook 签名服务端与 SDK 必须用跨模块测试锁定互通（`WebhookSigner` 与 `WebhookSignatureVerifier` 各自实现签名原文，`check_sdk_protocol.py` 不比对拼接方式，两侧单测各自 `sign()` 再 `verify()`；新增 `WebhookSignatureInteropTest` 四用例并通过 `test` 作用域依赖 SDK，共享已知向量；4 段代码变异 + 基线 / 复位 6/6） | ✅ 已完成（M185 ADR 0233） |
| M186 | 应用端口剩余手抄面必须单一来源（Vite `server.port` 5173 与 `/api` 代理 target、`load-test.js` 默认地址、README / quickstart / security-audit 的端口文案；扩展 `check_server_port.py` 加 R7，两个路径守卫的 compose 正则不再写死 8080；29 段反向验证 + 正对照） | ✅ 已完成（M186 ADR 0234） |
| M187 | 本地辅助服务端口必须单一来源（compose postgres/prometheus/grafana 的 `127.0.0.1:宿主:容器` 1:1 映射与绑定范围、`application.yml` 默认连接串、compose/smoke `DB_URL`、Grafana 数据源、运维文档四锚点；新增 `check_local_service_ports.py` 五段 + 自证下限；34 段反向验证 + 三组同步正对照） | ✅ 已完成（M187 ADR 0235） |
| M188 | 观测栈运行参数必须单一来源（compose `prometheus` / `grafana` profile、`prometheus.yml` 抓取与评估间隔、Grafana 匿名只读开关与 `Viewer` 角色、管理员默认口令变量与默认值；新增 `check_observability_params.py` 五段 + 自证下限；47 段反向验证 + 三组正对照） | ✅ 已完成（M188 ADR 0236） |
| M189 | e2e 断言条数必须单一来源（`scripts/e2e.sh` 实际计数 ↔ `README.md` / `docs/operations.md` 两处现行声明；扩展 `check_smoke_wiring.py` 加 R7，首跑抓到两处文档写 30 实际 29 并修正；17 段反向验证 + 基线/复位） | ✅ 已完成（M189 ADR 0237） |
| M190 | 告警语义测试文件清单必须单一来源（`alerts_test*.yml` 目录 glob ↔ CI `docs` job、`docs/operations.md` 本地命令、`alerts_test.yml` 文件头注释、4 个既有守卫硬编码数组；新增 `check_alert_test_wiring.py` 五段，首跑抓到文件头漏 long_for 注释；24 段反向验证 + 基线/复位） | ✅ 已完成（M190 ADR 0238） |
| M191 | 告警规则文件清单必须单一来源（`alerts*.yml` 排除 `alerts_test*` 目录 glob ↔ `prometheus.yml` `rule_files`、CI `check rules`、`docs/operations.md` 本地命令、测试文件 `rule_files`；新增 `check_alert_rule_files.py` 六段，首跑零漂移；33 段反向验证 + 基线/复位） | ✅ 已完成（M191 ADR 0239） |
| M192 | 静态守卫必须读取全部告警规则文件（共享模块 `observability_rule_files.py` + 11 个守卫改按全部 `alerts*.yml` 读取 + `check_alert_rule_files.py` 加 R7 禁止单文件硬编码；首跑 12 守卫全 `[OK]`；31 段反向验证 + 基线/复位） | ✅ 已完成（M192 ADR 0240） |
| M193 | 仓库与文档站元数据坐标必须与 remote 一致（扩展 `check_release_coordinates.py` 第 6–8 项：`mkdocs.yml` 四字段 + 根 `pom.xml` 项目级 `<url>` + Issue 模板安全/文档站链接从 origin 与 `docs.yml` 唯一分支派生，`MIN_METADATA_FACTS = 7`；首跑 7 处 stale 坐标全修；15 段反向验证 + 基线/复位） | ✅ 已完成（M193 ADR 0241） |
| M194 | 安全审计报告的镜像 tag 复述必须跟部署坐标同步（扩展 `check_image_coordinates.py` 加 R5：从 Dockerfile `FROM` 与 compose `postgres.image` 派生 tag 集合，校验 `docs/security-audit.md` 的 `maven` / `eclipse-temurin` / `postgres` tag 各恰好 1 次且无旧 tag 残留，`MIN_DOC_IMAGE_TAGS = 3` 并入自证下限；首跑零漂移；15 段反向验证 + 基线/复位） | ✅ 已完成（M194 ADR 0242） |
| M195 | SDK 文档的 Maven 依赖示例坐标必须与项目当前版本一致（扩展 `check_release_coordinates.py` 第 9 项：`docs/sdk.md` 的 `<dependency>` 块恰好 1 处，groupId / artifactId / version 分别为根 pom groupId、sdk 模块 artifactId、根 pom version，`MIN_SDK_DOC_FIELDS = 3`；首跑零漂移；14 段反向验证 + 基线/复位） | ✅ 已完成（M195 ADR 0243） |
| M196 | 文档站首页的模块表必须与 README 同源并与 Maven 依赖一致（扩展 `check_module_dependencies.py` 同时校验 README 与 `docs/index.md` 两张「## 模块」表：模块集合双向、依赖列与各模块 pom 内依赖双向、职责列两表逐字一致，自证下限含两表行数/职责配对；首跑抓到 docs/index.md 的 app 漏 ledger 与 adapter-stripe 并修正；20 段反向验证 + 基线/复位） | ✅ 已完成（M196 ADR 0244） |
| M197 | README 使用说明里的配置默认值必须与 application.yml 一致（扩展 `check_readme_examples.py` 加 R6：「## 开发」到「## 发布」内数值 export 样例、ENV 默认断言、请求体 MiB 文案、默认开关与默认渠道措辞均对 yml 默认值，四类自证下限；首跑零漂移；21 段反向验证 + 基线/复位） | ✅ 已完成（M197 ADR 0245） |
| M198 | SDK 默认参数必须与 Javadoc 和文档一致（扩展 `check_sdk_protocol.py` 加 R4：Builder 请求超时 / 最大重试 / 退避基数与 Javadoc、`docs/sdk.md`、README 四处一致，Duration 统一毫秒比较，锚点各恰好 1 次 + 两类自证下限；首跑零漂移；19 段反向验证 + 基线/复位） | ✅ 已完成（M198 ADR 0246） |
| M199 | 安全审计报告里的默认值必须与 application.yml 一致（扩展 `check_config_defaults.py` 加 R7：审计 11 处安全默认值逐项对 yml——调试端点 false / 请求体两处 1 MiB / Outbox 每小时清理与 SENT 7 天、DEAD 30 天、PENDING 30 天 / 会话 Secure false 与超时 30 分钟 / 登录失败 10 次 5 分钟；锚点各恰好 1 次 + 11 处自证下限；首跑零漂移；23 段反向验证 + 基线/复位） | ✅ 已完成（M199 ADR 0247） |
| M200 | README 运行时承诺必须与适配器和脚本一致（扩展 `check_readme_examples.py` 加 R7：Stripe 容忍窗口 5 分钟 ↔ `Duration.ofSeconds(300)` / smoke `HEALTH_TIMEOUT` 默认 120 秒 ↔ `smoke.sh` / 压测失败率 1% 与 p95 800 ms ↔ `load-test.js` 阈值；按秒 / 百分比 / 容差比较，3 锚点 4 取值 + 自证下限；首跑零漂移；20 段反向验证 + 基线/复位） | ✅ 已完成（M200 ADR 0248） |
| M201 | 会话 Cookie 加固声明必须与 yml 和 CSRF 装配一致（扩展 `check_config_defaults.py` 加 R8：审计 HttpOnly / SameSite / CSRF 复用配置 ↔ yml `http-only` / `same-site`、`@Value` 默认值、`withHttpOnlyFalse()` 与 CookieCustomizer 装配；SameSite 支持 Lax / Strict / None；6 处自证下限；首跑零漂移；19 段反向验证 + 基线/复位） | ✅ 已完成（M201 ADR 0249） |
| M202 | 现行文档点名的验证测试类必须真实存在（新增第 80 个脚本 `check_doc_test_refs.py` 进 docs job：R1 反引号 `XxxTest`/`XxxIT` 必须在 `src/test/java` 有同名文件；R2 测试类 ≥ 100、R3 文档 ≥ 6 / 引用 ≥ 8 / 唯一 ≥ 8 自证下限；只扫现行文档不含 README Roadmap 与 ADR 历史；首跑零漂移；14 段反向验证 + 基线/复位） | ✅ 已完成（M202 ADR 0250） |
| M203 | 控制台视图 record 与契约 schema 全量配对（扩展 `check_console_view_shapes.py`：117 个 record 全部配对，同名自动 + 24 组 `ALIASES`；R2 字段名双向 / R3 标量类型族 / R4 基本类型必填 / R5 自证下限；首跑挖出 `Subscription` 漏 5 字段与 6 个月报 schema 漏 `required`，已修契约与前端类型；基线零漂移；基线 + 复位 + 17 组反向验证） | ✅ 已完成（M203 ADR 0251） |
| M204 | 控制器返回的 service record 与契约 schema 全量配对（新增第 81 个脚本 `check_controller_response_shapes.py` 进 console job：以 24 个控制器 / 136 个映射方法返回类型为锚点递归展开 20 个响应 record，7 组 `ALIASES`；R2 字段名双向 / R3 标量类型族复用 / R4 基本类型必填 / R5 自证下限；首跑抓到 `ReconTicket` 多返回 `resolvedBy` / `resolvedAt` 而契约与前端类型漏写，已补可选可空字段；基线零漂移；基线 + 复位 + 18 组反向验证） | ✅ 已完成（M204 ADR 0252） |
| M205 | 每个 OpenAPI 操作的成功响应 schema 与控制器返回类型逐端点接线（新增第 82 个脚本 `check_operation_response_schemas.py` 进 console job：R1 24 个控制器 / 136 个操作按「方法 + 归一化路径」双向相等、每操作唯一 2xx；R2 五类返回形态 void / byte[] 下载 / List / PageResponse / record 逐类核对成功响应 schema，别名复用 M203 / M204 两张表，未识别返回类型报红；R3 自证下限七类计数；首跑抓到结算对账单导出 CSV 漏 `format: binary`，已补契约；基线零漂移；基线 + 23 组变异 + 4 组正对照 + 复位反向验证） | ✅ 已完成（M205 ADR 0253） |
| M206 | 每个 OpenAPI 操作的请求体 record 与契约 requestBody schema 逐端点接线（新增第 83 个脚本 `check_request_body_shapes.py` 进 console job：R1 38 个请求体操作按「方法 + 归一化路径」与 `@RequestBody` 双向相等；R2 原始报文白名单、结构化请求体 `application/json`、record / `List<record>` ↔ `$ref` / 数组 items、别名单一来源 + 限定名消歧、字段名双向 / 标量类型 / 数组容器 / 基本类型 required / `requestBody.required` ↔ `@RequestBody(required=false)`；R3 自证下限七类计数；首跑抓到 `ConsoleSettlementController.reverse` 契约 required=true 而后端 required=false，已对齐；基线零漂移；基线 + 29 组变异 + 5 组正对照 + 复位反向验证 36/36） | ✅ 已完成（M206 ADR 0254） |
| M207 | record 的嵌套对象与数组元素与契约 schema 接线（新增第 84 个脚本 `check_nested_record_wiring.py` 进 console job：以 M203 / M204 / M206 已配对 record 并集为锚点递归展开嵌套 record；R1 配对闭包 + 别名三表合并冲突 exit 2；R2 对象字段 `$ref` / 单 `$ref` 的 `allOf` 指向该 record schema；R3 数组 `List<T>` / `T[]` ↔ `type: array` 且 `items` 指向 record schema 或匹配标量类型 / format；自证下限五类计数；首跑零漂移；基线 146 record / 72 非标量字段（32 对象、33 record 数组、7 标量数组）；基线 + 19 组变异 + 5 组正对照 + 复位反向验证 24/24） | ✅ 已完成（M207 ADR 0255） |
| M208 | 契约必填与前端可选性的守卫覆盖显式别名（扩展 `check_contract_required.py`：配对集合同名 81 ∪ M103 `ALIASES` 39 对 = 120 对；配对响应 schema 必须显式声明 `required`；逐字段核对 684 个必填字段与 16 个 required+nullable；`IFACE` 兼容同行前置注释并删除过时的 `PaymentBrief` 豁免；自证下限六项；首跑抓到 4 条真实不一致并修契约三处 / 前端一处；基线 + 19 项反向验证） | ✅ 已完成（M208 ADR 0256） |
| M209 | 控制台前端字段类型形状必须与契约 schema 一致（新增第 85 个脚本 `check_console_type_shapes.py`：复用 M103 `ALIASES` 120 对 / 849 字段，逐字段比标量族 / 字面量集合（含命名类型别名展开）/ 对象引用 / 数组元素 / nullable；泛型 `PageResult<T>.items: T[]` 元素须为 `$ref`；首跑抓到 2 处真实漂移并修契约两处 / 前端一处；自证下限十二项；基线 + 34 项反向验证） | ✅ 已完成（M209 ADR 0257） |
| M210 | 控制台 API 客户端调用声明的响应类型必须与契约成功响应接线（新增第 86 个脚本 `check_console_response_types.py`：`console.ts` 102 个 `http.<method>` 调用逐调用核对泛型 ↔ 契约唯一 2xx 成功响应 schema——对象 `$ref` / 数组 `items.$ref` / 分页 `PageResult<X>` / 下载 `Blob` / 无响应体；复用 M103 配对表反查（121 对）；首跑抓到 `closePayment` 泛型写 `ConsolePayment` 而契约返回 `OpenPaymentDetail`，新增 TS 接口并从 M103 豁免移除；自证下限十一项；基线 + 54 项反向验证） | ✅ 已完成（M210 ADR 0258） |
| M211 | 控制台写操作前端请求体字段类型与必填性必须被契约接受（新增第 87 个脚本 `check_console_request_types.py`：25 个带请求体写操作 / 64 个字段，覆盖命名输入 interface、形参内联对象、调用点对象字面量与 `StatementImportInput[]`；方向「前端可提交类型 ⊆ 契约接受」——必填不得可选 / 不可空不得放 null / 标量族同族 / 契约 enum 前端只能子集且不得写宽 string / 数组元素递归 / 前端多字段或缺必填字段报红，前端更严格不报红；复用 M209 `ts_shape` / `contract_shape`；首跑抓到 `MarkManualReviewInput.conclusion` 前端宽 string 而契约 4 值 enum 的 2 处同源漂移，新增 `ManualReviewConclusion` 别名并收窄字段、组件选项与 ref 同步标注；自证下限八项；基线 + 55 项反向验证） | ✅ 已完成（M211 ADR 0259） |

> README 中的 Roadmap 与本表保持一致；有冲突时以本表为准，并同步修正 README。

## 当前进度与下一步

M0 已交付：4 个 Maven 模块、`Money` / `PaymentOrder` / `RefundOrder` / `JournalEntry`、白名单状态机、20 个单元测试。

M1 已完成：

- [x] app 模块接入 Spring Boot 3，补 `docker-compose.yml`（PostgreSQL）
- [x] Flyway 建表：`payment_order`、`refund_order`、`journal_entry`、`journal_line`
- [x] 仓储层用 `JdbcClient` 手写 SQL，幂等由唯一索引兜底
- [x] `PaymentApplicationService` 实现（创建、查询、退款、回调）
- [x] `FakePaymentGateway` + REST Demo
- [x] Testcontainers 集成测试（5 个）
- [x] Stripe 适配器（HTTP 直连 + Webhook 验签，7 个单元测试）

M1 剩余：无。真实 Stripe 联调需要 `STRIPE_SECRET_KEY` 与 `STRIPE_WEBHOOK_SECRET`，代码路径已就绪。
已知限制：当前不向外暴露 PaymentIntent 的 `client_secret`，前端收银台属于后续阶段。

M2 进展（按顺序）：

1. [x] 乐观锁与退款余额原子校验
2. [x] 支付成功/退款时写入复式记账凭证（1101 渠道应收 / 2201 商户待结算）
3. [x] 日终对账与差错处理
4. [x] 订阅与账单建模

M2-3 已交付：

- Flyway `V3__add_reconciliation.sql`：`recon_batch` / `recon_item` / `recon_diff_ticket`
- `ChannelStatementPort` 渠道路流水端口；`FakeChannelStatementProvider` 内存实现，Stripe 适配器留桩
- `ReconciliationService` 按业务日比对本地成功支付/退款与渠道流水，分类
  `MATCHED` / `LOCAL_ONLY` / `CHANNEL_ONLY` / `AMOUNT_MISMATCH` / `STATUS_MISMATCH`
- 批次以 `(biz_date, provider)` 唯一，重复触发返回既有批次；差异自动生成 OPEN 工单
- REST：`POST /api/reconciliation/batches?bizDate=YYYY-MM-DD`、`GET /api/reconciliation/batches/{id}`、
  `POST /api/reconciliation/tickets/{id}/resolve`

M2-4 已交付：

- `core.billing.Subscription` / `SubscriptionStatus`：试用、正常、逾期、取消四态白名单迁移
- `core.billing.Invoice` / `InvoiceStatus`：草稿、待支付、已支付、作废四态白名单迁移
- `ACTIVE` 订阅取消登记为到期取消，推进账期时才转为 `CANCELED`
- 仅领域建模，不含订阅计费引擎与扣款实现（按规划 M5 前不做）

已知限制：渠道流水按业务日归集，当前取每日零点到次日零点（`yichen.reconciliation.zone`，默认
Asia/Shanghai）；假渠道流水仅存于内存，重启后会全部变成 LOCAL_ONLY，正式对账需接入渠道账单文件。

M3 已交付：

- 多渠道注册与路由：`core.routing.GatewayRegistry` 收集所有 `PaymentGateway` Bean，
  `yichen.gateway` 指定默认渠道，`yichen.gateways` 指定启用渠道（逗号分隔，兼容旧配置）；
  创建支付走默认渠道优先的路由顺序，退款与回调按支付单记录的 `provider` 精确回到原渠道
- 失败重试与降级：`ChannelException.retryable` 区分临时故障；仅在下单阶段、渠道未受理时
  切换下一个渠道，非可重试错误立即失败；create 不捕获资金，降级不会重复扣款
- 出站 Webhook：Flyway `V4__add_outbox.sql` 新增 `outbox_event`，支付/退款状态变更与事件
  写入同一事务；后台投递器按 `X-Yichen-Signature: v1=HMAC-SHA256(secret, timestamp.body)`
  签名，失败指数退避，超过 `maxAttempts` 置 `DEAD`
- 事件类型：`payment.succeeded`、`payment.failed`、`refund.succeeded`、`refund.failed`
- 配置：`yichen.webhook.enabled`（默认关闭）、`endpoint`、`secret`、`max-attempts`、
  `batch-size`、`base-backoff-seconds`、`max-backoff-seconds`

M3 已知限制：Webhook 为全局单端点，尚无商户级配置；渠道下单失败没有独立的 attempts 审计表，
失败原因只体现在异常与日志中。

M3 架构决策见 `docs/adr/0002-m3-routing-fallback-webhook.md`。

M4 进展：

M4-0 技术债已交付：

- 退款拆成两阶段事务：阶段一在事务内落 `REFUNDING` / `PROCESSING` 并提交，事务外调用渠道，
  阶段二再写退款结果、账本与 Outbox，行锁不再跨越外部 HTTP 调用
- 退款单 `PROCESSING` 卡单由后台补偿任务定期重放；渠道按退款单号幂等
  （Stripe `Idempotency-Key`、假渠道按 `refundNo` 去重）
- Outbox 新增 `claimed_at`（Flyway `V5`），投递前回收超过 `sending-timeout-seconds` 的
  `SENDING` 事件，进程崩溃不再导致事件永久卡住
- 仓储新增 Outbox 状态计数与最老 `PENDING` 事件时间查询，供指标采集
- 配置：`yichen.refund.processing-timeout-seconds`（默认 60）、`recovery-batch-size`（默认 20）、
  `recovery-interval-ms`（默认 60000）、`yichen.webhook.sending-timeout-seconds`（默认 300）

M4-1 可观测性已交付：

- 引入 `spring-boot-starter-actuator` 与 `micrometer-registry-prometheus`
- `/actuator/health` 暴露数据库健康；`/actuator/prometheus` 暴露指标
- 业务指标：`yichen.payments`（created/succeeded/failed）、`yichen.refunds`（succeeded/failed）、
  `yichen.channel.errors`（provider/retryable）、`yichen.outbox.events`（按状态）、
  `yichen.outbox.oldest.pending.seconds`
- 结构化日志：以 `json-logs` profile 启动时输出 JSON（`logback-spring.xml`）
- 测试中需 `@AutoConfigureObservability` 才会打开指标导出

M4-2 一键部署已交付：

- 根目录新增多阶段 `Dockerfile`：`maven:3.9-eclipse-temurin-21` 打包，`eclipse-temurin:21-jre`
  运行，容器以非 root 用户（uid 1001）启动，支持 `JAVA_OPTS`
- `docker-compose.yml` 增加 `app` 服务：`depends_on` 等待 PostgreSQL 健康，`DB_URL` 指向
  `postgres:5432`，暴露 8080，并配置 `/actuator/health` 健康检查
- 新增 `.dockerignore`，避免把 `target/`、IDE 配置、日志打进构建上下文
- 验收：`docker compose up --build -d` 后 `/actuator/health` 为 `UP`，`scripts/e2e.sh` 30 项全部通过

M4-3 压测已交付：

- 新增 `scripts/load-test.js`（k6）：创建支付 → 模拟渠道回调 → 查询 → 全额退款完整链路，
  阈值 `http_req_failed < 1%`、`p(95) < 800ms`
- 本机基线（macOS + Docker Desktop，fake 渠道，20 VU × 30s）：约 2,000 req/s、
  约 520 单/s、p95 18 ms、失败率 0%
- 已知限制：Webhook 默认关闭时 Outbox 事件会长期堆积在 `PENDING`，压测数据可用
  `docker compose down -v` 重置

M4-4 安全审计已交付：

- 报告 `docs/security-audit.md`：审计范围、已修复项、接受风险与验证方式
- 修复：`/api/dev/payments/{orderNo}/pay` 增加 `yichen.dev-endpoints-enabled` 开关（默认 `false`），
  仅 `fake` 渠道且显式开启时才注册；本地 compose 显式开启用于演示
- 修复：本地 PostgreSQL 端口改为仅绑定 `127.0.0.1`
- 记录待办：业务 API 鉴权（M5 前不做）、网关限流、Actuator 端点隔离、依赖漏洞扫描

M4 完成。M4-0/M4-1 决策见 `docs/adr/0003-m4-refund-two-phase-and-outbox-recovery.md`。

M5 进展：

M5-1 API 契约已交付：

- `docs/openapi.yaml`（OpenAPI 3.0.3）覆盖支付、退款、通知、对账与调试端点，是文档站与 SDK 的
  唯一契约来源
- `OpenApiContractTest`：解析并校验文档，同时反射控制器映射（路径 + HTTP 方法），不一致即失败，防契约漂移
- 测试依赖 `io.swagger.parser.v3:swagger-parser`（test scope）

M5-2 文档站已交付：

- `mkdocs.yml` + `requirements-docs.txt`（MkDocs Material 9.8.2），入口 `docs/index.md`
- 新增 `docs/quickstart.md`、`docs/api.md`、`docs/adr/index.md`，并把领域模型、状态机、安全审计、
  ADR 纳入导航
- `.github/workflows/docs.yml`：推送 `main` 时 `mkdocs build --strict` 并发布 GitHub Pages
- 本地验证：`mkdocs build --strict` 通过；`site/` 与 `.venv-docs/` 已加入 `.gitignore`

M5-3 Java SDK 已交付：

- 新增 `yichen-pay-sdk` 模块：`YichenPayClient` 封装创建支付、查询、退款，
  网络异常与 5xx 默认重试 2 次，4xx 抛 `YichenPayException`（含状态码与服务端 message）
- `WebhookSignatureVerifier` 校验出站 Webhook 签名（HMAC-SHA256 + 时间窗口 + 常量时间比较）
- 仅依赖 JDK `HttpClient` 与 Jackson（`jackson.version` 固定在根 pom）
- 测试 10 个：本地 `HttpServer` 桩验证请求/解析/重试/错误映射，验签覆盖合法、篡改、过期、错密钥
- 真实联调：对本地服务完成创建 → 回调 → 查询 → 部分退款全链路

M5-4 社区治理已交付：

- `.github/workflows/ci.yml`：PR / push 触发全量测试（含 Testcontainers）、Docker 镜像构建、
  文档站严格构建
- `CONTRIBUTING.md`：开发环境、提交流程、测试要求与硬性编码规则摘要
- `CODE_OF_CONDUCT.md`（Contributor Covenant 2.1 改编）、`SECURITY.md`（私密报告流程与部署假设）
- Issue 模板（Bug / 功能建议 / 联系入口）与 PR 模板
- README 增加「参与贡献」入口

M5 完成。

M6-1 API Key 鉴权已交付：

- `yichen.security.api-key` / `YICHEN_API_KEY` 非空时，通过 `X-API-Key` 保护支付、退款、对账与调试接口
- 缺失或错误密钥统一返回 401；使用 `MessageDigest.isEqual` 常量时间比较，不记录密钥
- 渠道通知保持公开并由适配器验签，健康检查保持公开；Actuator 其他端点保护留给 M6-3
- Java SDK `YichenPayClient.Builder.apiKey(...)` 支持同一请求头
- 新增 `ApiKeyIntegrationTest` 与 SDK 请求头测试；OpenAPI、Compose 与文档站同步更新
- 设计取舍见 `docs/adr/0004-m6-api-key-authentication.md`，不引入 RBAC 或多租户权限体系

M6-2 限流与请求体限制已交付：

- `RateLimitFilter`：可选的单实例内存令牌桶，按直接来源 IP 限制支付、退款、对账与调试接口，
  默认 120 次/分钟，客户端表有容量上限并清理空闲桶；默认关闭，生产显式开启
- 超限返回 429、`Retry-After` 与固定错误体；`yichen.rate_limit.rejected` 指标记录拒绝数
- `RequestBodyLimitFilter`：默认 1 MiB，已知 Content-Length 立即拒绝，chunked 请求按实际读取量限制
- 请求体超限返回 413；普通非法 JSON 仍返回 400；新增限流与请求体集成测试
- 多实例与代理后的全局限流仍由网关负责；设计取舍见 `docs/adr/0005-m6-rate-limit-and-body-limit.md`

M6-3 Actuator 保护与依赖漏洞扫描已交付：

- `ActuatorSecurityFilter`：独立 `YICHEN_ACTUATOR_API_KEY` / `X-Actuator-Key` 保护非健康检查端点，
  密钥与业务 API Key 分离，常量时间比较，失败返回 401；默认空配置保持本地兼容
- 新增 `ActuatorSecurityIntegrationTest` 覆盖健康检查公开、缺失/错误密钥 401、正确密钥读取指标
- CI Docker 任务设置 `load: true`，构建后运行固定到提交 SHA 的 Trivy Action 扫描实际镜像
- Trivy 仅阻断存在修复版本的 HIGH / CRITICAL 漏洞，未修复漏洞报告但不阻断
- 内嵌 Tomcat 已覆盖到 `11.0.30`（根 pom `tomcat.version`），修 `CVE-2026-118028`（CRITICAL）；
  **Spring Boot BOM 是 `import` 引入的，BOM 内部的 `${tomcat.version}` 不能被本仓库属性覆盖**，
  必须在 `dependencyManagement` 里显式声明 `tomcat-embed-core` / `-el` / `-websocket` 三个 artifact，
  否则 `dependency:tree` 仍是 BOM 里的旧版本，CI docker job 会在「汇总漏洞并阻断发布」红
- 设计取舍见 `docs/adr/0006-m6-actuator-security-and-trivy.md`

M6-4 发布工程已交付：

- `.github/workflows/release.yml`：校验 `vX.Y.Z` / 预发布标签，在 runner 临时设置 Maven 版本并全量测试
- 发布前再次运行 Trivy，通过后推送 `ghcr.io/<owner>/yichen-pay:<版本>`，不自动移动 `latest`
- GitHub Release 自动生成说明，并附带 SDK 二进制 JAR 与 `SHA256SUMS`
- 新增 `CHANGELOG.md`；主分支保持 `SNAPSHOT`，SDK 尚未发布 Maven Central
- 设计取舍见 `docs/adr/0007-m6-tag-release-channels.md`
- 远端 GHCR 权限、Release 创建与 Trivy 扫描需在首次推送标签时验证

M0-M19 均已完成。

M7 对账真实化已完成：

M7-C1 渠道流水持久化与导入已交付：

- Flyway `V6__add_channel_statement.sql`：新增 `channel_statement`，以 `(provider, kind, biz_no)` 唯一
- `JdbcChannelStatementRepository` 读写流水；`FakeChannelStatementProvider` 改为落库，重启不再丢失
- `POST /api/reconciliation/statements?provider=fake` 导入真实账单或人工核对结果，重复导入幂等跳过
- 对账读取持久化流水；契约 `docs/openapi.yaml`、`docs/api.md` 已同步
- 测试：`ChannelStatementImportIntegrationTest` 覆盖幂等、区间过滤与 CHANNEL_ONLY 联动

M7-C2 Stripe 余额流水接入已交付：

- `StripePaymentGateway.fetch` 调用 `/v1/balance_transactions`，按 `created` 区间与 `starting_after` 翻页
- 仅保留 `charge`/`refund`：charge 映射到 `source.payment_intent`（pi_…），refund 映射到 `source.id`（re_…）
- 测试：`StripeBalanceTransactionsTest` 用桩 HTTP 验证分页、映射与无关类型过滤；不依赖真实 Stripe 凭据

M7-C3 自动调度与差错闭环已交付：

- `ReconciliationService.rerunBatch`：删除旧批次（tickets→items→batch 顺序，FK 无级联）后对同一业务日复算
- 接口 `POST /api/reconciliation/batches/{batchId}/rerun`；契约与文档已同步
- `ReconciliationScheduler`：`@Scheduled(cron=...)` 默认上海时区 01:30 跑前一业务日；`yichen.reconciliation.scheduler-enabled` 默认关闭，异常只记日志
- 测试：`ReconciliationIntegrationTest` 验证补录后重跑差异闭合；`ReconciliationSchedulerTest` 验证业务日计算与异常吞掉

M8-M19 摘要：

- M8 控制台会话与多租户隔离；M9 商户 API Key；M10 对账数据商户化；M11 Webhook 商户化
- M12 对账运营闭环（重跑、工单处理、CSV 导出）；M13 手动触发对账与渠道流水导入
- M14 操作审计日志：重跑、工单、密钥、Webhook 与流水导入留痕，仅平台管理员可查询
- M15 商户停用/恢复与密钥生命周期：停用后开放 API 立即拒绝，密钥支持过期与轮换，
  鉴权同时校验密钥状态、过期时间与商户状态
- M16 商户自助密钥治理：商户用户可查看、轮换与吊销本商户密钥（越权 404），签发仍由管理员执行，
  控制台新增「我的 API Key」入口
- M17 商户维度限流配额：`MerchantRateLimitFilter` 按 `yichen.merchantId` 计令牌桶，
  只约束商户密钥（平台全局密钥豁免）；`yichen.rate-limit.merchant-requests-per-minute` 默认 0 关闭，
  超限 429 + `Retry-After`，指标 `yichen.merchant_rate_limit.rejected`；抽取 `TokenBucket` /
  `TokenBucketRegistry` 与 IP 限流复用；设计取舍见 `docs/adr/0018-merchant-rate-limit-quota.md`
- M18 Webhook 死信重试：`POST /api/console/webhook/deliveries/{id}/retry` 仅重置 DEAD 事件为
  PENDING 并清零 attempts，由投递器下一轮重发；管理员可重试全部，商户用户仅本商户（越权 404），
  审计 `WEBHOOK_DELIVERY_RETRY`；控制台投递页对 DEAD 行提供重试按钮；
  设计取舍见 `docs/adr/0019-webhook-dead-letter-retry.md`
- M19 Webhook 投递积压概览：`GET /api/console/webhook/deliveries/summary` 一次聚合返回
  PENDING/SENDING/SENT/DEAD 计数与最老待投递时间，按登录商户切片；投递页顶部展示，
  不内置告警规则；设计取舍见 `docs/adr/0020-webhook-delivery-backlog.md`
- M20 商户配额按商户配置：`merchant.rate_limit_per_minute`（V13，可空）为空时回退
  `yichen.rate-limit.merchant-requests-per-minute`；`ApiKeyFilter` 鉴权时顺带取出配额写入请求属性，
  `MerchantRateLimitFilter` 按商户容量取桶；`POST /api/console/merchants/{merchantId}/quota`
  仅平台管理员，负数 400、0 与空值存 NULL，审计 `MERCHANT_QUOTA_UPDATE`；控制台商户列表展示与编辑；
  设计取舍见 `docs/adr/0021-per-merchant-quota.md`
- M21 Webhook 积压告警：`WebhookBacklogMonitor` 按 `alert-interval-ms` 检查最老 PENDING 等待时间与
  DEAD 数量，达到 `alert-pending-seconds` / `alert-dead-threshold` 时写 WARN 日志并置 Gauge
  `yichen.webhook.backlog.alerting`、累加 `yichen.webhook.backlog.alerts`；只在状态切换时记录与计数；
  概览接口新增 `alerting`，投递页顶部提示，不自动重发；设计取舍见
  `docs/adr/0022-webhook-backlog-alert.md`
- 控制台登录失败限制：`ConsoleLoginAttemptLimiter` 按来源 IP 统计认证失败次数（默认 10 次 /
  5 分钟），超限返回 429 + `Retry-After`，登录成功清零；`yichen.console-login-limit.*` 可调，
  多实例与代理后仍需网关兜底；设计取舍见 `docs/adr/0025-console-login-failure-limit.md`
- 审计日志保留：`AuditLogRetentionJob` 每天 03:30 分批删除超过保留期（默认 180 天）的
  `audit_log`，单次最多 50 批 × 1000 行，删除量计入 `yichen.audit.purged`；
  `yichen.audit.retention.*` 可调，`days<=0` 永久保留；设计取舍见 `docs/adr/0026-audit-log-retention.md`
- 控制台接口拆分：原 730 行 `ConsoleController` 按职责拆为 `ConsoleAuthController`、
  `ConsolePaymentQueryController`、`ConsoleReconciliationController`、`ConsoleMerchantController`、
  `ConsoleWebhookController`、`ConsoleAuditLogController`，共享 `ConsoleSupport` / `ConsoleAuditRecorder`；
  路径与契约不变，设计取舍见 `docs/adr/0027-console-controller-split.md`
- 控制台会话加固：登录后 `changeSessionId()` 防会话固定；`JSESSIONID` 与 `XSRF-TOKEN` 显式
  `HttpOnly` + `SameSite=Lax`，`YICHEN_SESSION_COOKIE_SECURE` 控制 `Secure`，会话超时默认 30 分钟；
  设计取舍见 `docs/adr/0028-console-session-hardening.md`
- M36-2 控制台账单作废：领域层与表结构零改动（`DRAFT`/`OPEN → VOID` 白名单、`Invoice.voidInvoice`、
  `void_reason` 列在 M2-4/V14 就位），只新增用例与控制台入口。`SubscriptionApplicationService` 加
  `voidInvoice(invoiceId, VoidInvoiceCommand(reason), scopeMerchantId)`，实现里先 `requireInvoice`
  做商户归属校验，再 `paymentOrders.findActiveByInvoiceId` 拒绝在途单
  （抛 `InvoiceVoidRejectedException` → 409，`ApiExceptionHandler` 新增映射），原因 `trim` 后
  1–200 字由用例层校验（表列 512 留余量）；`PAID`/`VOID` 再作废交给状态机抛
  `IllegalStateTransitionException` → 400，不做幂等返回。`ConsoleBillingController` 新增
  `POST /api/console/billing/invoices/{invoiceId}/void`（body `ConsoleViews.VoidInvoiceRequest`），
  `ConsoleSecurityConfig` 把这个 POST 并入 M36-1 那组 `authenticated()`，审计 `INVOICE_VOID`；
  前端 `InvoiceListView` 对 `OPEN`/`DRAFT` 行加「作废」，走 `ElMessageBox.prompt` 输入原因；
  设计取舍见 `docs/adr/0042-invoice-void.md`
- M36-1 控制台订阅写操作：`ConsoleBillingController` 注入 `SubscriptionApplicationService`，新增
  `POST /api/console/billing/subscriptions/{subscriptionId}/cancel|activate|invoices` 三个端点，
  全部复用既有用例方法（`cancelSubscription` / `activateSubscription` / `issueInvoice`）并传
  `ConsoleSupport.tenantScope(user)`，不改领域模型与状态机；`ConsoleSecurityConfig` 必须把这三个 `POST`
  声明成 `authenticated()` 且排在 `/api/console/billing/**` 的 `PLATFORM_ADMIN` 之前，商户自助，
  越权由 `BillingMerchantScope` 抛 `NoSuchElementException` → 404；取消语义交给聚合
  （`ACTIVE` 只登记 `cancelAtPeriodEnd`，`TRIALING`/`PAST_DUE` 立即 `CANCELED`），控制台不额外判断状态；
  三动作分别写审计 `SUBSCRIPTION_CANCEL` / `SUBSCRIPTION_ACTIVATE` / `INVOICE_ISSUE`，重复出账不报错
  （`uk_invoice_period` 兜底返回既有账单，两次请求各记一条审计）；不给账单作废（需 `OPEN → VOID` 迁移，
  留给 M36-2）。前端 `SubscriptionListView` 操作列加「结束试用」（仅 `TRIALING`）「出账」「取消」
  （非 `CANCELED`），都走 `ElMessageBox.confirm`，出账提示按账单语境把 `OPEN` 显示为「待支付」；
  设计取舍见 `docs/adr/0041-console-subscription-actions.md`
- M35-1 控制台订阅与账单只读列表：`GET /api/console/billing/subscriptions`（过滤 `status`/`customerId`/
  `merchantId`）与 `GET /api/console/billing/invoices`（过滤 `status`/`subscriptionId`/`merchantId`），
  都走 `ConsoleQueryRepository` 手写只读投影，不新增仓储端口；租户切片复用 `ConsoleSupport.tenantScope`，
  商户用户强制本商户、管理员默认全平台可传 `merchantId` 收窄；账单的 `customer_id`/`merchant_id`
  靠 `JOIN subscription` 取（`invoice` 表按 ADR 0037 不冗余）；`ConsoleSecurityConfig` 必须在
  `/api/console/billing/**` 的 `PLATFORM_ADMIN` 之前把三个 `GET` 声明成 `authenticated()`；
  前端 `SubscriptionListView` / `InvoiceListView` 只读、路由无 `meta.admin`，订阅行「账单」按钮带
  `subscriptionId` 跳转账单页；查询不写审计；`OPEN` 在账单语境下前端单独映射为「待支付」
  （全局 `statusLabel('OPEN')` 是「待处理」）；设计取舍见 `docs/adr/0040-console-billing-lists.md`
- M34-1 逾期订阅宽限期收口：`PastDueClosureJob` 扫 `status='PAST_DUE'` 且 `updated_at <= cutoff`
  的订阅（`cutoff = asOf - grace-days`，默认 7 天），逐条 `cancel(asOf)` 转 `CANCELED`；
  「进入逾期时间」用 `updated_at`，不新增字段（`PAST_DUE` 期间扣款任务只返回 SKIPPED，不写该行）；
  `grace-days <= 0` 只统计不取消，Gauge `yichen.billing.past_due.due` 每轮末尾用
  `countPastDueBefore` 重算；取消不动账单（`OPEN` 保持，可人工收款）；
  `JdbcInvoiceRepository.findOpenDueBefore` 加 `JOIN subscription` 且 `s.status <> 'CANCELED'`，
  修掉已取消订阅的僵尸账单占满 `batch-size`——**不能收窄到 `ACTIVE`**：会漏掉 `TRIALING` 的试用期
  预扣账单，也会破掉「`PAST_DUE` 换卡后扣款成功自动恢复」；任务挂在 `SubscriptionBillingScheduler`，
  cron `yichen.billing.past-due.cron` 默认 `0 30 4 * * ?`；测试 4 例（`@BeforeEach` 用 jdbc 把残留
  `PAST_DUE` 置 `CANCELED` 保证计数可重复）；设计取舍见 `docs/adr/0039-past-due-closure.md`
- M33-2 订阅子树的商户级隔离：`ApiKeyFilter` 对商户密钥放行 `/api/subscriptions`、
  `/api/invoices`、`/api/payment-methods`（对账与调试仍限平台密钥）；是否受限以
  `MERCHANT_KEY_ATTRIBUTE` 为准而非 `merchantId` 是否为空（平台全局密钥也会带默认商户），
  解析收敛到 `ApiMerchantScope`；`BillingMerchantScope.requireOwned` 在用例层校验归属，
  越权与不存在统一 404；`SubscriptionApplicationService` / `InvoicePaymentService` /
  `PaymentMethodApplicationService` 新增带 `scopeMerchantId` 的重载，旧签名保留为不限商户；
  `SubscriptionRepository.findByCustomerId(customerId, merchantId, limit)` 在 SQL 里过滤；
  控制台 `GET /api/console/billing/charge-attempts` 对登录用户开放并按 `tenantScope` 切片，
  手动重扣仍 `PLATFORM_ADMIN`，前端重扣按钮按 `isAdmin` 隐藏；设计取舍见
  `docs/adr/0038-subscription-merchant-scope.md`
- M33-1 订阅的商户归属：`subscription.merchant_id`（V18，`NOT NULL DEFAULT 'MRC-DEFAULT'`，
  FK→`merchant` + `(merchant_id, created_at DESC)` 索引），账单与支付方式沿 `subscription_id`
  继承；`SubscriptionRepository.insert(subscription, merchantId)`（原 `insert` 变 default 方法）
  与 `findMerchantId`；`CreateSubscriptionCommand` 加 `merchantId`（7 参构造保留、为 null），
  商户只从 `ApiKeyFilter.MERCHANT_ATTRIBUTE` 取、不接受请求体自报；`chargeInvoice` 改为
  `invoice → subscription → merchant` 继承商户，取不到回落默认商户并 WARN；
  `Subscription` 聚合不加字段（同 ADR 0035 的 `payment_method_id` 取舍）；
  控制台扣款尝试页的商户切片与越权防护留给 M33-2；设计取舍见
  `docs/adr/0037-subscription-merchant-ownership.md`
- M32-2 扣款结果未知的只读回查：`PaymentGateway` 增加只读的
  `default Optional<ChannelCharge> queryCharge(orderNo)`（默认空＝渠道不支持，语义是「仍未知」，
  不是失败）；Stripe 用 `GET /v1/payment_intents/search?query=metadata['orderNo']:'PO-…'` 反查，
  `succeeded` 判成功、`canceled` 判失败、`requires_payment_method` 只有带 `last_payment_error` 才判失败、
  `processing` 与无记录保持未知；`ChargeUnknownResolveJob` 两段式：窗口内仍走重放（重放不可行时由
  `settleUnknownCharge` 内部回退回查），窗口外经 `findParkedUnknownCharges` 只做回查、永不重放；
  新增 `PaymentApplicationService.recoverUnknownCharge`、`PaymentOrderRepository.findParkedUnknownCharges`；
  `parked` Gauge 改为每轮处理完重算，回查收敛当轮归零；不新增计数器，仍计入 `unknown.succeeded/failed`；
  设计取舍见 `docs/adr/0036-charge-lookup-recovery.md`
- M32-1 扣款结果未知的自动收口：`payment_order` 新增可空 `payment_method_id`（V17，FK→
  `subscription_payment_method`）记住发起时用的支付方式；`ChargeCommand` 增加 `paymentMethodId`，
  `ChargeUnknownResolveJob` 扫 `invoice_id IS NOT NULL` + `PAYING` + 安静 10 分钟
  （`charge.resolve-after-seconds`）的单，按 24 小时窗口（`charge.resolve-window-seconds`，
  对应 Stripe 幂等键有效期）用**原单号、原金额、原 token、原幂等键**重放 `gateway.charge`
  确认结果：成功走 `applyNotification`（账本 + 账单 `PAID` + 订阅恢复），拒付走 `failCharge`，
  渠道再抛可重试异常保持 `PAYING`（`STILL_UNKNOWN`），缺支付方式记 `UNRESOLVABLE`；
  超窗口不重放，只以 Gauge `unknown.parked` 暴露悬置量。不做盲判失败：盲判会释放账单在途名额，
  存在「渠道已扣款却本地置失败 → 二次扣款」风险。cron `yichen.billing.charge-resolve-cron`
  默认每 10 分钟，与计费任务共用 `yichen.billing.scheduler-enabled`；设计取舍见
  `docs/adr/0035-charge-unknown-resolution.md`
- M31-3 扣款尝试与手动重扣：不新增表，`ConsoleQueryRepository.listChargeAttempts` 用
  `payment_order` join `invoice`（LEFT JOIN `subscription`）做只读模型，`ROW_NUMBER()` 给出
  同账单内尝试序号，支持按 `status` / `invoiceId` 过滤与倒序分页；`ChargeAttemptRetryService`
  只允许 `FAILED` 尝试、账单 `OPEN`、订阅未 `CANCELED`、有 `ACTIVE` 支付方式时重扣，
  幂等键 `PAY-<账单号>-M<n>`（与自动阶梯 `A<n>` 区分），不重置阶梯；控制台两个端点挂在
  `/api/console/billing/**` 且仅 `PLATFORM_ADMIN` 可访问，重扣写审计 `CHARGE_RETRY`，
  指标 `yichen.billing.charge.manual_retry`；前端 `/billing/charge-attempts` 页面；
  设计取舍见 `docs/adr/0034-charge-attempt-console-and-manual-retry.md`
- M31-2 订阅自动扣款：`PaymentGateway` 增加 `supportsCharge()` 与 `charge(ChargeRequest)`
  两个 default 方法（默认不支持，`fake` 按 token 前缀 `fail_` 模拟拒付，Stripe 走
  `PaymentIntent` + `off_session=true` + `confirm=true` + `Idempotency-Key`，402 视为业务失败）；
  `PaymentApplicationService.chargeInvoice` 复用「预占支付单 → 调渠道 → 事务内回写」两阶段，
  成功走 `applyNotification` 同一回写路径；可重试渠道异常把支付单留 `PAYING` 交对账，不换幂等键重扣；
  `SubscriptionChargeJob` 扫 `OPEN` 且 `due_at <= asOf + lead-seconds` 的账单，单批 `charge.batch-size`，
  尝试序号由 `payment_order` 中该账单 `FAILED` 数量推导（`PaymentOrderRepository.chargeFailureStats`），
  幂等键 `PAY-<账单号>-A<n>`，失败按 `charge.retry-delays-days`（默认 `1,3,5,7`，长度即重试次数）
  阶梯重试，耗尽把 `ACTIVE` 订阅转 `PAST_DUE`；`markInvoicePaid` 统一在账单付清时恢复
  `TRIALING` / `PAST_DUE` 订阅；cron `yichen.billing.charge-cron` 默认每小时第 5 分钟，
  指标 `yichen.billing.charge.*`；设计取舍见 `docs/adr/0033-subscription-payment-method-and-auto-charge.md`
- M31-1 订阅支付方式：`subscription_payment_method`（V16，只存渠道 token 与脱敏信息，
  部分唯一索引 `uk_payment_method_active` 保证同订阅最多一个 `ACTIVE`）；`PaymentMethod` 聚合
  仅 `ACTIVE → REVOKED`；`POST/GET /api/subscriptions/{id}/payment-methods` 与
  `DELETE /api/payment-methods/{id}`；绑定新方法在同一事务内吊销旧方法（绑定即替换），
  查询永不返回 token；渠道必须已在 `GatewayRegistry` 注册；设计取舍见
  `docs/adr/0033-subscription-payment-method-and-auto-charge.md`
- M30-3 账单收款与逾期：`payment_order.invoice_id`（V15，可空，FK→invoice）反向关联账单，
  部分唯一索引 `uk_payment_invoice_active` 保证同账单最多一张在途单；`POST /api/invoices/{id}/payments`
  在途单复用、账单非 `OPEN` 返回 409（`InvoiceNotPayableException`）；支付成功回调在同一事务内
  把 `OPEN` 账单回写 `PAID` 与 `paymentOrderId`，重复通知幂等；`InvoiceOverdueJob` 扫描
  `OPEN` 且 `due_at <= asOf` 的账单，只把 `ACTIVE` 订阅置 `PAST_DUE`（不改账单状态，可重跑），
  与计费任务共用 `yichen.billing.scheduler-enabled`，独立 `overdue-cron` 默认 03:00，指标
  `yichen.billing.overdue`、`overdue.failures`；设计取舍见 `docs/adr/0032-invoice-payment-and-overdue.md`
- M30-2 订阅计费任务：`SubscriptionBillingJob` 扫描 `ACTIVE` 且 `current_period_end <= asOf` 的订阅，
  按等长账期推进（`nextStart = 当前账期结束`，`nextEnd = nextStart + 当前账期长度`），推进后调用
  `InvoiceWriter` 按新账期出账（`OPEN`，`dueAt` 默认账期结束 + 7 天）；`cancelAtPeriodEnd` 的订阅在
  结束时间点直接转 `CANCELED` 且不再出账；`TRIALING` / `PAST_DUE` 不参与；重跑安全（账期推进后
  不再命中、出账由 `uk_invoice_period` 兜底），并发撞乐观锁计入 `skipped` 不重试；开关
  `yichen.billing.scheduler-enabled` 默认关闭，cron/时区/批量上限可配；指标
  `yichen.billing.advanced`、`invoices.issued`、`canceled`、`skipped`、`failures`；
  设计取舍见 `docs/adr/0031-subscription-billing-job.md`
- M30-1 订阅与账单落库及生命周期 API：`subscription` / `invoice` 两表（V14，含
  `uk_invoice_period` 唯一索引），`SubscriptionRepository` / `InvoiceRepository` 端口与 JDBC 实现
  按 `version` 乐观锁更新；`SubscriptionApplicationService` 提供创建（`TRIALING`）、查询、按客户
  列表、激活、取消、手动出账；REST 为 `/api/subscriptions**` 与 `/api/invoices/{id}`，已纳入
  API Key、限流与 CSRF 放行范围；订阅暂不挂商户，仅平台全局密钥可用；设计取舍见
  `docs/adr/0030-subscription-billing-scope.md`
- M29 可观测性闭环：新增 `BacklogMetrics` 采集退款卡单（数量、最老等待）与对账工单
  （`OPEN`/`RESOLVED` 数量、最老 `OPEN` 等待）；`PayMetrics` 增加 `yichen.webhook.enabled`，
  关闭 Webhook 时 Outbox 积压告警不再误报；`ActuatorSecurityFilter` 兼容 HTTP Basic
  （密码为运维密钥，用户名忽略），供 Prometheus `basic_auth` 抓取；compose 新增
  `observability` profile（Prometheus 3.17 + Grafana 13.4，端口仅绑 127.0.0.1），
  规则与面板在 `deploy/observability/`，说明见 `docs/operations.md`；设计取舍见
  `docs/adr/0029-observability-alerting.md`

- M37-1 套餐主数据：新表 `plan`（V19，`(merchant_id, code)` 唯一，`ACTIVE → ARCHIVED` 单向），
  `core.billing.Plan` / `PlanStatus` / `core.port.PlanRepository`（`list` 返回 `OwnedPlan` 投影，
  避免逐行取商户造成 N+1）、`JdbcPlanRepository`、`PlanApplicationService` + Impl、`api.PlanController`
  （`POST /api/plans`、`GET /api/plans`、`GET /api/plans/{id}`）与 `POST /api/subscriptions/from-plan`；
  金额是快照来源（建订阅时复制进订阅，改套餐不影响存量订阅），账期用 `period_days` 等长天数
  （自然月需重写账期算法，另开 ADR），`trial_days >= 1`（`Subscription` 要求 `trialEnd > createdAt`），
  只有 `ACTIVE` 套餐能建新订阅，`ARCHIVED` 与同商户重复 `code` 均 409；套餐归商户，商户密钥只能看/用
  本商户套餐，越权统一 404；`/api/plans` 已并入 `ApiKeyFilter` 保护与商户放行前缀、限流前缀，
  并在 `ConsoleSecurityConfig` 的 CSRF 忽略清单里（否则开放 API 的 POST 会被 CSRF 拦成 403）；
  控制台页面与归档入口留给 M37-2；设计取舍见 `docs/adr/0043-plan-catalog.md`

- M37-2 控制台套餐管理：独立 `ConsolePlanController`（`/api/console/plans`），`GET` 分页只读投影
  （`ConsoleQueryRepository.listPlans`，不往 `PlanRepository` 端口塞分页）、`POST` 创建（归属取
  `ConsoleSupport.tenantScope`，管理员可在 body 指定 `merchantId`，不指定落默认商户）、
  `POST /{planId}/archive` 调新增的 `PlanApplicationService.archivePlan`（先 `BillingMerchantScope.requireOwned`
  做归属校验，越权与不存在统一 404，再走 `Plan.archive` 状态机，已归档再归档 → 400）；
  两个写入口写审计 `PLAN_CREATE` / `PLAN_ARCHIVE`（控制台动作统一留痕，与开放 API 不审计的取舍分开）；
  领域与表结构零改动，不做套餐编辑（改价需价目版本化，走归档 + 新建）；前端套餐页留到 M37-3；
  设计取舍见 `docs/adr/0044-console-plan-admin.md`

- M37-3 控制台套餐页面：新增 `/billing/plans` 路由与侧边「套餐」菜单（`Goods` 图标），
  `PlanListView.vue` 提供分页列表（状态筛选、编码/名称、价格、账期与试用天数、归属商户、创建时间）、
  「新建套餐」对话框（表单按元填写、提交时 `Math.round(元 × 100)` 转成分，`trialDays` 默认 14）与
  行内「归档」（`ElMessageBox.confirm`，仅 `ACTIVE` 行显示）；套餐语境下单独映射 `ACTIVE → 在售`、
  `ARCHIVED → 已归档`（全局 `statusLabel('ACTIVE')` 是「正常」，与订阅语境冲突，同 ADR 0040 的 `OPEN` 处理）；
  `api/types.ts` 加 `Plan` / `PlanQuery` / `CreatePlanInput`，`api/console.ts` 加 `listPlans` / `createPlan` /
  `archivePlan`；`PlanListView.spec.ts` 5 例（首屏分页、状态筛选、确认归档、已归档无按钮、元转分提交）

- M38-1 控制台订阅与账单详情：`ConsoleQueryRepository` 加 `findSubscriptionDetail`（主表按租户过滤，
  命中后取 `ACTIVE` 支付方式、账单统计与最近记录）与 `findInvoiceDetail`（`invoice` join `subscription`
  一次取齐，再补该账单全部扣款尝试）；新增 `ConsoleViews.SubscriptionDetailView` / `PaymentMethodSummary` /
  `BillingStats` / `InvoiceDetailView`（带 `withChargeAttempts` 补链）/ `SubscriptionBrief`；
  `ConsoleBillingController` 加两个 GET，未命中抛 `ResponseStatusException(404)`；**安全配置关键**：
  `ConsoleSecurityConfig` 原有 `GET /api/console/billing/subscriptions` 是精确匹配，`/{id}` 会落到
  `/api/console/billing/**` 的 `PLATFORM_ADMIN`，必须把 `subscriptions/*`、`invoices/*` 两个 GET 并列声明为
  `authenticated()` 且排在 `/**` 之前；支付方式只出 `provider` / `brand` / `last4` / `expMonth` / `expYear` /
  `status`，永不返回 token；详情片段用服务端常量 `DETAIL_RECENT_LIMIT=5` 截断；测试 4 例（脱敏与统计、
  尝试链与序号、商户本商户可读而越权 404、未登录 401）；设计取舍见 `docs/adr/0045-console-billing-detail.md`

- M38-2 控制台订阅与账单详情页：新增 `billing/subscriptions/:subscriptionId`、
  `billing/invoices/:invoiceId` 两条路由与 `SubscriptionDetailView.vue` / `InvoiceDetailView.vue`；
  订阅页展示账单统计（总数/待支付/已支付/已作废/失败扣款）、订阅信息、支付方式卡（`visa **** 4242`、
  `12/2030`，未绑定给出「自动扣款会跳过」提示）与最近账单、最近扣款尝试两张表；账单页展示账单本体
  （含签发/收款/作废原因）、来源订阅摘要与该账单全部扣款尝试（正序、带序号与失败原因）；
  订阅列表与账单列表的单号做成链接点入详情，详情页带返回链路，账单号→账单详情、支付单号→支付详情、
  订阅号→订阅详情互跳；`api/types.ts` 加 `PaymentMethodSummary` / `BillingStats` / `SubscriptionOverview` /
  `SubscriptionBrief` / `InvoiceOverview`（不复用 M36 的 `SubscriptionDetail` / `InvoiceDetail`，
  那两者是写操作返回值，字段不同），`api/console.ts` 加 `getSubscriptionDetail` / `getInvoiceDetail`；
  两个 spec 共 9 例（脱敏与统计、未绑定提示、跳转、失败空态、尝试链正序、订阅摘要）

- M39-1 套餐价目版本化：新表 `plan_price`（V20，`(plan_id, version_no)` 唯一 + 部分唯一索引
  `uk_plan_price_active` 保证同套餐只有一个在售价，迁移为存量套餐回填 v1），`core.billing.PlanPrice` /
  `PlanPriceStatus`（`ACTIVE → RETIRED` 单向）、`PlanRepository` 扩展 `findActivePrice` / `listPrices` /
  `insertPrice` / `retirePrice` / `nextPriceVersion`（`OwnedPlan` 加 `activePrice`，列表 SQL LEFT JOIN
  在售价）、`Plan.reprice` 只改投影；`PlanApplicationServiceImpl.createPlan` 同事务写 v1 价目，
  新增 `addPrice`（退役旧版 + 插新版本 + 同步 `plan` 投影）与 `listPrices`，归档后改价 / 币种变更 /
  新价与现价相同均 409（`PlanRepriceRejectedException`）；`PlanDetail` 加 `priceId` / `priceVersion` /
  `priceEffectiveFrom`；订阅新增 `plan_price_id`（V20，可空 FK，只在表上不进聚合），
  `SubscriptionRepository.insert(subscription, merchantId, planPriceId)`，按套餐建订阅抄**在售价目**并记来源，
  价目缺失时回退套餐投影并 WARN；**续费出账仍按 `subscription.amount()` 快照，`SubscriptionBillingJob`
  零改动**；REST 为 `POST /api/plans/{id}/prices` 与 `GET /api/plans/{id}/prices`；测试 core 5 例 +
  集成 7 例；设计取舍见 `docs/adr/0046-plan-price-versioning.md`

- M39-2 控制台价目历史与改价：`ConsolePlanController` 加 `GET /api/console/plans/{planId}/prices`
  （`limit` 默认 50，版本倒序）与 `POST /api/console/plans/{planId}/prices`（201，body
  `ConsoleViews.AddPlanPriceConsoleRequest`，审计 `PLAN_REPRICE`），都复用 `PlanApplicationService`
  的 `listPrices` / `addPrice` 并传 `ConsoleSupport.tenantScope(user)`，越权与不存在统一 404；
  **安全配置无需改动**——`/api/console/**` 已是 `authenticated()`，`/api/console/plans` 没有独立签名；
  前端 `PlanListView` 操作列加「价目」「改价」（仅 `ACTIVE`），价目抽屉展示版本、价格、生效/退役时间与
  状态（`ACTIVE → 在售`、`RETIRED → 已退役`，不再复用全局 `statusLabel`），改价对话框预填当前价、
  按元换算提交、币种沿用套餐原币种，成功后同时刷新抽屉与列表；`api/types.ts` 加 `PlanPrice` /
  `AddPlanPriceInput` 并给 `Plan` 补 `priceId` / `priceVersion` / `priceEffectiveFrom`，
  `api/console.ts` 加 `listPlanPrices` / `addPlanPrice`；测试 `ConsolePlanPriceIntegrationTest` 4 例 +
  `PlanListView.spec.ts` 3 例

- M40-1 存量订阅迁移到新价目：`plan_price_migration`（批次）+ `plan_price_migration_item`（逐订阅
  前后金额）两张只增不改的台账表（V21，app 层 `PlanPriceMigrationRepository` 手写 SQL，不进 core 端口）；
  `Subscription.reprice(Money)` 只换金额快照，**不动账期、状态与 `updatedAt`**（`updatedAt` 被
  `PastDueClosureJob` 当「进入逾期时间」，ADR 0039），只允许 `TRIALING` / `ACTIVE`；
  `SubscriptionRepository` 加 `findMigratable` / `countMigratable`（同商户同 `plan_code`、状态在
  TRIALING/ACTIVE、`plan_price_id = 来源` 或「来源为空且金额等于来源价」）/ `updatePrice`（只写
  `amount_minor` 与 `plan_price_id`，`updated_at` 保持原值，`version + 1`）；
  `PlanPriceMigrationServiceImpl.migrate` 同事务校验（套餐在售、来源已退役、目标必须是在售价、两者不同
  且币种一致）、逐条乐观锁冲突计 `skipped` 并继续、**先落批次再落 item**（item 有指向批次的 FK）、
  返回 `{migrated, skipped, remaining}`；`PlanPriceMigrationRejectedException` → 409；
  控制台端点 `POST /api/console/plans/{planId}/price-migrations`（`ConsoleViews.MigratePlanPriceConsoleRequest`，
  审计 `PLAN_PRICE_MIGRATE`）；**已出账单不重开、不按天折算**，要让当期生效走「作废 + 重新出账」人工路径；
  默认 `limit` 200 / 上限 1000，重复调用幂等；测试 core 4 例 + 迁移集成 5 例 + 控制台 1 例；
  设计取舍见 `docs/adr/0047-plan-price-migration.md`

- M40-2 控制台迁移入口与批次历史：`GET /api/console/plans/{planId}/price-migrations`（`limit` 默认 20、
  上限 200，创建时间倒序）在 `PlanPriceMigrationRepository.listByPlan` 里 join `plan_price` 取来源与目标
  版本号，`PlanPriceMigrationService.listMigrations` 先按 `plans.findMerchantId` 做归属校验（越权与不存在
  统一 404）再映射 `MigrationBatchView`，只读不写审计；前端 `PlanListView` 价目抽屉新增「迁移历史」表格与
  页脚「迁移到在售价」按钮（仅套餐 `ACTIVE` 且存在 `RETIRED` 版本时出现），迁移对话框选来源已退役版本
  （默认预选最老一版）、目标固定在售价目、`limit` 默认 200，成功后 toast 显示迁移/跳过/剩余并把价目、
  迁移历史与套餐列表一起刷新；`api/types.ts` 加 `PlanPriceMigrationBatch` / `MigratePlanPriceInput` /
  `PlanPriceMigrationResult`，`api/console.ts` 加 `listPlanPriceMigrations` / `migratePlanPrices`；
  测试 `ConsolePlanPriceIntegrationTest` 6 例（新增空历史 `[]`、历史内容、越权 404、未登录 401）+
  `PlanListView.spec.ts` 9 例（新增抽屉同时拉批次、预选 v1 提交参数、提交后刷新）

- M41-1 控制台换卡入口：`POST /api/console/billing/subscriptions/{subscriptionId}/payment-method`，
  直接复用 `PaymentMethodApplicationService.bind`（同一事务吊销旧 `ACTIVE` + 插新，部分唯一索引兜底），
  不新增第二套绑定逻辑、不改领域与表结构；`PaymentMethodApplicationService.detail(id, scope)` 提供
  单条脱敏详情；`ConsoleViews.BindPaymentMethodRequest` 字段与开放 API 完全一致（`provider` / `token` /
  `brand` / `last4` / `expMonth` / `expYear`），`provider` 必须已注册（400），商户用户只能给本商户订阅换卡
  （越权 404）；审计 `PAYMENT_METHOD_BIND`，detail 只写渠道与 `brand **** last4`，**token 不进响应也不进审计**；
  `ConsoleSecurityConfig` 把该 POST 并入 M36-1 那组 `authenticated()`（排在 `/api/console/billing/**` 的
  `PLATFORM_ADMIN` 之前）；控制台只绑定不解绑（解绑仍走开放 API）。前端 `SubscriptionDetailView` 支付方式
  小节头加「换卡」（未绑定时为「绑定支付方式」）与对话框（渠道可填、token password、卡组织、后四位、
  有效期月年，提交后清空 token 并重新拉详情），新增 `.section-head` / `.rebind-expiry` 样式；
  `api/types.ts` 加 `BindPaymentMethodInput` / `PaymentMethodDetail`，`api/console.ts` 加
  `bindSubscriptionPaymentMethod`；测试 `ConsolePaymentMethodRebindIntegrationTest` 3 例（绑定即替换与
  审计脱敏、商户切片与 400/404、未登录 401——未登录用例要先取 CSRF，否则会被 CSRF 拦成 403）+
  `SubscriptionDetailView.spec.ts` 6 例（新增换卡提交与按钮文案）；设计取舍见
  `docs/adr/0048-console-payment-method-rebind.md`

- M48-1 停滞原因到动作的闭环：纯前端，**后端零改动**。`ChargeAttemptView` 操作列按 `stallReason` 给一个
  主按钮：`PAUSED` → 「恢复订阅」（`resumeSubscription`，二次确认文案说明账期顺延不补账；商户自助，
  与「重扣」仅 `PLATFORM_ADMIN` 的不对称是刻意的——恢复不动钱）；`NO_PAYMENT_METHOD` → 「去绑卡」
  （`router.push({name:'subscription-detail', query:{rebind:'1'}})`，详情页 `onMounted` 拉完详情后判断该参数
  调既有 `openRebind()` 预填，**只开对话框不提交**，token 仍人工输入）；`EXHAUSTED` 保留「重扣」；
  `RETRY_WAIT` / `IN_FLIGHT` 只给灰字，`canRetry` 一并排除这四种原因（不让前端绕过任务节奏）；
  spec +3（恢复确认后调用并刷新、去绑卡带参跳转、等待/在途无按钮）+ 详情页 `?rebind=1` 自动开框 1 例；
  设计取舍见 `docs/adr/0061-stall-reason-action.md`
- M48-2 扣款停滞概览：`GET /api/console/billing/charge-attempts/summary` 只统计 `OPEN` 且至少有一条扣款尝试的
  账单，**一张账单只落一个桶**（同一账单的多条失败单不放大「耗尽」），按 `stallReason` 给账单数与金额合计；
  一条 SQL 取每张账单的五个标量（`COUNT(*) FILTER` 两种状态 + `EXISTS` 取 `ACTIVE` 支付方式），原因折叠仍交给
  `ChargeStallReasonResolver`，SQL 里不复制优先级；五个原因按枚举顺序固定全量返回（0 也在），前端卡片布局稳定；
  `ConsoleViews` 加 `ChargeStallBucket` / `ChargeStallSummaryView`；**安全配置必须显式补**
  `/api/console/billing/charge-attempts/summary`——`charge-attempts` 那条是精确匹配，不补就会落到
  `/api/console/billing/**` 的 `PLATFORM_ADMIN` 让商户用户 403（同 ADR 0045 的坑）；金额沿用 ADR 0056 口径不拆币种；
  前端扣款尝试页顶部加「全部停滞 + 五个原因」六块数字，卡片只展示不做点击过滤（原因不是表列）；
  测试 `ChargeStallSummaryIntegrationTest` 4 例（缺卡/耗尽/暂停各落一桶且金额对、等待重试单例、商户切片、未登录 401）
  + `ChargeAttemptView.spec.ts` +1；分桶断言踩坑：SQL 拼接时 `:merchantId` 后直接跟 `GROUP BY` 会变成参数名
  `merchantIdGROUP`，聚合子句前必须留空格（text block 拼接尤其容易漏）；
  设计取舍见 `docs/adr/0062-charge-stall-summary.md`
- M65-1 月度对账单批量出单：`POST /api/console/settlements/monthly/statements/batch`（**只给
  `PLATFORM_ADMIN`**，跨商户动作，商户用户走单份，`ConsoleSecurityConfig` 的 admin 组必须显式加这条 POST）。
  纯编排不重写口径：把 `SettlementMonthStatementServiceImpl.generate` 的整段逻辑抽成
  `SettlementMonthStatementGenerator`（`@Service`，`@Transactional` 在 `generate` 上，返回
  `Outcome(detail, created)` 以区分新建/复用），批量逐户调用它——**不能在同一 bean 内自调用
  `generate`，那会绕过 Spring 代理变成整批一个事务**；不传 `merchantIds` 时用
  `SettlementMonthlyQuery.merchantIdsWithActivity` 枚举当月该币种有资金流的全部商户（复用月报同一段
  UNION ALL 归月 SQL，`ORDER BY merchant_id`），显式列表 `LinkedHashSet` 去重保序、空白忽略、全空 400；
  逐户四态 `CREATED`/`REUSED`/`SKIPPED`/`FAILED`，`SettlementRejectedException → SKIPPED`、其它
  `RuntimeException → FAILED`（消息 `类名: message`），整批不因某一家失败而失败；显式传入的商户只要
  有一户不存在就**整体 404**（控制器逐个 `ConsoleAdminRepository.merchantExists`，与单份生成一致）；
  上限 500 户（枚举与显式列表共用 `limit` 1..500，超出 400）；不引入批次表，审计一条
  `SETTLEMENT_MONTH_STATEMENT_BATCH`，targetId 为 `月份/币种`、detail 写五个计数；
  前端 `SettlementListView` 月报抽屉的「月度对账单」小节加「批量出单」（`v-if="isAdmin"`）与结果对话框
  （留空即全量、逗号或换行分隔商户号、逐户结论表带跳过/失败原因）；测试
  `SettlementMonthStatementBatchIntegrationTest` 5 例（枚举全部商户出单+再跑全 REUSED、显式列表与无资金流
  SKIPPED、不存在商户整体 404、商户用户 403/未登录 401、limit 越界与缺 month 400）+ `SettlementListView.spec.ts`
  3 例（商户用户看不到按钮、留空提交与结论表、商户号拆分）；设计取舍见
  `docs/adr/0101-settlement-month-statement-batch.md`
- M65-2 月度对账单批量打包下载：`GET /api/console/settlements/monthly/statements/export.zip`
  （`month`、`currency` 必填，`merchantId` 仅管理员收窄，商户用户传别人的号被登录态切片覆盖），
  响应 `application/zip`，文件名 `settlement-month-statements-<month>-<currency>.zip`。包内 `index.csv`
  打头（`单据号,商户号,月份,币种,净额(分),事件数,生成时间,文件名`，带 BOM；**不写商户名**——快照里不存
  商户名，归属只认 `merchantId`，同 ADR 0096/0100），后跟每单 `<单据号>_<商户号>.csv`；单份 CSV 直接复用
  控制器的 `toCsv(Detail)`，包里的那份与 `GET /month-statements/{id}/export.csv` 逐字节一致。
  **每商户只打最新一份**：`statements.list(...)` 本身 `generated_at` 倒序，`LinkedHashMap.putIfAbsent`
  取首条即最新，同月冲红补发产生多份时历史版本不进包（包里出现同期两个数字是事故）；
  币种必填不混币（索引金额无币种前缀）；空集 `NoSuchElementException → 404`、商户去重后达到
  `MAX_BUNDLE_SIZE=200` 即 400（“按商户收窄”）；只读但记一条审计 `SETTLEMENT_MONTH_STATEMENT_EXPORT`
  （targetId `月份/币种`，detail 写份数与范围）；同步 `ByteArrayOutputStream + ZipOutputStream`
  组装字节数组，不落临时文件、不加批次表、不做异步；`openapi.yaml` 路径 103 → 104；前端
  `downloadMonthStatementBundle(month, currency, merchantId?)`（blob 下载）+ 月报抽屉
  「打包下载」按钮（管理员与商户都可见，商户侧不带 `merchantId`）；测试
  `SettlementMonthStatementExportBundleIntegrationTest` 5 例（多商户索引与包内文件名、只打最新一份、
  包内 CSV 与单份导出一致、商户切片与未登录 401、空集 404 与缺币种 400）+ `SettlementListView.spec.ts`
  2 例；设计取舍见 `docs/adr/0102-settlement-month-statement-export-bundle.md`
- M66-1 月度对账单出单覆盖概览：`GET /api/console/settlements/monthly/statements/coverage`
  （`month`、`currency` 必填，`merchantId` 可选收窄，`limit` 默认 200）把「这个月该出的单」与「已经出了的单」
  摆在同一张表。**口径完全复用、不写第三套规则**：应有单 = `SettlementMonthlyQuery.merchantIdsWithActivity`
  （与月报、M65-1 批量枚举同一段归月 SQL），已出单 = `SettlementMonthStatementRepository.list(null, month,
  currency, limit)`（与列表同一段查询），端点只做对齐，不判金额、不重新归月——口径漂移会让这张表变成第四个
  版本的真相；实现落在 `SettlementMonthStatementServiceImpl.coverage(...)`，零新增依赖注入。
  一行一商户四态 `MISSING` / `MULTI_VERSION` / `EXTRA` / `COVERED`，`rank()` 给出排序
  （缺失 0 → 多版本 1 → 额外 2 → 已覆盖 3），同类按 `merchantId`，第一屏即待办。
  **空集 200 + 计数全 0、不学打包 404**：包里没东西可给所以 404，覆盖空表本身就是答案；
  `truncated = activity.size() >= limit || issued.size() >= limit`，截断比 400 有用但不假装完整；
  只读不动状态，**不写审计**（审计记动作不记浏览，与 M65-2 打包「取走 N 份对外单据」性质不同）。
  只给 `PLATFORM_ADMIN`（`ConsoleSecurityConfig` 的 admin 组，与 `.../batch` 同级），商户用户 403。
  `openapi.yaml` 路径 104 → 105 + `SettlementMonthStatementCoverageRow` /
  `SettlementMonthStatementCoverageView` 两个 schema；前端 `getMonthStatementCoverage(query)` + 月报抽屉
  「出单覆盖」按钮（仅管理员）与对话框（六块计数 + 明细，`COVERAGE_STATUS_LABELS` 在展示层映射
  `MISSING 缺失` / `MULTI_VERSION 多版本` / `EXTRA 额外` / `COVERED 已覆盖`）；测试
  `SettlementMonthStatementCoverageIntegrationTest` 5 例（缺失与已覆盖并列且缺失在前、多版本取最新、
  额外单（造数要 `refundToZero` 把 `refunded_minor = paid_minor`——`merchantIdsWithActivity` 是
  `DISTINCT merchant_id` 且 SETTLE 分支只看 `settled_at` 区间与 `net_minor > 0`、不按 status 过滤，
  冲红批次 `settled_at` 仍是 now、净额仍 > 0，所以「冲红」造不出 EXTRA）、空月全 0、403/401/缺币种 400）
  + `SettlementListView.spec.ts` 2 例；设计取舍见 `docs/adr/0103-settlement-month-statement-coverage.md`
- M66-2 覆盖表到动作的闭环：纯前端，**后端与契约零改动**（复用 M66-1 的 coverage 与 M65-1 的 batch、list）。
  按 `statementCount` 而不是状态枚举分配按钮——「有没有单」才是物理前提：`statementCount = 0 && expected`
  （即 `MISSING`）给「补出单」，`statementCount > 0`（`COVERED`/`MULTI_VERSION`/`EXTRA`）给「看版本」，
  `EXTRA` 也给是因为它有单没资金、运营要能解释它。**补出单走批量端点、`merchantIds` 只带这一户**，
  与一次真正的批量出单同一段代码、同一份四态结论：**`skipped` 不是成功**——批量口径说这户此刻没有可出账
  净额、与覆盖表的 `MISSING` 打架，是口径漂移的信号，界面给 `ElMessage.warning`「…不一致，先看月报」而不是
  success，`failed` 给 error。动作后 `Promise.all([loadMonthStatements(), refreshCoverage()])` **两个都重拉**，
  不拿旧行改状态糊过去（覆盖是此刻视图，ADR 0103 决策 5）。**看版本就地展开**：`versionMerchantId` 记录当前户，
  表格下方渲染该户该月该币种的单据小表（`listMonthStatements({merchantId, month, currency, limit})`），
  再点同一户收起；不跳月报抽屉的单据列表——那里 `loadMonthStatements` 的 `merchantId` 取自月报筛选器，
  改它会连带把月报视图也改了。`refreshCoverage()` 里要顺手处理「展开的那户已不在表里」→ 收起，
  避免看到别的月份的版本；`repairingMerchantId` 同一时刻只放一个请求飞，其余行按钮 `disabled`。
  不给冲红/作废/删除：覆盖表是「还差谁」的视图，把它做成处置台会牵出权限、并发与撤销。测试
  `SettlementListView.spec.ts` 3 例（单户提交与两处重拉、`skipped` 给 warning 且不报 success、
  看版本展开与收起且 `monthlyMock` 调用次数不变）；设计取舍见 `docs/adr/0104-coverage-actions.md`
- M67-1 月度对账单与当期口径的漂移自检：`GET /api/console/month-statements/{statementId}/drift`
  （ADR 0105）。月报是查询、月度对账单是快照，批次事后冲红会让两者分叉——这是快照存在的意义，但此前没有任何
  页面能回答「这份单和现在的月报差在哪」。端点只读：重算当期同口径现值与快照逐项比，**不回写快照、不写审计**。
  **三态**：`MATCH`（六项全等，`fields` 空数组）/ `DRIFT`（当期仍有该币种事件但数字变了，逐项给 `stored` 与
  `current`）/ `GONE`（当期该商户该月该币种已无任何事件，`current` 为 `null`）。**比六项且只列不一致的**：
  `settledCount` / `settledMinor` / `reversedCount` / `reversedMinor` / `netMinor` / `eventCount`
  （`current.eventCount = bucket.settledCount() + bucket.reversedCount()`）。**区间取快照里的
  `monthStart` / `monthEndExclusive`**、不从 `month` 重推（月长或时区配置变更后会算出相邻区间），时区取当前
  `yichen.reconciliation.zone`，重算复用 `monthlyQuery.report(...).totals()` 里同币种的 `Bucket`，不在
  自检里另写一段归月 SQL。领域记录 `DriftField` / `DriftTotals` / `Drift` 放在 `SettlementMonthStatement` 内，
  服务契约加 `drift(statementId, scopeMerchantId)`，`detail` 与 `drift` 共用抽出的私有
  `requireStatement(statementId, scopeMerchantId)`（越权与不存在统一 404）；权限沿用
  `/api/console/month-statements/**` 的 `authenticated()`，**安全配置零改动**。契约 openapi 加
  `SettlementMonthStatementDriftTotals` / `...DriftField` / `...DriftView` 三个 schema（`current` 用
  `allOf + nullable: true` 表达可空对象），paths 105 → 106。测试
  `SettlementMonthStatementDriftIntegrationTest` 4 例（MATCH 且两次查询一致、冲红后 DRIFT 且差异集恰为
  `reversedCount`/`reversedMinor`/`netMinor`/`eventCount`、全额退款归零后 GONE、权限切片 200/404/401/404），
  连跑两次同断言确认只读；设计取舍见 `docs/adr/0105-month-statement-drift.md`
- M67-2 漂移自检的控制台呈现：纯前端，**后端与契约零改动**（复用 M67-1 的 drift 端点）。入口挂在月报抽屉
  月度对账单表格的操作列（与「下载 CSV」并列），**一次一份、不做「全部自检」**——每份单都要重算一段归月
  聚合，几十份就是几十次全表扫描，而运营真正要处理的是「我发现这一份不对」。用**对话框**（标题「口径自检」）
  而非抽屉或行内展开：抽屉在本页已承载月报，行内展开会让表格高度随结论反复跳动，而结论本身是「三态之一
  + 至多六行差异」。三态呈现：`MATCH` 只给成功条**不渲染差异表**（同等数字并排两遍没有信息量）；`DRIFT`
  给警示 + 三列表（`项目` / `单据` / `当期`），只列 `fields` 里出现的项，金额走 `formatAmount(minor, currency)`、
  笔数出整数，字段名映中文（`DRIFT_FIELD_LABELS`，未知字段回退原名，后端加项前端不崩），**不画方向箭头**；
  `GONE` 给红色警示 + 「单据本身仍然有效」的说明。**不放写按钮**：补发与否取决于商户是否已收到旧单，
  处置走月报里的重新生成。打开即查、`@closed` 清空（防下次打开闪上一份的结论）；`driftStatementId` 记当前单号
  让按钮只在该行转圈，`driftLoading` 为真时直接 return，防连点并发。`api/types.ts` 加
  `SettlementMonthStatementDriftTotals` / `...DriftField` / `...DriftView`，`api/console.ts` 加
  `getMonthStatementDrift`；测试 `SettlementListView.spec.ts` 3 例（MATCH 无差异表、DRIFT 四行且金额格式化
  与「出账笔数」不出现、GONE 红色警示无差异表），对话框一律按 `title === '口径自检'` 定位；设计取舍见
  `docs/adr/0106-statement-drift-console.md`
- M68-1 整月漂移体检：单份自检一次一份，月底出了四十份单、隔两周有人补退款冲红后，「哪几家数变了、
  有没有整批被冲光」逐份点四十次不现实。新增
  `GET /api/console/settlements/monthly/statements/drift-scan?month=&currency=[&merchantId=]&limit=`（ADR 0107），
  响应为四计数 `scanned`/`matched`/`drifted`/`gone` + 只含异常的行 `rows`（复用既有
  `SettlementMonthStatementDriftView`，体检一行与单份自检同构，前端可共用渲染）。**只扫「已经出了的单」**，
  不碰「该出没出」（那是 coverage 职责）。**比对逻辑只写一份**：从 `drift(...)` 抽出私有
  `compare(SettlementMonthStatement, List<Bucket>)`，`drift` 改为 `requireStatement` + 取 totals 再
  `return compare(...)`，避免两处口径各自演化。**同一商户多版本单共享一次重算**：按
  `(merchantId, monthStart, monthEndExclusive)` 走 `Map.computeIfAbsent`，一份单一次归月聚合。排序
  `GONE`(0) 在 `DRIFT`(1) 前、同类按 merchantId 与 statementId。**只给平台管理员**，沿用 coverage 的
  controller 层门（`tenantScope != null` 抛 `AccessDeniedException` → 403），**安全配置零改动**；只读、
  不写审计、不改快照、不自动补发；不做定时任务（多久跑、要不要告警、指标怎么切尚无答案）；
  `limit` 默认 200、上限即 `MAX_LIST_LIMIT=200`，达上限 `truncated=true` 不报错。契约 paths 106 → 107
  （新增 1 个 schema `SettlementMonthStatementDriftScanView`，`rows` 元素 `$ref` 既有 drift view）。测试
  `SettlementMonthStatementDriftScanIntegrationTest` 5 例（全等只计数不出行、冲红 DRIFT + 全退 GONE 且
  GONE 在前并与单份自检逐字段相等、多版本各占一行且旧版 DRIFT 新媒体版 MATCH 而两者当期数字一致、
  limit 截断标 `truncated`、商户 403 / 匿名 401 / 缺币种与 limit 0 与 201 各 400）；每例各用一个币种隔离
  （`BVH`…`BVL`），因为体检按「月份 + 币种」全量扫；设计取舍见 `docs/adr/0107-month-statement-drift-scan.md`
- M68-2 整月漂移体检的控制台呈现：纯前端，**后端与契约零改动**（复用 M68-1 的 drift-scan 端点）。入口在月报
  抽屉按钮条、与「出单覆盖」并列（`v-if="isAdmin"`，后端本来也只放管理员，前端隐藏是体验不是权限），
  **沿用月报已选的月份与币种、不另设筛选器**（这个抽屉已有月份/币种/商户三个输入，再加一份会让人搞不清谁管谁）。
  对话框标题「漂移体检」：顶部四块计数 `扫描单据`/`一致`/`漂移`/`已消失`（0 也显示，布局稳定），
  `已消失` 红、`漂移` 橙，与后端排序同一套优先级；正文只列异常行（一致的只体现在计数里），
  「差异」列用 `scanSummary` 报前三个字段名 + 总数（复用 ADR 0106 的 `DRIFT_FIELD_LABELS`，未知字段回退原名），
  `GONE` 行摘要位写「当期已无事件」。**行内「自检」先关体检再开自检**，靠新抽的
  `openDriftById(statementId)` 与单据行共用同一段取数与渲染——不在体检里叠第二层对话框：两层遮罩下关掉上层
  会回到一个已经过时的列表，而体检结论只在该次扫描那一刻成立；重扫只读无副作用，代价可接受。
  `truncated=true` 时顶部给「只扫了前 200 份，还有没扫到的」+「没列出来不等于没问题」；`limit` 不暴露给前端
  （后端默认即上限 200）。`@closed="resetScan"` 打开即查、关闭即清，`scanLoading` 为真时直接 return 防连点。
  `api/types.ts` 加 `SettlementMonthStatementDriftScan`，`api/console.ts` 加 `getMonthStatementDriftScan`；
  新增样式 `.scan-body`/`.scan-counts`/`.scan-count`(`-drift`/`-gone`)/`.scan-count-value`/`.scan-count-label`/`.scan-scope`；
  测试 `SettlementListView.spec.ts` 5 例（四块计数 + GONE 在前 + 摘要文案、全部一致只给成功条不出表、
  `truncated` 提示、点行进自检且体检 `modelValue=false` 与自检 `true`、商户用户看不到入口），
  前端 216 → **221**；设计取舍见 `docs/adr/0108-drift-scan-console.md`
- M71-1 普通支付单悬置的渠道回查：ADR 0035/0036 的收口只扫 `invoice_id IS NOT NULL`（订阅扣款，有幂等键可重放），
  普通支付（开放 API 创建、自带收银台）停在 `PAYING` 之后没人管——渠道已收款但出站 webhook 丢了，本地永远
  `PAYING`、账上没有这笔钱、退款也无从发起；对账救不了，因为工单 `resolve` 只改工单状态、不动支付单。
  新增 `PaymentRecoverJob` + `PaymentRecoverScheduler`（独立 `yichen.payment.recover.enabled` 默认关、
  独立 cron，**刻意不挂 `SubscriptionBillingScheduler`**——关掉计费不该连带关掉支付兜底）：扫
  `invoice_id IS NULL AND status='PAYING' AND provider IS NOT NULL`，与扣款收口按 `invoice_id` 严格互斥，
  安静 `recover.after-hours`（默认 24）后调 `payments.recoverUnknownCharge` **只读回查、绝不重放**——
  普通支付的渠道创建是 `CreateRequest(orderNo, amount, subject, null, null)`，**幂等键为空**，重放等于二次下单；
  超过 `recover.window-days`（默认 7）只计 Gauge `yichen.payments.recover.parked` + WARN 交人工。
  收口复用 `applyNotification`（账本 + Outbox + 指标；`invoice_id` 为空时账单回写自动跳过，渠道回调路径早已证明安全）。
  **不回写 `updated_at`**——它是「安静多久」的判据，touch 一次会让单永远停在下界附近反复入选。
  仓储加 `findRecoverablePayments(updatedAtOrBefore, updatedAtOrAfter, limit)` 与 `countRecoverableParked(before)`。
  指标单独一组 `yichen.payments.recover.*`，不与 `billing.charge.unknown.*` 混用（前者是 webhook 丢了，
  后者是自动扣款抖动，处置动作不同）。测试 `PaymentRecoverJobIntegrationTest` 5 例（回查成功补账本+Outbox、
  太新不入选、渠道无记录保持且不动 `updated_at`、有 invoice 的不入选、超窗口只计 parked，app **482 → 487**）；
  设计取舍见 `docs/adr/0112-payment-parked-recovery.md`
- M71-2 悬置支付单的控制台可见面与手动回查（ADR 0113）：后端三处——`ConsoleQueryRepository.listPayments`
  加 `stalledBefore` 重载并把原 7 参签名转委托，`appendStalled` 的四个条件（`status='PAYING'` /
  `invoice_id IS NULL` / `provider IS NOT NULL` / `updated_at <= :stalledBefore`）与 `PaymentRecoverJob`
  候选查询**逐字一致**，`countStalled` 两条 COUNT 分「窗口内 / 超窗口」（`withinWindow = total - parked`）；
  `ConsoleViews` 加 `StalledPaymentSummary` / `PaymentRecoverResult`；`ConsolePaymentQueryController` 的列表加
  `stalled` 参数、加 `GET /payments/stalled/summary` 与 `POST /payments/{id}/recover`（先 `findPayment` 判 404
  再 `recoverUnknownCharge` 再 `queryPayment`，审计 `PAYMENT_RECOVER`），两个阈值用 `@Value` 读
  `yichen.payment.recover.after-hours` / `.window-days`——**与任务共用配置，界面不自己算**。
  前端 `PaymentListView` 加「仅看悬置」开关（打开才拉摘要，一次 COUNT 不必每屏都发）、摘要条两个数、
  行内「立即回查」（`PAYING` 且有渠道才给，不动钱所以对商户开放），回查结论按 `outcome` 分别提示，
  `STILL_UNKNOWN` 明说「渠道仍无结果」。刻意不做批量回查（渠道查询有配额）、不提供「强制关单」。
  测试：`ConsolePaymentRecoverIntegrationTest` 6 例（摘要分桶与三种排除、列表只出悬置、回查收口 + 审计、
  仍未知不改状态、跨商户 404、未登录 401）+ `PaymentListView.spec.ts` 19 例（新增 6）。
  openapi 107 → 109（summary + recover），`stalled` query 参数、两个 schema

- M72 悬置量的告警闭环（ADR 0114）：`alerts.yml` 加 `YichenPaymentRecoverParked` 与
  `YichenChargeUnknownParked`，阈值都是 `> 0`（超窗口已是自动机制的终点，给容忍数会制造「少量可以不管」
  的错觉），`for: 30m`，severity 取 `warning`。**规则必须带 `enabled` 前置**：两个 parked Gauge 注册在
  常驻 job bean 上，只有调度器带 `@ConditionalOnProperty`，关开关只停调度、Gauge 会停在上一轮的值，
  不带条件就是永不熄灭的假告警。为此 `PaymentRecoverJob` 构造加 `@Value("${yichen.payment.recover.enabled:false}") boolean`
  注册 `yichen.payments.recover.enabled`，`ChargeUnknownResolveJob` 加
  `@Value("${yichen.billing.scheduler-enabled:false}") boolean` 注册 `yichen.billing.charge.unknown.enabled`
  （它挂在 `SubscriptionBillingScheduler` 上，就按那个开关报）。刻意不加「任务未启用」告警——两个开关默认关闭，
  新环境会一直响。测试 `ParkedAlertGaugesTest` 4 例（两个 job × true/false，依赖传 null 的纯单测）；
  规则用 `docker run --entrypoint promtool prom/prometheus:v3.17.0 check rules` 验过（13 条）

- M73 悬置并进运营总览（ADR 0115）：`ConsoleViews` 加 `OverviewParkedStats(payments, charges, refunds)`
  并挂到 `ConsoleOverviewView.parked`（契约新增必填字段，path 数不变仍 109）；`ConsoleQueryRepository`
  加 `ParkedWindows(paymentStalledBefore, paymentWindowFloor, chargeParkedBefore, refundStuckBefore)`
  record 与 private `countParked`，三条计数 SQL——支付复用 `appendStalled` + `updated_at <= windowFloor`
  （与 `PaymentRecoverJob` 候选、支付列表 `stalled=true` 三处逐字一致），扣款条件同
  `countUnknownChargesBefore` 但**不复用端口方法**（它没有商户维度，加参数会污染 job 调用面），
  退款按 `created_at <= now - processing-timeout`（`updated_at` 被补偿任务不断刷新，用它永远数不到）。
  `ConsoleOverviewController` 多注入 `recover.after-hours` / `recover.window-days` /
  `charge.resolve-window-seconds` / `refund.processing-timeout-seconds` 四个配置并在控制器算出截止时间，
  SQL 里不出现 `now()`。前端总览加第七张卡片「悬置未收口」（合计 + 三项明细各带下钻：`payments?stalled=1`、
  `charge-attempts?status=PAYING`、`refunds?status=PROCESSING`），`RefundListView` 补 `?status=` 初值
  （范式同 `ChargeAttemptView`）。测试：`ConsoleOverviewIntegrationTest` +2（超窗口/窗口内对照、商户切片
  扩展），`OverviewView.spec.ts` +2（警告色、三处下钻），`RefundListView.spec.ts` +1（status 初值）

- M74 扣款未知单的手动回查（ADR 0116）：扣款尝试页此前只有「重扣」，而重扣在结果未知时是禁止的
  （会二次扣款，ADR 0035），运营面对 `PAYING` 的扣款单**没有任何安全动作**。补
  `POST /api/console/billing/charge-attempts/{paymentOrderId}/recover`：用例层零改动，直接复用
  `PaymentApplicationService.recoverUnknownCharge`（只读 `queryCharge`、不动钱、不改 `updated_at`），
  返回 `outcome` + 回查后状态。存在性校验新增 `ConsoleQueryRepository.findChargeAttempt(id, merchantId)`，
  与列表共用 `CHARGE_ATTEMPT_COLUMNS` + `CHARGE_ATTEMPT_FROM`（`JOIN invoice` + `JOIN subscription`），
  **普通支付单天然落在集合外 → 404**，不新增 `invoice_id` 判空分支，也不泄露「它其实是支付单」。
  `ConsoleSecurityConfig` 把这个 POST 并入商户自助那组 `authenticated()`（不动钱；重扣仍 `PLATFORM_ADMIN`，
  两个按钮同列、权限不同是刻意的）。审计 `CHARGE_RECOVER` 与 `PAYMENT_RECOVER` 分开——合并会让
  「哪些支付悬置被查过」从审计里消失。前端 `ChargeAttemptView` 只给 `PAYING` 行「立即回查」，操作列宽度
  100→160；`RECOVER_HINTS` 把五个 outcome 翻成结果提示，`SKIPPED` / `UNRESOLVABLE` 分开口径。
  测试：`ChargeAttemptConsoleIntegrationTest` +5（`unknown_` 前缀造未知单后商户自助回查成功且账单转 `PAID`、
  渠道无记录保持 `PAYING`、普通支付单 404、他商户 404 无审计、未登录 401 需先取 CSRF），
  `ChargeAttemptView.spec.ts` +2 并修正「在途行无按钮」那条（在途现在有一个只读按钮）。
  openapi 加 path + `ChargeRecoverResult` schema，path 109 → **110**

- M75 退款卡单的手动重放（ADR 0117）：三条悬置跑道里退款侧原先没有人工动作，`PROCESSING` 卡单只能等
  `RefundRecoveryScheduler` 每分钟重放。补 `PaymentApplicationService.replayRefund(refundId, scopeMerchantId)`
  + 枚举 `RefundReplayOutcome { SUCCEEDED, FAILED, STILL_PROCESSING, SKIPPED }`，**不复用** `recoverStaleRefunds`
  ——那个按 `processingTimeoutSeconds` 过滤（只捞安静够久的单），手动重放的语义恰恰是不等超时；新方法内部与
  补偿任务走同一段路径（按原退款单号构造 `RefundRequest` → `gateway.refund` → `completeRefund`）。
  这是**写操作**，但仍然对商户开放：渠道按退款单号幂等（Stripe `Idempotency-Key`、假渠道按 `refundNo` 去重），
  重放不可能退两次钱，只可能把「渠道已退、本地未记」补上；而重扣会真扣钱，所以仍 `PLATFORM_ADMIN`。
  重复点击与手动/自动撞车都靠 `doCompleteRefund` 开头的 `status != PROCESSING` 守卫收敛（第二次 `SKIPPED`，
  不多记账不多出凭证），控制台不复制这套判定。`STILL_PROCESSING`（可重试 `ChannelException`）必须与 `FAILED`
  分开：前者渠道还没给话、单留处理中，后者渠道明确拒绝、单已终态且支付单退款额度已释放。端点
  `POST /api/console/refunds/{id}/replay` 先 `findRefundDetail` 做存在性与归属校验（否则 404），重放后再读一次
  状态回给前端；审计 `REFUND_REPLAY`，指标 `yichen.refund.manual_replay{outcome}`。
  `ConsoleSecurityConfig` 把这个 POST 并入商户自助那组 `authenticated()`（`/api/console/**` 兜底本来就是
  `authenticated()`，显式声明是锁语义、防将来 `refunds/**` 收严时误伤）。前端 `RefundListView` 新增操作列，
  只给 `PROCESSING` 行「立即重放」并带二次确认，`REPLAY_HINTS` 把四种 outcome 翻成人话。
  测试：`ConsoleRefundReplayIntegrationTest` 5 例（SQL 直插 `PROCESSING` 退款单——假渠道同步成功、造不出卡单：
  重放成功后退款单 `SUCCEEDED` + 支付单 `PARTIALLY_REFUNDED` + `refunded_minor` + 凭证一张 + 审计留痕、
  重复重放 `SKIPPED` 且凭证仍一张、他商户 404 且那张单仍 `PROCESSING` 无审计、不存在 404、未登录 401 需先取
  CSRF），`RefundListView.spec.ts` +3。openapi 加 path + `RefundReplayResult` schema，path 110 → **111**

- M84-1 重复入账识别：新增 `LedgerIntegrityIssue.DUPLICATE_ENTRY`（第七值，追加末尾，不改动前六项在
  `byIssue` 里的数组顺序）；判据是 `autoNet == expected && manualNet == expected`——自动凭证链
  （`JE-PAY-` / `JE-REFUND-`）与人工补账链（`JE-MANUAL-`）**各记了一次全额**。不能放宽成「净额是应记金额
  的整数倍」：`manualNet = 2 × expected` 是补了两张，处置动作要看具体哪几张，仍归 `AMOUNT_MISMATCH`；
  **也不能不判**——原来 2 倍净额落成 `AMOUNT_MISMATCH`，页面文案「借方 398 / 应记 199」读起来是「去改数」，
  而正确动作是红冲多余那张（ADR 0063 的立枚举约束）。判定顺序插在「已红冲」之后、「金额不符」之前：
  先比金额就永远落不到重复上。多出来的固定是人工那张（自动凭证是回调事实、人工补账的前提被推翻），
  因此**不新增动作接口**，复用既有 `LedgerReversalService.reverse`（本来就只收 `JE-MANUAL-` 前缀）。
  支付链与退款链的 SQL 各加三列 `manual_debit` / `manual_reversal_debit` / `manual_entry_no`，
  `ledgerIssue(...)` 从 6 参涨到 8 参（`autoNet` / `manualNet` 插在 `netDebit` 之前），结算链的两处调用
  传 `0L, 0L` 且 duplicate 判据带 `expected > 0` 护栏（否则 `expected == 0` 时 `0 == 0 && 0 == 0` 会误判）；
  `LedgerIntegrityFinding` 加可空 `redundantEntryNo`（**不塞 `detail`**：那是给人读的散文，让前端解析
  字符串取凭证号，格式一改就断），前端 `LedgerIntegrityView` 据它出「红冲 JE-MANUAL-…」按钮、
  走 `ElMessageBox.prompt` 收原因、成功后 `await load()`；两处 `buckets.size()` 断言从 6 改 7 并补
  `DUPLICATE_ENTRY` 在末尾的位置断言；测试 `LedgerDuplicateEntryIntegrationTest` 6 例（双记识别与多余凭证号、
  红冲后不报、补少仍金额不符、两张补账仍金额不符、只有补账不误报、退款链同样识别）+ 前端 2 例；
  设计取舍见 `docs/adr/0130-duplicate-entry-detection.md`
- M98 compose 与 yml 的默认值必须一致（ADR 0146）：收口 ADR 0145「不做什么」第 1 条。同一条配置在 `application.yml` 与 `docker-compose.yml` 各写一遍默认值，不一致时 `spring-boot:run` 与 `compose up` 行为不同、两边测试都绿，只在「本地复现不出来」时暴露。`scripts/check_compose_env.py` 加第二段：只比较「compose 是 `${同一变量:-默认值}` 且 yml 有 `${同名:默认值}`」这一形态（15 个），字面量（`DB_URL`/`DB_USER`/`DB_PASSWORD`，容器内主机名与 yml 的 localhost 本就不同）与 `${OTHER:-x}` 只计数不比较；**嵌套默认值先用括号配对扫描 + 递归展开再比**（首版用「变量名 + 冒号 + 非花括号」的正则，在第一个 `}` 处就截断，把 `YICHEN_GATEWAYS` 误报成漂移，同 ADR 0142/0143 的「第一版解析器总漏东西」）；`:-` 与 `-` 两种 compose 写法都剥掉 `-`；故意的差异必须在**上一行**写 `# compose-default-ok: 理由`，理由为空不算豁免，**标了豁免但两边其实一致报「多余的标记」**（防标记腐烂）。首跑即抓出真实的那一处：`YICHEN_DEV_ENDPOINTS_ENABLED` yml `false` / compose `true`（本地演示需要 `/api/dev`），已加豁免注释。反向验证五处全红：yml 120→121、删豁免、空理由、给一致项加豁免、嵌套改 `prod`。CI 步骤不变（复用 M97 那步）
- M99 前端调用的「方法 + 路径」必须一起命中契约（ADR 0147）：收口 ADR 0142「不做什么」第 1 条。ADR 0142 只查路径存在性，
  于是 `http.get` 打到一个只声明了 `post` 的路径上时：前端 270 例单测全 mock `http`、`lint`/`format:check`/`build`、
  M94 的契约守卫、后端 `OpenApiContractTest`（比的是「控制器映射 ↔ 契约」，两边都是 `POST`）四道关卡全绿，真机点页面 405。
  `scripts/check_console_api_paths.py` 从「路径集合」升级为「(方法, 路径) 二元组集合」：契约侧按行扫描
  `^  (/api/…):$` 确立当前路径、`^    (get|post|put|patch|delete):$` 记一个操作，得 `{(方法, 归一化路径)}` 与
  `{路径: {方法}}`；前端 `http.<verb>` 的 verb 大写后与之配对。两条独立的失败分支——「路径不存在」沿用原文案，
  「路径存在但方法不在集合里」报 `路径存在，但契约里只声明了 GET`（**不判语义、不猜意图**）。
  **新增「每条路径至少一个方法」守卫**：实测把 `^    get:` 的缩进改掉后，第一版只有「全部为空才 FAIL」这道守卫，
  结果 56 处被报成「只声明了 （空）」——把解析器的锅甩给前端；现在路径有、方法集合空即单独 FAIL 并列出路径。
  这条不是理论缺口：`/api/console/plans`、`.../plans/{id}/prices`、`.../settlements`、`.../reconciliation/statements`
  都是 GET/POST 成对，把写当读不是「换个接口」而是权限、CSRF 豁免与审计留痕全变。首跑
  `103 处调用 / 103 个二元组 / 91 个路径 / 契约里控制台 104 个操作`，零误报（103 处调用无重复二元组）。
  反向验证四处全红：前端 `get`→`post`、路径拼错仍走原分支、契约侧方法键失效被空方法守卫抓住、全部 GET 缩进改错报 51 个空路径。
  CI 步骤改名（`校验前端调用的方法与路径命中接口契约`），脚本名与位置不变；不做 body 字段、语义、契约→前端反向、`OPTIONS`/`HEAD`
- M100 观测栈内部的六处引用必须互相咬得上（ADR 0148）：`deploy/observability/` 与 `docker-compose.yml` 之间不是类型连接，
  而是六处字符串引用——面板 `datasource.uid` → provisioning 的 `uid`；数据源 `url` 的 `host:port` → compose 该服务的容器端口；
  面板供给 `path` → grafana 卷挂载 + 宿主目录有 JSON；`--config.file` 与 `rule_files` → prometheus 卷挂载 + 宿主文件；
  `prometheus.yml` 的 `${ENV}` → 该服务的 `environment`；告警与面板的 `job="…"` → 抓取 `job_name`。写错任一处都是静默的：
  `compose --profile observability up` 成功、两个容器都 Up、`/actuator/health` 正常，而 `promtool check rules` 只校语法、
  `promtool test rules` 用的是**测试文件里伪造的序列**（`job` 标签由测试自己写）、`mkdocs` 与 Java 测试都不碰这层——
  表现只有「面板一片空白」或「应用真的挂了而 `up{job="yichen-pay"} == 0` 永不触发」。新增
  `scripts/check_observability_wiring.py`（纯 stdlib：行级解析 compose 与 provisioning、`json` 读面板），六条判定各报
  「哪处咬不上、会造成什么后果」，另有五条守卫（服务解析不到、面板 target 为 0、provisioning uid 空、`job_name` 空、
  `environment` 空）——解析器的锅不许报成引用错。**开发中踩到第六次同型坑**：`environment:` 的子项缩进是 6 空格
  （其它服务键是 4 空格），首版按 4 空格解析，判定 5 误报「compose 没设这个变量」（前五次：0142 的 `>>`、0143 的引号
  二次提取、0146 的嵌套 `}` 截断、0146 的空方法集合、0147 的空方法集合报成前端方法错）。反向验证十处：九红一处无效
  （面板 `datasource` 是**多行 JSON**，用单行 `sed` 改没命中、脚本仍 OK；改用 python 改 JSON 后才报 Datasource not found）。
  首跑六行明细全绿；CI 加在 docs job 的 compose 环境变量校验之后；不校验 Prometheus 取值、Grafana `GF_*` 契约、
  告警语义、容器运行态与抓取可达性
- M112 路径变量在契约与后端同名同序（ADR 0160）：ADR 0147 锁住「方法 + 路径」、ADR 0159 锁住 query
  参数，但两者比对前都把路径模板 `{xxx}` 抹成 `{}`——位置对了、名字没人管。名字漂移不让任何构建失败：
  契约写 `{id}`、后端写 `{subscriptionId}`，两边各自自洽、调用都能通，但同一份契约里 `{id}` 出现 30 次、
  覆盖支付单 / 退款单 / 订阅三种对象，读契约只能靠位置猜；更危险的是它埋了一颗改名地雷——本仓库
  79 处 `@PathVariable` **全部无参写法**，绑定靠「Java 编译参数名 == 路径模板变量名」，谁照契约改后端
  模板却忘了同步改变量名，Spring 启动不报错、单测多半没覆盖这个端点、线上第一次请求才 500。
  新增 `scripts/check_path_variables.py` 三段判定：R1 后端内部模板变量 ↔ `@PathVariable` 名字一一对应
  （显式命名的用注解值，无参写法用 Java 变量名）、R2 契约 ↔ 后端变量名**序列**相等（顺序也管，
  `/{x}/b/{y}` 与 `/{y}/b/{x}` 位置互换语义整个错位；配对用归一化路径，否则名字不同的两条会各自变成
  「只在契约 / 只在后端」，报错指向路径缺失）、R3 契约内部模板变量 ↔ `in: path` 参数。关键取舍：
  **不做「前端占位个数」判定（故意的）**——路径归一化相等（M99 已守）就意味着段数相等、每段一个 `{}`，
  占位个数必然相等，占位个数一变归一化路径必然不等、M99 先报，拼错形参由 `vue-tsc` 拦，这条判定恒等，
  写一条永真的守卫比不写更糟；`$ref` 到 `components/parameters` 必须展开（首版只认 inline，一次性报了
  10 处「模板有 `{id}` 却漏声明 path 参数」的假差异，全是 `PaymentId`/`RefundId` 复用定义）；
  不做路径变量语义化重命名（`{id}` → `{orderNo}` 牵动契约、`@PathVariable`、前端调用点、e2e 与 SDK 文档，
  另开一期）。首跑修掉 2 处真实缺口：契约 `/api/subscriptions/{id}/payment-methods` 的 GET 与 POST
  与后端 `{subscriptionId}` 不同名，契约改为 `{subscriptionId}` 并同步 `docs/api.md`；R1/R3 存量全绿
  （79 方法 / 79 个 `@PathVariable` / 79 个带变量的契约操作）。四段反向验证全红（改 `@PathVariable`
  变量名、模板多一个变量、契约改回 `{id}`、删掉 `in: path` 声明），契约改动后 `OpenApiContractTest`
  仍通过；十七脚本变十八个
- M113 路径变量按业务对象命名、`@PathVariable` 显式绑定（ADR 0161）：ADR 0160 守住了「名字一致」，但当时
  明确只做了一半，留下两个具体问题。**其一，`{id}` 没有信息量**：契约里 `{id}` 出现 30 次，覆盖支付单、
  退款单、订阅、账单、套餐、API Key、Webhook 投递、人工结案标记等十种对象，读契约的人只能靠「路径前面是
  `/payments`」反推；ADR 0160 的 R2 对此无能为力——两边都叫 `id` 时它判定一致，这正是 30 处 `{id}`
  长期存活的原因。**其二，79 处 `@PathVariable` 全是无参写法**，绑定靠「Java 编译参数名 == 路径模板变量名」，
  而这条链路只依赖 `maven.compiler.parameters=true` 一个开关，谁关掉它或换一套不带 `-parameters` 的增量编译，
  Spring 启动照旧成功，直到第一个请求才抛 `Name for argument of type [java.lang.String] not specified`。
  做法：**只改模板变量名、不动 URL 形状**（路径段数与字面量一个不动，客户端零感知），29 个方法按 10 种业务
  对象改名 —— `orderNo`（`/api/payments/…`、`/api/console/payments/…`）、`refundNo`（`/api/console/refunds/…`）、
  `invoiceId`、`subscriptionId`、`planId`、`paymentMethodId`、`keyId`、`deliveryId`、`reviewId`；
  `components/parameters` 两个复用定义同步（`PaymentId.name` `id → orderNo`，7 处引用；`RefundId.name`
  `id → refundNo`，3 处）。79 个 `@PathVariable` 改显式命名 `@PathVariable("x")`，绑定不再读编译期参数名
  元数据，改名也从「两处必须同时改对」变成「一处改错 R1 立即报红」。`scripts/check_path_variables.py`
  从三段变四段，新增 **R4：契约路径变量命中黑名单 `{id}` 即红** —— 这条不是重复而是必要补充，R2 只管
  「两边一致」，没有 R4 下一个新端点会顺手写 `{id}`，一年后回到原点。关键取舍：**不改前端**——
  `console.ts` 里 `` `/payments/${encodeURIComponent(id)}` `` 的 `id` 是函数形参、不是路径模板变量，
  与契约变量名无绑定关系，102 处控制台调用零改动、ADR 0147 脚本照旧全绿（两侧都归一化成 `{}`）；
  **测试 / e2e / SDK 零改动**——它们拼的是 URL 字面量，形状没变，736 例一次通过；`docs/api.md` 按契约
  原文归一化回查对齐而非按前缀套模板，顺带修掉 46 处文档与契约不符的写法；响应体字段 `IdResponse.id`
  与 `revoked.id()` 这类 record 访问器不动。踩到的坑：`\bid\b` 会误伤 `revoked.id()`（`.` 与 `id` 之间
  仍有词边界），被改成 `revoked.reviewId()` 后编译报「找不到符号 reviewId()」，一处即止 —— 机械替换后必须
  立刻编译，顺序是「先编译，再看脚本绿不绿」。存量终态：79 个方法 / 79 个 `@PathVariable` 逐一对应，
  契约 79 个路径变量同名同序、全部声明 `in: path`、无一叫 `{id}`；四段反向验证全红（R4 单独构造
  「两边一致但都叫 `{id}`」的场景，仅 R4 红，证明它独立生效）；脚本仍十八条
- M114 审计动作名三方一致（ADR 0162）：审计日志是这套系统里唯一「事后追责」的凭据，动作名却是裸字符串，
  三处各自独立地提到它 —— 后端 44 个 `ConsoleAuditRecorder.record(auth, action, …)` 调用点（42 个不同动作）、
  前端 `AuditLogView.vue` 的 `ACTION_OPTIONS`（同一张表既当 `el-select` 筛选选项又当表格 `actionLabel` 的中文标签）、
  契约 `AuditLogRow.action`（`type: string` + 一个 example）。任一处漂移都不报错：前端只有 7 个标签而后端有
  42 个动作，**其余 35 个动作在审计页显示原始串**（`SUBSCRIPTION_CANCEL`、`SETTLEMENT_REVERSE` 运营看不懂）；
  更实质的损失在筛选 —— `el-select` 是固定选项列表，**下拉里没有的动作根本筛不出来**，想查「谁取消过订阅」
  只能肉眼翻全表；反过来前端写了后端没有的动作就是死选项，选了永远返回空列表而页面不报错，用的人只会以为
  「这段时间没人做过这事」；契约不给枚举则 SDK 使用者只能照抄字符串。新增 `scripts/check_audit_actions.py`
  四段判定：R1 后端每个动作都必须有前端中文标签、R2 前端标签表不许有后端没有的死选项、R3 契约 `action` 的
  enum 与后端动作集合相等（双向）、R4 动作名形状必须 `^[A-Z][A-Z0-9_]*$`（R1–R3 只保证「三处说的是同一个串」，
  管不了这个串本身长得像不像常量）。首跑报 36 处真实缺口（35 个缺标签 + 契约无 enum），修法是前端补齐 42 项
  标签（按业务域分组：对账 / 商户与密钥 / Webhook / 支付退款 / 人工结案补账 / 账单订阅套餐 / 结算）并给下拉加
  `filterable`（42 项不搜索比手输还慢）、契约加 42 值 enum；**后端零改动**（它本来就是事实来源）。关键取舍：
  不引入后端 `AuditActions` 常量类（要动 44 个调用点、且不解决前端标签与契约枚举两件事，留给后续重构）、
  标签表不抽公共文件（只有一个使用方，抽出去只多一层跳转）、动作清单不抄进 `docs/api.md`（契约 enum 已是
  机器可校验的来源，再抄一份就多一处会漂移的地方）。与 ADR 0155/0156 不冲突：`action` 不被识别为状态域
  （`check_contract_enums` 实测仍报 56 处状态枚举），但 `check_status_labels` 的「前端标签键」计数会从 61 变 96
  ——审计动作表也是 `{ value, label }` 形态被计进分母、与任何后端状态域都没有交集因而按「不相交则跳过」放过，
  结论仍 `[OK]`，这个数字变化不是新增了 35 个状态标签。踩到的坑：`MIN_OPTIONS` 下限一开始设成 30，修复前前端
  真的只有 7 项，脚本会把它误报成「解析可能没咬住」而不是「缺 35 个标签」——下限只对后端设，前端数量少是
  真缺口、交给 R1 逐个报出来才准确。四段反向验证全红且各自独立（删标签只红 R1、加死选项只红 R2、enum 漏一个
  只红 R3、动作写小写红 R4）；新增 `AuditLogView.spec.ts` 3 例（默认分页拉取、已知动作渲染中文标签、未登记
- M136 SDK 数据模型与契约 schema 必须双向一致（ADR 0184）：ADR 0183 守住了 SDK 的端点与协议字面量，
  但没管**数据形状**——`yichen-pay-sdk` 的四个 record 与契约 `components.schemas` 是两处独立手抄，
  而 `YichenPayClient` 的 `ObjectMapper` 显式 `.disable(FAIL_ON_UNKNOWN_PROPERTIES)`（服务端加字段不该炸
  老客户端，取舍是对的），代价是字段改名或缺失完全静默：`amountMinor` 被改成 `amount`，接入方拿到的
  `long amountMinor` 就是 `0`，然后按 0 记账；请求方向反着，Spring 默认开未知字段失败，SDK 多送字段被 400，
  少送 `idempotencyKey` 后端拿到 null、幂等直接失效。实测三处真缺口：① 契约 `PaymentDetail` 被开放 API
  三端点（`GET /api/payments/{orderNo}`、两个 close）引用，而三处真实返回都是
  `PaymentApplicationService.PaymentDetail`（10 字段），契约却把 `merchantId` 与 `refunds` 声明为 required
  ——这两条从控制台详情视图复制过来时没注意 `refunds` 的描述写着「详情页据此渲染退款表」；
  ② 契约 `ConsolePaymentDetail` 写成 `allOf(ConsolePayment + refunds)`，而 `ConsolePayment` 带
  `manualReview`（只在列表行上），实际返回的 `ConsoleViews.PaymentDetailView` 没有该字段；
  ③ 前端 `types.ts` 的 `PaymentDetail` interface（12 字段）描述的是控制台详情，只因与开放 API 的 schema
  同名同字段集，`check_console_types_contract` 按同名取交集比对时恰好绿了——比的是「控制台前端 ↔ 开放 API
  的 schema」，语义完全错配。新增第 29 个脚本 `scripts/check_sdk_models.py`：R1 字段名双向（SDK record 组件
  集合 ↔ schema properties 键集合）、R2 SDK 用基本类型（`long`/`int`/`boolean`）的字段必须在契约 `required`
  里（反向刻意不做：`String` 本就可空、从类型判定不了）、R3 类型映射
  （`string`→`String`、`string[date-time]`→`Instant`、`integer[int64|int32]`→`long|int`、`boolean`、
  `array`→`List<…>`、指向 `type: string` 的 `$ref`→`String`），**表外组合直接报红不静默跳过**、
  R4 两侧都必须真实抽到（ADR 0165）、R5 `SCHEMA_FOR_CLASS` 登记表与 `model/` 目录双向（新增模型不登记即红）；
  另显式拒绝 `allOf`/`oneOf`/`anyOf`——**按顶层 `properties` 解析组合 schema 会得到 0 个字段、看上去像空
  schema**，这个坑本轮先踩到过一次。同一期修正契约（守卫一建就红，三处是同一缺陷的不同侧面）：新建
  `OpenPaymentDetail`（10 字段）给三个返回开放支付单详情的端点，删除 `ConsolePaymentDetail`，控制台详情改
  引用 `PaymentDetail`（12 字段）——于是 `PaymentDetail` 名副其实属于控制台，前端 interface 的对齐从巧合变成
  真的（实测给它加一个字段，`check_console_types_contract` 立刻报红，证明这次是真比对）。
  刻意不给开放 API 补 `merchantId` 与 `refunds`：那是新增能力（要动应用服务新增按支付单查退款单），
  本期先把契约说成实话。已知限制：不比字段顺序、不比约束注解、不比嵌套数组元素（`Refund` vs `ConsoleRefund`
  另开一期）。七段反向验证全红且文案各自指向该处。
- M138 未配对结构的显式裁决：一对多别名与豁免清单（ADR 0186）：ADR 0151 的守卫按同名取交集、
  ADR 0185 补了显式别名，但合起来仍是「不配对等于不守，且毫无声音」——契约 172 个「schema」、
  `types.ts` 123 个 interface，同名 80、别名 1，剩下 91 与 42 个落在无人区。里面混着三类东西：
  真该守却因命名不统一从未比过的（`SettlementView` ↔ `Settlement`、`PlanDetail` ↔ `Plan`、
  `InvoiceDetailView` ↔ `InvoiceOverview`、`PageResult<T>` ↔ 12 个 `XxxPage`）、天然不该配的
  （错误体、单值 schema、已由 ADR 0152 逐键守的请求体、已由 ADR 0159 守的 query），
  以及看起来不该配其实是缺口的。同一轮查出解析器自己在骗人：`spec_schemas()` 原实现是
  「全文件找 4 空格缩进的键」，把 `paths` 下的 get/post/put/delete 与 `components.securitySchemes` /
  `parameters` / `responses` 里的定义（`ApiKeyAuth`、`ConsoleSession`、`CsrfHeader`、`PaymentId`、
  `RefundId`、`BadRequest`、`Conflict`、`Forbidden`、`NotFound`、`Unauthorized`）都当成 schema 统计，
  「契约共 172 个 schema」一直虚高 15，「未配对算术」跟着虚高。决策三条：① 解析器只认
  `components.schemas`（顶层键重置、`components` 的二级键决定是否收集），修正后 172 → 157；
  ② `ALIASES` 支持一对多，`PageResult` ↔ 12 个 `XxxPage`，要求**每个** schema 的字段集都与该
  interface 相等——少登记一个 page 那个 page 立刻变未配对，比 12 条各自豁免强；③ 新增
  `UNPAIRED_SCHEMAS` / `UNPAIRED_TS` 两张豁免表（按两侧分开），双向校验：未配对集合必须**恰好**
  等于豁免键集合，少登记即红（「新加结构要么配对要么说明为什么不用配」）、多登记也红
  （僵尸豁免会盖住真实缺失，同 ADR 0178 / 0182 的僵尸白名单）。铺开结果：别名 1 → 28 组 / 39 对、
  豁免 38 + 15、参与比对字段 550 + 550 → **833 + 833**。配对一铺开立刻挖出两处真缺口，
  都是**契约漏抄、后端与前端是对的**：① `InvoiceDetailView` 漏 `kind`——后端 `Invoice.kind` 是
  `Objects.requireNonNull(kind, "账单类型不能为空")` 即永远非空，前端 `InvoiceOverview.kind: string`
  也非可选，契约既没字段也没必填，外部按契约写的调用方永远分不清按期账单与升级补差账单
  （ADR 0052 的资金流就靠它区分）→ 补进 properties 并加入 `required`，取
  `x-enum-source: enum:InvoiceKind`；② `SubscriptionDetailView` 漏账期快照与待生效变更六个字段
  （`periodUnit` / `periodLength` / `periodAnchorDay` 属 ADR 0049，`pendingPlanCode` /
  `pendingAmountMinor` / `pendingEffectiveAt` 属 ADR 0051），后端 record 24 组件、前端
  `SubscriptionOverview` 24 字段都在，契约只写 18——于是「控制台详情页展示待生效变更、
  外部接入方按契约完全看不到这回事」→ 六个字段按同类快照 `SubscriptionDetail` 的写法补进
  properties、**都不进 `required`**（后端全是包装类型或可空引用），`periodUnit` 按 ADR 0168
  补 `x-enum-source: enum:PeriodUnit`。取舍：不按「字段集相等」自动配对——本轮正是靠它找出
  39 对候选，但 `ConsoleDailyStats` 与 `ConsoleReconciliationDaily` 字段名**完全相同**
  （`from` / `to` / `days`，区别只在 `days.items` 的类型），自动配必然误报，所以配对本身是人工
  判断、每条写理由；不给请求体重建一套字段比对——用探针实测过：给 9 个 `*Input` 各加 `__probe`，
  `check_console_request_fields` **9 次全红**且指向具体端点，给 6 个 `*Query` 各加探针，
  `check_contract_query_params` **6 次全红**，豁免不是推断而是有证据；豁免按两侧分开是因为
  一个 interface 可以对多个 schema（`PageResult`）、一个 schema 也可能只在前端内联使用
  （`PaymentBrief`）。已知限制：不能发现「该配却写进豁免」（要看逐条理由是否站得住）、
  只比字段名不比类型与嵌套形状、`PageResult.items` 的元素类型无人守。
  八段反向验证全红（未登记 schema / 未登记 interface / 僵尸豁免 / 一对多漏登记 / 一对多某页多字段 /
  两组配对撞车 / 删 `periodUnit` / 删 `kind`），另加一段假阳性回归（在 `components.responses`
  下新增定义必须仍然绿且 schema 数保持 157）。
- M141 查询参数的契约区间必须显式拒绝（ADR 0189）：ADR 0159 守住了「GET query 参数存不存在」，
  从没问过「取什么值算合法」。实测契约里带 `minimum` / `maximum` 的 query 参数 **41 个条目**
  （70 行约束），后端四种处理、没有一种是显式拒绝：`ConsoleSupport.pageSize` 的
  `Math.min(Math.max(size, 1), 100)` 静默钳制（`?size=500` 返回 200 + 100 条且 `size` 字段也报
  100，客户端只能靠自己比对请求值与响应值才发现少了数据）、账本三处 `limit` 同样钳制、结算月报的
  `clamp` 对负数**回落默认值**（`limit=-5` 拿到一份看起来正常的 200 条报表）、`manual-reviews`
  自写一份上限 200 而非 100 的钳制、其余 12 处一个值都不判直接透传。第三个证据在测试里：
  `ConsolePlanIntegrationTest` 两处 `?size=200` 越过契约上限却一直全绿。决策七条：① 新增 public
  的 `app.support.QueryRanges.requireRange`，越界抛 `IllegalArgumentException` 由
  `ApiExceptionHandler.badRequest` 映射成 400 且错误体带 `message`（第一版用
  `ResponseStatusException` 落到 `/error` 只回一句 `Bad Request`，400 成立却说不清哪个参数越界，
  新测试四例当场抓到），不引新异常类型、不改 handler；放 `app.support` 而不是
  `ConsoleSupport` 是因为开放 API 的五处 `limit` 也要同一份校验，而 `ConsoleSupport` 是
  package-private；② `page` / `pageSize` 的钳制换成拒绝（11 个分页端点一次覆盖 22 个条目，
  `NO_UPPER_BOUND` 对应只有下界的契约形态）；③ 17 处 `limit` 全部换成 `requireRange`，
  `manual-reviews` 上限保持 200 不擅自统一到 100；④ 开放 API 五处只有上界的 `limit` 补
  `minimum: 1`；⑤ `manual-reviews` 的 `size` 描述里早写着「1–200」而 `schema` 没有区间，补齐让
  它进入管辖；⑥ 新增第 32 个校验脚本 `check_query_ranges.py`：契约侧展开 `$ref`（含 `schema.$ref`）
  取带区间的 query 参数，后端侧认 `@GetMapping("/x")` 与无参 `@GetMapping` 两种写法、括号配平截
  方法体、取 `int` 型 `@RequestParam`，判「有 `requireRange` 且实参与契约字面相等」为绿、「被
  `Math.min/max` 包住」为红「静默钳制」、「都没有」为红「未做边界校验」，两侧自证计数各 ≥ 8；
  ⑦ `ConsolePlanIntegrationTest` 两处 `?size=200` 收敛到 `100`，新增
  `ConsoleQueryRangeIntegrationTest` 七例。取舍：不引 Jakarta Validation（`@Min` / `@Max` /
  `@Valid` 当前 0 处，注解的 `max` 无法被脚本从契约反证，反而多处手抄）；不保留「静默截断 /
  回落默认」为容错特性（写了 `maximum` 就是有效域，要容错应当不写）；不顺手统一 100 与 200 两个
  上限（那会让反向验证分不清「区间未执行」与「上限值不同」两类红）。已知限制：契约里只有
  `type: integer` 无区间的整数参数仍是未声明空白；请求体属性侧 20 余处约束完全没动；只认 `int`
  型 `@RequestParam`；`?size=abc` 的类型错误 400 仍由 Spring 的
  `MethodArgumentTypeMismatchException` 产生。七段反向验证全红 + 一段回归（ADR 0189）。
- M142 契约的鉴权声明必须逐操作显式（ADR 0190）：`docs/openapi.yaml` 第 19 行有一条全局
  `security: [{ApiKeyAuth: []}]`，136 个操作里 21 个显式 `ApiKeyAuth`、102 个显式
  `ConsoleSession`、3 个显式 `security: []`（`/api/notifications/{provider}`、`login`、`csrf`），
  剩下 **10 个（支付 4、对账 5、调试 1）省略 `security` 键**、靠继承全局工作——现状是对的，但
  正确性挂在一行全局声明上且无人检查。四个静默方向：① `security: []`（显式公开）与「不写」
  （继承全局）只差几个字符、语义相反，多写一行把支付接口说成公开、少写一行让 Stripe 回调
  「看起来要 key」；② 删掉全局那四行，10 个端点当场从「需要 key」变「无需鉴权」，而
  `OpenApiContractTest` 只校验路径与方法、`mkdocs --strict` 只查链接，全部绿——文档说公开、
  运行时 401；③ `PROTECTED_PREFIXES` 把 `/api/plans` 写成 `/api/plan`，21 个操作运行时裸奔而
  契约照旧声明 `ApiKeyAuth`，假象比方向二更危险；④ 控制台 permitAll（`login` / `csrf`）与契约
  那两处 `security: []` 是两处独立手抄，`logout` 混进 permitAll 即「文档要登录、实际不登录也能调」。
  决策五条：① 每个操作必须显式声明 `security`，全局那四行保留但**不许任何操作依赖它**（改成显式后
  删掉全局不再改变任何端点语义，脚本也不必先算一次继承）；② 公开集必须精确等于后端放行集（命中
  七个保护前缀 → `ApiKeyAuth`；未命中非控制台 → 空声明；控制台 permitAll → 空声明；其余控制台 →
  `ConsoleSession`）；③ 每个保护前缀必须真被契约操作命中，拼错时两侧同时报红指向同一处；
  ④ 新增第 33 个脚本 `check_contract_security.py` 六段判定（R1 缺键 / R2 保护前缀下声明公开 /
  R3 非保护前缀声明 key / R4 控制台与 permitAll / R5 前缀自证 / R6 自证计数：操作 ≥ 100、
  控制台 ≥ 50、permitAll ≥ 2、前缀 ≥ 5）；⑤ 新增 `ContractSecurityIntegrationTest` 把清单与真实
  请求对上——31 个 `ApiKeyAuth` 操作不带凭据必须被过滤器拦下、1 个公开操作不得被拦，判定看响应体
  是否含 `API Key 缺失或无效` 而不看状态码（公开端点的适配器验签失败同样是 401）。同轮给 10 处补
  `security: - ApiKeyAuth: []`，136/136 全部显式。取舍：不删全局（删了生成器会把 20 个操作当公开，
  更坏）；不在契约表达控制台角色（归 ADR 0158）；不给 `/actuator/**` 建模（归 ADR 0006）；
  不引生成式契约（会废掉前面二十多期的手抄守卫）。八段反向验证全红 + 一段不动文件的回归；第三重
  验证（契约与保护前缀**一起**删掉 `/api/payments`）脚本绿、集成测试红，证明两层守卫不重叠。
  踩坑：`requestMatchers((.*?))\.permitAll()` 跨括号会把 60 多个控制台路径误判成 permitAll
  （70 个「permitAll 路径」里 60 多个是假的），改成 `[^()]*` 并排除 `anyRequest().permitAll()`。
- M159 控制台按钮的可见状态集合必须等于状态机迁移的源集合（ADR 0207）：状态域有五处呈现，前四处各有
  守卫（建表 `CHECK` ADR 0174/0175、后端 `ALLOWED` ADR 0164、契约 enum ADR 0168、控制台状态标签
  ADR 0155），**第五处是按钮的 `v-if`**——「这个状态能不能做这个动作」的运营入口由前端独立决定，与后端
  白名单是同一份事实的两次手写，而没有人比对。两个方向都不会红：多给一个状态 → 点了 400（用户看到报错、
  运维以为数据坏了）；少给一个状态 → 该状态的行上根本没有按钮，**没有错误、没有日志**，运营会以为
  「这个状态就是不能做这件事」（`InvoiceStatus.DRAFT` 的作废按钮漏写 `DRAFT` 时草稿账单永远作废不掉，
  而前端用例只断言 `PAID` 没有按钮）。本期首跑没有已存在的漂移（14 个状态推进按钮与 13 条人工迁移逐一
  相等），价值在让下一次「只改一边」必须红。修法：新增第 50 个脚本 `check_console_button_states.py` 五段
  ——正向（可见集合必须是迁移源集合的子集）、完备（同一 `(枚举,目标)` 的按钮并集必须**等于**源集合）、
  值域（每处 `.status === 'X'` / `!== 'X'` 的 `X` 必须落在已登记状态域里，拼错一个字母 `v-if` 恒假、
  按钮永不出现）、显式登记（可见条件里出现 `.status` 的按钮要么进 `HANDLERS`、要么进
  `NOT_TRANSITIONS` 逐条写理由）、反证（登记表每条必须命中真实按钮、`MANUAL` 每条必须被 `HANDLERS`
  覆盖且真的在后端 `ALLOWED` 里）；数据来源沿用 `backend_allowed()` 与 `load_domains()`，不新增词表。
  **四步法第四步**：九段反向验证全红（账单作废漏 `DRAFT`、结算确认多给 `PAID`、归档换成未登记 handler、
  `PAUSED` 拼成 `PAUSE`、死信重试 `v-if` 改 `false`、清空豁免理由、`MANUAL` 删一条被引用的迁移、
  `MANUAL` 塞一条不存在的迁移、`MIN_LITERALS` 抬到 999）+ 基线绿 + 恢复后绿（154 个按钮 / 14 个状态
  推进 / 13 条人工迁移 / 14 个不动状态 / 54 处字面量 / 23 个状态域）。
- M160 定时任务的每轮失败必须被计数（ADR 0208）：14 个 `@Scheduled` 方法（9 个类）全部写成
  `try { runOnce(); } catch (RuntimeException ex) { log.warn(…); }`——吞异常是对的（一个任务崩一次不能
  带倒其它任务，ADR 0163），但**失败没有任何出口**：日志走 `ConsoleAppender`，容器里就是 stdout、
  由宿主机轮转决定留存；`up{job="yichen-pay"}` 与 `/actuator/health` 都还是绿的；`alerts.yml` 的
  15 条告警没有一条盯「任务没跑成」；三个指标类也没有任务级失败计数。后果按任务分并不均匀，其中四条
  是钱/账：`ledger-integrity` 失败＝全账试算平衡没跑、`alerting` 停在上一轮的值（看着是干净的）；
  `reconciliation` 失败＝前一业务日没对账，「差异数为 0」与「压根没跑」在面板上长得一样；
  `billing-charge` / `charge-resolve` 失败＝到期账单不扣、结果未知的单悬在 `PAYING`；`refund-recovery`
  失败＝退款卡单永不收敛；`webhook-backlog` 失败更是「告警的检查器自己死了」，积压与死信都不会再叫醒人。
  修法：新增 `ScheduledJobMetrics`（`yichen.scheduled.failures{task="…"}`，按任务名缓存 Counter），
  14 处 `catch` 各加一行 `jobMetrics.failed("<任务名>")`，任务名逐条手写、两两不同（`payment-recover`
  / `reconciliation` / `ledger-integrity` / `audit-retention` / `refund-recovery` / `outbox-cleanup` /
  `webhook-delivery` / `webhook-backlog` / `billing-advance` / `billing-charge` / `charge-resolve` /
  `past-due-closure` / `trial-expiry` / `invoice-overdue`）。**标签用 `task` 不用 `job`**：`job` 是
  Prometheus 抓取配置的标签，`check_metric_labels.py` 把它放 `SCRAPE_LABELS` 白名单跳过，用了就没人
  校验它是否真的注册（ADR 0154 要防的正是这个）。配套：告警 `YichenScheduledJobFailures`
  （`increase(yichen_scheduled_failures_total[1h]) > 0`，`for 1m`，窗口对每 2 秒一轮的投递与每天一轮的
  对账都够用）、面板第 10 项「定时任务失败（1 小时增量）」（`sum by (task)`）、promtool 语义测试一条。
  修法第二笔是**不改调度基础设施**：另一条路是给 `ThreadPoolTaskScheduler` 装自定义 `ErrorHandler`
  一处覆盖全部任务、还能删掉 14 个 `catch`，但 `handleError(Throwable)` 只拿到异常、拿不到任务名，
  只能从栈里找 `ScheduledMethodRunnable` 的上一帧——对框架内部实现的隐式依赖比 14 行显式代码更脆，
  且删 `catch` 会改变「异常不扩散」的既有语义。**四步法第四步**：新增第 51 个脚本
  `check_scheduled_failures.py` 五段（逐方法：每个方法体**恰好一次**计数，0 次漏了、2 次一次失败涨两份；
  名字唯一：任务名两两不同且总数等于方法数；注册点：指标名必须是 `Counter.builder` **字面量**，写成
  常量会让 ADR 0141 的溯源直接失效；告警接线：`alerts.yml` 有 expr 引用且 `alerts_test.yml` 有同名断言；
  自证计数：方法 ≥ 12、任务名 ≥ 12、文件 ≥ 6），解析器 import 复用 `check_schedule_zone.py` 的
  `strip_comments` / `match_paren`。九段反向验证全红（删对账的计数、把计数挪进辅助方法、两个任务同名、
  指标名改成 `yichen.scheduled.failure`、删规则、删语义断言、新增任务不计数、`MIN_METHODS` 抬到 99、
  注释掉全部 `@Scheduled`）+ 基线绿 + 恢复后绿（14 个方法 / 9 个文件 / 14 个任务名）。
- M161 校验脚本的登记簿必须完整（ADR 0209）：到 M160 共 51 个 `scripts/check_*.py`，它们是这个仓库
  唯一的质量基础设施，但「谁设计的、在哪跑、序号是几、一共几个」没有单一登记簿，每一格都能静默漂移。
  实测三处已漂：`check_page_items_contract.py` 的 docstring 写「（ADR 0188）」而 0188 正文一次没写它
  的名字（ADR 被单向引用，读者顺着编号找过去看不到「这脚本为什么要存在」）；ADR 0198 / 0199 写「进 CI
  的 `test` job」，实测两个都在 `console` job——运维按文档去 `test` 的日志里找永远找不到，最自然的结论
  是「它没跑」；`docs/operations.md` 的「这 50 个脚本」停在上一期。另有一处结构性风险：序号「第 N 个
  脚本」是这堆脚本的隐式主键（摘要、ADR、`operations.md` 各自引用它），加脚本不写序号、删脚本不改序号
  都没有东西会红。**四步法第四步**：新增第 52 个脚本 `check_script_registry.py` 七段——R1 docstring
  **首个** `ADR NNNN` 指向的那篇 ADR 正文必须点名该脚本（取首个而非任意：docstring 普遍顺带引 4–5 篇
  ADR，取任意等于废掉守卫；删掉首个编号不会让守卫放假，只会把点名依据挪到下一篇，仍然红）、R2 每个脚本
  在 `ci.yml` 恰好被调用一次并解析出所在 job、R3 docstring 的 ADR 编号必须指向存在的记录、R4 文档**同行**
  声明「脚本 + X job」的必须等于实测 job（不做跨行：ADR 0166 / 0167 / 0168 / 0173 的句子里不出现脚本名，
  猜不了）、R5 只认「`scripts/check_*.py` 之后紧跟这 N 个脚本」一种现在时句式且 N 等于脚本总数（泛化到
  「N 个校验脚本」会把「全仓体检 21 个」「此前 45 个全绿」这类历史叙述一起判红）、R6 现役序号两两不同
  且 max 等于脚本总数、退役走 `RETIRED` 显式双向登记（键必须是真实历史名、值必须是现役接管者、退休名
  不得仍在 `scripts/`；`check_status_literals` → `check_column_domains` 是 ADR 0175 的改名，ADR 0174
  的历史叙述不能改）、R7 自证下限（脚本 ≥ 45、CI 引用数 == 脚本数、点名 ≥ 45、序号 ≥ 20、job 声明 ≥ 10，
  任一项不足退出码 2）。修现状 4 处（0188 补「脚本落点」段、0198 / 0199 的 `test` 改 `console` 并注明
  按实测修正、`operations.md` 总数改 52）。八段反向验证全红（删首个 ADR 编号、ADR 正文删脚本名、CI 删
  一行、CI 重复一行、job 声明改 docker、总数改 50、序号改 53、`MIN_SCRIPTS` 抬到 99）+ 基线绿 + 恢复后绿
  （52 个脚本 / `docs` 16 + `console` 36 / 点名 52/52 / 序号 25–52 连续 + 1 条退役 / 13 处 job 声明）。
- M173 告警注解里的阈值、窗口与持续时间必须与规则一致（ADR 0221）：`deploy/observability/alerts.yml`
  每条告警的 `annotations.summary` / `description` 是值班第一眼看到的话，写着「超过 15 分钟」
  「10 分钟内…10 次」「连续 26 小时」「默认超时 60 秒的 5 倍」等口径，与规则文件 / `application.yml`
  默认值是两份独立事实；ADR 0218（`check_alert_doc_facts.py`）只守 `docs/operations.md` 告警表，
  `promtool test rules` 只验规则语义——改规则阈值 / `for` / 默认值后注解不会跟着变，告警按新口径响、
  值班按旧口径判断，任何构建都不会失败。首跑核对 16 条告警注解数字与规则 / 配置全部一致（零既有
  漂移：8 条带数字 summary / 12 处断言，`YichenAppDown` description 连续 2 分钟 = `for: 2m`，
  `YichenRefundProcessingStuck` description「默认超时 60 秒的 5 倍」= 配置默认值 60 × 5 = 阈值 300）。
  修法：新增第 64 个脚本 `check_alert_annotation_facts.py` 四段——R1 summary 每个数字（可带秒 / 分钟 /
  小时 / 天 / 条 / 次）按秒等价或数字比对规则窗口 / `for` / 业务阈值（0 / 1 开关边界不算，
  `scalar(记录规则)` 取 `vector(N)`，与 ADR 0218 同口径）；R2 description「连续 X 时长」等于 `for`
  （无 `for` 不得出现）；R3 description「默认超时 A 秒的 B 倍」满足 A = `application.yml` 的
  `processing-timeout-seconds` 默认值且 A × B 等于规则阈值；R4 每条告警双注解非空 + 自证下限
  （告警 ≥ 14、双注解 ≥ 14、数字 summary ≥ 6、数字断言 ≥ 10、连续时长 ≥ 1、超时倍数 ≥ 1；
  规则或配置解析退化 / 缺默认值 / `scalar` 指向非 `vector(N)` exit 2，业务不一致 exit 1）。
  取舍：description 不做全文数字扫描（避免命中 `/actuator/health`、`5xx`、`ADR 0172 的 R7/R8`
  这类非事实数字），只认「连续 X 时长」「默认超时 A 秒的 B 倍」两种句式；时长与 ADR 0218 一样允许
  等价写法。已知限制：非数字描述语义、labels、多行注解与 `docs/api.md` 正文限额数字不在范围。
  十七段反向验证（V1–V11 summary 阈值 / 窗口 / 次数、config 默认值、规则阈值 / `for` / `vector(20)` 红，
  V12 等价时长 `15 分钟`→`900 秒` 正对照绿，V13–V17 缺 summary / 缺 description 红、缺配置 / 非
  `vector(N)` / 缺 expr / 数字低于下限 exit 2）+ 基线绿 + 复位后绿（16 条告警 / 16 条双注解 / 8 条数字
  summary / 12 处断言 / description 专项 1+1）。
- M174 API 文档里的限流、请求体与区间 / 分页上限必须与配置和代码常量一致（ADR 0222）：
  `docs/api.md`「限流与请求体」及趋势 / 退款详情 / 重跑历史 / 价目迁移几段写着「默认每来源 IP
  120 次/分钟」「请求体默认最大 1 MiB」「`YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`（默认 0
  关闭）」「默认近 7 天」「上限 92 天」（支付与对账两处）「最多 200 条」「`limit` 默认 20、上限
  200」「版本倒序，`limit` 默认 20」，与 `application.yml` 默认值、`ConsoleSupport` /
  `ConsoleQueryRepository` 常量、控制器注解与 `requireRange` 上限是两份独立事实；只改配置或只改代码
  文档不会跟着变，任何构建都不会失败。首跑核对 8 组 / 11 个数字全部一致（零既有漂移）。修法：新增
  第 65 个脚本 `check_api_doc_limits.py` 八段——R1 限流默认、R2 请求体默认（按字节支持 B / KiB /
  MiB 换算）、R3 商户配额默认、R4 支付趋势区间、R5 对账趋势区间、R6 退款明细上限、R7 重跑历史分页、
  R8 价目迁移历史分页；八个文案锚点各恰好命中 1 次、自证下限锚点 ≥ 8、数字 ≥ 10；yml / Java 常量 /
  控制器方法解析不到或命中多处 exit 2，数字不一致或锚点数量不对 exit 1。取舍：只识别明确指向配置 /
  常量的八个句式，不扫 `docs/api.md` 全文所有数字；控制器按完整方法签名 + 固定窗口截取（短签名会
  命中调用处）。已知限制：未纳入人工结案备注 0–512、批量工单 1..200、账本巡检默认 200 / 上限 1000
  等其余限额，也不校验 `docs/api.md` 末尾复述的 `check_console_api_paths.py` `[OK]` 输出。
  十八段反向验证（V1–V3、V5–V18 红或 exit 2，V4 1 MiB→1024 KiB 正对照绿）+ 基线绿 + 复位后绿
  （8 组 / 11 个数字）。
- M175 API 文档里复述的控制台路径守卫输出必须与实跑一致（ADR 0223）：`docs/api.md` 末尾「契约与
  前端调用的守卫」把 `scripts/check_console_api_paths.py` 的 `[OK]` 输出整段抄进正文（当前 `[OK]
  103 处控制台调用（DELETE/GET/POST/PUT）全部命中契约：103 个「方法 + 路径」，覆盖 91 个路径 /
  契约里控制台的 104 个操作，前缀 /api/console`），下一条 bullet 又复述了一次「契约里有 104 个
  控制台操作」。这些数字是手抄的第二事实：前端加删调用、契约增删控制台操作后，路径守卫自己会红或
  输出变了，`docs/api.md` 原地不动，任何构建都不会失败；ADR 0217 的 `check_ops_doc_outputs.py` 只守
  `docs/operations.md`，ADR 0222 的已知限制也点名了这一处。首跑核对整段引用与 bullet 操作数全部
  一致（零既有漂移：103 处调用 / 103 个「方法 + 路径」 / 91 个路径 / 104 个操作）。修法：新增第 66 个
  脚本 `check_api_doc_outputs.py` 两段——R1「当前 `[OK] …`」整段（去空白与反引号后）等于路径守卫
  实跑输出整行；R2 bullet「契约里有 N 个控制台操作」等于实跑「契约里控制台的 M 个操作」；两个句式各
  恰好命中 1 次、自证下限调用 ≥ 80 / 方法 + 路径 ≥ 80 / 路径 ≥ 70 / 契约操作 ≥ 80；依赖脚本返回非 0、
  输出解析不到或低于下限 exit 2，文案不一致、bullet 数字不一致或句式命中数不对 exit 1。取舍：比对
  整段实跑输出而非拆数字重算（脚本改词也要求文档同步）；依赖失败归 exit 2 不冒充文档不一致。
  已知限制：只守 `docs/api.md` 这一处输出，不守 ADR 历史快照，也不扩展其他脚本的引用。
  十五段反向验证（V1–V9、V11–V12 红，V10 引用内换行正对照绿，V13 依赖红 / V14 解析退化 / V15 下限
  → exit 2）+ 基线绿 + 复位后绿（103 处调用 / 103 个「方法 + 路径」 / 91 个路径 / 104 个操作）。
  其中 V15 首轮抓到脚本自身的 bug：下限判断写成元组字典序比较
  `(calls, pairs, paths, ops) < (MIN_...)`，首分量 103 ≥ 80 即判 False，后三个下限形同虚设，已改逐项 `or`。
- M176 告警测试 `input_series` 里的指标名必须可溯源到注册指标（ADR 0224）：`alerts_test.yml` /
  `alerts_test_long_for.yml` 用 `input_series` 手写指标名喂 `promtool`，但 `check_metric_names.py`
  （ADR 0141）只扫 `alerts.yml` 与面板 expr、`check_metric_labels.py`（ADR 0154）只看 label 名、
  `check_metric_label_values.py`（ADR 0213）只看带 `label="value"` 的取值域、定时任务守卫只看
  `@Scheduled` 计数——测试输入序列的指标名无人比对。`promtool test rules` 对不存在的指标名不报错：期望
  「不触发」的用例写错名等于喂空集、测试假绿；多余序列残留旧名 / 拼写错也照样 SUCCESS。首跑核对
  2 个文件 27 条序列 / 20 个唯一指标名（含内置 `up`）全部可溯源（零既有漂移，注册指标 71 个）。修法：
  新增第 67 个脚本 `check_alert_test_series.py` 三段——R1 每条 `- series:` 的指标名（去标签）经
  `yichen_*` 前缀归一化（复用 `check_metric_names.normalize` 剥 `_total` 等后缀）后必须命中注册点，
  `up` 走内置白名单；R2 非 `yichen_*` 且非白名单直接判红；R3 自证下限文件 ≥ 2 且均含 `input_series:` 块、
  序列 ≥ 20、唯一名 ≥ 15、注册指标 ≥ 50，文件缺失 / 解析不到 / 低于下限 exit 2，不可溯源 exit 1。
  取舍：复用 ADR 0141 的注册点扫描与归一化不抄第二套；白名单只有 `up`；不校验 `values` / `eval_time` /
  `exp_labels`（promtool 语义测试负责）。已知限制：只扫两个测试文件，单行 `- series:` 写法（靠下限兜底），
  不校验序列与用例的映射语义。十五段反向验证（V1–V5、V8–V10 红，V6 重复内置 `up` / V7 去 `_total` 正对照绿，
  V11 去 `input_series` 块 / V12–V14 下限 / V15 改坏 `series:` 行 → exit 2）+ 基线绿 + 复位后绿
  （2 个文件 / 27 条序列 / 20 个唯一指标名）。
- M177 API 文档其余限额与配置默认值必须与配置和代码常量一致（ADR 0225）：`docs/api.md` 除 ADR 0222
  守住的八组之外，还手写着人工结案备注 0–512 字 / 撤销原因 1–512 字、补账与退款回写等锁上限
  3000ms、运营总览人工介入窗口默认 24 小时、账本一致性巡检默认 200 上限 1000、差异工单批量
  ids 1..200 与 remark 1..200 字、重跑差异对比明细最多 200 条、逾期收口宽限期默认 7 天；与
  `application.yml` 嵌套默认值、Java 常量、控制器 `@RequestParam(defaultValue)` 与 `requireRange`
  上限是两份独立事实。首跑核对 9 组 / 11 个数字全部一致（零既有漂移）。修法：新增第 68 个脚本
  `check_api_doc_remaining_limits.py` 九段——R1 结案备注 / R2 撤销原因对 `ManualReviewService.NOTE_MAX`、
  R3 / R4 两个同名叶子键 `lock-timeout-ms` 按 yml 嵌套路径解析、R5 人工窗口、R6 账本巡检默认与上限对
  `ConsoleBillingController.ledgerIntegrity` 注解与 `requireRange`、R7 批量工单 ids / remark 对
  `MAX_BATCH_TICKETS` 与 `ReconciliationService.REMARK_MAX_LENGTH`（接口常量）、R8 重跑明细对
  `ReconciliationServiceImpl.RERUN_DETAIL_LIMIT`、R9 逾期宽限对 yml；九个锚点各恰好 1 次、自证下限
  锚点 ≥ 9 / 数字 ≥ 11，解析不到或命中多处 exit 2，不一致或锚点数量不对 exit 1。取舍：yml 按嵌套
  路径解析（叶子名 `lock-timeout-ms` 撞两个键）；控制器方法体按 `\n    }` 截断避免固定窗口扫到下一个
  方法；常量正则接受接口无 `static final` 的 `int` 常量；不扫 `docs/api.md` 全文裸数字。已知限制：
  只覆盖 ADR 0222 遗留清单里能落到单一来源的九组，示例值（`limit=20` 等）与散文语义描述不纳入。
  十八段反向验证（V1–V13 红、V14–V18 exit 2）+ 基线绿 + 复位后绿（9 组 / 11 个数字）。
- M178 契约 query 参数默认值必须与后端 `@RequestParam(defaultValue)` 一致（ADR 0226）：ADR 0159 的
  `check_contract_query_params.py` 只守住 query 参数**名字**与 `required`，从不比对 `schema.default`
  与后端 `@RequestParam(defaultValue = ...)`；契约写 20 后端写 50、一边有一边没写都不让任何构建失败。
  首跑核对 119 个参数 / 43 个操作 / 41 处默认值全部一致（零既有漂移）。修法：新增第 69 个脚本
  `check_query_param_defaults.py`——R1 契约带 `schema.default` 的每个 query 参数在后端必须有相等的
  `defaultValue`；R2 后端每个 `defaultValue` 在契约必须有相等的 `schema.default`；R3 契约 query 参数与
  后端 `@RequestParam` 集合双向一致；R4 自证下限参数 ≥ 100 / 操作 ≥ 35 / 默认值配对 ≥ 35；复用
  ADR 0159 的路径规范化与 `@RequestParam` 属性解析，默认值按标量归一化成字符串比较；解析退化 /
  重复 key / 非标量默认值 / 低于下限 exit 2，默认值不一致 exit 1。取舍：覆盖全部 query 参数而非只看
  带默认值的（R3 兼顾存在性）；重复 key 直接判解析退化而不是后写覆盖。已知限制：只覆盖 query 参数，
  不校验 body `default`、header / cookie 参数，也不校验 `schema.type` 与 Java 类型（M159 同口径）。
  十六段反向验证（V1–V10 红、V11–V16 exit 2）+ 基线绿 + 复位后绿（119 个参数 / 43 个操作 / 41 处默认值）。
- M188 观测栈运行参数必须单一来源（ADR 0236）：ADR 0148 只校验观测栈拓扑引用能否解析，明确留下
  「不校验 `scrape_interval` 这类取值」；compose `prometheus` / `grafana` 的
  `profiles: ["observability"]`、`prometheus.yml` 的 `scrape_interval` / `evaluation_interval`、
  Grafana 的 `GF_AUTH_ANONYMOUS_ENABLED` / `GF_AUTH_ANONYMOUS_ORG_ROLE` /
  `GF_SECURITY_ADMIN_PASSWORD` 与 `docs/operations.md` 的命令 / 抓取间隔 / 匿名只读 / 管理员默认
  口令句仍各自手抄；改 profile 名后 `--profile observability up` 仍成功但观测栈不启动，匿名角色改
  `Editor` 后文档仍承诺只读，密码变量改名后运维照文档设置旧变量以为改掉默认口令。修法：新增第 77
  个脚本 `check_observability_params.py` 五段——R1 compose 两服务 profiles 各恰好 1 个非空字符串且
  相等，文档三条 `--profile` 锚点各命中 1 次且同名；R2 `scrape_interval` / `evaluation_interval`
  为合法正时长（`Fraction` 精确换算秒），文档「抓取间隔 N 秒」等于 `scrape_interval`（支持 `1m`
  ↔ `60 秒`）；R3 Grafana 匿名开关为真、角色严格 `Viewer`、文档启动表行说明「总览面板，匿名只读」；
  R4 `GF_SECURITY_ADMIN_PASSWORD` 为 `${ENV:-默认值}` 形态且文档变量名 / 默认值与 compose 相等；
  R5 自证下限（服务 ≥ 2 / profile 锚点 ≥ 3 / 参数事实 ≥ 7 / 文档锚点 ≥ 6；解析退化、缺文件、YAML
  失败、时长非法、低于下限 exit 2，不一致或锚点次数不对 exit 1）。首跑零既有漂移（profile=
  observability，2 服务 / 3 文档命令；抓取与评估 15s、文档 15 秒；匿名只读 Viewer；默认口令 admin
  由 `GRAFANA_ADMIN_PASSWORD` 覆盖；7 项参数事实 / 6 锚点）；47 段反向验证（V1–V38 红或解析退化、
  P1 抓取间隔 `1m`↔`60 秒` 等价绿、P2 profile 同步 `obs` 绿、P3 管理员口令同步绿、T1–T4 下限抬高
  exit 2）+ 基线 / 复位绿（47/47）。
- M211 控制台写操作前端请求体字段类型与必填性必须被契约接受（ADR 0259）：M152 / ADR 0152 只守
  请求体字段名集合与数组形态，M206 / ADR 0254 只守后端 record 标量类型与 required，M208 / M209
  只覆盖响应 interface，M210 只覆盖 `console.ts` 响应泛型；前端输入 interface、形参内联对象与调用点
  对象字面量的字段类型 / 必填 / 可空 / 枚举 / 数组元素仍可与契约脱节。修法：新增第 87 个脚本
  `check_console_request_types.py`（CI console job，总数 86→87、docs 39 不变、console 47→48）——
  R1 解析 25 个带请求体写操作 / 64 个字段（命名输入 interface 9 个、形参内联对象、调用点对象字面量
  回溯形参类型与 `?`、`StatementImportInput[]` 数组元素），展开 / 未知写法 / 非标识符实参 exit 2；
  R2 按「方法 + 归一化路径」取契约 `application/json` requestBody schema（`$ref` 或数组
  `items.$ref`），复用 M209 `ts_shape` / `contract_shape` 与命名类型别名展开；R3 方向「前端可提交
  类型 ⊆ 契约接受」——契约必填字段不得可选或缺失、前端不得把 null 放进不可空字段（契约可空前端
  不接受 null 不报红）、标量族一致、契约 enum 前端只能子集且不得写宽 string、数组递归核对元素、
  前端多出契约没有的字段报红、契约 requestBody 必填而整包形参可选报红，前端更严格不报红；R4 自证
  下限 schema ≥ 150 / interface ≥ 120 / 命名类型别名 ≥ 2 / 函数 ≥ 95 / 写操作 ≥ 24 / 字段 ≥ 55 /
  标量 ≥ 40 / 数组 ≥ 1 / 契约 enum ≥ 4（退化 exit 2、差异 exit 1）。首跑抓到 2 处同源真实漂移：
  `POST /api/console/payments/{orderNo}/manual-review` 与
  `POST /api/console/refunds/{refundNo}/manual-review` 共用的
  `MarkManualReviewInput.conclusion` 前端写成宽 `string`，契约是 4 值 enum（`ManualReviewConclusion`）；
  `types.ts` 新增 `ManualReviewConclusion` 命名类型别名并把字段收窄过去，`ManualReviewAction.vue` 的
  `CONCLUSION_OPTIONS` 与 `conclusion` ref 同步按 union 标注。修完基线零漂移：25 写操作 / 64 字段
  （标量 62 / 数组 2 / 契约 enum 5 / 字面量联合 5）；基线 + 复位 + 10 正对照 + 28 变异 + 15 退化共
  55/55 反向验证全通过。
- M210 控制台 API 客户端调用声明的响应类型必须与契约成功响应接线（ADR 0258）：M94 / M99 只守
  `console.ts` 的「方法 + 路径」命中契约，M140 只守分页 GET 的 `PageResult<X>` 元素，M103 / M208 /
  M209 守的是 `types.ts` 类型定义形状，M205 守后端控制器 ↔ 契约、M206 守请求体；`http.<method><T>`
  的泛型 `T` 无人核对。修法：新增第 86 个脚本 `check_console_response_types.py`（CI console job，
  总数 85→86、console 46→47）——复用 M103 配对表构建 schema → TS 类型名反查（121 对：同名 82 +
  别名 39；`PageResult` 一对多 12 个 Page），别名反证失败 / 同一 schema 配多个前端类型 exit 2；
  按导出异步函数切块，块内超过 1 个 `http` 调用报红；逐调用核对契约唯一 2xx 成功响应：无 `content`
  不得写泛型、二进制 `{type: string, format: binary}` 必须 `Blob`、JSON 对象 `$ref` ↔ 反查 TS 类型、
  数组 `items.$ref` ↔ `X[]` / `Array<X>`、分页 `$ref` ↔ `PageResult<X>` 且匹配 `items.items.$ref`；
  其他形态显式报红；自证下限 schema ≥ 150 / interface ≥ 120 / 配对 ≥ 110（121）/ 别名 ≥ 30（39）/
  函数 ≥ 95（102）/ 调用 ≥ 95（102）/ 对象 ≥ 65（72）/ 数组 ≥ 8（10）/ 分页 ≥ 10（12）/ 下载 ≥ 4（5）/
  无响应体 ≥ 2（3）。首跑抓到 1 处真实漂移：`POST /api/console/payments/{orderNo}/close` 契约 200
  返回 `OpenPaymentDetail`（无 `merchantId` / `refunds`），`closePayment` 却写 `ConsolePayment`；
  `types.ts` 新增 `OpenPaymentDetail`，`closePayment` 改用该类型，并从 M103 `UNPAIRED_SCHEMAS`
  删除过时豁免（同名 81→82 / interface 124→125 / 字段 849→859 / 未配对 schema 37→36；M208 必填
  685→694 / required+nullable 16→17；M209 配对 120→121 / 字段 849→859 / 标量 739→749 / nullable
  155→157）。修完基线零漂移：102 函数 / 102 调用（对象 72 / 数组 10 / 分页 12 / 下载 5 / 无响应体 3），
  基线 + 复位 + 6 正对照 + 26 变异 + 20 退化共 54/54 反向验证全通过。
- M209 控制台前端字段类型形状必须与契约 schema 一致（ADR 0257）：M103 / ADR 0151 已守住字段名
  （120 对 / 849 字段），M109 / ADR 0157（M208 / ADR 0256 扩到别名）已守住 `required` / `nullable`
  ↔ 前端 `field?` / `| null`，M119 / ADR 0167 只守同名结构 inline 字面量联合；字段类型形状
  （`integer` 写成 `string`、数组写成单对象或换元素类型、对象引用换另一 schema、nullable 反向、
  命名类型别名 `LedgerIntegrityIssue` 展开后与契约 enum 不一致）无人核对。修法：新增第 85 个脚本
  `check_console_type_shapes.py`（CI console job，总数 84→85、console 45→46）——复用 M103
  `ALIASES` 配对（120 对，别名反证失败 exit 2）；R2 标量族映射；R3 字面量联合（含命名类型别名）
  与契约 enum 取值集合相等；R4 对象引用 / 单 `$ref` 的 `allOf` / 数组 `items` 递归核对，引用别名
  按同一张 `ALIASES` 解析；R5 nullable ↔ `| null` 双向一致；R6 泛型 `PageResult<T>.items: T[]`
  允许类型参数但契约 `items` 必须 `$ref`；R7 自证下限 schema ≥ 100 / interface ≥ 80 / 同名 ≥ 70 /
  配对 ≥ 110（120）/ 别名 ≥ 30（39）/ 字段 ≥ 800（849）/ 标量 ≥ 700（739）/ 数组 ≥ 40（50）/
  对象引用 ≥ 25（32）/ 字面量 ≥ 20（28）/ nullable ≥ 100（155）/ 命名类型别名 ≥ 2（2）。首跑抓到
  2 处真实不一致：`LedgerIntegrityFinding.merchantId` 契约漏 `nullable: true`（补上）；
  `PlanPriceMigrationBatch.merchantId` 数据库 `NOT NULL` 且 Java record 非空，但契约 `required`
  漏写、TS 写 `? | null`（契约补 required、TS 改 `merchantId: string`；M208 必填字段 684→685）。
  修完基线零漂移：120 对 / 849 字段（标量 739 / 字面量 28 / 对象引用 32 / 数组 50 含泛型 12）/
  nullable 155；基线 + 17 组变异 + 11 组退化 + 4 组正对照 + 复位反向验证 34/34 全通过。
- M208 契约必填与前端可选性的守卫覆盖显式别名（ADR 0256）：M103 / ADR 0186 已给字段名比对加了
  `ALIASES`（28 组 / 39 对），但 M109 / ADR 0157 的 `check_contract_required.py` 仍只比同名结构，
  改名结构上的 `required` / `nullable` ↔ 前端 `field?` / `| null` 从未核对；整张响应 schema 漏写
  `required` 也被当「不表态」放过；另外 `PaymentBrief` 的注释与 `export interface` 同行导致两个
  解析器同时漏解析。首跑抓到 4 条真实不一致：`SubscriptionPaymentMethod` 整张漏 `required`（补齐
  6 个非空字段）、`Plan.merchantId` 契约必填非空而 TS 写 `? | null`（改为 `string`）、`Refund` /
  `RefundDetail` 的 `required` 漏 `merchantOrderNo`（补齐）。修法：不新增脚本（总数仍 84，仍在
  docs job）——配对集合改为同名 81 ∪ M103 `ALIASES` 39 对共 120 对（别名逐项反证，配对表失效
  exit 2）；配对响应 schema 必须显式声明 `required`；逐字段核对 684 个必填字段与 16 个
  required+nullable 字段的可缺性；`IFACE` 正则兼容同行前置注释并删除过时的 `PaymentBrief` 豁免
  （M103 同名 80→81 / 字段 840→849 / 未配对 schema 38→37）；自证下限 schema ≥ 100 / interface ≥ 80 /
  同名 ≥ 70 / 配对 ≥ 110（120）/ 别名 ≥ 30（39）/ required ≥ 110（120）（退化 exit 2、差异 exit 1）。
  基线 + 11 组变异 + 4 组下限退化 + 2 组正对照 + 复位反向验证 19/19 全通过。
- M207 record 的嵌套对象与数组元素与契约 schema 接线（ADR 0255）：M203 / M204 / M206 只守
  record 顶层字段名与标量类型，对象字段与数组字段只检查「有没有」；`PaymentDetailView.refunds`
  从 `List<RefundRow>` 改成 `List<PaymentRow>`、`RefundDetailView.payment` 换成 `LedgerBrief`、
  `allOf` 可空引用换 schema、`List<String>` 改成 `List<Long>` 或 `items` 类型漂移，被引用的
  record 各自仍能配对，所有既有守卫仍绿。修法：新增第 84 个脚本 `check_nested_record_wiring.py`
  （CI console job，总数 83→84、console 44→45）——根 record 取 M203 `ConsoleViews` 117 + M204
  响应闭包 20 + M206 请求体根 33 并集并递归展开嵌套 record，R1 定义可唯一定位 + 配对 schema
  （别名三表合并冲突 exit 2）；R2 对象字段 `$ref` / 单 `$ref` 的 `allOf` 必须指向该 record
  schema；R3 数组 `List<T>` / `T[]` ↔ `type: array` 且 `items` 必须指向 record schema 或匹配
  标量类型 / format，反方向形态与不支持类型报红；自证下限 record ≥ 140 / 非标量字段 ≥ 65 /
  对象 ≥ 28 / record 数组 ≥ 30 / 标量数组 ≥ 6（退化 exit 2、差异 exit 1）。首跑零漂移：
  146 个 record / 72 个非标量字段（32 对象、33 record 数组、7 标量数组）；基线 + 19 组变异 +
  5 组正对照 + 复位反向验证 24/24 全通过。
- M206 每个 OpenAPI 操作的请求体 record 与契约 requestBody schema 逐端点接线（ADR 0254）：
  响应侧 M203 / M204 / M205 已闭合，请求侧只有 M152 的 `check_console_request_fields.py`（只覆盖
  `/api/console`、只比字段名与形态）；开放 API 请求体无守卫，标量类型、基本类型 required 与
  `requestBody.required` 也无人核对。首跑抓到 `ConsoleSettlementController.reverse` 的契约
  `requestBody.required: true`（`reason` 必填）与控制器 `@RequestBody(required = false)` 不一致，
  已去掉 `required = false` 对齐并保留服务层原因校验。修法：新增第 83 个脚本
  `check_request_body_shapes.py`（CI console job，总数 82→83、console 43→44）——R1 契约带
  `requestBody` 的操作与 24 个控制器里带 `@RequestBody` 的映射按「方法 + 归一化路径」双向相等；
  R2 原始报文只允许白名单端点 / 媒体（通知 JSON + form，schema string），结构化请求体严格
  `application/json`，record / `List<record>` ↔ `$ref` / 数组 `items.$ref`，别名复用 M203
  `ALIASES` + 2 组 `REQUEST_ALIASES`（冲突 exit 2），限定名解析 / 裸类型同名歧义 / 找不到
  record 报红；字段名双向、标量类型复用 M203 映射、数组字段判容器、基本类型 required、
  `requestBody.required` ↔ `@RequestBody(required=false)`；R3 自证下限 controller ≥ 20 /
  请求体操作 ≥ 35 / 结构化 ≥ 34 / 数组 ≥ 2 / 原始报文 ≥ 1 / 字段 ≥ 100 / 标量 ≥ 95（退化
  exit 2、差异 exit 1）；修完基线零漂移（38 请求体操作 / 24 控制器 / 37 结构化含 2 数组 /
  1 原始报文 / 111 字段 / 109 标量）；基线 + 29 组变异 + 5 组正对照 + 复位反向验证全通过
  （36/36）。
- M205 每个 OpenAPI 操作的成功响应 schema 与控制器返回类型逐端点接线（ADR 0253）：
  M203 / M204 只比对返回 record 与契约 schema 的形状，`OpenApiContractTest` 只看路径与方法，
  端点 2xx 指向哪个 schema 无人核对；把 `$ref` 改成另一个已有 schema、换掉数组 / 分页元素或把
  下载响应声明成 JSON，所有测试与静态守卫仍全绿。首跑抓到 `GET /api/console/statements/{statementId}/export.csv`
  的 200 `text/csv` schema 漏 `format: binary`（同族 4 个下载端点均已写），已补契约。修法：新增
  第 82 个脚本 `check_operation_response_schemas.py`（CI console job，总数 81→82、console
  42→43）——R1 控制器映射与契约 136 个操作按「方法 + 归一化路径」双向相等、每个操作唯一 2xx；
  R2 显式识别 void / `ResponseEntity<byte[]>` / `List<T>` / `PageResponse<T>` / 直接 record
  五类返回形态并逐类核对成功响应 schema 接线，别名复用 M203 / M204 的 `ALIASES`，不在白名单的
  返回类型直接报红，JSON 响应严格只允许 `application/json`；R3 自证下限 controller ≥ 20 /
  操作 ≥ 120 / record ≥ 85 / 数组 ≥ 12 / 分页 ≥ 10 / 下载 ≥ 4 / 无响应体 ≥ 6（退化 exit 2、
  差异 exit 1）；修完基线零漂移（136 操作 / 24 控制器 / 96 record / 15 数组 / 12 分页 / 5 下载 /
  8 无响应体）；基线 + 23 组变异 + 4 组正对照 + 复位反向验证全通过。
- M204 控制器返回的 service record 与契约 schema 全量配对（ADR 0252）：M203 只覆盖
  `ConsoleViews.java` 的 117 个视图 record，控制台包外仍有开放 API / 对账 / 计费 / 套餐的
  20 个响应 record 由控制器直接返回；`OpenApiContractTest` 只看路径与方法、前端类型守卫只看
  TS ↔ 契约，后端多字段 / 改名时全绿。首跑抓到 `ReconciliationService.ReconTicket` 后端一直
  返回 `resolvedBy` / `resolvedAt`，契约与前端 `types.ts` 都漏写。修法：新增第 81 个脚本
  `check_controller_response_shapes.py`（CI console job，总数 80→81、console 41→42）——从
  `*Controller.java` 映射方法返回类型取叶类型并递归展开响应 record 闭包（24 个控制器 /
  136 个映射方法 / 20 个 record），R1 闭包内 record 必须配对契约 schema（同名自动 + 7 组
  `ALIASES` 可反证，返回叶类型找不到 app record 也报红），R2 字段名双向（契约可选字段允许
  投影缺席），R3 复用 M203 标量类型族映射，R4 `long` / `int` / `boolean` 必须在 required，
  R5 自证下限 controller ≥ 20 / 方法 ≥ 120 / record ≥ 18 / 字段 ≥ 150 / 标量 ≥ 140（退化
  exit 2、差异 exit 1），同名 record 不同定义冲突报红；契约 `ReconTicket` 与前端 `ReconTicket`
  同步补两个可选可空字段；修完基线零漂移（20 组 / 169 字段 / 158 标量）；基线 + 复位 +
  18 组变异 / 正对照反向验证全通过。
- M203 控制台视图 record 与契约 schema 全量配对（ADR 0251）：ADR 0185 只登记退款一组
  `RefundRow → Refund`，`ConsoleViews.java` 117 个 record 里 116 个没有任何守卫；`OpenApiContractTest`
  只反射路径与方法、前端类型守卫只看 TS ↔ 契约，后端 record 改名 / 改类型时全绿。首跑 26 处缺口：
  契约 `Subscription` 漏 5 个后端实际返回字段（periodUnit / periodLength / periodAnchorDay /
  pendingPlanCode / pendingAmountMinor，账期快照与待生效变更；前端 `Subscription` 同补）；
  5 个月报 schema（CoverageRow / CoverageView / DriftTotals / DriftField / DriftScanView）缺
  `required` 数组导致 21 个基本类型字段被写成可选，DriftView 也漏 required（一并补）。修法：
  扩展既有 `check_console_view_shapes.py`（不新增脚本、总数仍 80，仍在 console job）——R1 117 个
  record 全部配对（同名自动 + 24 组 `ALIASES` 可反证，新增未配对 record 即红）；R2 字段名双向，
  required 不得缺席、契约可选字段允许列表投影缺席（`PlanRow` 是 `PlanDetail` 严格子集）；
  R3 标量类型族映射（含 date → LocalDate、整数族 int/long、未写 format 两种宽度）；
  R4 `long`/`int`/`boolean` 必须在 required、包装类型可空；R5 下限 record ≥ 110 / 字段 ≥ 650 /
  标量 ≥ 500，退化 exit 2。修完基线零漂移（117 组 / 723 字段 / 662 标量）；基线 + 复位 +
  17 组变异 / 正对照反向验证全通过；交付前契约 / 类型 / console 四项检查全绿。
- M202 现行文档点名的验证测试类必须真实存在（ADR 0250）：`docs/security-audit.md`、`docs/operations.md`、
  `docs/api.md`、`docs/code-style.md` 与 `CONTRIBUTING.md` 用反引号点名测试类作为「已验证」证据
  （12 篇现行文档 16 处 / 11 个唯一测试类）；测试改名 / 拆分 / 删除后文档仍指着不存在的类，构建
  全绿。历史叙述里已有 4 个陈旧名（`AGENTS.md` / ADR 0038 / 0116 / 0203），说明漂移真实存在但历史
  快照不追改。修法：新增第 80 个脚本 `check_doc_test_refs.py`（CI docs job，总数 79→80、docs
  38→39）——R1 现行文档反引号里的 `XxxTest` / `XxxIT` 必须在模块 `*/src/test/java/**/*.java`
  有同名文件；R2 扫到测试类 ≥ 100；R3 文档 ≥ 6 / 引用 ≥ 8 / 唯一 ≥ 8，低于下限或读文件失败 exit 2、
  引用缺失 exit 1；只扫 README（剔除 `## Roadmap`）/ CONTRIBUTING / SECURITY / `docs/*.md`，
  不扫 ADR / AGENTS / CHANGELOG；`CREDIT` / `DEBIT` / `LIMIT` 等全大写常量不误判，重复引用不算错，
  不新增白名单。首跑零既有漂移（12 篇 / 16 处 / 11 个唯一 / 170 个测试类）；14 段反向验证（基线 +
  V1–V4 缺失 + D1 重复 + P1–P5 忽略 + T1–T2 解析退化 + 复位）全通过。
- M201 会话 Cookie 加固声明必须与 yml 和 CSRF 装配一致（ADR 0249）：`docs/security-audit.md` 的
  M-6 写着会话 Cookie 显式 `HttpOnly`、`SameSite=Lax`，CSRF Cookie 复用同一组 `SameSite` /
  `Secure` 配置且保持 `HttpOnly=false`；ADR 0247 的 R7 只守 `Secure` 默认关闭与超时 30 分钟，
  `server.servlet.session.*` 也不是 `yichen.*` 键，R2 看不到 `@Value` 默认值漂移。修法：复用第 44 个
  脚本 `check_config_defaults.py` 加 R8——审计锚点与 yml 的 `http-only` / `same-site`、
  `ConsoleSecurityConfig` 两处 `@Value` 默认值、`withHttpOnlyFalse()` 与
  `csrfTokenRepository(cookieSameSite, cookieSecure)` / CookieCustomizer 装配互证；SameSite 支持
  `Lax` / `Strict` / `None` 不写死；自证下限 ≥ 6 处，锚点缺失 / 重复 / 文件缺失 exit 2、值不一致
  exit 1；R8 摘要并入原 `[OK]` 行并同步 operations 引用段；不新增脚本（总数仍 79）。首跑零既有
  漂移（6 处）；19 段反向验证（基线 + V1–V10 变异 + D1–D5 重复锚点 + P1–P2 正对照 + 复位）全通过。
- M200 README 运行时承诺必须与适配器和脚本一致（ADR 0248）：`scripts/check_readme_examples.py` 的
  R6 只守来自 `application.yml` 的配置默认值，README 还手抄三组非 yml 常量——Stripe「超过 5 分钟
  拒绝」、冒烟 `HEALTH_TIMEOUT` 默认 120 秒、压测「失败率低于 1%、p95 低于 800 ms」；改
  `StripePaymentGateway` 的 `Duration.ofSeconds(300)` 或 `smoke.sh` / `load-test.js` 常量后
  README 仍写旧值而构建全绿。修法：复用第 55 个脚本 `check_readme_examples.py` 加 R7——三个
  README 锚点与对应代码 / 脚本来源各恰好 1 处，按秒 / 百分比小数 / 容差比较（`ofSeconds(300)` ↔
  `ofMinutes(5)`、`1%` ↔ `1.0%`、`800 ms` ↔ `800ms`、`rate<0.01` ↔ `rate<0.010`）；自证下限
  3 个锚点 / 4 个取值；锚点缺失 / 多次 / 来源文件缺失或解析不到 / 低于下限 exit 2，值不一致
  exit 1；不覆盖无数字的文档承诺，不新增脚本（总数仍 79）。首跑零既有漂移（3 锚点 / 4 取值）；
  20 段反向验证（基线 + V1–V16 变异 + P1–P3 正对照 + 复位）全通过。
- M199 安全审计报告里的默认值必须与 application.yml 一致（ADR 0247）：`docs/security-audit.md`
  的结论、已修复项与待办风险表复述着调试端点默认 `false`、请求体默认 1 MiB（两处）、Outbox 默认
  每小时清理一次且 SENT 7 天 / DEAD 30 天 / PENDING 30 天、会话 Secure 默认关闭且超时 30 分钟、
  登录失败默认 10 次 / 5 分钟；ADR 0201 只守注解 ↔ yml 与配置参考表，ADR 0245 只守 README
  使用章节，ADR 0242 只守安全审计镜像 tag。修法：扩展第 44 个脚本 `check_config_defaults.py`
  加 R7——审计锚点与 yml 叶子默认值逐项一致（MiB 按字节、会话超时按秒 `30m` ↔ `1800s`、登录窗口
  分钟 ↔ 秒、清理间隔每小时 ↔ 3600000ms）；单值锚点各恰好 1 次、MiB 声明至少 2 处、自证下限共
  ≥ 11 处；锚点缺失 / 多次 / 文件缺失 / 低于下限 exit 2，值不一致 exit 1；R7 摘要并入原 `[OK]`
  行并同步 operations 引用段；不追改历史验证数字，不新增脚本（总数仍 79）。首跑零既有漂移
  （11 处）；23 段反向验证（基线 + V1–V20 变异 + P1–P2 正对照 + 复位）全通过。
- M198 SDK 默认参数必须与 Javadoc 和文档一致（ADR 0246）：`YichenPayClient.Builder` 三个字段
  初始化（请求超时 10 秒 / 最大重试 2 次 / 退避基数 200 毫秒）只定义一次，但 Javadoc、
  `docs/sdk.md`（`maxRetries` 默认 2、退避 `200ms × 次数`）与 README（默认重试 2 次）各自手抄；
  改字段初始化不会让编译或测试失败（测试显式传入 maxRetries / retryBackoff），ADR 0183 的
  `check_sdk_protocol.py` 只守端点与协议字面量。修法：同一脚本加 R4——Builder 三个字段初始化
  与同字段 Javadoc 各恰好 1 处（Duration 统一换算毫秒，`ofSeconds(10)` 等价 `ofMillis(10000)`），
  `docs/sdk.md` 两句声明与 README 一句声明各恰好 1 处并等于对应字段；自证下限 Builder 默认字段
  ≥ 3 / 文档默认声明 ≥ 3；锚点缺失、多次或字段解析不到 exit 2，值不一致 exit 1；`requestTimeout`
  只有 Javadoc 声明不强行补文档，Webhook 示例 5 分钟是调用方参数不纳入；不新增脚本（总数仍 79）。
  首跑零既有漂移（9 处）；19 段反向验证（基线 + V1–V14 变异 + P1–P4 正对照 + 复位）全通过。
- M197 README 使用说明里的配置默认值必须与 application.yml 一致（ADR 0245）：README 的
  「## 开发」到「## 发布」之间手抄着数值 `export` 样例（限流 120 / 10000 / 0、请求体 1048576、
  退款 60 / 60000）、`ENV`（默认 N）断言（审计保留 180、告警等待 900 / DEAD 阈值 50）、正文与
  注释里的请求体 1 MiB 以及默认关闭 / 默认 `fake` 渠道措辞；ADR 0227 只守 ENV 名字、ADR 0201
  只守 operations 配置参考表、ADR 0222 / 0225 只守 `docs/api.md`，改 yml 默认值后 README 仍
  教人照抄旧值而构建全绿。修法：扩展第 55 个脚本 `check_readme_examples.py` 加 R6——使用区间
  内数值 `export ENV=N`、`ENV`（默认 N）、「默认 … N MiB」按字节换算、布尔措辞与三处默认渠道
  措辞捕获值分别对 application.yml 默认值（复用 `check_config_defaults.py` 的 yml 解析），每个
  锚点恰好 1 次；自证下限数值 export ≥ 6 / ENV 默认断言 ≥ 3 / MiB ≥ 2 / 措辞默认 ≥ 5；只扫使用
  章节不扫 Roadmap 历史段，不新增脚本（总数仍 79）。首跑零既有漂移（16 处默认值）；21 段反向
  验证（基线 + V1–V16 变异 + V17–V20 正对照 + 复位）全通过。
- M196 文档站首页的模块表必须与 README 同源并与 Maven 依赖一致（ADR 0244）：ADR 0220 的
  `check_module_dependencies.py` 只校验 README「## 模块」表，M172 修正 README 的
  `yichen-pay-app` 漏依赖后，`docs/index.md` 同一张表仍写「依赖 core」（实际直接依赖 core、
  ledger、adapter-stripe）；两张表的「职责」列也各自手抄，改一边 CI 全绿而文档站首页把人带向
  错误依赖图。修法：扩展第 63 个脚本同时读取 README 与 `docs/index.md` 的「## 模块」表——R1
  两表分别与根 `<modules>` 双向一致，R2/R3 两表依赖列分别与各模块 pom 非 test 内依赖双向一致，
  R4 两表同模块职责非空且逐字一致，R5 自证下限（模块 ≥ 5 / 两表各 ≥ 5 行 / 内依赖边 ≥ 4 /
  职责配对 ≥ 5）；同步修正 `docs/index.md` 的 app 依赖；不新增脚本（总数仍 79）。首跑抓到 2 处
  沿袭漂移，修正后零漂移；20 段反向验证（基线 + V1–V16 变异 + V17–V18 正对照 + 复位）全通过。
- M195 SDK 文档的 Maven 依赖示例坐标必须与项目当前版本一致（ADR 0243）：`docs/sdk.md` 的安装
  示例手抄 `<groupId>io.github.rock</groupId>` / `<artifactId>yichen-pay-sdk</artifactId>` /
  `<version>0.1.0-SNAPSHOT</version>`，根 `pom.xml` 版本升到 `0.2.0-SNAPSHOT` 后 CI 全绿但照抄
  示例会解析不到本地安装的 SDK，groupId / artifactId 写错同样静默失败；README 只有安装命令无依赖
  片段，`docs/openapi.yaml` 的 `info.version` 属契约版本元数据、发布流程不改它，不纳入本期。修法：
  复用 `check_release_coordinates.py` 新增第 9 项——要求 `docs/sdk.md` 的 `<dependency>` 块恰好 1 处，
  块内 `<groupId>` / `<artifactId>` / `<version>` 各恰好 1 处，分别等于根 `pom.xml` 项目级 groupId、
  sdk 模块 artifactId 与根 pom version（新增 `root_group_id()` / `sdk_artifact_id()`，后者被
  `sdk_jar_name()` 复用）；新增 `MIN_SDK_DOC_FIELDS = 3` 自证下限；不新增脚本（总数仍 79）。首跑
  零既有漂移（3 个字段一致）；14 段反向验证（基线 + V1–V12 变异 / 正对照 + 复位）全通过。
- M194 安全审计报告的镜像 tag 复述必须跟部署坐标同步（ADR 0242）：ADR 0232 的
  `check_image_coordinates.py` 已把 PostgreSQL digest、Prometheus tag 与部署镜像固定 digest 收敛，
  但已知限制里留下 `docs/security-audit.md` L-3 复述的 `maven:3.9-eclipse-temurin-21` /
  `eclipse-temurin:21-jre` / `postgres:16-alpine` 未纳入守卫；升级任一基础镜像后守卫仍绿而
  安全审计报告仍写旧 tag，或残留旧 tag / 重复 tag 无人核对。修法：同一脚本增加 R5——从
  `Dockerfile` 每个 `FROM` 与 compose `postgres.image` 派生当前 tag 集合，扫描
  `docs/security-audit.md` 中 `maven:` / `eclipse-temurin:` / `postgres:` 镜像 tag（负向
  lookbehind，纯数字后缀按 host:port 跳过），当前每个 tag 恰好出现 1 次且不得残留旧 tag；
  新增 `MIN_DOC_IMAGE_TAGS = 3` 并入 R4 自证下限；不新增脚本（总数仍 79）。首跑零既有漂移
  （3 处 tag 一致）；15 段反向验证（基线 + V1–V13 变异 / 正对照 + 复位）全通过。
- M193 仓库与文档站元数据坐标必须与 remote 一致（ADR 0241）：ADR 0149 的
  `check_release_coordinates.py` 只扫根目录与 `docs/**/*.md`，`mkdocs.yml` 的 `site_url` /
  `repo_url` / `repo_name` / `edit_uri`、根 `pom.xml` 项目级 `<url>` 与 Issue 模板
  `.github/ISSUE_TEMPLATE/config.yml` 的安全报告 / 文档站链接仍写着 `rock/yichen-pay` 与
  `master`（实际 origin 为 `limengcanyu/yichen-pay`、`docs.yml` 发布分支为 `main`），
  `mkdocs build --strict` 与 CI 全绿但用户点击会 404 / 安全披露入口走错。修法：复用
  `check_release_coordinates.py` 新增第 6–8 项——`mkdocs.yml` 四字段由 origin slug 与 `docs.yml`
  唯一 `on.push.branches` 派生校验，根 `pom.xml` 项目级两空格 `<url>` 等于仓库 GitHub 地址
  （`<licenses>` 内 URL 不参与），Issue 模板安全报告链接与文档站链接各恰好 1 处并等于派生值，
  缺失字段 / 重复键 / `branches` 多条报错，元数据字段数下限 `MIN_METADATA_FACTS = 7`；顺手把
  GHCR 循环变量改名避免遮蔽 `owner/repo`；修正 7 处 stale 坐标，不新增脚本（总数仍 79）。
  首跑对修正前文件 exit 1 列出 7 处不一致，修正后 exit 0；15 段反向验证（基线 + V1–V13 +
  复位）全通过。
- M192 静态守卫必须读取全部告警规则文件（ADR 0240）：ADR 0239 只收敛了规则文件接线，11 个内容型
  守卫仍各自硬编码 `ALERTS = ROOT / "deploy/observability/alerts.yml"`；新增第二个规则文件后新文件里
  的告警名 / 注解阈值 / 指标名 / label 取值 / 抓取选择器 / `app:端口` 全部漏扫且 CI 全绿。修法：抽非
  `check_*.py` 共享模块 `scripts/observability_rule_files.py`（`rule_files()` / `all_text()`，空集
  exit 2），11 个守卫
  （`check_alert_coverage.py` / `check_alert_annotation_facts.py` / `check_alert_doc_facts.py` /
  `check_dashboard_facts.py` / `check_metric_label_values.py` / `check_metric_labels.py` /
  `check_metric_names.py` / `check_observability_wiring.py` / `check_ops_doc_counts.py` /
  `check_scheduled_failures.py` / `check_server_port.py`）全部改按共享清单读取，`check_server_port.py`
  的 `app:端口` 改为跨全部规则文件合计恰好 1 处、测试文件改为 `alerts_test*.yml` glob；第 79 个脚本
  `check_alert_rule_files.py` 加 R7 扫描 `scripts/check_*.py` 赋值语句禁止单规则文件路径常量
  （`MIN_GUARD_SCRIPTS = 50` 自证下限）；脚本总数仍 79。首跑 12 守卫全 `[OK]` 零既有漂移；31 段反向
  验证（12 基线 + V1–V16 变异与正对照）全通过。
- M191 告警规则文件清单必须单一来源（ADR 0239）：`deploy/observability/alerts*.yml`
  （排除 `alerts_test*.yml`）是 Prometheus 实际加载的规则文件，但清单在 `prometheus.yml` 的
  `rule_files`、CI `docs` job 的 `promtool … check rules`、`docs/operations.md` 本地命令与每个
  `alerts_test*.yml` 的 `rule_files:` 四处各自手抄；新增第二个规则文件只放进目录时任何现有检查都
  不失败，Prometheus 正常启动但新规则永远不评估（ADR 0148 只查引用存在，ADR 0238 明确把规则
  文件清单留在判据外）。修法：规则文件清单单一来源改为目录 glob；新增第 79 个脚本
  `check_alert_rule_files.py` 六段——R1 glob ≥ 1 且每个可解析、非空、顶层 `groups:` 非空、无
  顶层 `tests:`；R2 `prometheus.yml` 的 `rule_files` 必须是 `/etc/prometheus/<name>.yml` 集合
  与清单相等；R3 CI `docs` job 的 `promtool … check rules` 行恰好 1 条、`/rules/<name>` 集合相等；
  R4 `docs/operations.md` 本地命令行恰好 1 条且参数序列与 CI 逐项相等；R5 每个测试文件的顶层
  `rule_files` 为裸文件名、集合与清单相等；R6 自证下限（缺文件 / 解析失败 / 结构退化 / 不足
  下限 exit 2，不一致 exit 1）；同步 CI 接线、运维文档章节与脚本登记簿（78 → 79、`docs` 37 →
  38）。首跑零既有漂移（1 个规则文件 `alerts.yml`）；33 段反向验证（基线 + V1–V27 红或解析退化
  exit 2 + P1–P3 正对照绿 + T1 下限抬高 exit 2 + 复位）全通过（33/33）。
- M190 告警语义测试文件清单必须单一来源（ADR 0238）：`deploy/observability/alerts_test*.yml`
  是 `promtool test rules` 的输入，但 CI `docs` job 命令、`docs/operations.md` 本地复跑命令、
  `alerts_test.yml` 文件头运行示例各自手抄两个文件名，四个静态守卫
  （`check_alert_coverage.py` / `check_alert_test_series.py` / `check_metric_label_values.py` /
  `check_ops_doc_counts.py`）各自硬编码文件数组；新增第三个测试文件只放进目录时任何现有检查都
  不失败，它一个断言也不会被执行。首跑抓到既有漂移：`alerts_test.yml` 文件头本地命令只列了
  `/rules/alerts_test.yml`，漏掉 `/rules/alerts_test_long_for.yml`。修法：文件清单单一来源改为
  `deploy/observability/alerts_test*.yml` 目录 glob，四个既有守卫全部改为 glob 取清单；新增
  第 78 个脚本 `check_alert_test_wiring.py` 五段——R1 glob ≥ 2 且每个非空并含顶层
  `rule_files:` / `tests:`；R2 CI `docs` job 的 `promtool … test rules` 行恰好 1 条、参数无重复
  无漏无多（集合相等）；R3 `docs/operations.md` 本地命令行恰好 1 条且参数序列与 CI 逐项相等；
  R4 `alerts_test.yml` 文件头注释命令行恰好 1 条且参数序列与 CI 逐项相等；R5 自证下限（缺文件 /
  结构退化 / 不足下限 exit 2，不一致 exit 1）；同步补全长 for 注释、`alerts_test_long_for.yml`
  注释改为不写死文件数、CI 接线、运维文档与脚本登记簿（77 → 78）。24 段反向验证（基线 + V1–V19
  红 / 缺文件或结构退化 exit 2 + P1–P2 正对照绿 + T1 下限抬高 exit 2 + 复位）全通过（24/24）。
- M189 e2e 断言条数必须单一来源（ADR 0237）：`check_smoke_wiring.py`（ADR 0194）只把
  `scripts/e2e.sh` 断言数当下限（`MIN_E2E_ASSERTS = 20`），`README.md`「脚本依赖 `curl` 与
  `jq`，共 N 项检查」与 `docs/operations.md`「跑一遍 `scripts/e2e.sh`（N 项断言）」各自手抄；
  改大改小、重复写一句或删掉整句都不会让任何构建失败。盘点现行文档还发现两处都写 30 项，而
  `count_asserts()` 实际统计 29 处（其中一条 `expect_jq` 在 `if` 分支里带缩进，手工按行首 grep
  会漏数）。修法：不新增脚本，扩展第 37 个 `check_smoke_wiring.py` 加 R7——复用
  `count_asserts()` 作为唯一实际条数，README 与 operations 两处精确锚点各恰好命中 1 次且等于
  实际断言数（数字前后空白宽容），文件缺失 / 锚点 0 次或 ≥2 次 / 数值不等 exit 1；同步把两处
  文档从 30 改正为 29，历史里程碑与验收记录里的旧数字不追改。17 段反向验证（基线 + V1–V12 红 +
  P1 三处同步 31 绿 + P2 空白宽容绿 + T1 下限抬到 999 红 + 复位）全通过（17/17）。
- M187 本地辅助服务端口必须单一来源（ADR 0235）：ADR 0231 / 0234 只守应用监听端口与开发代理端口；
  PostgreSQL 5432、Prometheus 9090、Grafana 3000 仍分别手抄在 `docker-compose.yml` 三个服务的
  `127.0.0.1:宿主:容器` 映射、`application.yml` 默认 `spring.datasource.url`、compose `app` 的
  `DB_URL`、`scripts/smoke.sh` 的 `DB_URL`、Grafana 数据源 `url` 与 `docs/operations.md` 的配置行 /
  本地启动表 / 排障句里；改任一处漏改其余不会让构建失败，去掉 `127.0.0.1:` 还会对局域网暴露而
  无人拦截。修法：新增第 76 个脚本 `check_local_service_ports.py` 五段——R1 compose 三服务各恰好
  1 条 `127.0.0.1:宿主:容器` 且宿主 == 容器（1:1）、端口 1..65535、绑定地址必须 `127.0.0.1`；
  R2 `application.yml` 默认连接串等 PostgreSQL 宿主端口，compose `app` `DB_URL`（主机必须是
  `postgres`）与 `smoke.sh` `DB_URL` 等容器端口；R3 Grafana 数据源主机必须是 `prometheus` 且端口
  等于 Prometheus 容器端口；R4 运维文档四个精确锚点各恰好命中 1 次；R5 自证下限（服务 ≥ 3 /
  端口事实 ≥ 6 / 绑定服务 ≥ 3 / 消费者 ≥ 8；解析退化、缺文件、非整数、低于下限 exit 2，不一致或
  锚点次数不对 exit 1）。首跑零既有漂移（postgres 5432 / prometheus 9090 / grafana 3000 均
  `127.0.0.1` 1:1，3 个绑定、8 处消费者）；34 段反向验证（V1–V25 红或解析退化、P1–P3 三组端口
  同步正对照绿、T1–T4 下限抬高 exit 2）+ 基线 / 复位绿（34/34）。
- M186 应用端口剩余手抄面必须单一来源（ADR 0234）：ADR 0231 明确把控制台开发端口 5173 留在判据外；
  继续盘点发现 `yichen-pay-console/vite.config.ts` 的 `server.port: 5173` 与代理 `/api` 的
  `target: 'http://localhost:8080'`、`scripts/load-test.js` 默认 `BASE_URL`、`README.md` 的
  `npm run dev` 注释 / k6 Docker `host.docker.internal:8080` /「8080 直接对外暴露」、
  `docs/quickstart.md` 的开发地址 / 代理端口 / 服务默认监听端口、`docs/security-audit.md` 两处裸
  8080 文案都各自手抄；另外 `check_actuator_path.py` 与 `check_context_path.py` 的 `COMPOSE_PATH`
  正则写死 `localhost:8080`，改应用端口后两个路径守卫解析不到 compose healthcheck 而假红。修法：
  不新增脚本，扩展第 74 个脚本 `check_server_port.py` 加 R7——Vite `server.port` 作为开发端口单源
  （1..65535，取不到 / 重复 / 越界 / 缺文件 exit 2），代理 target 与 load-test 默认地址等于
  `server.port`，README / quickstart / security-audit 共 7 个精确锚点分别等于开发端口或应用端口，
  自证下限开发端口 ≥ 3 / 应用端口消费者 ≥ 9；同时把两个路径守卫的 `COMPOSE_PATH` 改为捕获任意
  端口并只取路径组（group 2）。首跑零既有漂移（server.port=8080、vite=5173；开发端口 3 处 /
  应用端口消费者 9 处）；29 段反向验证（V1–V12 端口变异 exit 1、V13–V14 / V18 exit 2、V15–V17
  exit 1、V19 路径守卫端口参数化、P1 开发端口同步绿、P2 16 工件应用端口同步绿、T1–T2 下限抬高
  exit 2）+ 基线 / 复位绿（29/29）。
- M185 Webhook 签名服务端与 SDK 必须用跨模块测试锁定互通（ADR 0233）：服务端 `WebhookSigner` 与
  SDK `WebhookSignatureVerifier` 各自实现 `HMAC-SHA256(secret, timestamp + "." + body)`，
  `check_sdk_protocol.py` 只守头名、`v1=` 前缀与 HMAC 算法名，不比对签名原文拼接方式；两侧现有
  测试各自用自己的 `sign()` 生成再自己 `verify()`，把 `.` 改成 `:` 时两个模块单测与静态守卫仍全绿，
  真实回调验签全部失败；ADR 0183 已把跨模块行为测试留到下一期。修法：给 `yichen-pay-app` 增加
  `yichen-pay-sdk` 的 `test` 作用域依赖（运行时模块依赖表不变，SDK 仍不依赖 app 或 Spring），新增
  `WebhookSignatureInteropTest` 四例——服务端签名拼 `v1=` 通过 SDK 验签并等于共享已知向量；两侧
  对同一输入签名逐字相等且等于已知向量；篡改报文被拒「签名校验失败」；超时间窗被拒「签名已过期」。
  取舍：测试放在签名生产方 app，只加测试依赖不改生产代码，已知向量与跨模块验签同时在位。首跑 4 例
  通过（app 692 → 696）；4 段代码变异（服务端拼接、SDK 拼接、两侧同步改拼接仍被已知向量拦住、
  SDK 前缀 `v1=`→`v2=`）+ 基线 / 复位（6/6）；初版反向脚本按裸文本替换命中 Javadoc 导致假绿，
  改为锚定代码表达式后全红。
- M184 镜像坐标必须单一来源（ADR 0232）：`docker-compose.yml` 与 `scripts/smoke.sh` 各写一份
  PostgreSQL 固定 digest（smoke 注释明确写「升级 PostgreSQL 时两处一起改」）；`prom/prometheus:v3.17.0`
  出现在 compose、CI 两次 `docker run`、`docs/operations.md` 两条本地命令与 `alerts_test.yml`
  文件头注释里；`Dockerfile` 两个 `FROM` 与 compose 三个外部镜像承诺固定 digest
  （`docs/security-audit.md` L-3）却没有守卫。只改一边时冒烟跑的数据库、CI / 文档的 promtool 与
  compose 实际版本静默脱节，或外部镜像退回浮动 tag。修法：新增第 75 个脚本
  `check_image_coordinates.py`——R1 compose `postgres.image` 与 smoke `PG_IMAGE` 默认值逐字相等，
  都以 `postgres:` 开头且固定 64 位 sha256 digest；R2 compose `prom/prometheus:<tag>` 与 CI（恰好
  2 处）、`docs/operations.md`（恰好 2 处）、`alerts_test.yml` 注释（恰好 1 处）全部相等；R3
  Dockerfile 每个 `FROM`（≥ 2）与 compose 所有非 `build` 服务（≥ 3，当前 postgres / prometheus /
  grafana）都必须满足 `<repo>:<tag>@sha256:<64 位>`；R4 自证下限（PostgreSQL 锚点 ≥ 2 /
  Prometheus 引用 ≥ 6 / compose 固定镜像 ≥ 3 / Dockerfile 基镜像 ≥ 2 / 固定 digest 合计 ≥ 5；
  解析退化 / 缺文件 / YAML 失败 / 低于下限 exit 2，不一致或未固定 / 锚点次数不对 exit 1）。
  取舍：带 `build` 的 compose 服务（app）跳过；Prometheus 只比 tag（digest 仅 compose 一处）；
  非 compose 引用次数写死 2 / 2 / 1；不扫 `docs/adr/`、`CHANGELOG.md`、`AGENTS.md` 历史叙述。
  首跑零既有漂移（PostgreSQL 2 处同 digest；Prometheus 6 处一致；5 个镜像均固定合法 digest）；
  25 段反向变异（V1–V21 exit 1、V22–V25 exit 2）+ 正对照同步升级 digest / tag 绿 + 5 段下限抬高
  + 基线 / 复位绿（33/33）。
- M183 服务监听端口必须只有 `server.port` 一份来源（ADR 0231）：`application.yml` 的
  `server.port: 8080` 被手抄到 `Dockerfile` `EXPOSE`、`docker-compose.yml` 端口映射与 healthcheck、
  Prometheus 静态 target 与 `alerts.yml` / `alerts_test.yml` 文案 `app:8080`、`smoke.sh` / `e2e.sh`
  默认地址、OpenAPI `servers[0].url` 以及 `docs/operations.md` / `README.md` / `docs/sdk.md` /
  `docs/security-audit.md`；改端口时任何一处漏改都不会让构建失败，实际后果是流量送进无人监听的
  端口、healthcheck 卡住、抓取失败只表现成 `ServiceDown`、文档把调用方引到旧端口；ADR 0211 / 0212
  只守 quickstart 与 README 里带路径的 `localhost:PORT`。修法：新增第 74 个脚本
  `check_server_port.py`——R1 取 `application.yml` 的 `server.port`（整数或 `${ENV:默认端口}`）为
  唯一期望端口；R2 Dockerfile `EXPOSE` 恰好 1 个端口、compose app 恰好 1 条映射且宿主 / 容器端口
  都相等、healthcheck `localhost:端口` 恰好 1 处；R3 `prometheus.yml` 静态 target 恰好 1 个
  `app:端口`、两个告警文件各恰好 1 处；R4 `smoke.sh` 的 `PORT` 默认值与容器端口、`e2e.sh` 的
  `BASE_URL` 默认值各恰好 1 处；R5 OpenAPI `servers` 本地地址、运维 6 锚点（8 个数字）+ README 4
  锚点 + SDK 1 锚点各恰好命中 1 次、安全审计全部 `localhost:端口`；R6 自证下限（EXPOSE ≥ 1 /
  compose 端口事实 ≥ 3 / 观测 app 端口 ≥ 3 / 脚本端口 ≥ 3 / 文档端口捕获 ≥ 13 / OpenAPI localhost
  地址 ≥ 1 / 安全审计端口 ≥ 3；解析退化 / 缺文件 / 低于下限 exit 2，不一致或锚点命中 0 / ≥ 2 次
  exit 1）。取舍：文档锚点精确匹配不全局扫数字（保留 `PORT=18080`、`5173` 等合法覆盖示例与历史
  叙述）；compose 宿主与容器端口都要等；告警文案纳入。首跑零既有漂移（server.port=8080；Dockerfile
  1 处 / compose 3 项 / 观测 3 处 / 脚本 3 处 / 文档 13 处 / OpenAPI 1 处 / 安全审计 3 处均一致）；
  30 段反向变异（V1–V27 exit 1、V28–V30 exit 2）+ 13 个工件同步改为 8081 的正对照绿 + 7 段下限
  抬高 + 基线 / 复位绿（40/40）。
- M182 契约请求体字段的默认值必须与后端实际兜底行为一致（ADR 0230）：`docs/openapi.yaml` 的
  5 个请求体 schema 共 7 处字段级 `default`（`enabled: true`、`periodUnit: DAY` / `trialDays: 14`
  各两处、批量出单 `limit: 500`、价目迁移 `limit: 200`）承诺省略字段时后端按此处理，真正生效的是
  控制器 / 服务里的兜底表达式与同文件 `static final` 常量；两边可各自漂移，M178 只比 query 参数，
  M181 只看 `default` 是否满足自身约束。修法：新增第 73 个脚本 `check_request_body_defaults.py`——
  R1 契约 `requestBody` 引用 schema 的默认值与登记表双向一致；R2 后端证据文件 + 正则恰好命中 1 次，
  兜底值支持标量字面量与同文件常量（不支持 / 常量解析不到 exit 2）；R3 契约 default 与解析值类型
  严格相等，且同名 DTO record 恰好 1 个并含该字段；R4 自证下限（请求体操作 ≥ 30 / 唯一 schema ≥ 25 /
  默认值 schema ≥ 5 / 默认值 ≥ 7 / 证据 ≥ 7 / 文件 ≥ 4 / record ≥ 5；解析退化 / 缺文件 / 低于下限
  exit 2，不一致 exit 1）。取舍：显式登记 `(schema, field)` → 文件 + 正则，表达式 0 次或 2 次命中都判
  红，常量限定同文件解析。首跑零既有漂移（7 个默认值 / 5 个 schema / 7 条兜底一致 / 5 个后端文件 /
  5 个 record / 35 个请求体操作）；20 段反向变异（V1–V18 exit 1、V19–V20 exit 2）+ 正对照绿 +
  7 段下限抬高 + 基线 / 复位绿（30/30）。
- M181 契约 schema 的默认值必须满足自身声明的约束（ADR 0229）：`docs/openapi.yaml` 里 48 处
  `default:`（41 处 query 参数 + 7 处请求体字段）紧挨着同一 schema 的 `type` / `minimum` /
  `maximum` / `enum`，但此前无人比对；默认值落在非法区间、不在枚举里或类型不符时，按文档省略字段的
  调用方拿到的结果与契约承诺不符。M178 只比 query 默认值与后端 `@RequestParam(defaultValue)` 并在
  已知限制点名不看区间，M141 / M144 只看约束是否被显式拒绝。修法：新增第 72 个脚本
  `check_contract_defaults.py`——R1 默认值符合同一 schema 的 `type`（整数不接受 bool）；R2 数值
  默认值落在 `minimum` / `maximum` 闭区间内（`exclusive*` 边界值判红，倒置区间也判红）；R3 枚举成员
  （类型严格比较）、字符串 `minLength` / `maxLength` / `pattern`、数组 `minItems` / `maxItems` 满足；
  R4 自证下限（default ≥ 40 / 带 type ≥ 40 / 带约束 ≥ 35 / 带区间 ≥ 30 / 带枚举 ≥ 2 / query ≥ 30 /
  components.schemas ≥ 5）；解析退化 / 缺文件 / 低于下限 exit 2，违反约束 exit 1。取舍：递归整份契约
  以纳入 `components.schemas`；类型不符且带数值区间时只按 R1 报红不升级解析退化。已知限制：不解析
  `$ref` 复合约束、不校验请求体字段与后端实际兜底行为、不校验 `format`。首跑零既有漂移（48 处
  default / 48 带 type / 47 带约束 / 45 带数值区间 / 2 带枚举 / 41 query / 7 components.schemas）；
  二十一段反向验证（V1–V11 红、V12 正对照绿、V13–V21 exit 2）+ 基线绿 + 复位后绿。
- M180 API 文档端点说明里的审计动作必须与后端实际记录一致（ADR 0228）：`docs/api.md` 端点表
  「说明」列手写着「写审计 `PAYMENT_CLOSE`」「写 `PLAN_REPRICE`」这类动作承诺，与控制器
  `auditRecorder.record(..., AuditAction.X, ...)` 是两份独立事实；动作名换成另一个合法动作时 M114 的
  三方集合守卫与 M147 的留痕守卫都不会发现，拼错则审计页照文档查永远查不到。首跑抓到 7 处既有漂移
  （已补）：`POST /api/console/plans` 缺 `PLAN_CREATE`、归档缺 `PLAN_ARCHIVE`、退款重放缺
  `REFUND_REPLAY`、工单批量处理缺 `RECON_TICKET_RESOLVE`、批次重跑缺 `RECON_BATCH_RERUN`、手动重扣缺
  `CHARGE_RETRY`、手动回查缺 `CHARGE_RECOVER`。修法：新增第 71 个脚本 `check_api_doc_audit_actions.py`——
  R1 端点表逐行（按方法 + 归一化路径匹配控制台映射，说明里动作声明集合必须等于实际记录集合，漏写 /
  多写 / 写错都报）；R2 全篇声明里的动作名必须是 `AuditAction` 枚举常量；R3 自证下限（docs 端点行 ≥ 60、
  匹配控制台映射 ≥ 30、带动作端点 ≥ 12、表格声明 ≥ 12、全篇声明 ≥ 18、枚举 ≥ 30、控制台映射 ≥ 80）；
  解析退化 / 缺文件 / 低于下限 exit 2，声明与代码不一致 exit 1。取舍：只强制已列在端点表里的控制台
  端点；动作声明只认「写 / 写审计」句式，不按枚举交集硬匹配；散文只查动作名可溯源不强行归属端点。
  已知限制：拆分的多动作句式、未列入端点表的控制台端点不在判据内。十六段反向验证（V1–V7 红、V8 正对照
  绿、V9–V16 exit 2）+ 基线绿 + 复位后绿（69 行端点 / 37 个匹配 / 15 个带动作端点 / 15 条表格声明 /
  21 处全篇声明 / 46 个枚举 / 104 个映射）。
- M179 用户文档里的环境变量名必须命中 `application.yml` 占位符（ADR 0227）：`README.md` 与
  `docs/*.md` 里的 `YICHEN_*` / `STRIPE_*` 是部署与排障时照抄的名字；Spring 对拼错、yml 里根本没有的
  环境变量既不报错也不告警，只当它不存在、继续用默认值。ADR 0182 / 0211 / 0212 各守 README、
  quickstart 与 compose 的一处，其余用户文档里的 ENV 名没有守卫。首跑核对 6 个文件 / 104 处 /
  35 个唯一名全部命中 92 个 yml 占位符（含 1 个故意反例豁免，零既有漂移）。修法：新增第 70 个脚本
  `check_docs_env_names.py`——R1 文档 → yml（每个 `YICHEN_*` / `STRIPE_*` token 必须在
  `application.yml` 的 `${ENV:...}` 占位符里）；R2 反例豁免（`docs/operations.md` 的 `YICHEN_API_KYE`
  恰好出现 1 次，重名、消失或进入 yml 都红）；R3 自证下限（含 ENV 文档 ≥ 5、出现 ≥ 80、唯一名 ≥ 30、
  yml 占位符 ≥ 60）；扫描 `README.md` 与 `docs/*.md`，不扫 `docs/adr/` 与 `CHANGELOG.md`；解析退化 /
  缺文件 / 低于下限 exit 2，名称不一致或豁免次数不对 exit 1。取舍：反例豁免必须计数且不能变成任意
  文档写错名的后门；不要求 92 个 yml 占位符都写进文档。已知限制：不校验文档里的环境变量值，不验证
  compose / CI 是否真的设置该变量。十四段反向验证（V1–V7 红、V8 正对照绿、V9–V14 exit 2）+ 基线绿 +
  复位后绿。
- M172 README 的模块依赖表必须与 Maven 模块实际依赖一致（ADR 0220）：README「## 模块」表的
  「依赖」列是新人理解模块依赖关系的第一张图，与根 `pom.xml` 的 `<modules>`、各模块 `pom.xml`
  的内依赖是两份独立事实，依赖变了表不跟着变构建照常通过，`ArchitectureTest` 只守代码分层不读
  README。首跑抓到 2 处既有漂移：`yichen-pay-app` 的 `pom.xml` 直接依赖 `yichen-pay-core`、
  `yichen-pay-ledger`、`yichen-pay-adapter-stripe`，README 依赖列只写 `core`，漏了 `ledger` 与
  `adapter-stripe`。修法：新增第 63 个脚本 `check_module_dependencies.py` 四段——R1 根 pom
  `<modules>` 与 README 表第一列双向一致、每个模块恰好一行；R2 表内每个依赖 token（全名 `yichen-pay-xxx`
  或去前缀简称 `xxx`）必须是已知模块，且该模块 pom 确实有这条非 test scope 的 `io.github.rock`
  直接依赖；R3 每条内依赖反向必须在表「依赖」列出现；R4 自证下限（模块 ≥ 5、表行 ≥ 5、内依赖边
  ≥ 4；根 pom 或表解析为空、模块 pom 缺失、内依赖指向 reactor 之外 exit 2；业务不一致优先于下限
  exit 1；全绿但数量低于下限 exit 2）。同轮修法：README `yichen-pay-app` 依赖改成
  `core、ledger、adapter-stripe`。十五段反向验证（V1–V11 依赖改回 core / 多加 sdk / ledger 改无 /
  adapter 多加 ledger / 未知 token foo / 重复行 / 删 sdk 行 / 幽灵模块 / 根 pom 删 sdk /
  ledger pom 加 adapter / adapter pom 删 core，V12 test 内依赖正对照保持绿，V13–V15 解析退化
  exit 2）+ 基线绿 + 复位后绿（5 模块 / 5 行 / 5 条内依赖边）。
- M171 文档声明的基础工具链版本必须与仓库真实配置一致（ADR 0219）：README、quickstart、code-style
  里手写着「`./mvnw` 固定 X」「JDK N」「JRE N」这类环境声明，与 `.mvn/wrapper/maven-wrapper.properties`、
  根 `pom.xml` 的 `<java.version>`、`Dockerfile` 两阶段 temurin 基镜像、CI `java-version` /
  `node-version`、`yichen-pay-app/pom.xml` 的 `<nodeVersion>` 是两份独立事实。首跑抓到 3 处既有漂移：
  M59 依赖升级已把 Maven Wrapper 升到 `3.10.3`（`CHANGELOG.md` M59 条目有记录），
  `README.md:1089`、`docs/quickstart.md:6`、`docs/code-style.md:111` 仍写「固定 3.9.9」；JDK 21 与
  Node 主版本 22 当前一致但同样没有守卫。修法：新增第 62 个脚本 `check_toolchain_versions.py` 四段——
  R1 Wrapper `distributionUrl` 解析出的版本必须等于文档 `./mvnw` / `Maven Wrapper` 旁的「固定 X」；
  R2 根 pom `<java.version>`、Dockerfile 构建阶段 `maven:...-eclipse-temurin-N` 与运行阶段
  `eclipse-temurin:N-jre`、CI `setup-java` 的 `java-version` 互相一致，文档每处「JDK N」等于它、
  README「JRE N」等于运行镜像主版本；R3 `frontend-maven-plugin` 的 `<nodeVersion>` 主版本等于 CI
  `node-version`（console job 直接跑 npm，不能与插件下载的 Node 分叉）；R4 自证下限（Wrapper 文档声明
  ≥ 3 处、JDK 文档声明 ≥ 3 处、JRE 文档声明 ≥ 1 处；源配置解析不到或声明不足 exit 2，业务不一致
  exit 1）；只扫 `README.md`、`CONTRIBUTING.md`、`docs/*.md`，`docs/adr/` 与 `CHANGELOG.md` 是历史
  记录不改也不扫。同轮修法：三份文档 3.9.9 → 3.10.3。十八段反向验证全红（V1–V3 三份文档改回 3.9.9、
  V4 源 Wrapper 升 3.11.0、V5–V8 根 pom / Dockerfile 两阶段 / CI JDK、V9–V12 文档 JDK 与 JRE、
  V13–V14 插件与 CI Node、V15–V18 删声明/删 java.version/改 FROM/删 JDK 数 exit 2）+ 基线绿 + 复位后绿
  （3 处 Wrapper 声明 / JDK 21 / Node 主版本 22）。
- M170 运维文档告警表的触发条件必须与 `alerts.yml` 一致（ADR 0218）：`docs/operations.md`「告警与处置」
  表第二列手写着每条告警的阈值、聚合窗口与持续时间，与规则文件是两份独立事实。ADR 0140 只查告警名
  在表里有一行不看内容，`promtool test rules` 不读文档，ADR 0215 只比面板阈值与告警阈值。改规则阈值 /
  `for` / 窗口后文档可能停在旧口径（告警按新口径响、值班照旧口径等），任何构建都不会失败。首跑抓到
  6 行触发条件漏写持续时间：`YichenAppDown`（`for: 2m`）、`YichenOutboxPendingStuck`（`for: 5m`，
  同时漏 `max_over_time` 的 5 分钟窗口）、`YichenOutboxDeadBacklog`（`10m`）、
  `YichenWebhookBacklogAlerting`（`5m`）、`YichenRefundProcessingStuck`（`10m`）、
  `YichenReconciliationTicketsOpen`（`10m`）。修法：新增第 61 个脚本 `check_alert_doc_facts.py`
  （R1 展开记录规则后 expr 的每个 `[N单位]` 窗口必须出现在文档该行，中文「10 分钟」与 `10m` 都认、
  按秒比较；R2 有 `for` 必须恰好声明一次「持续 X」且按秒相等，无 `for` 禁止声明；R3 业务阈值
  `> N` / `>= N` / `== N` 等（0 / 1 是开关边界不算）与 `> scalar(记录规则)` 的 `vector(N)` 必须出现，
  原数字或等价时长均可（86400 写成「24 小时」）；R4 每条告警恰好一行、表内不得有规则里没有的告警名；
  R5 自证下限：告警 ≥ 14、表行 ≥ 14、带 `for` ≥ 12、带窗口 ≥ 6、业务阈值 ≥ 6，解析退化 exit 2，
  业务不一致 exit 1）。同轮修法：6 行补「（持续 …）」。十九段反向验证全红（文档阈值 / 窗口 / 持续 /
  记录规则名 / 删持续 / 无 for 加持续 / 重复行，规则阈值 / for / 窗口 / `vector(20)`，删 expr 解析退化
  exit 2）+ 基线绿 + 复位后绿（16 告警 / 16 行 / 窗口 7 处 / for 13 条 / 阈值 8 个）。
- M169 运维文档里复述的校验脚本输出必须与实跑一致（ADR 0217）：`docs/operations.md` 多处把某个
  `scripts/check_*.py` 的 `[OK]` 输出或「当前实测」数字抄进正文（配置叶子键 / 占位符 / 前缀 / 无默认值
  占位符、compose 变量数与 `${NAME}` 占位符数、默认值比对行、配置键三方一致的叶子数、控制台按钮与
  状态字面量六个计数、脚本登记簿的总数 / job 分布 / 序号区间 / 退役条数），源数据、脚本或 CI 接线一改，
  脚本自己会红、文档不会跟着变，也没有构建会失败。首跑抓到 4 处既有漂移：(1)「yml 共 68 个占位符」
  实跑 96（`check_compose_env.py`）；(2)「共 101 个叶子」实跑 102（`check_config_defaults.py`）；
  (3) 登记簿「`docs` job 22 个 + `console` job 37 个」实际 23 + 36（本期新脚本进 docs job 后 24 + 36）；
  (4)「序号 25–59 连续」实际现役从 26 起（25 属已退役 `check_status_literals`），新脚本后 26–60。
  修法：新增第 60 个脚本 `check_ops_doc_outputs.py`（R1 正文行内引用的配置键 `[OK]` 整段去空白与反引号
  == `check_config_keys.py` 实跑输出；R2「`app` 的 N 个变量全部命中，yml 共 M 个占位符」== `check_compose_env.py`
  第一段输出；R3 贴出的默认值比对整行 == 第二段输出；R4 贴出的「配置键三方一致：…（ADR 0201）」整段跨行
  压平 == `check_config_defaults.py` 输出；R5「当前实测：六个计数」== `check_console_button_states.py` 输出；
  R6「当前实测：登记簿九个数」== `check_script_registry.py` 输出 + 它的 `ci_jobs` / `ORDINAL` / `RETIRED`，
  并反查序号连续、`docs + console == 总数`、点名 == 总数、CI 调用数 == 总数；R7 六个句式各命中恰好一次；
  R8 自证下限（依赖脚本返回 0、叶子 ≥ 60 / 占位符 ≥ 40 / 按钮 ≥ 80 / 字面量 ≥ 20 / 状态域 ≥ 15 / 脚本
  ≥ 55 / 序号声明 ≥ 20，解析退化退出码 2，业务不一致退出码 1））。同轮修法：正文 68→96、101→102、登记簿
  分布 24 / 36、序号 26–60；脚本总数 59→60。十六段反向验证全红（配置键 87→86、compose 变量 18→17、占位符
  96→68、比对行 14→13、叶子 102→101、按钮 154→153、状态域 23→22、docs 分布 24→23、console 分布 36→35、
  序号 26–60→26–59、退役 1→0、前端加按钮、句式改中文数字命中 0 次、复制一份 `[OK]` 行命中 2 次、依赖脚本
  输出改坏 exit 2、CI 挪脚本造成分布漂移）+ 基线绿 + 复位后绿（60 个脚本 / docs 24 + console 36 / 序号
  26–60 / 1 条退役）。
- M168 运维文档与告警测试注释里写死的数量必须对得上单一来源（ADR 0216）：`docs/operations.md` 与
  `alerts_test.yml` 文件头里有一批手抄的「现在有多少」——方法数 / 类数 / task 数 / 默认三态 / cron 与
  fixedDelay 注解数 / 定时配置键数 / 覆盖告警数 / 每条断言数，源码与规则一改不会跟着变、没有构建会失败。
  首跑抓到 3 处既有漂移：(1) 文档写「`alerts_test.yml`（13 条短 for 规则）」实际 15 条；(2) 文件头写
  「覆盖全部 14 条告警」实际 15 条（`alerts.yml` 共 16 条，第 16 条 `for: 26h` 的巡检盲区规则在
  `alerts_test_long_for.yml`）；(3) 文件头写「每条至少两个断言：条件未满足时不触发、满足且经过 for 之后
  触发」，而 `YichenChannelErrors` 与 `YichenLockTimeouts` 各只有一条「触发」断言、没有任何「不触发」断言。
  修法：新增第 59 个脚本 `check_ops_doc_counts.py`（R1 方法数与类数 == 去注释后 `@Scheduled` 注解与文件数；
  R2 task 字面量数 == `jobMetrics.failed("…")` 不同 task 数且 == 方法数；R3 默认三态四数 == 复用 ADR 0210
  `expected_state()`/`file_facts()` 的推导「跑 4 / 不装配 8 / 早退 2」；R4 cron 与 fixedDelay 注解数各自
  对上且和 == 方法数；R5 定时配置键句 == 紧随清单表行数、行键不重复且在 yml 有定义、`@Scheduled` 引用的
  键全部在表里；R6 短 for 规则数 == 该文件不同 `alertname` 数、两测试文件并集 == `alerts.yml` 告警集；
  R7 头里「覆盖 N 条」「每条至少 M 个断言」== 实际，且每条同时有不触发 `exp_alerts: []` 与触发断言；
  R8 自证下限 + 七个数字句式各命中恰好一次，0/2 次都判红）。同轮修法：文档 13→15；文件头改「覆盖 15 条
  告警（第 16 条在 `alerts_test_long_for.yml`）」「每条至少 2 个断言」；给 `YichenChannelErrors`（每分钟+1、
  10 分钟增量 10、规则 `> 10`）与 `YichenLockTimeouts`（单 zone 每分钟+1、增量 10、阈值 `vector(20)`）各补
  一条 `exp_alerts: []` 断言，`promtool test rules` 实跑通过。十七段反向验证全红（方法 14→15、类 9→8、
  task 14→13、在跑 4→3、关掉 8→7、早退 2→1、cron 10→9、fixedDelay 4→3、配置键 20→19、短 for 15→13、
  覆盖 15→14、断言 2→3、删不触发断言、改告警名并集对不上、源码加 `@Scheduled`、句式改成中文数字命中 0 次、
  测试无 alertname exit 2）+ 基线绿 + 复位后绿（14 方法 / 9 类 / 14 task / 16 告警 / 15 条短 for / 20 键）。
- M167 Grafana 面板里手写的数字、图例与引用必须对得上单一来源（ADR 0215）：面板 JSON 里除了查询
  expr，还有一层手写的第二事实——标题「应装 14」不跟着 `@Scheduled` 方法数走、标题「10 分钟增量」与
  查询窗口 / 记录规则不一致、阈值记录规则 `vector(20)` 改了面板红虚线还停在 20 或颜色反了（ADR 0139
  明说面板上色是唯一允许的第二份手写）、`legendFormat: {{status}}` 的 label 改名后图例渲染成空、
  文档与告警里 `面板「…」` 的标题不存在、重复 panel id / title / 重叠格子 / 空 expr。修法：新增第 58 个
  脚本 `check_dashboard_facts.py`（R1 标题计数、R2 阈值配色按序列名唯一关联告警、R3 legend 占位符
  按聚合结果算可用标签并复用 `check_metric_labels.registered_tags()`、R4 面板名引用、R5 文档阈值上色句、
  R6 结构、R7 自证下限）；十四段反向验证全红（标题 14→15、窗口 10→5 分钟、窗口 1→2 小时、阈值
  20→30、阈值 1→2、颜色 green→red、legend status→state、聚合后 legend 加 instance、文档面板名写错、
  文档上色数 20→30、重复 panel id、格子重叠、新增 `@Scheduled` 方法、panels 置空 exit 2）+ 基线绿 +
  复位后绿（11 面板 / 14 方法 / 3 个阈值面板 / 7 个 legend target / 8 个占位符 / 4 处面板名引用 /
  1 处阈值上色句）；首跑零既有漂移。
- M166 运维文档的指标字典必须覆盖全部注册指标、类型一致且无残留旧行（ADR 0214）：ADR 0141 / 0154 / 0213
  守的都是**引用侧**（写出来的指标名 / label 名 / label 取值能否溯源到注册点），反过来那一半没人看——
  指标字典是不是一份完整镜像。三种静默形态：漏列（照字典查认为「没这个指标」）、类型列写错（Counter 与
  Gauge 互换，`rate()` 用在 Gauge 上得数看着像样的错）、残留旧行（改名/删除后查它永远空集）。首跑实测缺
  **9 个**注册指标（71 个里 62 个有行）：`past_due_*` 5 个（ADR 0039 宽限收口）、`yichen_payments_late_callbacks`
  （ADR 0083 关单后迟到通知）、`yichen_payments_recover_enabled` 与 `yichen_billing_charge_unknown_enabled`
  （两条悬置告警的启用门，告警 expr 里就写着它、字典里查不到）、`yichen_scheduled_enabled`（ADR 0210 只在
  prose 提过、没有带类型的一行）。修法：第 57 个脚本 `check_metrics_dictionary.py`，与 ADR 0201 配置参考表
  同形做观测侧对偶——R1 每个注册指标（builder 归一化，与 ADR 0141 同口径）在指标表至少一行、R2 每行类型
  等于注册 builder 类型、R3 每行归一化后必须命中注册点（防残留旧行）、R4 Counter 行以 `_total` 结尾且
  Gauge 行不得以 `_total` 结尾；文档行只认「首列反引号 `yichen_...`、次列类型词」形态（`{...}` 含 `|` 不切
  单元格），缺行报错直接带注册处 `description` 与注册位置；自证下限（注册 ≥ 60 / 行 ≥ 55 / 覆盖 ≥ 60），
  注册侧解析不到下限 exit 2（ADR 0165）。九段反验全红（删 `late_callbacks` 行、类型写反、残留旧名
  `past_due_done`、Counter 缺 `_total`、Gauge 多 `_total`、代码新增指标不补文档、代码改类型、代码改名、
  注册侧 `.builder(` 断开致 exit 2）+ 基线绿 + 复位后绿；已修指标字典补 9 行（修后 71 个注册指标全部有行、
  75 行类型逐一相等）。
- M165 要写死的 label 取值必须能溯源到代码取值域（ADR 0213）：ADR 0154 只守住 label **名**（`{state="DEAD"}`
  当场红），label **值**没人看——`alerts.yml` 的 `yichen_outbox_events{status="DEAD"} > 50` 在状态改名后永不响、
  面板 `yichen_payments_total{result="succeeded"}` 改名后永远空白、`alerts_test.yml` 喂的是手写的同一套值
  （规则与测试一起写错时语义测试反而把错误钉死）、`docs/operations.md` 指标字典写出来的取值也没人看。实测已有
  一处漂移：`PayMetrics` 的 `counter(registry, "closed")` 在指标字典漏列（`created/succeeded/failed` 三行里没有
  `closed`，照运维文档查「关单次数」查不到）。修法：第 56 个脚本 `check_metric_label_values.py`，每个等值 matcher
  按 (指标, label) 找代码取值域——`result` ← `PayMetrics` 的 `counter/refundCounter(registry, "…")` 实参、
  Outbox `status` ← `OUTBOX_STATUSES`、工单 `status` ← `ReconTicketStatus`、`zone`/`target` ← `LockScope` 字段
  （成对写时还校验是一组合法组合）、`provider` ← 各 `provider()` 返回字面量、`task` ← `jobMetrics.failed("…")`、
  `job` ← `prometheus.yml` 的 `job_name`；扫 `alerts.yml` / `alerts_test.yml` / `alerts_test_long_for.yml` /
  面板 expr 与 `docs/operations.md` 指标字典（`label="v1|v2"` 按 `|` 拆值）；四组穷举域（支付/退款 `result`、
  Outbox/工单 `status`）双向一致、其余只查文档值不越界；未登记取值域直接红（ADR 0178 思路）；`exp_labels` 不重复查
  （promtool 强一致于 `input_series`）；三项自证下限 + 域解析为空即 exit 2（ADR 0165）。十三段反验全红（9 段
  越界/漏列、1 段未登记域、1 段域解析为空、2 段解析退化 exit 2）+ 基线绿 + 复位后绿（观测配置 18 个等值 matcher
  含 2 组 zone+target、指标字典 14 个取值、4 组穷举域双向一致）；已修指标字典补一行 `yichen_payments_total{result="closed"}`。
- M164 README 的示例必须与 quickstart 同源并命中契约（ADR 0212）：ADR 0211 把 quickstart 钉上契约并明写
  「README 暂不纳入」，README 这一页的四个事实因此没人核对：演示流程块是 quickstart「演示请求」块的逐字复制
  （**M163 只改了 quickstart 的 3 处 `<id>`，README 那 3 处没动**，两份 15 行块只差这 3 行）、README 自己那条
  `curl localhost:8080/api/payments/PO-xxx`、带路径的 `localhost:8080` 8 处、24 个 `YICHEN_*` / `STRIPE_*` ENV 名
  （写错一个字母是静默的：Spring 对未知环境变量不报错不告警，读配置取默认值）。修法：第 55 个脚本
  `check_readme_examples.py` 五段——R1 同源（两侧含「# 1. 创建支付」的 fenced bash 块逐行相同、各恰好 1 块）、
  R2 README 全文 curl 的 `/api` 路径命中契约（`{x}` 段允许同名占位符 `<x>` 或具体样例值 `PO-xxx`）、R3 内联 body
  键是 `properties` 子集且 `required` 不缺、R4 带路径的 `localhost:PORT` == `server.port`、R5 ENV 名必须在 yml 有
  `${ENV:...}`；五项自证下限（ADR 0165）；契约解析与 curl 折行复用 `check_quickstart_contract`（ADR 0211）。
  十二段反验全红（占位符改回 `<id>`、body 加键、body 删必填、路径写错、占位符改名、方法改 GET、端口改 9090、
  加假 ENV、只动 quickstart 一行、删演示块标记、`localhost` 写坏、ENV 前缀全改名致解析退化 exit 2）+ 基线绿 +
  复位后绿；已修 README 3 处 `<id>` → `<orderNo>` 并加一句说明。
- M163 quickstart 的示例必须命中契约（ADR 0211）：`docs/quickstart.md` 是新人第一份文档，同时手写了
  四个事实的第二份——示例 `curl` 的「方法 + 路径」、内联 JSON body 的字段、「常用配置」表 13 行的默认值、
  示例里的端口——而现有守卫一个都不看它（0181 守 `docs/api.md`、0182 守 `scripts/e2e.sh`、
  0152 守控制台请求体、0201 守 `docs/operations.md`、0202 守 context-path 不是端口）。失败方向都是读者侧
  才炸：契约改字段名，读者照抄示例拿到 400 看不出缺哪个字段；yml 调了默认值，表里还是旧数。
  `mkdocs build --strict` 只查链接与语法，示例里的字段名对它完全合法。实测：`/api` 请求 4 个全部命中契约、
  body 2 处逐字一致、配置表 13 行与 yml 全一致、带路径 `localhost:8080` 6 处等于 `server.port`；
  **唯一真实漂移是路径占位符写 `<id>`（3 处）、契约是 `{orderNo}`**（与 ADR 0161 不合）。修法：第 54 个脚本
  `check_quickstart_contract.py` 五段——R1 端点（只认 `/api`，`{x}` 与 `<x>` 都算一格）、R2 占位符同名、
  R3 body 键是 schema `properties` 子集且 `required` 不缺、R4 配置表 ENV 在 yml 有 `${ENV:def}` 且默认值
  相等（承认 `空` 与 `同 X`）、R5 带路径端口等于 `server.port`；五项自证下限。十段反验全红，并抓出两处
  判据错：下限检查写在 problems 之前会把业务缺口吞成 exit 2；「取不到 URL」是解析器坏、改计入 `unparsed`。
  已修 quickstart 3 处 `<id>` → `<orderNo>` 并加一句「填第 1 步返回的支付单号」。
- M162 定时任务的启用矩阵必须可见（ADR 0210）：M160 给 14 个 `@Scheduled` 方法补了「每轮失败计数」，
  但那只覆盖「跑了之后失败」。「压根没跑」还有两条指标全无的通道——**不装配**（类上
  `@ConditionalOnProperty` 开关默认 false，bean 不存在，`yichen.scheduled.failures` 连序列都没有）与
  **装了早退**（bean 在，方法体第一句 `if (!props.isEnabled()) return;`，失败恒 0）。PromQL 对不存在的
  序列返回空集、不报错，于是「默认部署 14 个任务只有 4 个真的在跑」这件事在告警与面板上都看不见，
  而默认不跑的正是账本巡检、日终对账、订阅扣款、悬置回查。**四步法第四步**：① 统一 Gauge
  `yichen.scheduled.enabled{task="…"}`（1 会跑 / 0 装了早退 / 序列缺失＝未装配），14 处注册，其中 2 处
  传真实开关（`ledger-integrity`、`webhook-delivery`）、12 处传 `true`；不新增 `installed` 指标
  （`count()` 是装配数、`sum()` 是启用数），也不把 `@ConditionalOnProperty` 改成方法体早退（那会改变
  bean 生命周期语义：从「不存在」变成「存在但空转」，本期只要看得见、不改行为）；② 面板第 11 项
  「定时任务：装配 / 启用（应装 14）」两条 query，**不带阈值配色**（装配 6 / 启用 4 是默认部署的正常值，
  配条 14 的红线只会让人从第一天起忽略它）；③ `ScheduledJobRegistryIntegrationTest` 锁死默认矩阵
  （装配 6、跑 4、早退 2、8 个无序列、`count=6` / `sum=4`），改开关 / 改默认值 / 换形态三种改动都会红；
  ④ 运维文档 task 表加「默认」列三态（跑 / 不装配 / 早退）+ 五个开关键对应的 ENV；⑤ 新增第 53 个脚本
  `check_scheduled_registry.py` 七段——failed 与 enabled 双向相等、文档表首列 ↔ 代码 task 名双向、
  文档三态 == 代码推导（`@ConditionalOnProperty` + yml 默认值 / `isEnabled()` 首句早退）、非「跑」的
  必须写键且键在 yml 有定义、面板引用该指标的 target ≥ 2、Gauge 名必须是 `Gauge.builder` 字面量、
  自证下限（task ≥ 12、文档行 ≥ 12、跑 2–6、键 ≥ 3）。九段反向验证全红，**第一轮还抓出三处脚本自身的
  判据错**：「解析下限」把 R1 的业务缺口吞成退出码 2；R4 的「默认值不为 true」不可达（R3 已隐含）；
  R5 按整份文本计数时被自己 description 里的 PromQL 骗过、改成只数 `targets[].expr` 后又被
  `…_enabled_typo` 的子串命中骗过——最终加标识符边界（`(?![0-9A-Za-z_])`）并改成「target ≥ 2」才真的红。
  基线绿 + 恢复后绿（14 个任务 / 跑 4 + 不装配 8 + 早退 2 / 5 个开关键 / 文档 14 行）。
- M158 里程碑表与 README Roadmap 必须双向一致、表格行必须按编号升序（ADR 0206）：同一批里程碑有两份
  人工维护的呈现——本文件的「项目规划」表与 README 的 Roadmap，表下那句「README 中的 Roadmap 与本表
  保持一致」只是声明、没有守卫。每期收尾要手工改五处（表行、本文件的进度 bullet、README Roadmap、
  CHANGELOG 条目、`docs/adr/index.md`），只有 ADR 索引有脚本。实测三处缺陷：**M147 只写进本文件的表、
  README Roadmap 没有这一行**（对外读者以为写入口留痕没做）；表尾连续三期插入位置前移形成
  `M154 → M157 → M156 → M155` 逆序；表行内 87 处 `ADR NNNN` 引用无人核对是否指向存在的 ADR。
  修法：README 补 M147 行、表尾三行按编号升序重排；新增第 49 个脚本 `check_milestone_tables.py` 六段
  （双向覆盖、编号连续、行序升序、ADR 溯源、CHANGELOG 覆盖最近 30 期、自证计数）。
  **四步法第四步**：八段反向验证全红（删 README 的 M147、删本文件的 M147 行、表尾换回逆序、表行写
  不存在的 ADR、README 行写不存在的 ADR、删 CHANGELOG 的 M157 条目、本文件写重复编号、
  `MIN_AGENTS_ROWS` 抬到 500）+ 基线绿 + 恢复后绿。
- M157 控制台写入口必须按登录商户收口、归属判定只有一处（ADR 0205）：控制台三道防线各有守卫——谁能进
  （ADR 0204）、读到哪些商户（ADR 0196）、动手后有没有留痕（ADR 0195）——中间缺一格「写入口进来之后改的
  是不是自己商户的数据」。ADR 0196 明写「只覆盖 GET」、0204 补的是门禁，所以**写侧越权今天没有任何静态
  检查**：新增 `AUTH` 档写端点忘了传 scope，商户就能改他商户的订阅/账单/结算/套餐，而集成测试都用管理员
  （`tenantScope` 返回 null，切不切片结果一样）。另一处：`ConsoleMerchantController` 的私有
  `requireKeyOwner` 是 `tenantScope` 的重复实现，还让「未绑商户」在两处得到 404 与 403 两种答案
  （ADR 0193 只收敛了 `requireMerchant`）。修法：`requireKeyOwner` 搬进 `ConsoleSupport` 改名
  `requireOwnedApiKey`，内部只经 `tenantScope`（管理员放行 / 商户自限 / 越权 404 / 未绑商户 403）；
  新增第 48 个脚本 `check_console_write_scope.py` 六段（归属覆盖、反向成对、切片被消费、单点实现、
  越权出口 404、自证计数），解析器 import 复用租户切片脚本；新增 `ConsoleWriteScopeIntegrationTest` 三例。
  **四步法第四步**：八段静态反验全红（删归档的 tenantScope、硬写 user.merchantId()、ADMIN 用
  requireOwnedApiKey、切片被扔掉、养回第三份 requireKeyOwner、越权改抛 IllegalArgumentException、
  MIN_AUTH 抬 500、白名单塞 ADMIN 端点）+ 运行时反验（越权不抛直接 return）红一例（商户 A 轮换他商户密钥
  返回 200）+ 基线绿 + 恢复后绿。
- M156 控制台写入口必须自己有一条门禁、兜底只承载读（ADR 0204）：`ConsoleSecurityConfig` 末尾原来是一条
  `/api/console/**` → `authenticated()` 的 catch-all，语义是「控制台下没被上文命中的路径，登录就能访问」——对读接口
  是正确默认值（切片由 ADR 0196 成对检查），对**写接口**是最坏默认值。实测 47 个写端点（45 POST + 1 DELETE + 1 PUT）
  里 **10 个只靠它活着**：`auth/logout`、`payments/{orderNo}/recover`、套餐四件、结算确认 + 单份出单 + 单批快照、
  `webhook/deliveries/{id}/retry`（恰好都该对商户开放，所以没人抱怨）；另 **12 个**被「精确 `authenticated`」与宽
  `/api/console/billing/**` 的 `hasRole` 双重覆盖，语义完全由声明顺序决定——宽规则上移一行这 10 个商户自助动作
  立刻全变 403 而脚本全绿。三条既有防线都不覆盖（租户切片脚本「只覆盖 GET」、路由守卫只管前端、写审计只管留痕）。
  修法：兜底拆成 `GET` / `HEAD` → `authenticated()` + 无方法 catch-all → `denyAll()`，失败方向翻成 403；
  10 个写端点补显式 matcher 并注释为何对商户开放；新增第 47 个脚本 `check_console_write_guard.py` 六段，
  **解析器 import 复用** `check_console_tenant_scope` 的 `read_endpoints` / `read_matchers` / `path_matches` / `gate_of`，
  其中 R5 是**精确度优先**（路径段数最多者决定门禁，同段数不同档位算歧义）——不用「覆盖对登记表」，登记会随端点
  增减腐烂；租户切片脚本的 R3 同步把 `HEAD` 视同 `GET`（否则合法的 HEAD 规则被判拼错）。
  **四步法第四步**：八段静态反验全红 + `ConsoleWriteGuardIntegrationTest` 三例（PATCH / DELETE 只读路径 403 而非 405、
  商户建本商户套餐 201）+ 基线绿 + 恢复后绿。
- M155 契约声明的拒绝响应必须覆盖真实出口（ADR 0203）：ADR 0191 的 R6 把「429 / 413 必须声明」绑在
  「声明了 `ApiKeyAuth` 的操作」上，而 `RequestBodyLimitFilter` 的 `shouldNotFilter` 只判 `maxBytes <= 0`
  （任何带请求体的请求都可能 413）、`ConsoleLoginAttemptLimiter` 覆盖的登录端点不在 `ApiPaths.PROTECTED` 里。
  实测：带请求体的 38 个操作里 27 个没声明 413、`POST /api/console/auth/login` 缺 429、10 个最核心的开放 API
  （创建支付 / 查支付 / 退款 / 关单 / 对账三件 / 调试回款）声明了 429 却没声明 401——鉴权要求在契约里隐形。
  契约补 76 行全部 `$ref` 既有组件（补后 413 = 38 / 429 = 32 / 401 = 134）；新增第 46 个脚本
  `check_reject_coverage.py` 六段，其中 R4 出口收敛与真实文件**双向**比对（413 只 `RequestBodyLimitFilter` 与
  `ApiExceptionHandler`、429 只三条限流路径与异常映射、401 只四个鉴权件），判据只认 `setStatus` /
  `status(HttpStatus.X)` / `SC_UNAUTHORIZED` / `sendError` 四种「真的写出状态」形态（`StatusMessages` 是文案表
  不是出口，按码值判定会整张扫成出口）；ADR 0191 的 R6 保留为历史守卫（新判据的超集）。
  **四步法第四步**：十段反向验证全红、基线绿、恢复后绿。
- M154 请求路径口径单一来源（ADR 0202）：`HttpServletRequest#getRequestURI()` 返回**含 context-path** 的完整路径，
  而 Spring Security 的 `requestMatchers` 匹配 servletPath 域。四个自研过滤器五处判定全用前者
  （`ApiKeyFilter` 的 `shouldNotFilter` 与 `isMerchantAllowed`、`RateLimitFilter`、`MerchantRateLimitFilter`、
  `ActuatorSecurityFilter`），而 `server.servlet.context-path` 从来没在 yml 写过（恒为空），两个口径今天同值
  纯属巧合。`shouldNotFilter` 判不中即返回 `true` **整个跳过**，而 `ConsoleSecurityConfig` 尾部是
  `anyRequest().permitAll()`（`/api/**` 本就不在 Security 管辖）、Actuator 非 health 全靠 `ActuatorSecurityFilter`
  ——应用挂到 `/pay` 下时开放 API 鉴权、IP 限流、商户配额、运维密钥保护**同时静默关闭**。实测（真实容器 +
  `context-path=/pay`，各回退一行取红证据）：`/pay/api/payments` 无 Key `expected: <401> but was: <404>`
  （鉴权跳过、请求进控制器查库，404 看起来就是「这单不存在」）、`/pay/actuator/prometheus` 无密钥
  `expected: <401> but was: <200>`（含商户维度指标对外裸奔），而构建全绿；另三例改前是「假绿」——过滤器整个
  跳过时根本不经过判据，`/pay/api/payments` 带错 Key 也不是 401、`/pay/actuator/health` 200、带密钥读指标 200
  全都与判据无关（ADR 0165「空真」的运行时版本）。修法四条：① 新增 `RequestPaths`（`path` / `relative` /
  `normalize`）作**唯一剥离点**——按**路径段**剥（`/payment/api` 不被 `/pay` 剥掉）、去重复斜杠与尾斜杠、
  空与非规范化输入回落 `/`、不带该前缀时**原样返回**（判据自然判不中，宁可 401/404 也不错放）；**不用
  `getServletPath()`**（返回值取决于容器对 `DispatcherServlet` 的映射，是容器行为不是规范保证）；
  ② `application.yml` 显式声明 `server.servlet.context-path: ${YICHEN_CONTEXT_PATH:}`（默认空，不改运行时行为，
  只把键「看见」），注释写明非空时必须同步 healthcheck / `metrics_path` / `smoke.sh` / `e2e.sh` 四处；
  ③ 五处判定全部改 `RequestPaths.path(request)`，`ActuatorSecurityFilter` 是一次读入局部变量再传给 `isHealth`；
  ④ 第 45 个脚本 `check_context_path.py` 六段——R1 除 `RequestPaths` 外不得出现 `getRequestURI()` /
  `getServletPath()` 判路径、R2 yml 必须有声明且默认值为空、R3 四个部署工件路径必须等于
  `context-path + base-path` 后接 `/health` 或 `/prometheus`、R4 `getContextPath()` 只允许出现在 `RequestPaths`、
  R5 `isHealth` 实参必须是 `RequestPaths.path(...)` 或由它赋值的局部变量、R6 自证计数（过滤器 ≥ 4、
  `RequestPaths.path(` 调用 ≥ 4、裸 `getRequestURI()` 残留 0）。取舍：**不做「非空就拒绝启动」**
  （healthcheck、抓取、smoke、e2e、SDK `baseUrl`、前端 `baseURL` 都在代码边界之外，与 ADR 0199 一致：代码侧在
  任何前缀下正确 + 部署工件脚本守默认值一致 + 人工同步）；不在 `ActuatorPaths` 里拼 context-path（两者正交，
  拼了 `matches` 入参就有两种形态）；不改 Security matcher（它本来就在对的域上）；不加「允许非空」开关。
  已知限制：R3 看不到运行时环境变量、SDK 与前端是调用方坐标、反代重写路径、`spring.mvc.servlet.path`
  （`DispatcherServlet` 前缀，与 context-path 不同层）本期不处理。测试踩坑：`TestRestTemplate` 的 rootUri 已含
  context-path，传 `/pay/...` 实际打到 `/pay/pay/...` 被 SPA 回退成 200（红得没意义），必须用 `@LocalServerPort`
  + 绝对地址；`-pl yichen-pay-app` 不带 `-am` 时 core 模块 jar 未 install 会 `ClassNotFoundException`。
  八段反向验证全红（`ApiKeyFilter` 换回 `getRequestURI()`、`RateLimitFilter` 换回、删 yml 声明、yml 默认值改
  `/pay`、compose healthcheck 带前缀、`RateLimitFilter` 自己读 `getContextPath()`、`isHealth` 换成字面量、
  `MIN_FILTERS` 抬到 50），基线绿、恢复绿；运行时证据 `ContextPathScopeIntegrationTest` 五例，
  `RequestPathsTest` 6 例
- M153 配置键必须在 yml 有定义、默认值两侧一致（ADR 0201）：配置守卫一直只做一个方向——ADR 0143 的
  `check_config_keys.py` docstring 明写「只做 yml → 代码」，反向留白的理由是「几乎每个 `@Value` 都带默认值」；
  ADR 0144 的窄化反向只收**没写默认值**的占位符（那种缺键会让启动就崩 `Could not resolve placeholder`），
  `${yichen.x:默认值}` 完全豁免。豁免下积累：实测 yml 里 71 个 `yichen.*` 叶子键、Java 读 63 个键，
  **16 个键只活在注解默认值里、yml 根本没有那一行**，其中 6 个已被 `docs/operations.md` / `docs/api.md` /
  `docs/state-machine.md` 当成可配置项写出来（`charge.retry-delays-days`、`past-due.grace-days`、
  `trial-grace-days`、`payment.recover.enabled`、`settlement.require-clean-reconciliation`、
  `console.overview.manual-action-window-hours`）。文档承诺「可以调」而载体没有那一行，运维只能凭记忆新增，
  层级写错（`billing.charge-retry-delays-days`）时 Spring 的 relaxed binding 对**未知键不报错**——改错的键
  安静躺着、任务仍按注解默认值跑，日志/指标/健康检查全绿，「改了配置没生效」没有任何可见信号。另有一层：
  这 16 个键的默认值只存在于注解里，ADR 0163 只为 19 个定时键建立了「注解 = yml = 文档」三方核对。
  修法：yml 补齐 16 个键（值 == 原注解默认值，按 `billing.charge` / `billing.past-due` / `payment.recover` /
  `settlement` / `console.overview` 归段，环境变量名沿用缩写 `YICHEN_BILLING_CHARGE_*` /
  `YICHEN_PAYMENT_RECOVER_*` / `YICHEN_SETTLEMENT_*`）；`docs/operations.md` 新增「配置参考」整章（87 个
  `yichen.*` 键 + 16 行 server/spring/management 键，三列「键 / 默认值 / 说明」，是 ADR 0163 定时任务清单
  19 键的超集）；新增第 44 个脚本 `check_config_defaults.py` 六段——R1 定义（注解里每个 `${yichen.*}` 必须在
  `application*.yml` 有叶子键）、R2 默认值一致（`${ENV:v}` 含嵌套取最内层 `v` 比对，纯字面量直比，**同一键
  多处注解默认值不同也报红**）、R3 文档覆盖、R4 文档取值（跳过「（引用 …）」形态）、R5 表无死键、R6 自证计数
  （yml 的 yichen 键 ≥ 85、注解键 ≥ 60、表行 ≥ 85）。取舍：**不禁止带默认值的占位符**（ADR 0144 已论证，
  禁止等于把「本地起得来」交给运气，改为「yml 必须有那一行且取值一致」）、不做「键 → 环境变量名」机械校验
  （`yichen.reconciliation.zone` 绑 `YICHEN_RECON_ZONE` 是缩写，强行统一会逼改名并让存量部署静默失效）、
  不重复 `@ConfigurationProperties` 前缀类（ADR 0153 已守）。连带对齐 `docs/operations.md`「配置项必须有人读」
  章节里「只做 yml → 代码一个方向」「带默认值的占位符缺 yml 只是静默取默认值」两句旧措辞，以及脚本计数
  43 → 44。已知限制：只覆盖 `${yichen.*}`（`spring.*` / `management.*` / `server.*` 没有「Java 侧默认值」
  可比）、文档表只保证「键存在 + 默认值一致」不保证说明文字准确、运行期拼接键名（当前 0 处）不在判据里。
  九段反向验证全红（删 yml 的 `charge.batch-size`、删 yml 的 `trial-grace-days`、yml `grace-days` 改 14、
  注解 `trial-grace-days` 改 30、同一键两处写 14/30、配置参考表漏一行、表里写 900、表里塞死键、
  `MIN_YML_KEYS` 抬到 500），基线绿、恢复后绿。
- M152 定时任务触发时区单一来源（ADR 0200）：14 个 `@Scheduled` = 10 个 `cron` + 4 个 `fixedDelayString`，
  `cron` 取 JVM 默认时区，而镜像 `eclipse-temurin:21-jre`（Ubuntu）默认 `TZ=UTC`、`Dockerfile` 无 `ENV TZ`。
  实测 3 个 cron 完全没写 `zone`，正好是最重的三个：`ReconciliationScheduler`（`0 30 1 * * ?` 对前一业务日
  对账）、`LedgerIntegrityMonitor`（`0 40 4 * * ?` 全账试算平衡）、`AuditLogRetentionJob`（`0 30 3 * * ?`
  批量删超期审计）——在容器里按 UTC 触发，换算北京时间 09:30 / 12:40 / 11:30，全落在营业时段：对账与回调、
  退款重放争同一批行锁，全表巡检白天借走 IO 与连接池，审计批量 `DELETE` 与审计写入互斥。`ReconciliationScheduler`
  更是同一个类里两套时区：构造器注入 `yichen.reconciliation.zone` 算业务日（算得对），`@Scheduled` 却没有
  zone。另 7 个有 zone 但散在两个键（`yichen.billing.zone` ×6、`yichen.payment.zone` ×1）。构建全绿的四个原因：
  `@Scheduled` 在测试里不真触发（直接调 `runOnce()`）、本机 macOS 是 `Asia/Shanghai` 看不出差别、
  ADR 0163 只守「yml 有键 + 默认值一致 + 文档覆盖」从不看 `zone`、ADR 0143 只认「多了键」不认「少属性」。
  修法：yml 新增 `yichen.schedule.zone`（`${YICHEN_SCHEDULE_ZONE:Asia/Shanghai}`）作为触发时区单一来源，
  10 个 cron 注解的 `zone` **逐字**统一（非空挡不住「写了另一个键」），4 个 `fixedDelayString` 任务明确不带
  zone（相对间隔与时区无关），`Dockerfile` 加 `ENV TZ=Asia/Shanghai` 兜底，**删掉失去读者的
  `yichen.payment.zone`**——触发时区（任务何时跑）与业务时区（一笔钱算哪一天）是两件事，今天同值是巧合，
  混用后将来业务改 UTC 结算就只能二选一；**不给 compose app 加 `TZ`**（ADR 0145 要求 compose 每个变量都能在
  yml 找到 `${NAME}` 占位符，`TZ` 是 JVM 级变量不该进 Spring 配置，`Dockerfile ENV` 自然进容器环境）。
  新增第 43 个脚本 `check_schedule_zone.py` 六段——R1 cron 必带且逐字等于该字面量、R2 yml 声明且默认值一致、
  R3 `ENV TZ` 与 R2 同值、R4 固定间隔不得带 zone、R5 `app/src/main` 不得出现**空参**的 `ZoneId.systemDefault()` /
  `TimeZone.getDefault()` / `LocalDate.now()` / `LocalTime.now()` / `LocalDateTime.now()` / `new Date()`
  （带参的 `LocalDate.now(zone)` 是正确写法，控制台两处就是这么写的）、R6 自证计数（cron ≥ 9、fixed ≥ 3、
  文件 ≥ 5）。配套 `ScheduleZoneTest` 五例遍历 `target/classes` 下全部已编译类反射读 `@Scheduled`——第一版用
  `ClassPathScanningCandidateComponentProvider` 只扫到 6 个任务里的 2 个 cron，计数断言当场拦下，这就是 R6
  存在的理由。取舍：不用 `spring.task.scheduling.time-zone`（只作用于自建 `ThreadPoolTaskScheduler`，
  与注解 `zone` 并存时谁生效要看有没有自定义 `TaskScheduler` Bean）、不把 cron 集中到一类、不改业务时区语义、
  不引入 `TimeZone.setDefault()`。已知限制：脚本只静态核对，时区真生效靠 `docker run ... date` 手工核对（不进 CI）；
  `ZoneOffset` / `OffsetDateTime` 显式偏移不在 R5 范围；渠道按 UTC 出账单属适配器自身口径；三个业务时区键
  允许分别设置。八段反向验证全红（对账调度删 zone、计费改回 `yichen.billing.zone`、yml 默认值改 UTC、
  删 yml 声明、`ENV TZ` 改 UTC、给固定间隔写 zone、插一句空参 `LocalDate.now()`、`MIN_CRON` 抬到 500）
- M151 Actuator 对外路径单一来源（ADR 0199）：`/actuator` 前缀硬编码九处（安全三处、部署四处、文档两处），
  而 yml 从来没写过 `management.endpoints.web.base-path`。运维加一行 `base-path: /manage` 就同时静默失效：
  `ActuatorSecurityFilter` 判 `startsWith("/actuator/")` 不命中 → **含商户维度指标的 `/manage/prometheus`
  绕过运维密钥**；该路径不在后端前缀里 → `SpaFallbackResourceResolver` 回退成 `index.html`（**200 + HTML，
  只判状态码的探针以为活着**）；compose healthcheck 与 `smoke.sh` 打 404 → unhealthy；Prometheus 抓 404 →
  `up == 0` 误报。修法：yml 显式声明 `base-path: ${YICHEN_ACTUATOR_BASE_PATH:/actuator}`，新增
  `ActuatorPaths`（`@Value` 同键同默认值，`base/health/isHealth/matches/spaPrefix` 按路径段匹配），
  `ActuatorSecurityFilter`、`ConsoleSecurityConfig`（`csrfFreePaths()` + `permitAll(health(), health()+"/**")`）、
  `SpaFallbackResourceResolver` + `ConsoleWebConfig` 全部改派生；**历史默认前缀 `actuator/` 永远算后端路径**
  （改 base-path 后旧地址必须稳定 404，不能变成 200 的首页——先写集成测试才发现首轮返回 200）；部署四处保持
  字面量，由第 42 个脚本 `check_actuator_path.py` 六段守一致性（R1 字面量、R2 yml 声明与默认值一致、
  R3 四个部署工件路径 = base+/health 或 base+/prometheus、R4 抓取端点在 exposure 里、R5 三个消费者引用、
  R6 自证计数）。连带修掉两处解析：`check_console_tenant_scope.py` 与 `check_console_route_guard.py` 把
  `actuatorPaths.health() + "/**"` 里的 `"/**"` 当成完整路径，那条 `permitAll` 变成「匹配一切」，控制台
  44 个 GET 的门禁与管理员专属判定当场全塌——改为「纯字符串字面量才算路径」、动态参数单独计数，并给路由
  守卫补上先剥离注释。八段反向验证全红；`ActuatorBasePathIntegrationTest` 五例（`/manage/health` 200、
  `/actuator/health` 404 且非 HTML、`/manage/prometheus` 无密钥 401 / 带密钥 200 + `text/plain`、
  `/actuator/prometheus` 404）。
- M150 开放 API 路径清单单一来源（ADR 0198）：一条开放 API 路径要在四处清单里生效——
  `ApiKeyFilter` 验不验 Key、`RateLimitFilter` 按不按 IP 限流、`MerchantRateLimitFilter` 计不计商户配额、
  `ConsoleSecurityConfig` 放不放行 CSRF，四处此前各列一遍字面量（7 / 7 / **6** / 8）。`/api/plans`
  抄全了三处、商户配额那处漏了：商户密钥打 `/api/plans**` 不受配额约束。新增 `ApiPaths`（7 / 5 / 1 +
  按路径段匹配的 `matches`）作为唯一来源，四个消费者全部改派生（CSRF 走 `csrfFreePaths()`、
  `permitAll` 走 `publicPaths()`，`/actuator` 留作本文件独有例外）；新增第 41 个脚本
  `check_api_prefix_lists.py` 六段（单一来源、集合关系、端点覆盖、死前缀、公开端点必须验签、自证计数）；
  `MerchantRateLimitIntegrationTest` 增两例（`/api/plans` 也计配额、对账对商户仍 403）；八段反向验证全红。
- M149 开放 API 商户范围统一经 ApiMerchantScope（ADR 0197）：`ApiKeyFilter` 对平台全局密钥也会写
  默认商户，只有商户密钥才额外写 `MERCHANT_KEY_ATTRIBUTE`，所以判断必须看后者，收敛入口是
  `ApiMerchantScope.of(merchantKey, merchantId)`。控制器里两种写法只差一个实参：`/api/payments` 的
  建单/查询/退款/关单都直接传 `merchantId`，平台密钥被钉在默认商户上——查别家商户的支付单 404、
  退款与关单同样 404，权限反转且静默。新增第 40 个脚本 `check_api_merchant_scope.py` 六段（前缀诚实、
  范围覆盖、禁止裸用、实参口径、白名单诚实、自证计数含 `of` 定义唯一）；三处控制器改走同一口径
  （支付四端点是行为修复，建单与建套餐行为不变，`#createFromPlan` 归属与范围收敛成一个 `scope`）；
  `of` 在商户密钥缺商户时抛异常不静默放开；`ApiMerchantScopeIntegrationTest` 三例 +
  `ApiMerchantScopeTest` 三例；八段反向验证全红。
- M148 控制台读接口必须按租户切片（ADR 0196）：两条防线各管一件事——`ConsoleSecurityConfig` 的
  matcher 决定「谁能进路径」、方法体里的 `ConsoleSupport.tenantScope(user)` 决定「看到哪些商户的数据」
  ——组合才正确，此前无人检查。三个拆法构建全绿也能发生：GET 忘切片（集成测试大多用管理员账号，
  管理员 `tenantScope` 返回 null）、按商户切的 GET 被挪进管理员门禁（商户 403、切片成死代码）、
  matcher 路径拼错（端点静默落 catch-all）。守卫一建就抓出两处真缺口：
  `GET /api/console/settlements/monthly/statements/coverage` 被错列在 POST 管理员 matcher 里、
  `GET .../drift-scan` 压根没有 matcher，两条一直靠方法体判断兜住；已并进一条 `HttpMethod.GET`
  管理员 matcher（方法体判断保留作纵深）。新增第 39 个脚本 `check_console_tenant_scope.py` 六段
  （切片覆盖、门禁成对、matcher 命中、白名单、切片结果被消费、自证计数），并把 `tenantScope` 的
  「切片」与「反向门禁」分开判；新增 `ConsoleTenantScopeIntegrationTest` 四例（越权参数不能放宽、
  跨商户视图商户 403 / 管理员 200、管理员可见多商户）。七段反向验证全红；去掉 `listSubscriptions`
  切片后脚本绿而集成测试两例红，证明「有没有写」与「写了是否生效」是两层守卫。
- M147 控制台每个写入口都必须留痕（ADR 0195）：47 个控制台写映射里有 4 个方法体连 `AuditAction.*`
  都没有——`POST /api/console/merchants`（`createMerchant`）、`POST /api/console/users`
  （`createUser`，带密码）、`POST /api/console/auth/login`、`POST /api/console/auth/logout`。
  既有守卫只守「已登记的动作用得对不对」（ADR 0162 / 0171 / 0173 的三方一致、无死动作、不跨资源、
  引用侧纳管），**从不问「这个写入口登记了没有」**：建商户意味着此后一切流水挂在它名下、建用户意味着
  多一个人能登进控制台，这两条没有任何痕迹；成功登录也是零记录（M24 的 limiter 只统计失败、M124 只盯
  落库失败），账号被借用时无线索，也分不清自然过期与主动登出。且这个洞不会自己暴露：审计页筛
  「新建商户」只有空结果，看的人会得出「这段时间没人建过」。决策：① `AuditAction` 补
  `MERCHANT_CREATE` / `CONSOLE_USER_CREATE` / `CONSOLE_LOGIN` / `CONSOLE_LOGOUT`（共 46 个），资源
  `MERCHANT` / `CONSOLE_USER`，登录登出的 targetId 取用户 id、detail 记 `ip=`；② 登出必须在
  `clearContext()` 之前取 `Authentication`（清完就拿不到「是谁退出的」），未登录的登出是幂等 no-op、
  不写没有 actor 的审计；③ 建用户 detail 只写用户名与角色，明文密码绝不进审计（默认保留 180 天）；
  ④ 来源只取 `getRemoteAddr()`，不解析 `X-Forwarded-For`（无可信代理配置时可被伪造，等于给追责链掺假）；
  ⑤ 三方一致同步：`AuditAction` 46 常量、`AuditLogView.vue` 的 `ACTION_OPTIONS` 46 项、契约三处 enum
  （`AuditLogRow.action`、审计查询参数、`ReconTicketTimelineEntry.action`）与「那 42 个审计动作」改 46；
  ⑥ 新增第 38 个脚本 `check_console_write_audit.py` 六段（R1 每个写映射方法体必须有
  `auditRecorder.record(`、R2 第 2 个实参必须 `AuditAction.<CONST>`、R3 一个方法只记一条、R4 豁免表
  默认空且理由必须命中、R5 自证计数 ≥ 40 且覆盖数 = 写入口数 − 豁免数、R6 引用动作必须已声明）；
  ⑦ 新增 `ConsoleWriteAuditIntegrationTest` 五例（建商户 / 建用户 detail 不含明文密码 / 登录 actor 是
  本人 / 主动登出 / 无会话登出被拒且不留空 actor 审计）。取舍：不记登录失败（失败时没有可信 actor，
  记一条等于造假记录）、不给 GET 记审计（写入口边界要清晰）、不用 AOP 自动织入（记不到业务动作名与
  资源，且会让 R1 的按方法体核对失去判据）、不因审计失败回滚主流程。已知限制：不含失败尝试、detail
  不含请求体、反代后 ip 是网关地址、R1 判不了「被 `if` 挡住」。七段反向验证（删建商户审计、动作写裸串、
  同方法记两条、豁免死条目与空理由、抬上下限、引用不存在的枚举常量、基线绿）全红且各自指向该处；
  另加一层不靠脚本的证据：把密码写进 detail 时 `detail 不含明文密码` 一例会红。
- M146 CI 必须真的把构建产物起起来跑一遍（ADR 0194）：`docker` job 用 `build-push-action` 构建出
  `yichen-pay:ci`、用 Trivy 扫过，**但从未 `docker run` 它**；`scripts/e2e.sh` 的 30 项断言只在开发者
  机器上跑过，`check_e2e_endpoints.py` 保证的是「脚本里的 URL 都在契约里」，不是「服务能起来」。
  四条静默方向：Flyway 在空库跑不通（构建阶段 `-DskipTests package`，迁移一行不执行，镜像照样产出）、
  `/actuator/health` 被改名（compose 的 healthcheck 只服务本地）、非 root uid 对 jar 没权限（启动即死）、
  ENTRYPOINT 丢掉 `exec`（信号转发失效、优雅停机退化）；再加一条「e2e 自己漂了也红不了」——把期望码
  201 改成 200，没人跑它就永远绿。决策：① 新增 `scripts/smoke.sh` 起 PostgreSQL（与 compose 同一个
  pinned digest）+ 应用容器，等 `/actuator/health` UP（`HEALTH_TIMEOUT` 默认 120s，容器提前退出立即
  失败），再以 `BASE_URL` 跑 `scripts/e2e.sh` 并透传退出码，失败先 dump app 容器最后 200 行日志；
  容器/网络固定 `yichen-pay-smoke-{db,app,net}` + `io.yichen.project=yichen-pay` 标签，清理只按精确名；
  ② `ci.yml` 的 `docker` job 在漏洞汇总之后加「启动镜像并跑端到端冒烟」；③ 新增第 37 个脚本
  `check_smoke_wiring.py` 六段判定（位置与顺序、真调 e2e 且传 `BASE_URL`、不吞退出码、不许
  `continue-on-error`、清理不许全机级过滤、变量后跟中文必须 `${VAR}`）+ 自证计数；④
  `docs/operations.md` 加「镜像冒烟」一节并把「这 21 个脚本」改正为 37。取舍：不复用 compose
  （`app` 带 `build:` 会二次构建、项目名与卷与本地开发共用，CI 里清理不干净）、k6 压测不进 CI
  （共享 runner 上 p95 会抖）、失败即红不加 `continue-on-error`。踩坑：`echo "…（$APP_NAME）----"` 里
  变量后紧跟全角括号，bash 把多字节字符前半截当成变量名的一部分，`set -u` 下报 unbound variable，
  清理函数中断、容器全留下——清理一律写 `${VAR}`，并把这条做成 R5 判据。验收：本地实跑
  `APP_IMAGE=yichen-pay:smoke-local PORT=18099 bash scripts/smoke.sh` → 11s 健康、e2e 30 项全绿、
  无残留；反向验证 6/6 段红；真跑红态（e2e 期望码 201→200）冒烟 exit 1、日志里能看到 ❌ 与容器日志、
  退出后无残留。
- M145 「商户不存在」只有一个出口，且是 404（ADR 0193）：同一条件在 9 个按商户写的控制台入口上
  给出三种结果——`createUser` / `createApiKey` 抛 `IllegalArgumentException`（400）、Webhook 与
  结算/月度出单抛 `NoSuchElementException`（404）、`POST /api/console/plans` 一处不判
  （`plan.merchant_id` 外键违约 → 500 + `/error`，正是 ADR 0192 写下的「单独一期」）。判定还被手抄
  五种形态：两份私有 `requireMerchant`（`ConsoleMerchantController`、`ConsoleWebhookController`
  各 4 行同文案）、五处内联 `merchantExists`、两处「`UPDATE` 影响 0 行」；trim 也不一致——批量出单
  对 `merchantIds` 逐个 `trim()` 后再判，其余入口不 trim，同一个 `" MRC-DEFAULT "` 在一处能过、
  在另一处 404。契约侧同样漏：`consoleCreateUser`、`consoleCreateMerchantApiKey` 只声明 400，
  `consoleCreatePlan` 只声明 400/409，三处都没有 404。决策六条：① 新增
  `ConsoleSupport.requireMerchant(ConsoleAdminRepository, String)` 作唯一入口，`null`/空白/查不到统一
  `NoSuchElementException("商户不存在: " + id)`（已映射 404 + message），**返回 `trim()` 归一化后的 id
  且调用方必须使用返回值**——「判的时候 trim、写的时候不 trim」才是真正的坑；② 9 个写入口第一段
  调用它，两个私有 helper 删除，`createApiKey` / `createUser` 由 400 改判 404；③
  `updateMerchantStatus` / `updateMerchantQuota` 前置 helper，「影响 0 行」降级为
  `IllegalStateException`（判过存在还 0 行是真异常）；④ `consoleCreatePlan` 在 `owner != null` 时先判
  存在（不指定则由用例层回落默认商户）；⑤ 契约补 3 处 404；⑥ 不做全局
  `DataIntegrityViolationException` → 404 兜底（同 ADR 0192，会把每处漏判包装成看起来正常的 404）。
  新增第 36 个脚本 `check_console_merchant_guard.py` 六段判定（单点实现、结构覆盖、反向不漏、
  出口形态、契约 404、自证计数 ≥ 9）与 `ConsoleMerchantGuardIntegrationTest` 六例；六段反向验证全红、
  不动文件为绿。已知限制：只判存在不判状态、每入口一次查询不缓存、全局外键违约仍是 500（保留为漏判
  信号）、只覆盖控制台控制器。
- M144 请求体文本的列宽上限必须显式拒绝，契约、后端常量表与建表列宽三方对齐（ADR 0192）：
  契约 79 个请求体文本属性里只有 5 个声明了 `maxLength`，各聚合的 `requireText` 只判「非空」，
  长度上限的唯一执行者是数据库 `VARCHAR(n)`；`ApiExceptionHandler` 里没有
  `DataIntegrityViolationException` 处理器，所以 65 字商户订单号、65 字客户号、256 字 token、
  513 字 webhook endpoint 全部在 `INSERT` 那一刻被 PostgreSQL 拒绝，冒到 `/error` 变成 500——
  调用方看到「服务端故障」，真实原因是「多了一个字符」，重试永远不成功。同轮挖出另外两处：
  `recon_diff_ticket.remark` 控制台批量入口校验 200 字、开放 API 的 `resolve` 一个字都不判
  （同一业务动作两个入口两种结局）；`price-migrations.limit` 的 `clamp` 把 0 当默认、把 5000 截成
  1000 返回 200，与契约 `minimum: 1, maximum: 1000` 矛盾。决策五条：① 新增
  `app.support.ColumnWidths`，`表名.列名` 为键、唯一入口 `requireWithin(column, value)`，只判上限、
  `null` 放行（非空语义留在各聚合原有中文消息），超宽抛 `IllegalArgumentException` → 400 且消息带
  列名与实收长度；② 列宽真实来源是 Flyway，`ColumnWidths` 是运行时镜像，脚本同时比对 DDL 与运行时
  两处宽度；③ 契约 26 个请求体属性补 `maxLength`（默认等于列宽，`remark` 两入口统一更严的 200，
  脚本校验 `maxLength <= 列宽`）；④ 请求体 `limit` 越界一律 400，并把判定提到查库**之前**
  （越界与否不该取决于套餐是否存在）；⑤ 不做全局 `DataIntegrityViolationException` 兜底把 500 改 400
  （会掩盖下一条漏判，还会把 PostgreSQL 的列名回显给调用方）。新增第 35 个脚本
  `check_body_lengths.py` 六段判定（R1 DDL↔登记表、R2 契约↔登记表含「不超过列宽」、R3 登记表↔运行时
  宽度与「至少一处调用点」、R4 反向未登记、R5 请求体区间不许钳制、R6 自证计数），另加
  `ColumnWidthsTest` 四例与 `RequestBodyLengthIntegrationTest` 六例——每个字段都成对验「多一字符
  400」与「恰好等宽通过」，只测 400 分不清「判定正确」与「判定过严」。取舍：不引 Bean Validation
  （会分裂中文错误消息风格）、不按字节校验（`VARCHAR(n)` 按字符计）、`maxLength` 用列宽而非更保守的
  值（更严是产品决策，如 `remark` 的 200）。已知限制：外键不存在仍是 500、不覆盖 `CHAR(n)` 与数值列、
  列宽下调仍需人工判断「线上是否已有超宽数据」。十段反向验证 10/10（含 R3c 运行时宽度与登记表不一致、
  R6 自证计数空真），第三重验证把 `requireWithin` 改成「返回截断值」——6 例集成测试红 4 例，
  其中两例直接复现原来的 500（`/api/payments`、`/api/subscriptions` 都变成
  `{"status":500,"error":"Internal Server Error"}`）。
- M143 错误响应的 `message` 必须由所有错误出口真实返回，429 / 413 必须显式声明（ADR 0191）：
  契约 `ErrorResponse` 把 `message` 列为必填，136 个操作的 366 个错误响应条目里 356 个引用它，
  等于承诺「任何错误响应都有一句可展示的话」；而运行时的四类出口里有两类不满足——
  **29 处 `new ResponseStatusException(...)`** 与 Spring 兜底（未映射 404、方法不支持 405、
  CSRF 403、未捕获 500）都落到 `/error`，body 是 `{timestamp,status,error,path}` 没有 `message`，
  前端 `errorMessage()` 读 `data.message` 读不到就退化成 axios 的英文串（M141 已在 `requireRange`
  上踩过一次，当时只改了那一处调用点）。第二处不一致是状态码集合：`RateLimitFilter` /
  `MerchantRateLimitFilter` / 登录失败限制会返回 429、`RequestBodyLimitFilter` 返回 413，契约里
  `429` / `413` 各 0 条、`Retry-After` 零声明；另查出 14 个错误响应只写了 description、
  没有任何 `application/json` schema。决策五条：① 新增
  `@ExceptionHandler(ResponseStatusException.class)`，状态码沿用、`message` 取 `getReason()`、
  为空时按状态码给中文默认（`StatusMessages`），29 处调用点一行不改；② 新增
  `ApiErrorAttributes extends DefaultErrorAttributes`（Spring Boot 4 的包是
  `org.springframework.boot.webmvc.error`，不是 `boot.web.servlet.error`）在原生字段外补
  `message`，并把 `No message available` 占位串一并替换；③ 契约新增复用响应 `RateLimited`
  （429 + `Retry-After`）与 `PayloadTooLarge`（413），31 个 `ApiKeyAuth` 操作全部补 429、
  其中 11 个带 body 的补 413，另给 14 处无 body 形状的错误响应补 `ErrorResponse`；
  ④ 新增第 34 个脚本 `check_error_responses.py` 七段判定（R1 处理器含 message / R2 过滤器错误体
  含 message / R3 抛 `ResponseStatusException` 必须有处理器 / R4 兜底必须**写入** message /
  R5 401 个非 2xx 响应都能追到 `required [message]` / R6 开放 API 的 429 与 413 与
  `Retry-After` / R7 自证计数）；⑤ 新增 `ErrorResponseShapeIntegrationTest` 四例（兜底 404、
  405、控制台 `ResponseStatusException` 404 带 reason、未登录 401）。取舍：不逐个改 29 处调用点
  （一处 handler 覆盖现在与将来）；不把兜底 body 收窄成只有 `message`（原生字段对排障有用，
  契约没有 `additionalProperties: false`）；429/413 只对开放 API 强制（控制台前端不按契约生成，
  形状由 R5 兜住）。踩坑：反向验证 R4 第一版判「类里含 `"message"` 字符串」，被
  `attributes.get("message")` 这个读取命中，把 put 改成别的键仍然绿，收紧成
  `put\(\s*"message"` 才红；集成的兜底 404 不能用 `/nope`——SPA 深链会把无扩展名的前端路由
  回退成 200 index.html，要用 `/api/` 前缀。
- M140 分页容器的元素类型三方一致（ADR 0188）：ADR 0186 把 `PageResult<T>` 与 12 个 `XxxPage`
  配了对，但比的是**容器**——`items / total / page / size` 四个字段是否相等。它从没问过容器里
  装的是什么，而「装什么」是两处手抄：契约 `PaymentPage.items.items.$ref` 与前端
  `http.get<PageResult<ConsolePayment>>`。静默双向：契约把元素改成 `ConsoleRefund`，
  `OpenApiContractTest` 只校验 `$ref` 可解析、不校验语义，前端单测 mock 掉 `http`，线上列表
  每行字段全 `undefined`；前端省略 `http.get` 的泛型，axios 返回 `any`、`PageResult` 直接蒸发、
  `items` 变 `any[]`，`tsc` 不报错。决策五条：① 串起四段链条（契约 Page 元素 → 契约 `GET` 200
  用哪个 Page → 前端调用点声明装什么 → 路径拼 `baseURL` 命中端点），要求两端元素配对；
  ② 4 组不同名走显式别名表（`ChannelStatementRow→ChannelStatement`、`PlanDetail→Plan`、
  `Refund→ConsoleRefund`、`BatchSummary→ReconBatch`），键与值都必须在真实位置出现，僵尸别名与
  该配没配都红；③ 返回 `Promise<PageResult<X>>` 的函数，体内 `http.get` 必须写成
  `http.get<PageResult<X>>`，省略泛型即红；④ 自证计数（≥12 个 Page、≥12 处调用点，扫到 0 条不报
  OK）；⑤ Page 块内 `$ref` 必须恰好一处且指向真实存在的 schema（与 `OpenApiContractTest` 重叠
  但保留，让失败信息落在「这个列表装错了东西」而不是一条 `attribute … is not of type object`）。
  取舍：不引 `openapi-typescript` 生成前端类型——会一次性消灭这类洞，但 ADR 0151/0185/0186 那套
  字段级守卫守的正是手抄一致性，生成之后全部失效。已知限制：只认 `http.get<PageResult<X>>` 一种
  形态（内联 `{items: X[]}` 会让调用点计数偏少而报红，不是假绿）、只覆盖控制台前端、不判字段级
  一致（那是 ADR 0151/0186 的活儿）。八段反向验证七红一绿（删/改元素 `$ref`、前端改泛型、
  删内层 `items`、元素指向不存在的 schema、别名不足、省略泛型、新增 GhostPage、不动文件回归）。
- M139 契约属性两种写法与解析器自证不漏（ADR 0187）：ADR 0168 的枚举溯源守卫按缩进切属性，
  `PROP_KEY` 要求冒号后只有空白，只认 block 写法；同一结构写成等价的 flow mapping
  （`periodUnit: {type: string, enum: [DAY, MONTH]}`）就完全不认识。实测契约 214 处 flow 属性、
  9 处带 `enum`：5 处 `status` 归 ADR 0156（那个脚本用全文正则扫，与缩进无关，看得见），
  4 处 `periodUnit`（`CreatePlanConsoleRequest` / `CreatePlanRequest` / `PlanDetail` /
  `SubscriptionDetail`，取值域是后端 `PeriodUnit`）完全逃出管辖，脚本照旧报「43 个非状态
  enum 字段全部声明了取值域来源」。更糟的是**污染邻居**：flow 写法不更新当前属性，`enum` 值被
  并进上一个 block 属性——混写的最小 schema 实测三个字段被揉成一条 `['A','B','DAY','MONTH','OFF','ON']`，
  红的却指向没写错的 `kind`；当前契约没触发污染只是因为那 4 处所在 schema 的 `properties` 整片
  都是 flow 写法、进 schema 时 `prop` 为 `None` 被直接丢弃，从污染退化成静默丢弃。真实契约里
  就挖到了污染的活案例：`InvoiceDetail.kind` 真实只有 `PERIOD` / `PRORATION` 两值，紧随其后的
  flow 写法 `status`（`DRAFT` / `OPEN` / `PAID` / `VOID`）被并进 `kind`，解析器看到 6 值，
  于是 `REASONS` 里那条「详情页的 `kind` 是账单类型 + 状态合并展示口径」正是照着污染后的假值域
  写的人话，R5（白名单不得是伪装的 domain）因此一直沉默。决策四条：① 属性边界按「名字 + 冒号」切、
  再按冒号后内容判形态，block 与 flow 都是边界，`items: {…}` 同样处理，flow mapping 未在本行闭合
  直接报红；② 解析器必须自证不漏（ADR 0165 同族）——统计辖区（`components.schemas`）内所有属性级
  `enum:` 行与归属到属性的行数比对，不等即红并打印行号，根因是「只认识一种写法、不认识时静默跳过」，
  只补分支不加自证，下次出现第三种写法（跨行 flow、`enum: []`）仍然无声；③ 4 处 `periodUnit`
  保留 flow 写法、补 `x-enum-source: enum:PeriodUnit`——改回 block 等于把刚修的路径重新弃用；
  ④ `MIN_FIELDS` 30 → 47，新分支失效立刻撞下限。同一期修掉污染暴露的白名单：
  `InvoiceDetail.kind` 改 `enum:InvoiceKind`、删 `REASONS` 那条假理由、`MIN_CONTRACT` 3 → 2。
  踩坑：第一版自证计数没界定辖区，把 `paths` 下 query 参数内联 schema 的 14 处 `enum` 全报成
  「归属不到任何属性」（`status` / `kind` / `targetType` / `conclusion` / `diffType`），
  它们归 `check_contract_enums` 与 `check_contract_query_params` 守，解析器必须知道自己的辖区。
  已知限制：不支持跨行 flow mapping、不认 `enum: []` 空数组、不校验僵尸溯源声明。
  八段反向验证：删 `PlanDetail.periodUnit` 的 source / 收窄成 `[DAY]` 真子集 / 多 `WEEK` /
  新增 flow 属性不写 source / `enum: DAY` 解析不出 / flow 拆两行 / 溯源到不存在的枚举 —— 七段全红，
  另加一段混写 schema 回归（要求绿且三字段各自独立）。
- M137 退款形状三方一致：显式别名配对与后端视图登记表（ADR 0185）：退款这一条结构有三处独立手抄——
  契约 `components.schemas.Refund`（12 属性、8 必填，被 `RefundPage.items` 与 `PaymentDetail.refunds` 两处引用）、
  后端 `ConsoleViews.RefundRow`（12 组件，控制台退款表每行的真实来源）、前端 `types.ts` 的 `ConsoleRefund`
  （12 字段）。三处都没有守卫：`check_console_types_contract`（ADR 0151）按**同名**取交集，`ConsoleRefund` 与
  `Refund` 名字不同直接落在交集外，而 ADR 0151 当时把这件事写成取舍「名字不同时无法可靠自动配对，硬配会误报；
  命名约定由评审守住」——**评审守不住**，`ConsoleRefund` 从 M103 落地至今没有任何脚本比对过一次；后端
  `RefundRow` 这一侧更从来没人守（`OpenApiContractTest` 只反射控制器路径与方法，不看返回体字段）。静默两个方向：
  后端改名而契约没改，按契约写代码的调用方拿不到该字段、控制台那列空白；契约改了而后端没改，契约承诺一个
  永不返回的字段。两边全绿，因为前端单测 mock 掉 `http` 且 mock 数据自带旧字段、`tsc` 只认自己写的类型。
  决策两条：① 给 ADR 0151 的守卫加**显式别名** `ALIASES`（TS interface 名 → 契约 schema 名，本期登记
  `ConsoleRefund → Refund`），配对集合同名 ∪ 别名一样逐字段双向比，别名是**登记**不是猜，因此可上四条反证——
  目标 schema 必须存在、两侧名字必须不同（同名就该走同名配对）、TS interface 必须存在、不得与同名配对撞车，
  并把 docstring 里「由评审守住」按实情改写；② 新增第 30 个脚本 `scripts/check_console_view_shapes.py` 守后端
  视图 record ↔ 契约 schema，`VIEW_FOR_SCHEMA` 登记表本期只登记 `RefundRow → Refund`，R1 字段名双向、
  R2 标量类型映射（`string`/`date-time`/`integer[int64|int32]`/`boolean`/指向字符串枚举的 `$ref`，**表外组合
  直接报红**）、R3 record 用基本类型（`long`/`int`/`boolean`）的字段必须在 schema `required` 里、R4 两侧都必须
  真实抽到（ADR 0165）。取舍：不改前端 interface 名（要动两处 `api/console.ts`、两处组件与 spec，收益只是名字
  更好看，别名只需一行登记且可反证）；后端视图只登记一组（上百个 record 逐个判断对应哪个 schema 会把一期变成
  重构契约层，多数 schema 是列表页与详情页共用的投影，机械配对必然误报）；复合形状（`allOf` + nullable 的
  `manualReview`）只判存在不比类型（逐层展开会让脚本变成第二个契约解析器，`ManualReviewSummary` 自己的形状由
  同名配对守着）；不做「未配对清单」全量整治（契约 172 schema、TS 123 interface，同名 80，未配对的 92 与 43
  中大半天然不需要——只有请求体才用的 schema、错误体、纯枚举——且要先有「哪些是响应结构」的判断标准）。
  六段反向验证全红且文案各自指向该处；**第 2、3 段首次未红**是因为组件级锚点在 `ConsoleViews.java` 里不唯一
  （`String failureReason,` 出现 3 次、`long amountMinor,` 9 次），替换打到别的 record 上、看着红其实测错对象，
  改成整块 `RefundRow` 锚点并断言 `count == 1` 后才真正命中——反向验证的锚点必须自带唯一性断言。
- M135 SDK 与后端之间的协议常量必须两侧一致（ADR 0183）：`yichen-pay-sdk` 把与服务端的协议手抄了一遍——
  三个端点（`YichenPayClient` 里 `execute("POST", "/api/payments", …)` 等三处拼接）、API Key 头名
  （SDK `API_KEY_HEADER` ↔ 后端 `ApiKeyFilter.HEADER_NAME`）、Webhook 签名前缀（SDK `PREFIX = "v1="` ↔
  `WebhookDispatcher` 里 `.header("X-Yichen-Signature", "v1=" + signature)`）、HMAC 算法（两侧各写一遍
  `Mac.getInstance("HmacSHA256")`）。两侧全是字符串字面量、无一处比对；而 SDK 的 11 个测试用本地
  `HttpServer` 桩，桩对**任意路径与头名都返回 200**，漂移在 SDK 侧完全不可见：端点漂移是接入方全部 404、
  头名漂移是全部 401（`ApiKeyFilter` 读不到头按未带密钥处理）、签名前缀或算法漂移是验签全部失败，
  而验签失败通常只记一条日志、照常入账。新增第 28 个脚本 `scripts/check_sdk_protocol.py`：R1 解析
  `execute("METHOD", <expr>, …)` 把表达式渲染成路径模板（字符串字面量原样、标识符与方法调用一律 `{}`，
  `String.valueOf(id)` 也是运行时值）后按「方法 + 归一化路径」命中契约、R2 三组字面量对逐组相等、
  R3 每一对的两侧都必须真实抽到（抽空不是「一致」而是「解析口径失效」，防「改成从配置读后两边都空于是相等」，
  同 ADR 0165）、结构守卫 execute 数 ≥ 3 与端点集合 ≥ 3。实现上切 `execute(` 的参数必须用**括号平衡扫描**
  而非正则——第三个参数 `new TypeReference<IdResponse>() {}` 带泛型尖括号与匿名类花括号，非贪婪正则会
  在第一个逗号处切错；首个参数不是字符串字面量的是 `execute` 的方法定义本身（`execute(String method, …)`），
  必须跳过、不能计入调用数。刻意留着两件事另开一期：SDK 响应模型字段与契约 schema 的双向比对
  （`FAIL_ON_UNKNOWN_PROPERTIES` 已关掉，字段改名后基本类型静默变 0）、签名互通的跨模块行为测试
  （服务端 `WebhookSigner.sign` 输出喂给 SDK `WebhookSignatureVerifier.verify`，需在 app test 引入 sdk 依赖）。
  已知限制：不比签名原文的拼接方式（`timestamp + "." + body` 两侧各写一遍）、不覆盖响应模型字段、
  SDK 侧没有 Webhook 头名常量（头名只有后端一处，无可比对，属真实缺口）。六段反向验证全红且文案各自指向
  具体那一处（路径错 / 方法错 / SDK 头名 / 后端头名 / SDK 前缀 / 后端算法抽不到）。
- M134 e2e 脚本调用的端点必须命中契约（ADR 0182）：`scripts/e2e.sh` 是发布前唯一的端到端验收
  （19 处 `request` 调用、10 个端点），路径是手抄契约的字面量；ADR 0142 / 0147 守控制台前端 TS 的调用、
  ADR 0181 守文档表格，shell 两头不覆盖。e2e 只在 `docker compose up` 之后与发布前跑——方法写错是 405、
  路径少一段是 404、query 键改名是「Spring 静默丢弃并回落默认值」，`bash -n` 全都通过，失败信息
  （`期望 200，实际 404`）看起来像环境没起来，不像脚本自身与契约脱节。新增第 27 个脚本
  `scripts/check_e2e_endpoints.py`：R1「方法 + 归一化路径（`$VAR` / `${VAR}` / `$((…))` 抹成 `{}`）」命中契约、
  R2 query 键是契约参数子集、R3 运行面端点（`GET /actuator/health`）进 `OUTSIDE_CONTRACT` 且每条写理由、
  并**必须真被调用**（僵尸白名单会盖住真实端点缺失，同 ADR 0178 的反证）、R4 不许绕过 `request()`：
  除函数体内那行 `curl "${args[@]}"`、`require curl` 与注释外，任何出现 `curl` 且带 `/api/` 或 `$BASE_URL`
  的行都报红（绕过就绕过了统一的状态码收集与 API Key，守卫也看不见）；结构守卫要求 `request()` 定义存在、
  调用数 ≥ 15、端点数 ≥ 8（现状 19 / 10）。变量归一化要在切 query **之前**做，否则值里带 `=`/`&` 会把键切错。
  刻意不做「每个开放 API 都必须被 e2e 覆盖」：那要么长期红、要么养白名单，两条路都把守卫养成摆设。
  已知限制：不判请求体字段、不判 `expect_jq` 断言、通过 shell 变量间接拼出的路径会被归一成 `{}` 而命中不到
  （有意——间接拼路径本来就不该出现在验收脚本里）。六段反向验证全红且各自独立；CI 挂在 console job 的
  `check_console_api_paths` 之后，校验脚本总数 26 → 27。
- M133 docs/api.md 的端点表格必须与契约双向一致（ADR 0181）：`docs/api.md` 是第一句就写着「契约以
  `openapi.yaml` 为唯一事实来源」的 API 参考，但它本身是手抄的 Markdown 表格，M113 手工修掉过 46 处不符，
  之后没有任何守卫——`mkdocs build --strict` 只看链接与 nav，`OpenApiContractTest` 反射控制器不比文档，
  `check_console_api_paths`（ADR 0142）比的是前端代码。四种漂移都静默：路径写错一个字母即 404、契约
  新增开放 API 而文档没补、文档多写一个契约没有的 query 键（Spring 静默丢弃并回落默认值）、路径变量
  改名后文档停在旧名。新增第 26 个脚本 `scripts/check_api_doc_contract.py`：R1 文档「方法 + 归一化路径」
  命中契约、R2 契约里非 `/api/console/` 的操作必须全部在文档（控制台 104 个只列 37 个作索引，不强制全列；
  但文档里出现的控制台行必须命中 R1）、R3 文档 `?a=&b=` 的键必须是契约该操作 query 参数的子集
  （省略 `page`/`size` 合法，造名字不行）、R4 归一化命中后再比 `{var}` 名字序列。**R1 必须用归一化路径**：
  若精确匹配字面，变量名一变 R1 先报「没有这个操作」，R4 永远走不到，等于一条永真判定（ADR 0165 同族）；
  归一化后 R1 判位置、R4 判名字。`contract_ops()` 的键是 `(方法, norm(path))`，归一化撞键直接 `SystemExit`
  报歧义；query 参数要展开 `$ref: '#/components/parameters/X'`；文档第二列带不带反引号都认（不该因为少个
  反引号卡住写文档的人），但方法列必须是五种动词，否则报「这一行没被解析到」；下限
  `MIN_DOC_ROWS=60` / `MIN_OPEN_OPS=30` / `MIN_SPEC_OPS=120`（现状 69 / 32 / 136）。六段反向验证全红——
  首版第 5 段写「方法列去掉反引号」结果**没红**，因为解析器本就不要求反引号，改成中文方法列（`| 新增 |`）
  才命中 `malformed` 分支；这条记在 ADR 的验证段里：反向用例必须打在真实判定分支上，否则「没红」会被误读成
  守卫失效。CI 挂在 docs job 的 `pip install -r requirements-docs.txt` **之后**（本脚本 import yaml；
  docs job 的 `setup-python` 3.12 解释器不自带 PyYAML，首次接进 CI 直接 `ModuleNotFoundError` 退 1，
  而 console job 用 runner 系统 python 自带 yaml、本地 macOS 也自带，两边都掩盖了这个前提），
  校验脚本总数 25 → 26。
- M132 CHECK_COLUMNS 必须与迁移双向对齐，解析器不得依赖词表（ADR 0180）：`CHECK_COLUMNS` 是 10 个
  列名的手写集合，却同时是解析器的**输入**——`parse_check_domains()` 里两处
  `if col not in CHECK_COLUMNS: continue` 把词表外的列滤掉，`COLUMN_ALT` 由它拼出、
  `COLUMN_DEF` / `ALTER_ADD_COLUMN` 再从 `COLUMN_ALT` 派生；于是「漏收一列」等于这一列在
  `live` 与 `has_column` 里同时不存在，R1 的定义侧与 R1b 的缺约束侧一起看不见，词表只靠 docstring
  一句约定维护。实测把这条通道的真假分清了：漏收「已登记列」并不静默（`conclusion` 从词表删掉会被
  `NO_ENUM` 的 R6 与 `ManualReviewConclusion` 的空域守卫间接抓住），真正静默的是**全新列**——
  新增一列带 CHECK、只加迁移不加词表，它不在脚本任何一侧，R1/R1b/R2 全不涉及，脚本原地 `[OK]`
  （用临时迁移 `V99__tmp_probe.sql` 实测：旧解析器绿、新解析器红）。决策：① 解析器不再依赖词表，
  去掉两处列过滤、返回迁移里全部带 CHECK 的 (表, 列)，`CHECK_COLUMNS` 退化为「关注范围」，
  `main()` 里切分出 `domains`；② 新增 R8 双向对账——漏收 `declared - CHECK_COLUMNS`、僵尸
  `CHECK_COLUMNS - all_columns()`；③ R8 必须在 `MIN_DOMAINS` 之前 return 1：被切掉的 stray 列会让
  下限检查以「脚本读错了结构」exit 2 退出，把真错盖成假错（同 ADR 0178 的假错形状）；
  ④ `MIN_CHECK_COLUMN_NAMES=8` 防解析读空。**刻意不做**：不让 `COLUMN_DEF` 脱离词表——那会要求每个
  VARCHAR 列都写 CHECK 或进 `NO_CHECK`，业务上大多数列没有枚举语义，只会换来一张巨大白名单。
  反向验证五段突变全红（删真实列、加假列、两者同时、下限调大、临时迁移新增带 CHECK 列）+ 两段对照
  （旧解析器同场景静默）；恢复后输出与改动前逐字一致，说明没有改变任何既有判定。
- M131 列守卫的枚举名必须能对上状态域，对不上的要显式豁免（ADR 0179）：ADR 0178 补齐的是
  「域声明的列必须被列守卫看见」（域 → 列），反方向「列引用的枚举是不是某个域」仍是空白。
  `check_column_domains.ENUM_BY_COLUMN` 的 19 条映射按枚举类名写、`check_status_labels.DOMAINS`
  的 12 个 enum 域按短名写，两份登记各自完整却没有一处要求它们说得上是同一件事。实测 15 个被引用的
  枚举里 6 个在域表找不到同名域：`ReconTicketStatus`↔`TicketStatus`、`ReconciliationDiffType`↔
  `DiffType` 是同一份 `.java` 在两个脚本里的两个名字（两边取值恰好相等所以谁都不报，一旦只改一侧的
  `source` 或枚举名，域与列的取值就各自漂移），`Direction`、`ItemKind`、`Kind`、`PeriodUnit` 则根本
  没有域——`journal_line.direction` 被 CHECK 与 `LedgerPort.Direction` 双重上锁，前端标签与契约溯源
  都不覆盖它。决策：① `ENUM_BY_COLUMN` 的每个取值必须落到同名 enum 域、经 `DOMAIN_ALIAS` 解析到域
  （并要求源枚举取值集合与域相等）、或登记进 `NO_DOMAIN`；② 别名只记录「同一份枚举的两个名字」，
  不改域表名（域名已被契约 `domain:Xxx` 与多篇 ADR 引用，改名是零收益的机械改动）；③ 四个分类型枚举
  进 `NO_DOMAIN` 且值必须 `free:<理由>`，理由成立的前提是它们走前端局部映射
  （`LedgerIntegrityView` 的借贷三元、`SettlementListView.itemKindLabel()`、套餐表单单选按钮），
  并加三条反证——键必须真被 `ENUM_BY_COLUMN` 引用、理由不少于十字、取值集合不得等于任何 enum 域
  （相等说明它其实是该域的另一名字，应写别名）；④ `DOMAIN_ALIAS` 目标必须存在、源与目标不同名、
  不得与 `NO_DOMAIN` 重复；⑤ `MIN_DOMAIN_LINKED=11`（15 个里 9 同名 + 2 别名）防把豁免当默认值。
  **踩到的坑**：我按「15 − 4 豁免 = 11」写 ADR 却把下限写成 13，首跑就红在「只有 11 个落到状态域」——
  下限要从实测值取，不要先推算再等脚本纠正；选僵尸豁免的用例时挑了 `RefundStatus`，它其实被
  `refund_order.status` 引用，改用 `AuditAction` 才是真未被引用。七段反向验证全红且各自独立，恢复后回绿。
- M130 白名单必须给出取值域来源、域绑定的列必须被列守卫看见（ADR 0178）：M129 清掉
  `check_enum_sources` 的自由文本白名单后，同一形状的问题在 `check_column_domains` 还剩三处，
  且三处互相看不见：① `NO_ENUM` / `NO_CHECK` 的准入条件只是「(表, 列) 在迁移里存在」，值是一句话，
  「有 CHECK 没枚举」与「有枚举没 CHECK」都靠人话通过；② M129 新建的 6 个读建表 CHECK 的状态域
  （`UserRole` / `ManualReviewConclusion` / `ManualReviewTargetType` / `OutboxStatus` / `MerchantStatus` /
  `ReconBatchStatus`）读的正是列守卫守的那几列，两边集合必然相等却无一处比对，域的 `check:` 写错列名
  会读到另一列 CHECK 照样通过；③ 域能声明列守卫根本不认识的列——`OutboxAggregateType` 绑定
  `outbox_event.aggregate_type`，该列既不在 `CHECK_COLUMNS` 也不在 `ENUM_BY_COLUMN`，域守着它、
  列守卫看不见它；而 `has_column` 只收关注列，用它判存在性会先报「迁移里找不到这一列」的假错、
  把真错盖住。决策：① 两本白名单的值必须是 `domain:<域名>`（域存在、绑定同一列、有 CHECK 时集合
  相等）或 `free:<理由>`（并反查该列确实没有域绑定，否则说明域存在却没接上，同 ADR 0177 的 R5）；
  `NO_ENUM` 10 条里 6 条改 domain、4 条保留 free，`NO_CHECK` 1 条 free 加新增 1 条 domain，
  合计 7 处指向域，新增 `MIN_DOMAIN_BOUND = 7`；② 域绑定的列必须真实存在、且必须出现在列守卫的
  某本登记（`domains` / `ENUM_BY_COLUMN` / `NO_ENUM` / `NO_CHECK` / `FREE_DOMAIN`）里，否则报
  「域守着它，列守卫却不认它」；③ `check_status_labels` 新增 `domain_columns()` 与 `explicit` 域的
  `column` 字段（`OutboxAggregateType` 绑 `outbox_event.aggregate_type`）；④ 新增全列解析
  `all_columns()`，把「列不存在」与「列没人认」分开报——踩到 `statements()` 会把整条语句压成一行的坑，
  列名不能用行首锚点，必须按顶层逗号切段（`split_top_level`）。
  七段反向验证全红且各自独立（裸自由文本 / 指向不存在的域 / 域绑定到别的列 / 有域承载写成 free /
  绑定到不存在的列 / 列不在任何白名单里 / domain 数低于下限）。
  **踩到的坑（重要）**：沙箱设了 `sys.pycache_prefix = …/sandbox_runtime/.cache/python/pyc-cache`，
  `.pyc` 不在 `__pycache__` 里而在那里；反向验证「改坏 → 跑一轮生成 pyc → 恢复文件」两次写入落在
  同一秒且 size 相同，Python 判为同一版本继续用旧 pyc，表现为「已经改回去了却还在报 `aggregate_kind`」。
  排查顺序错了两步（先怀疑模块重名、再怀疑 DOMAINS 重复条目），最后靠
  `python3 -c "import sys; print(sys.pycache_prefix)"` 定位。此后反向验证脚本每段前后清 pyc 并以
  `PYTHONDONTWRITEBYTECODE=1` 运行。
  已知限制：`free:` 只能反查有无域绑定、不能判理由质量；`all_columns()` 只认常见类型关键字（漏解析
  的方向是会红，不是静默通过）；`AgingBucket` 等查询投影/计算结论类域不落列、不在闭环内。
- M129 契约枚举溯源到状态域、白名单不得是伪装的自定义（ADR 0177）：`x-enum-source: contract` 的
  语义是「这里没人守，只靠一句人话说明」，而 `check_enum_sources` 只做「`REASONS` 有条目就不报」的
  单向检查，谁都能补一条看起来合理的理由把违规洗成合规。M128 落地后逐条复核 12 条白名单，发现
  10 条并非「后端没有单一来源」而是来源存在却没接上：`ReconTicketAgingBucket.bucket` → `AgingBucket`
  域、`ConsoleUser.role` / `ConsoleUserRow.role` → `app_user.role` 建表 CHECK、三处 `targetType` →
  `manual_review.target_type`、三处 `conclusion` → `manual_review.conclusion`、`WebhookDelivery.aggregateType`
  → outbox 聚合取值。域与契约各自漂移时（CHECK 加一个 `CHANNEL_REVERSED`、前端角色表加第三种角色）
  契约 / 前端标签 / 后端 CHECK 三处不再有任何脚本比对，构建全绿而使用方把新值当未知值。
  决策：① 新增第五种溯源 `domain:Name`，按名取 `check_status_labels.DOMAINS` 的域、要求集合相等，
  缺值报「后端会产出，使用方会当未知值」、多值报「取值域里没有这个值」，新增 `MIN_DOMAIN_SOURCED=8`；
  ② 新增 R5——标了 `contract` 而取值恰好等于某个状态域即报错并打印应写的 `domain:Xxx`，白名单 12→3
  （体检 SQL 列别名、`EFFECTIVE_` 前缀常量、类型与状态合并的展示口径），`MIN_CONTRACT` 4→3 防顺手清空；
  ③ `outbox_event.aggregate_type` 与 `manual_review.target_type` 取值都是 `{PAYMENT,REFUND}` 但语义不同
  （ADR 0175 的「同名不同域」），**不给 R5 开例外清单**（例外清单会变成第二个白名单）而是新建
  `OutboxAggregateType` 显式域，域按名引用、同值不冲突，source 取 `PaymentApplicationServiceImpl` 做
  存在性反证；④ 连带补 `UserRole`、`ManualReviewTargetType` 两个此前不在 `DOMAINS` 里的域，加 `UserRole`
  后立刻报出 `UserListView.vue` 模板里 `row.role === 'PLATFORM_ADMIN' ? ... : ...` 的角色三元只有两个分支
  （后端加只读审计员会一律显示成「商户用户」且无人报错），提成 `ROLE_LABELS` / `ROLE_CLASSES` + `roleLabel()`
  / `roleClass()`，模板改函数调用；`MIN_CHECK_DOMAINS` 4→6、`MIN_EXPLICIT_DOMAINS` 4→5。
  结果：域 20→23（12 enum / 6 check / 5 explicit，52 个取值、15 个域要求前端标注），契约 10 处
  `contract`→`domain:`，输出「41 个非状态 enum 字段：28 处溯源到后端枚举或 SQL（4 处真子集）、
  10 处溯源到状态域、3 处契约自定义」。六段反向验证全红且各自独立（domain 指向不存在的域 / domain 缺一个值 /
  改回 contract 但白名单无条目 / 改回 contract 但取值等于已知域 / domain 溯源数低于下限 / 给角色手写理由
  并登记白名单），恢复后回绿。
  已知限制：R5 只按集合相等判定，集合不等但语义相邻的字段识别不出（真子集仍靠 ADR 0169 的 `x-enum-subset`）；
  `domain:` 只覆盖状态域；`outbox_event.aggregate_type` 无 CHECK、尚未登记进 `check_column_domains` 的 NO_CHECK。
- M128 字面量状态域的取值必须显式声明、扫描降级为存在性反证（ADR 0176）：`check_status_labels`
  里有 7 个域标着 `rule: "literals"`——把源文件（或整个目录下的 `.java`）里所有大写蛇形串扫出来当域。
  这个做法把「域」定义成「这个文件里恰好出现过的大写词」，域会随任何无关内容漂移，而下游三条守卫
  （前端标签覆盖、契约枚举溯源、前端字面量联合）都拿漂移过的集合当权威。四个缺口：
  ① `ReconBatchStatus` 扫出 `{COMPLETED,SUCCEEDED}`，建表 CHECK 是 `{COMPLETED,FAILED}`——
  **缺 `FAILED`、多出同文件里支付回调的 `SUCCEEDED`**；② `ReconStatementStatus` 的 source 是
  `app/reconciliation` 整个目录，而 `recon_statement` 表在迁移里不存在、后端也无同名枚举，域是凭空的；
  ③ `MonthStatementStatus` 把漂移结论 `MATCH`/`DRIFT`/`GONE`、出单覆盖 `COVERED`/`MISSING`/`MULTI_VERSION`/`EXTRA`、
  重跑结果 `CREATED`/`REUSED`/`SKIPPED`/`FAILED` 三种语义混成一个 11 元域（契约里本是三个 schema）；
  ④ `AgingBucket` 扫含全部控制台 SQL 的 `ConsoleQueryRepository`，十元域里混进 `JOIN`/`DEBIT`/`CREDIT`/
  `PAYMENT`/`REFUND`/`SETTLEMENT`。两个连带缺口：⑤ `check_contract_enums` 文档写着「复用
  `check_status_labels`」，实现却自己遍历一遍 DOMAINS 且按 `rule == "enum"` 分流、其余一律扫字面量——
  同一份域两个加载器，新规则会被它悄悄降级；⑥ 前端 `SettlementListView.vue` 的 `BATCH_STATUS_LABELS`
  给批量出单结果配了四个标签，后端那个取值域**从来没有名字**（只写在三个分支、一个 `catch` 与 javadoc 里），
  它此前能过校验纯粹因为落在第 ③ 条那个脏域里。
  **做了什么**：① `DOMAINS` 的规则收敛成三种——`enum` / `check`（取值读建表 CHECK，复用
  `check_column_domains.parse_check_domains()`，单一来源在迁移）/ `explicit`（显式 `values` + `reason`
  说明谁决定取值），`literals` 废除，规则名写错直接失败；② `check`/`explicit` 的 `source` 降级为
  **存在性反证**：域里的值必须在源码里真的出现过，源码里多出来的词**不进域**、不参与任何比对；
  ③ CHECK 里代码当前不写的预留值登记成 `reserved`，双向校验（必须在域里；且必须真的没被写入——
  代码一旦开始写它就报「预留失效」，比 `exclude` 多一个会自己过期的语义）；④ 四个域改读 CHECK
  （`OutboxStatus`@`outbox_event.status`、`MerchantStatus`@`merchant.status`、
  `ManualReviewConclusion`@`manual_review.conclusion`、`ReconBatchStatus`@`recon_batch.status`），
  `ReconStatementStatus` 删除，`MonthStatementStatus` 拆成 `MonthCoverageStatus`(4) 与 `MonthDriftStatus`(3)，
  `AgingBucket` 改 explicit 四档，新增 `MonthBatchOutcome`(CREATED/REUSED/SKIPPED/FAILED, required)
  接住第 ⑥ 条；⑤ `exclude` 机制整体删除；⑥ `check_contract_enums.load_domains()` 改为直接调
  `check_status_labels.load_domains()`，只保留自己的 `EXTRA_DOMAINS`（`SettlementBatch.ItemKind`），
  判定范围从「只看 required 域」扩到全部域（上一版剔除 advisory 的理由是「字面量来源不纯」，
  `literals` 废除后前提消失）；⑦ 防空真：`MIN_CHECK_DOMAINS=4`、`MIN_EXPLICIT_DOMAINS=4`、
  check 域必须解析到非空列、explicit 域至少一个取值命中 source。
  **实测**：20 个域（12 枚举 / 4 check / 4 explicit）、14 required 共 50 个取值、前端 96 个标签键全部可溯源、
  7 个文件 12 个局部映射均完整、颜色映射 30 键；契约 90 处枚举里认出 69 处状态枚举（上一版 56 处）、
  豁免 6 条（上一版 4 条）——新增的两条都是真子集：差异类型 `AMOUNT_MISMATCH`/`CHANNEL_ONLY`/`LOCAL_ONLY`/
  `STATUS_MISMATCH`（`MATCHED` 不是差异、不建工单）此前因判定范围看不见，批次 `enum: [COMPLETED]`
  （跑失败即回滚不留行，`FAILED` 是 CHECK 预留值）此前因脏域看不见。
  **踩到的坑**：改完规则后 `check_contract_enums` 立刻报出「契约比 MerchantStatus 少了 API_KEY」这类假缺口
  ——它按 `rule == "enum"` 分流，check 域被它重新扫成版本目录里的噪音集合，两个加载器必须合并才是真修；
  前端两个「无出处」标签键（`REUSED`/`SKIPPED`）反过来暴露了第 ⑥ 条那个没名字的真实域。
  **验证**：六段反向验证全红且各自独立（explicit 死值 / 删 `reserved` / `reserved` 写了已使用值 /
  check 列不存在 / 契约真子集删一档 / 把 check 域改成 explicit 多一个值让两个脚本同时红），恢复后回绿。
- M127 枚举列的值域从 `status` 扩到全部带 CHECK 的列（ADR 0175）：ADR 0174 的守卫只认一个列名，
  而迁移里以 `CHECK (col IN (...))` 上锁的列有 10 个——`kind`（`recon_item` / `settlement_item` /
  `settlement_statement_item` / `channel_statement`）、`direction`（`journal_line` /
  `settlement_month_statement_item`）、`period_unit`（`plan` / `subscription`）、`invoice_kind`、
  `diff_type`（`recon_item` / `recon_diff_ticket`）、`conclusion`、`role`、`target_type`
  （`manual_review`）、`batch_status`（`settlement_statement` / `settlement_month_statement_item`）。
  三处真缺口：`channel_statement.kind` 写进第三个值会让 `(provider, kind, biz_no)` 唯一键多出一条
  永远匹配不上的流水（对账时变成 `CHANNEL_ONLY`）；`recon_diff_ticket.diff_type` 建工单时从明细
  抄写、抄错一个字母工单照建但按 `= 'AMOUNT_MISMATCH'` 统计的差异面板查不到它；
  `journal_line.direction` 的 40 处字面量把 `'DEBIT'` 写成 `'SETTLE'`（另一个同名域的取值）仍然
  合法、SQL 仍然能跑，只是那一项恒 0。**列名不是键**：`direction` 在 `journal_line` 是 DEBIT/CREDIT、
  在 `settlement_month_statement_item` 是 SETTLE/REVERSE；`target_type` 在 `manual_review` 是
  PAYMENT/REFUND、在 `audit_log` 是任意资源名（引用里出现过 `RECON_TICKET`）。决策：V39 补
  `ck_channel_statement_kind` / `ck_recon_ticket_diff` / `ck_settlement_month_statement_item_batch_status`
  （月报行取 SETTLED/REVERSED，因为 `SettlementMonthlyQuery` 只取 `settled_at` / `reversed_at`
  落在当月内的批次；不用 NOT VALID）；`check_status_literals.py` 删除，新增
  `check_column_domains.py`，域键 `(table, column)`、枚举按短名引用且**只对被映射的名字**要求唯一
  （仓库里 `Outcome` 是两个 Job 各自私有的内部枚举，同名无妨）；R1 定义侧支持 CREATE 内联、
  ALTER ADD、可空列 `CHECK (col IS NULL OR col IN (...))`、DROP 按「约束名 → (表, 列)」反查清空；
  **R1b 缺约束侧**——有枚举列的定义却没 CHECK 必须进 `NO_CHECK` 白名单，正是它第一次运行就报出
  上述三列；R2 引用侧；CTE 名 / 派生表别名 / 聚合投影伪列（`CASE … END AS kind` 算出的
  SETTLE/UNSETTLE/MANUAL）三类非表作用域必须逐条登记进 `NON_TABLE_SCOPE` 且登记必须命中。
  实测 29 组域、19 组有枚举、178 处字面量（status 100 / direction 40 / target_type 20 / kind 10 /
  diff_type 6 / conclusion 2）、16 处登记命中、0 处未解析；防空真 22 组 / 14 枚举组 / 8 枚举 /
  150 处。踩到的坑：约束名必须取「这条 CHECK 之前**最近**的一个 `CONSTRAINT`」，用 `search` 永远
  拿到第一条，`DROP CONSTRAINT` 就清错了列（`subscription.status` 因此报「两个不同域」）；
  `tagged` 这类 CTE 名会被 `FROM tagged t` 当成表名解析出来，于是走「域为空」分支而不是「别名解析
  失败」分支，两处必须查同一张登记表。六段反向验证全红且各自独立（CHECK 少一个 kind 取值、多一个
  diff_type 取值、去掉月报行约束触发白名单互锁、方向串域写成 SETTLE、差异类型拼错、删掉派生表登记）
- M126 状态列的值域以建表 CHECK 为单一来源（ADR 0174）：状态取值有三份口径——建表
  `CHECK (status IN (...))`（11 张表有）、后端状态枚举（9 个）、SQL 里 `'SUCCEEDED'` 之类的字面量
  （100 处、22 个取值、9 个别名，其中 **60 处不带别名**）。只有枚举被守过（0164 守文档、0155 守
  前端标签、0156/0168 守契约），另两份无人比对：① `payment_order` / `refund_order` 是 V1 元老表，
  状态列裸着没有 CHECK——同期及之后建的 11 张表全带 `ck_*_status`，最贵的这两张反而能写任意
  字符串；写进 `'SUCCESS'`（少一个 D）后 `PaymentStatus.valueOf` 抛 500，或者更隐蔽：按
  `= 'SUCCEEDED'` 过滤的运营面板查不到它，单据从视图里「消失」但钱和凭证都在；
  ② 枚举改名而 SQL 字面量没跟着改，编译不报、CI 不报，运行时恒 0 或恒空；③ V26/V30/V31 用
  `DROP CONSTRAINT` 后同名 `ADD` 重建约束，「最后一次 ADD 才是有效域」成了隐式约定，没人按版本
  顺序读对过。做法：V38 给两张元老表补 `ck_payment_status` / `ck_refund_status`（刻意不用
  NOT VALID——历史库若真有非法值，升级应当失败而不是静默保留脏状态）；新增第 25 个脚本
  `check_status_literals.py`，**R1** 按 Flyway 版本顺序解析有效域（DROP 清空、ADD 覆盖）并要求
  与后端枚举双向相等，无枚举的表进 `NO_ENUM` 白名单逐条写理由（`recon_batch` / `outbox_event` /
  `merchant` / `merchant_api_key` / `channel_statement`），命中不到算豁免失效；**R2** 校验
  `alias.status = 'X'`、`alias.status IN (...)` 以及无别名的 `status = 'X'` 的取值落在所属表域内，
  作用域优先取**所在 Java 字符串字面量**（一个 `jdbc.sql(...)` 一个字符串）、再退方法体、最后
  1 条豁免清单（`appendStalled` 的 WHERE 片段，prefix 由调用方拼入）；防空真下限 12 表 / 80 处 /
  8 枚举，未解析处数必须为 0；接进 CI 的 docs job。**踩到的坑**（两处都值得记）：① 表定义正则
  原强制「表名 + 别名」，`UPDATE outbox_event\n SET status = 'PENDING'` 这种无别名写法整张表根本
  没被登记，于是无别名 `status` 只能往别处猜，22 处 outbox 状态被判给 `merchant_webhook_config`、
  5 处支付单状态被判给 `manual_review`——改成「别名可选」后修复；② 方法级作用域也不够（一个方法
  常有多条 SQL，上一条的表会错配给这一条），最终落在字面量作用域，100 处映射逐条人工核对全对。
  六段反向验证全红（CHECK 少一值、去掉约束、无别名拼错、别名未定义、IN 多一值、白名单失效）。
  顺带确认全仓 14 张表有 status 列：13 张有 CHECK（V38 后）、`channel_statement` 无（状态原样
  来自渠道账单）。
- M125 审计动作的引用侧纳入守卫（ADR 0173）：ADR 0171 之后动作名的**写入侧**是编译期保证，
  但动作名还有两处引用点不在调用点上，R5/R6 都看不到。① **契约里同一个枚举出现两次**：
  `AuditLogRow.action`（R3 守着，42 值）与 `GET /api/console/audit-logs` 的 `action` query 参数——
  后者停在 M14 时代的 **13 个值**，于是契约声称「只允许按这 13 个动作筛选」，另外 29 个动作按契约
  永远筛不出来，且返回 200 + 空列表不报错；`check_audit_actions` 只读 `components.schemas`、
  `check_enum_sources` 只扫 schema 段，两处都没覆盖 parameters。② **SQL 里的裸字面量**：
  `ConsoleQueryRepository.countManualActions` 三条统计写死 `'PAYMENT_RECOVER'` / `'CHARGE_RECOVER'` /
  `'REFUND_REPLAY'`，V28 迁移写死 `'RECON_TICKET_RESOLVE'`；枚举改名时编译不报、CI 不报，运行时
  不是报错而是**恒 0**——运营总览的人工介入三格永远显示 0 次、历史工单处理人回填为空。
  做法：查询参数 enum 补齐 42 值并加 `x-enum-source: enum:AuditAction`；三处 SQL 改参数绑定
  `AuditAction.X.name()`（同一个 `params` map 被三条查询复用，所以各用独立键名
  `payRecoverAction` / `chargeRecoverAction` / `refundReplayAction`，否则后上的键会覆盖前面的）；
  脚本新增 **R9**（契约查询参数 enum 必须等于枚举、必须带溯源，解析不出 enum 直接报错——
  ADR 0165 的空真约束）与 **R10**（主代码禁止 `action = 'X'` 字面量、`db/migration/*.sql` 里的
  字面量必须命中枚举常量）；OK 输出加「引用侧」一句（42 值 / 主代码 0 处 / 迁移 1 处命中）证非空真；
  `OpenApiContractTest` 加一例在 test job 再守一遍（脚本在 console job 跑，两个 job 互不兜底）。
  五段反向验证全红（契约少一值、多一值、去溯源、主代码恢复字面量、迁移引用未声明名字），
  Java 侧再单独验证一次（删 `API_KEY_ROTATE` 后差异信息准确点出该常量）。**本轮核实**：
  24 个校验脚本全部已接入 CI（`grep -c "python3 scripts/check" .github/workflows/ci.yml` = 24）。
- M124 审计落库失败的可见化与列宽守卫（ADR 0172）：审计写入路径刻意
  `catch (RuntimeException)` 只打一行 ERROR（主流程已成功，不能因留痕失败改判失败），代价是
  **审计丢失完全静默**。而 `audit_log`（V11）里 `target_type` 是 `VARCHAR(32)`，现有最长资源名
  `SETTLEMENT_MONTH_STATEMENT_BATCH` 正好 32 字符——**零余量**：再长一格 PG 抛 `value too long`、
  被 catch 吞掉，这条审计就没了，而 `target_type` 是审计查询的主维度。ADR 0171 把动作收进枚举后，
  加一个超过 `action VARCHAR(64)` 的常量同样没人拦。做法：① 列宽只从 Flyway 解析（`audit_log_widths()`
  读建表语句 + `ALTER COLUMN … TYPE`），`check_audit_actions` 新增 **R7**（`AuditAction` 每个常量
  ≤ action 列宽、每个静态 targetType ≤ target_type 列宽，解析不出列宽直接报错不许静默跳过）与
  **R8**（`ConsoleAuditRecorder` 的 6 个列宽常量必须等于 SQL，否则写前收敛与真实表结构分叉）；
  ② recorder 写前按列宽收敛：actor/targetType/targetId/merchantId/detail/action 超长截断并累加
  `yichen.audit.truncated{column}` + WARN——**宁可留一条截断审计，也不让 DB 抛掉整条**；
  ③ `catch` 分支加 `yichen.audit.write_failed`，新增告警 `YichenAuditWriteFailures`
  （`increase(...[10m]) > 0`，`for: 1m`）+ 语义测试两段（恒 0 不响、增长后 1m 是 pending 3m firing）
  + 运维文档指标字典与告警处置表（promtool 16 → 17 rules）。单测：`AuditActionTest` 加「常量名
  ≤ ACTION_MAX」、`ConsoleAuditRecorderTest` 7 例（顶格 32 字符原样保留且不计数、超一格截断到 32 且
  计数 `target_type`、失败计数、失败不破坏主流程、detail 截断计数）。四段反向验证全红
  （动作名超 64、资源名超 32、recorder 常量与 SQL 不一致、列宽解析不出来）。**踩到的坑**：第一版变异
  名字只写了 62 字符，R7 正确地不报，我误判成守卫失效；量长度后换 72 字符才复现——验证用的变异值
  必须卡在边界之外，别凭「看起来很长」。
- M123 审计动作收敛成枚举、动作与资源的配对变成可校验事实（ADR 0171）：控制台 42 个审计动作
  全是 `auditRecorder.record(auth, "PAYMENT_CLOSE", "PAYMENT_ORDER", …)` 的裸字符串（44 个调用点）。
  三处静默后果：① 拼错编译通过、测试大概率通过，审计只多一条谁都不认识的动作，前端标签表没有它
  界面直接印原始值；② 动作与 `targetType` 的配对没有任何约束，而 `target_type` 是审计查询的主维度
  （`VARCHAR(32)`），拼错等于这条审计在按资源过滤时消失；③ 契约两个 `action` 字段（`AuditLogRow`、
  `ReconTicketTimelineEntry`）仍是 `contract` 豁免，靠人工承诺。做法：新增
  `app.console.AuditAction`（42 常量、各带一行 javadoc），`ConsoleAuditRecorder` 加按枚举接收的重载
  （内部取 `name()`，旧字符串签名保留），44 个调用点全改传枚举。**动作与资源刻意不做一对一**：实测
  42 个动作共 43 对，`MANUAL_REVIEW_MARK` 按单据类型分叉资源、`MANUAL_REVIEW_REVOKE` 的资源运行期
  取自被撤销的记录，硬建映射就是伪约束——改成「除这两条白名单（写在脚本 `RESOURCE_EXEMPTIONS`、
  命不中报失效）外，一个动作不许跨资源」。脚本新增 R5（枚举常量与调用点引用**双向**相等，死动作与
  未声明引用都报）与 R6，输出改为「无跨资源写入的动作 40 个（2 条分叉/动态白名单命中）」。契约两处
  `action` 改标 `x-enum-source: enum:AuditAction`，`REASONS` 删两条（21 → 19）；`check_enum_sources`
  终态「41 个非状态 enum 字段、28 处溯源、13 处 contract、后端 21 个枚举」（19 → 21 是因为原摘要把
  20 个数成了 19，本次只新增 `AuditAction` 一个，已逐个列出核对）。**踩到的坑**：① 反向验证第 2 段
  起初只把单调用点动作的资源改成另一个合法值，脚本不红——这不是守卫的漏，是 R6 本来就守不到的边界
  （没有「动作→应然资源」映射），已写进 ADR 已知限制并改为「复制调用点造真分叉」验证；② 第 6 段把
  枚举常量改名后脚本仍绿，暴露 R5 只做了「常量→调用点」单向，补了反向。七段反向验证全红；新增
  `AuditActionTest`（42 个、形状、`valueOf`、无重复）与 `ConsoleAuditRecorderTest`（枚举重载取
  `name()`、target/merchant 透传、detail 500 截断、仓库异常不破坏主流程）共 9 例。
- M122 差异工单状态建成枚举并纳入状态机文档（ADR 0170）：工单是「对账出问题后唯一的人工出口」，
  `OPEN` / `RESOLVED` 在后端是两个散落的字符串常量（`ReconciliationServiceImpl` 的
  `private static final String OPEN` / `RESOLVED`，外加 `BacklogMetrics.TICKET_STATUSES` 手抄一份
  `List.of("OPEN", "RESOLVED")`），契约里有 `enum: [OPEN, RESOLVED]`，**状态机文档里根本没有这一节**。
  三处静默后果：① `OPEN → RESOLVED` 是单向的（ADR 0073 批量处理时已解决算 `skipped`），但只体现在
  两处 `if (RESOLVED.equals(ticket.status()))` 分支，没有白名单承载——写一个「重开」路径不会有任何东西拦；
  ② `check_state_machine_doc` 只认带 `Map<X, Set<X>> ALLOWED` 的 core 枚举，没枚举等于「哪些迁移合法」
  在文档、白名单、测试三处都不存在；③ 监控口径另抄一份，新增状态时指标静默少一类而告警阈值看不出少。
  做法：新增 `core.reconciliation.ReconTicketStatus`（`OPEN → RESOLVED`、`RESOLVED` 终态，带
  `canTransitionTo` / `isTerminal`，与 `PaymentStatus` 同形），服务删两个常量改枚举 `.name()`，
  `BacklogMetrics.TICKET_STATUSES` 改成 `Arrays.stream(ReconTicketStatus.values()).map(Enum::name).toList()`
  （新增状态自动进指标）；`ReconTicket.status` 仍是 String（JSON 与表列都是字符串，同 ADR 0169 取舍）；
  `docs/state-machine.md` 加「差异工单」一节（一行迁移 + 终态 + 「`RESOLVED` 不回 `OPEN`，要重开只能新建
  工单——否则处理说明被覆盖」），`check_state_machine_doc.py` 的 `SECTION_ENUM` 加
  `"差异工单": "ReconTicketStatus"`、`MIN_ENUMS` 6 → 7、`MIN_DOC_ROWS` 28 → 29（实测终态：8 个白名单域、
  37 条迁移双向相等、文档 9 节 38 行）；`check_status_labels.py` 的 `TicketStatus` 域从 `BacklogMetrics`
  字面量改到枚举——状态列表改成枚举派生后那个域再也抓不到字面量，不改来源脚本直接报「解析不到任何取值」
  （M121 已踩过一次同类坑）。**批次状态这次不建模**：`BatchSummary.status` 恒为 `COMPLETED`，只有一个取值，
  建枚举等于一个常量加一张空迁移表，既证明不了迁移约束也守不住东西；真要防的是「批次没跑完就落库」，
  那是事务边界问题不是状态机，等出现 `RUNNING` / `FAILED` 再建，写进已知限制。六段反向验证各自独立全红
  （ALLOWED 加 `RESOLVED → OPEN`、文档写不存在的 `OPEN → IGNORED`、`SECTION_ENUM` 删映射、文档终态写成
  `OPEN`、`MIN_ENUMS` 抬到 9、`TicketStatus` 域回退到已无字面量的文件）；新增 `ReconTicketStatusTest` 4 例
  （值集合等于列口径、`OPEN` 只到 `RESOLVED` 且不回退不原地、终态、`name()` 稳定）；core 单测 109 → 113。
- M121 差异类型收敛成枚举、契约子集必须写明理由（ADR 0169）：ADR 0168 的 21 处 `contract` 里差异类型占
  6 处（`ReconItem.diffType`、`ReconTicket.diffType`、`ReconTicketRow.diffType`、
  `SettlementBlockerView.diffTypes`、`RerunDiffChange.fromDiffType` / `toDiffType`），是最大一块人工承诺。
  后端只有一个 `private static final String MATCHED`，其余四值是 `ReconciliationServiceImpl` 里的裸字面量，
  `ConsoleQueryRepository` 的 SQL 还有五处 `i.diff_type = '…'` 过滤条件；这个口径同时被对账页、差异工单与
  结算出账闸门使用——改错一个字符串，计数少一类、工单不生成、闸门放过带差异的批次，全都不报错。做法：
  新增 `core.reconciliation.ReconciliationDiffType`（五值 + `DIFFS` 静态集合），`diffType(...)` 返回枚举、
  `CHANNEL_ONLY` / `LOCAL_ONLY` 两个构造点与三处 `MATCHED.equals` 全部换成枚举 `.name()` 比较；`ReconItem`
  仍是 `String`（它是 JSON 形状，改类型会牵动契约与前端），SQL 里仍是数据库字面量，这一段一致性交给对账
  集成测试（枚举改名而 SQL 没跟，计数断言直接红）。契约六处改标 `enum:ReconciliationDiffType`，其中四处是
  业务上正确的**真子集**（工单只记真实差异、重跑只列发生变化的组），用新属性 `x-enum-subset` 写明理由——
  这是对 ADR 0168 的补充：「只开放一部分」可以，但必须写在字段旁，不能靠读脚本才知道。脚本加两段
  （真子集不写理由报错、写了理由却不是真子集或字段已不存在报豁免失效）与 `MIN_SUBSET = 3`，`REASONS` 删
  六条，`MIN_CONTRACT` 15 → 12（不把下限卡在真实值 15 上）。**顺带抓到一处守卫自身失效**：
  `check_status_labels.py` 的 `DiffType` 域此前是扫 `ReconciliationServiceImpl` 的字符串字面量，口径搬进
  枚举后前端 `format.ts` 的五个差异类型标签键立刻掉出「后端出处」，正向检查直接红 4 个键——把该域改成
  `source: core/reconciliation/ReconciliationDiffType.java, rule: enum` 后恢复，19 个状态域、96 个前端标签键
  全部可溯源。终态：`check_enum_sources` 输出「41 个非状态 enum 字段…26 处溯源到后端枚举或 SQL 字面量
  （其中 4 处是写明理由的真子集），15 处为契约自定义…后端解析出 19 个枚举」。七段反向验证各自独立全红
  （删 `x-enum-source`、缺值不写理由、值相等却写子集理由、枚举少一个常量、`REASONS` 塞回过期条目、
  `MIN_SUBSET` 抬高、状态域来源回退）。新增 `ReconciliationDiffTypeTest` 3 例（值集合等于 DB 列口径、
  `DIFFS` 恰是除 `MATCHED` 之外的四个、`name()` 稳定）；core 单测 106 → 109。已知限制：SQL 侧字面量与枚举
  的一致性没有独立脚本（数据库值无法引用枚举），只靠集成测试；子集理由只校验「写了没有」与「是不是真子集」，
  不校验理由写得对不对。
- M120 契约枚举必须溯源到取值域（ADR 0168）：ADR 0167 守住了「前端联合 ↔ 契约 enum」，ADR 0156 守住了
  状态域，但契约 61 个带 `enum` 的字段里有 38 个是非状态字段——ADR 0156 源码里明写着「根本不是状态枚举，
  交给别的检查」，而**那个检查此前并不存在**。后果是后端取值域与契约 `enum` 之间没有任何机器可读的绑定：
  后端加一个值，契约静默落后。三处真实缺口：① `LedgerIntegrityIssue` 后端七个常量（`DUPLICATE_ENTRY`
  即同一笔钱被独立记了两次，ADR 0130 决策 5，会经 `ConsoleQueryRepository:2250` 返回到响应里），前端
  `types.ts` 联合、`LedgerIntegrityView` 标签与一键红冲按钮都包含它，**只有对外契约的 `issue` 停在六个值**；
  ② `ChargeRecoverResult.outcome` / `RefundReplayResult.outcome` 描述点名 `SettlementOutcome` /
  `RefundReplayOutcome` 却只给 `example`，取值只活在散文里；③ `ReconTicketTimelineEntry.action` 与
  `AuditLogRow.action` 同源（同一张 `audit_log` 的 action 列）却没有任何约束。决策：非状态 `enum` 字段旁
  必须写 `x-enum-source`，三种写法——`enum:类型名`（契约值集合必须等于后端该 Java 枚举或常量类的常量集合）、
  `sql:列名`（等于后端 `'X' AS col` 与 `CASE … END AS col` 的字面量集合）、`contract`（必须进 `REASONS`
  白名单逐条写「为什么没有 Java 类型承载」与「谁在守」，命不中报豁免失效）。状态字段仍归 ADR 0156，
  脚本按字段名含 `status` 跳过，不设双头。新增 `scripts/check_enum_sources.py` 五段 + 四个下限
  （字段 ≥30、真溯源 ≥15、contract ≥15、后端枚举 ≥15）。终态：41 个非状态 enum 字段全部有来源，20 处
  真溯源（17 enum + 3 sql）、21 处 contract。七段反向验证各自独立全红（契约删 `DUPLICATE_ENTRY` 只报
  「契约缺 DUPLICATE_ENTRY」、删 `x-enum-source` 报缺溯源、后端 `'MANUAL'` 改 `'MANUALX'` 双向报差、
  `REASONS` 加命不中的键报豁免失效、后端枚举正则退化报下限、契约结构正则退化报下限、契约多 `UNKNOWN`
  报「契约多」）。踩到的坑：**Java 枚举最后一个常量后面没有逗号也没有分号**，正则按 `[,;(]` 收会把
  `UNRESOLVABLE` / `SKIPPED` / `RETRY_WAIT` / `DUPLICATE_ENTRY` 全漏掉——第一版探针因此得出「契约多了值」
  的反向结论；`re.M` 下 `^\s*` 的 `\s` 会吃掉换行导致 `^` 永不匹配，必须写 `^[ \t]*`。已知限制：`contract`
  的 21 处仍是人工承诺（脚本只保证登记过、有理由、有人守）；差异类型 `diffType` 散在对账 SQL 过滤条件与
  `ReconciliationServiceImpl` 的字符串里没有 Java 类型承载，收敛成枚举后可改标 `enum:`；只比取值集合不比
  语义。
- M119 前端字面量联合与契约字段 enum 双向一致（ADR 0167）：同一个取值域在仓里有四处声明（后端枚举、
  契约 `enum`、前端 `types.ts` 的字面量联合、前端标签表），前三处各有人守——ADR 0156 守契约 ↔ 后端状态域、
  ADR 0155 守后端状态 ↔ 前端标签表、ADR 0151 守前端类型 ↔ 契约**字段名**——唯独「字面量联合的取值集合」
  没人比：ADR 0151 只比字段名，联合写成两个字面量还是写成宽 `string` 在它眼里一样。首跑抓到一处真缺口：
  `LedgerIntegrityFinding.orderType` 契约只声明 `PAYMENT / REFUND / SETTLEMENT`，前端写
  `PAYMENT / REFUND / SETTLEMENT / MANUAL / REVERSAL`，而后端 `ConsoleQueryRepository` 的账本巡检 SQL 里
  确实有五个 `SELECT '…' AS order_type`——`MANUAL` 是人工补账凭证、`REVERSAL` 是无源红冲（ADR 0129），
  前端对、契约漏两个。按契约写 `switch` 或校验的外部调用方会把这两类当未知值，而它们恰恰是「账对不上要人
  介入」的单据。新增 `scripts/check_ts_enum_contract.py` 四段：R1 前端联合 → 契约必须有 enum（否则取值域
  是孤证）、R2 两侧取值集合相等（差异按方向说清后果：契约缺 = 后端会返回、外部当未知；前端缺 = TS 收窄、
  `switch` 走不到）、R3 契约有 enum 而前端写宽类型只计数不算错（更宽不丢信息，当前 31 处）、R4 四个下限
  防空真（schema ≥100、带 enum 字段 ≥40、同名结构 ≥70、前端联合 ≥15，ADR 0165）。解析口径：契约三种 enum
  写法都认（字段内单行、`properties` 里的 flow 写法、块状数组——`AuditLogRow.action` 是 42 值块状），
  `null` 不参与比较（可空性归 ADR 0157，两件事挤一条判定时报错说不清是哪种漂移）。契约修正：
  `orderType` 补 `MANUAL` / `REVERSAL` 并写明「一定会出现、不是错误值」，`orderId` 描述也覆盖人工补账与
  红冲关联的单号。六段反向验证各自独立全红（契约删 `REVERSAL` 只红 R2 该行、契约删 `ConsoleUser.role` 的
  enum 只红 R1、前端解析正则退化只红 R4、契约 inline enum 解析退化只红 R4、块状 enum 缺一个值只红该行、
  块状 42 值全等时 `[OK]` 且联合计数由 19 变 20）。已知限制：只比同名结构（改名的 `Refund` ↔ `ConsoleRefund`
  无法可靠配对）；**不守「同语义字段是否都声明了 enum」**——`ReconTicketTimelineEntry.action` 是工单处置
  留痕的动作名，直接来自 `audit_log`，语义上就是那 42 个审计动作，但契约只给 `example`、没有 `enum`，
  而 `AuditLogRow.action` 给了完整块状 enum，这类「声明粒度不同」需要语义匹配，记为下一期候选。
  踩到的坑：① 反向验证第一版选了前端写宽类型（`string`）的字段去删契约 enum，R1 自然不触发——R1 只在
  「前端是联合」时才有话可说，验证必须挑前端真是联合的字段（`ConsoleUser.role`）；② 用
  `t.replace("  action: string\n", …)` 做块状验证时命中的是前面 `ReconTicketTimelineEntry.action`
  那一行，不是想改的 `AuditLogRow.action`——同名不同结构的替换要按 interface 块定位；③ ADR 索引行里写
  `'A' | 'B'` 会把竖线当成列分隔符，状态列被切错、报「出现未声明的状态」，描述里不能出现裸 `|`。
- M118 错误码表与后端异常映射双向一致（ADR 0166）：`docs/api.md` 的「错误码」表是客户端唯一的错误约定，
  它同时承诺「哪些码会出现」与「响应体长什么样」，两层都没人核对。首跑抓到三处真缺口：**403 整行缺失**
  （`ApiKeyFilter` 的「商户已停用，API Key 暂不可用」「该 API Key 无权访问此接口」与 `ConsoleSecurityConfig`
  的「无权访问」共三个出口，文档只有 400/401/404/409/413/429/502）；**409 的示例文案凭空**（表里
  `{"message":"支付单已被并发修改"}` 在仓库里一处都没有，真实是 `支付单并发冲突，请重试: PO-xxx`）；
  **502 的示例是内部文案**（`所有渠道下单失败: ...` 只存在于 `PaymentApplicationServiceImpl` 抛的
  `ChannelException` 里，`ApiExceptionHandler.channelError` 刻意替换成固定的「支付渠道暂时不可用，请稍后重试」，
  失败原因只进日志，这是 `docs/security-audit.md` 的错误响应脱敏取舍）。新增 `scripts/check_error_codes.py`
  四段：R1 文档码 → 后端出口（handler 的 `HttpStatus.X`/`badRequest()` + 过滤器与控制台安全链的
  `setStatus(SC_X)`/`writeJson`）、R2 后端码 → 文档行、R3 示例 message 按前缀命中「可回传 message 池」
  （handler 写死文案 + 过滤器 `{"message":"…"}`（含 `_BODY` 常量）+ handler 原样回传 `ex.getMessage()`
  的异常在代码里真实构造的 `new Xxx("…")` 与异常类自身的 `super("…")`；登录失败限流的文案只写在构造器里，
  不认这种写法会把真文案误报成凭空）、R4 四个下限防空真（表≥7 行、示例≥8、后端码≥1、池≥8，ADR 0165）。
  三条口径边界：含义列不机器校验（自然语言，只能靠 review）、不要求每个 409 异常类型都在文档里出现
  （文档写的是类别）、「后端会返回某码」只按静态映射判定、不判断分支可达性。文档修正：8 行 14 个示例，
  409 的含义从「并发退款冲突（乐观锁）」扩到七类真实来源，401 补控制台登录失败与 Actuator 运维密钥、
  429 补控制台登录失败次数超限、400 补「请求体不是合法 JSON」，502 写明「固定脱敏」。六段反向验证各自
  独立全红（删 403 行只红 R2、加 418 只红 R1、502 改回渠道文案只红 R3 该行、409 改回凭空只红 R3 该行、
  表格正则退化只红 R4、`super` 文案改名只红 R3 该行）。踩到的坑：① `text.split("@ExceptionHandler(", 1)[1:]` 里的 1 是 **maxsplit**，
  只拆出第一个注解块，`IllegalArgumentException` 的「退款金额超过可退余额」被误报成凭空——split 不传 maxsplit；
  ② message 池漏了「异常类自己写 `super("…")`」这一形态，登录限流文案被判凭空；③ ADR index 的行是**四列**
  （编号、目标、标题、状态），少写 `| 已采纳 |` 会让 `check_adr_index` 报「没进 index.md」而不是格式错误；
  ④ 用 `cat >>` 追加 index 行时，若原文件末行无换行会与上一行粘连，同样表现成「没进 index.md」。
- M117 校验脚本的空真：一侧扫到 0 条不得报 OK（ADR 0165）：前面二十多期的反向验证都是人肉做的，
  它只证明「这一期改坏的那处会被抓到」，不证明「解析器退化到一条都扫不到时会不会红」。而每个脚本比对的
  都是两个集合，**集合为空时「A 的每个元素都在 B 里」永远成立**（vacuous truth）——解析器一旦退化，
  脚本不报错而是报一个漂亮的 OK，构建全绿、守卫静默消失。本期用统一变异（把脚本里所有 `re.compile`
  的 pattern 换成永不匹配的 `(?!x)x`，在 `scripts/` 下生成临时副本运行）体检 21 个脚本，再对变异导致
  语法错误的 7 个做单常量精细变异，确证 3 处退出码 0：`check_metric_names` 的引用侧（`alerts.yml`
  17 处、面板 `expr` 9 处 → 0 处时输出「67 个注册指标：alerts.yml 的 0 个、面板的 0 个引用全部可溯源」，
  而这条守卫正是为「PromQL 对不存在的指标不报错、只返回空集」立的 ADR 0141）；`check_adr_index` 的
  交叉引用侧（`ADR NNNN` 与 `adr/NNNN` 两种写法共用一个 `refs` 累加器，**任一失配时另一侧仍在数**，
  1318 或 109 看着都像正常值，只有两个都失配才掉到 0）；`check_release_coordinates` 的仓库链接侧
  （同段代码里镜像坐标那侧有「一处都没扫到」的检查、紧邻的仓库链接那侧没有）。修法：引用侧补下限并
  **拆开计数**（`MIN_ALERT_REFS=12`/`MIN_DASHBOARD_REFS=5`、`MIN_WORD_REFS=1200`/`MIN_PATH_REFS=60`、
  `MIN_REPO_LINKS=1`），报错说清「哪一侧扫空了、先确认什么」；下限取真实值留余量而非精确值。不做
  「每个脚本必须写下限」的静态 meta 守卫（两种正当写法并存，静态判定必然要维护豁免清单，而动态变异才是
  正确方法），把体检方法与结论写进 `docs/operations.md`「校验脚本自检」一节让它可重复；五段反向验证
  各自独立全红
- M116 状态机文档的迁移表与后端白名单双向一致（ADR 0164）：`docs/state-machine.md` 自己写着
  「文档与代码不一致时以代码为准，并立即修正文档」，却没有任何东西检查「立刻」有没有发生。
  状态迁移是白名单实现（每个状态枚举一张 `Map<X, Set<X>> ALLOWED`，未列出的迁移抛
  `IllegalStateTransitionException` 400），文档那张表是同一份事实的手抄件，漂了构建全绿、文档站照常发布，
  读者拿到的是一张「按它做就会 400」的图。新增 `scripts/check_state_machine_doc.py` 四段：R1 文档每条
  迁移必须在该域 `ALLOWED` 里、R2 `ALLOWED` 每条迁移必须在文档表格里、R3「终态：A、B」必须恰好等于
  「出边为空」的状态集合、R4 每个带 `ALLOWED` 的枚举都要在 `SECTION_ENUM` 映射表且有章节。首跑抓到两处
  真实缺口：`SubscriptionStatus` 文档只有 7 条迁移、**缺 `PAUSED` 的 3 条**（`ACTIVE → PAUSED` /
  `PAUSED → ACTIVE` / `PAUSED → CANCELED`，M46-1/ADR 0057 加的暂停与恢复从没进文档，读者会以为订阅只有
  四态、把 `PAUSED` 当非法状态拒掉），`SettlementStatus` **整章缺失**（结算单 5 条迁移只存在于代码），
  其余 5 域零差异。修法只动文档：订阅节补三条与语义说明（暂停冻结账期与出账、已出账单不扣款不消耗阶梯
  不转逾期 ADR 0058、恢复按暂停时长顺延）、新增「结算单」一节。`PaymentMethodStatus` 无 `ALLOWED` 表
  （单条迁移靠 `revoke()` + `PaymentMethodTest`），列为例外但**例外必须自证**：枚举要在 core 真实存在、
  确实没有 `ALLOWED`、文档有章节，三条任一不成立就红；`SECTION_ENUM` 指向不存在的枚举、或指向既无
  `ALLOWED` 又不在例外表的枚举也单独报（改个名字就能让整个域从检查里消失）。六段反向验证各自独立全红；
  `MIN_ENUMS=6` / `MIN_DOC_ROWS=28` 两条解析下限防退化成空壳
- M115 定时任务的键在 yml 有定义、默认值一致、文档覆盖（ADR 0163）：ADR 0143 只守「yml → 代码」，
  ADR 0144 只守**没写默认值**的占位符，`${yichen.billing.charge-cron:0 5 * * * *}` 这种带默认值的写法
  两边都放过。后果不是跑不起来，而是**调不动、看不见**：20 个定时键里有 7 个（4 个 billing cron、
  1 个 ledger cron、1 个 payment cron、1 个 payment zone）在 `application.yml` 里根本没有定义，运维想改
  「扣款任务多久扫一次」翻遍 yml 只看到 `billing.cron`、不知道还有 `charge-cron`，只能设环境变量而键名
  得读 Java 源码才知道；同一个默认值还写在注解与 yml 两处，只改一边时行为取决于键最终有没有被定义
  （yml 有定义时注解默认值不生效，一旦某个部署删掉这一行，注解默认值立刻接管，任务时间悄悄变了，而两种
  情况测试都绿）；11 个定时键在 `docs/operations.md` 里一个字都没有，出问题时没人知道有这个任务。
  新增 `scripts/check_timing_config.py` 四段判定：R1 `@Scheduled` 引用的键在 yml 有定义、R2 注解默认值等于
  yml 里 `${ENV:value}` 的 value（与 ADR 0146 同口径，只是对象换成注解与 yml）、R3 形状（cron 6 段且
  日/周不同时给具体值、`*-ms` 正整数、zone 形如 `Area/City`）、R4 每个键都在运维文档出现且同一行内紧跟
  键名的表达式/毫秒值须与 yml 一致（纯中文描述不参与比对）。修法：yml 补 7 个键（默认值抄注解现值、
  行为零变化；`past-due` 按注解的三段键写成嵌套 `past-due.cron`），`docs/operations.md` 新增
  「定时任务清单」20 行表格（任务 / 键 / 默认值 / 说明）+ 读法（cron 6 段不是 crontab 5 段、`*-ms` 是
  `fixedDelay` 语义）。关键取舍：不解析中文时间描述——「每小时第 5 分钟」不反推 cron，那正是 ADR 0159
  踩过的假差异来源；正面推翻 ADR 0143「不做反向校验」的取舍但收窄到 `@Scheduled` 这 20 个键（它们是运维
  必须能改的调度参数、且文档已把它们当可调配置项写）；不把 cron 搬进 `@ConfigurationProperties`
  （`LedgerIntegrityProperties` 的注释已写明这条约定）；不校验运行时行为、不判 `fixedDelay`/`fixedRate`
  语义差别、cron 只做形状级判断（拦不住「2 月 30 日」）。踩到的坑：注解键是三段
  `yichen.billing.past-due.cron`，yml 首版写成一段 `past-due-cron:`，脚本报「未定义」——点号与连字符
  不是同一个键，Spring 的 relaxed binding 只管驼峰与连字符。五段反向验证全红且各自独立（删 yml 键只红 R1、
  改注解默认值只红 R2、yml+注解+文档三处一起改 5 段只红 R3、删文档表格行只红 R4 覆盖、改文档取值只红 R4
  值），另设 `MIN_KEYS=18` / `MIN_DOC_VALUES=15` 两个下限防止解析退化成空壳；脚本十九条变二十条
  动作回退原始串——把降级行为固定下来）；脚本十八条变十九条
- M111 GET 的 query 参数三方一致（ADR 0159）：ADR 0152 只守住写操作的请求体，GET 的过滤条件走
  query 参数、一直没人比——同一个过滤条件写在契约的 `parameters`（对 SDK 与第三方的承诺）、后端
  `@RequestParam`（真被读取的名字、是否必填、有没有默认值）、前端 `http.get` 的 `params` 键（真发出去的
  名字）三处。三种漂移都不让构建失败：后端单方面改名而契约与前端不动，Spring 认不出、静默回落默认值，
  分页永远停在 20 条且页面不报错；前端拼错一个键，翻页永远停在第一页；必填性不一致则接入方被文档逼着
  多传无用参数，或漏传直接 400。新增 `scripts/check_contract_query_params.py` 三段判定：R1 契约 ↔ 后端
  名字与必填性双向相等（后端「没写 `required = false` 且没有 `defaultValue`」才算必填，`defaultValue`
  的语义就是「不传也有值」）；R2 契约里声明的 query 参数必须真有人读，且「路径就对不上」与「参数命名
  对不上」要分开报，否则修的人会去改名字；R3 前端发出的键必须落在契约里、契约必填的一个不漏。关键取舍：
  不比类型（`format: date` 与 `LocalDate`、TS `string` 之间无可靠映射，类型错第一次联调就暴露）、
  路径变量名归一化（契约 `{id}` vs 后端 `{subscriptionId}`，不归一化会凭空多出两条）、`@RequestParam`
  后跟 `@DateTimeFormat` 时须剥掉后续注解再取「类型 变量名」（本仓库常见写法，不剥会把所有日期参数
  判成「契约有、后端没读」）、前端三元 `params: flag ? {...} : undefined` 只取会发出去的那一支、
  标识符 `params: query` 回溯形参类型（接口可能定义在 `console.ts` 也可能在 `types.ts`，内联类型字面量
  直接取键）、解析退化的下限 35 操作 / 90 参数 / 45 前端调用。首跑数字：契约 43 个带 query 的操作 /
  119 个参数、后端 43 个方法、前端 55 个 GET 调用，三处**存量已完全一致、零改动**（路径与写操作早被
  M94/M99/M104 锁住，query 是照着契约写的）；修的全是解析器自己的四类假差异——叠注解漏读
  （`from`/`to`/`bizDate` 8 处）、`defaultValue = "0"` 把字符串当参数名（27 处）、三元 `params` 取不到
  对象、内联类型跨行把 `number` 当键。五段反向验证全红（后端改 `size`→`sizeX`、去掉 `required = false`、
  把 `@RequestParam` 改名让方法消失、前端改 `size`→`sizeX`、删内联类型的 `month`），十六脚本变十七个
- M110 控制台菜单、路由门禁与后端角色三方一致（ADR 0158）：「只给平台管理员」写在三个互不相识的地方——
  路由的 `meta: { admin: true }`（`beforeEach` 静默重定向）、`ConsoleLayout.vue` 的 `tradeNav`/`accessNav`
  （商户可见）与 `adminNav`（仅管理员）、`ConsoleSecurityConfig` 的规则序列。三处任一处挪动而另两处不动，
  构建全绿、线上失效：菜单把管理员页面放进商户可见组 → 商户点了地址栏闪一下被弹回；页面挂在商户可见
  路由上却调管理员专属接口 → 商户填完表单提交才 403。新增 `scripts/check_console_route_guard.py` 三段判定：
  R1 商户可见菜单项不得指向带门禁的路由（且必须命中某条路由）；R2 `adminNav` 项必须 `meta.admin`、
  反过来每条 `meta.admin` 路由必须挂在某个 `adminNav` 项下（允许父项前缀，容纳详情页）；
  R3 非 admin 路由的页面里，把每个 `console.ts` 接口反查成方法+路径、按安全配置**顺序取第一条命中规则**，
  判定为 `PLATFORM_ADMIN` 时要求前端真有守卫：调用所在的包裹函数体内出现 `isAdmin`，或触发该函数的
  模板按钮带 `isAdmin`。关键取舍：必须按顺序取第一条规则——末尾 `/api/console/**` 的 `authenticated()`
  兜底会让「出现过就判开放」彻底失效；自带 Spring 的 `*`/`**` 路径段匹配；`HttpMethod` 限定参与匹配
  （订阅列表 GET 对商户开放、同前缀 POST 只给管理员）；守卫只认 `isAdmin` 标识符（换名字宁可不绿）；
  不追模板事件链（`openX` → 对话框 → `submitY` 两层以上跳转易误判）。守卫下限 20 路由 / 15 菜单项 /
  20 规则 / 90 接口函数 / 10 处管理员专属调用。首跑 R1/R2 全绿、R3 报 8 处缺口落在 5 个页面的 8 个函数
  （`ReconciliationTicketView.submitResolve`、`SettlementListView.submitGenerate`/`submitBatch`/
  `repairCoverageRow`、`ManualReviewLogView.postEntry`/`reverseEntry`、`ReconciliationListView.submitTrigger`、
  `ReconciliationDetailView.resolveTicketRow`），其中差异工单页的批量处理是商户真能点到的（入口按钮
  漏了 `v-if="isAdmin"`，后端只给管理员，ADR 0073）；八处统一补函数体首行 `if (!auth.isAdmin) return`
  做纵深防御，工单页另把入口按钮收起；前端补 2 例 spec（商户看不到入口、绕过按钮直接调也不发请求），
  `ReconciliationTicketView.spec.ts` 挂载函数补 `platformAdmin` 参数；后端零改动。七处反向验证全红
  （去掉 `meta.admin`、把 `/merchants` 塞进商户组、撤掉 `submitResolve` 守卫、把人工结案列表收紧成
  管理员专属、把管理路由移出 `adminNav`、菜单项写成不存在的路径、抬高守卫下限）
- M109 契约必填与前端类型可选性一致（ADR 0157）：契约的 `required` 说「这个键一定在」、前端
  `field?` 说「这个键可能不在」，两者必须一致但无人比对——契约必填而前端标可选，前端到处 `?.`
  与 `|| '-'`，上游真坏了页面显示占位符；契约可缺而前端当必填，真机一缺字段就是 `TypeError`，
  而单测 270 例全部 mock 掉 `http`、lint / build / 契约守卫四道关卡全绿。`scripts/check_contract_required.py`
  沿用 M103 的「只比同名结构」，**把 `required`/`nullable` 与 `?`/`| null` 当两个维度分别判定**
  （`| null` 是「键在、值可 null」，`?` 是「键可能不在」，混成一个宽松标志就判不准）；
  只比显式声明了 `required` 的结构——契约没写 `required` 不等于「所有字段都可缺」，拿它当基准会
  一次性打红 24 处「契约没表态」。守卫 100 schema / 80 interface / 70 同名 / 60 声明 required。
  首跑修掉：契约漏列 required 16 处（`PaymentDetail.merchantId`/`refunds`、`Invoice.kind`、
  `LedgerIntegrityFinding.entryNos`、`Subscription`/`SubscriptionBrief` 的 `cancelAtPeriodEnd`、
  `OverviewReconStats.oldestOpenSeconds`、月度对账单与月报的六处可空字段）、契约缺 nullable 3 处
  （`PaymentDetail.provider` 在 `CREATED` 未路由时为 null；两处 `merchantName` 是
  `orElse(null)`）、前端过保守 1 处（`SubscriptionDetail.trialEnd` 其实 `NOT NULL`）。
  终态 428 个必填字段逐个核对、12 个 `required + nullable`；六处反向验证全红（改成可选、加 `| null`、
  移出 required、去 nullable、`| null` 改 `?`、`required` 全拆触发守卫）
- M108 契约里的状态枚举与后端状态域一致（ADR 0156）：`docs/openapi.yaml` 是 SDK、文档站与第三方
  对接的唯一承诺，`OpenApiContractTest` 只校验路径与方法，字段取值一律不管——后端加状态而契约没跟上，
  SDK 反序列化直接抛未知值、第三方分支落 default；契约里某字段只写 `type: string`，使用方看到的是
  无约束自由字符串。`scripts/check_contract_enums.py` 直接 `import check_status_labels` 复用 M107 的
  状态域（补 `SettlementBatch.ItemKind`），**只用取值来源精确的域**比对（advisory 域混着邻域取值，
  拿来比契约只会误报）：相等即认领、真子集即漏值（有意只开放一部分须在 `EXEMPT` 里按取值集合写理由，
  不命中即报豁免失效）、每个 `required` 域必须在契约里至少有一处完整枚举；归属域靠「该域独有取值」，
  `ACTIVE` 这类五域共有值只报「多个域的子集」不硬指；与精确域都不是真子集的枚举（扣款停滞原因、
  账本体检问题）不参与。守卫 40 处枚举 / 8 处状态枚举。首跑抓到真缺口：退款状态在契约里完全没有 enum
  （`Refund.status`、`RefundDetail.status` 都是 `type: string`），补 `RefundStatus` schema 并把两处收紧成
  `$ref`，顺带把 `PaymentBrief.status` 收到 `PaymentStatus`；另修掉 `MerchantStatus` 字面量里混入的
  `API_KEY_REVOKE`（导致 M107 域不纯）。终态 86 处枚举认出 56 处状态枚举、13 个 `required` 域全覆盖、
  4 处豁免均命中；六处反向验证全红（退款漏 `FAILED`、套餐只剩 `ACTIVE`、商户枚举删空、豁免失效、
  正则改坏、后端加 `EXPIRED`）
- M107 后端状态取值与前端状态标签双向一致（ADR 0155）：状态值有两种存在形式——枚举（`PaymentStatus` /
  `RefundStatus` / `InvoiceStatus` / `InvoiceKind` / `SubscriptionStatus` / `PlanStatus` /
  `PlanPriceStatus` / `PaymentMethodStatus` / `SettlementStatus`）与字符串常量（Outbox、工单、
  商户、人工复核结论、差异类型、结算月报、账龄桶），控制台展示只有 `format.ts` 的一张 `STATUS_LABELS`
  加若干页面局部标签表。后端加状态前端漏加键 → 页面印原始值；前端键拼错 → 标签永不匹配；页面局部表
  只写一部分 → 其余状态裸奔；`STATUS_CLASSES` 有标签表没有的键 → 颜色永不生效，四种都是构建绿的静默失效。
  `scripts/check_status_labels.py` 维护状态域注册表（每项声明来源 + `enum`/`literals` 提取规则 +
  `coverage` + `exclude`）：`required` 域每个取值必须在前端有中文标签，前端每个大写蛇形键必须溯源到某个域；
  以 `LABEL(S)` 命名的对象视为标签表，键集合是某 `required` 域真子集即报（归属按该域独有取值判定，
  `ACTIVE` 这类共有值不强行归属）；`STATUS_CLASSES` 键必须是 `STATUS_LABELS` 子集。混合来源域
  （`ConsoleQueryRepository`、`SettlementMonthStatementServiceImpl`）降为 `advisory` 只做正向校验；
  `MerchantStatus` 的 `exclude` 逐条写明「审计动作与资源类型不是商户状态」，且**豁免值必须仍出现在源文件里**，
  否则报豁免失效。守卫 14 域 / 40 值 / 50 前端键 / 5 局部表。首跑先抓到自身域不纯（商户状态把 7 个审计
  动作与资源类型当状态），收敛后 19 域、13 个 `required` 共 47 个取值、61 个前端键、12 张局部表全部对齐；
  七处反向验证全红（后端加 `EXPIRED`、前端加 `PAYED`、结算页删 `REVERSED`、颜色表多 `EXPIRED`、
  域路径写错、前端键正则改坏、豁免值失效）
- M106 告警与面板用的 label 名可溯源到注册点（ADR 0154）：ADR 0141 守住了 PromQL 里的**指标名**，
  但 selector 的 **label 名**没人看——PromQL 对不存在的 label **同样不报错、只返回空集**：
  面板写 `{state="DEAD"}` 而代码注册的是 `.tags("status", status)` → 面板永远空白；告警写
  `retriable="true"`（少个 `a`）→ 告警永远不响；反方向把代码 tag 改名，面板里的旧 label 也不会让任何
  构建失败；`sum by (provider, retryable)` 里写错则把结果聚成空组、图线消失。`promtool check rules`
  只校验 YAML 与 PromQL 语法，label 存不存在要真发一次查询才知道。新增
  `scripts/check_metric_labels.py`（纯 stdlib）：① 建注册表——扫
  `Counter|Gauge|Timer|DistributionSummary.builder("yichen.x.y")`，从 builder 之后到同一条语句的 `;`
  （跳过字符串与括号）找 `.tag(...)`/`.tags(...)`，按 Micrometer **键值交替**约定取偶数位作 label 名，
  同名指标多注册点取并集，指标名沿用 ADR 0141 的类型后缀归一化；② **按指标逐个**校验
  `metric{label="…"}`（不用全局并集——那会漏掉「`status` 注册在 A 指标却写在 B 指标上」这类复制粘贴错）；
  ③ 聚合子句 `by/without/on/ignoring/group_left/group_right (...)` 按「同一表达式里的本仓指标 tag 并集」校验。
  白名单只 5 个：`job`/`instance`（抓取配置）、`le`/`quantile`（histogram/summary 生成）、`__name__`（保留）。
  守卫 50 指标 / 3 带 tag / 3 selector / 1 聚合，解析器整体失效时直接失败。首跑 65 个注册指标、
  9 个带 tag（`issue`/`outcome`/`provider`/`reason`/`result`/`retryable`/`status`/`target`/`zone`）、
  6 个带标签 selector、2 个聚合子句、9 个 label 引用全部可溯源，0 处缺陷；反向验证六处全红
  （面板 label 改名、聚合 label 拼错、代码 tag 改名连带 5 处面板红、告警 label 改名、
  tag 解析正则改坏、注册点正则整体改坏）。CI 加在 docs job「校验指标名可溯源」之后——
  名字与标签是同一次查询的两半。不校验 label 的**取值**（`DEAD` 是否真是代码会写的枚举要跨方法
  追实参，成本高误报多），不覆盖记录规则/`label_replace` 产生的 label（写进已知限制）
- M105 配置类字段与 application.yml 的键成对（ADR 0153）：ADR 0143 只守「yml → 代码」（写进 yml 的键必须有人读），
  **反方向（配置类字段 → yml 的键）没人看**——字段没有对应键时 Spring 拿字段初始化器（或 Java 隐式默认值）活着、
  不报任何错。`yichen.ledger.integrity.*` 就是这样：`docs/operations.md` 写着「巡检默认关闭
  （`yichen.ledger.integrity.enabled=false`）」，而 `application.yml` 里连 `yichen.ledger` 这段都没有，
  运维照文档改 yml 改不动、只能猜环境变量名。新增 `scripts/check_config_properties.py`（纯 stdlib，
  yml 叶子解析与 ADR 0143 同一口径）按注解前缀递归展开字段成键路径（嵌套静态类按字段类型展开，
  `List`/`Map`/`Set`/枚举/`Duration` 当叶子；`private static` 常量跳过），做三件事：
  ① **字段 → yml 键存在**；② **默认值一致**——字段有初始化器取字面量、`boolean`/整型无初始化器按隐式
  `false`/`0`、`String`/对象无初始化器跳过（`null` 与空串不可比），yml 侧取 `${ENV:默认}` 的默认值
  （嵌套占位符按花括号配对取最外层，`${ENV}` 无默认值不参与，归 ADR 0144 管）；③ **同前缀只许一个
  `@ConfigurationProperties` 类**（两个类抢一个前缀时未知键按 `ignoreUnknownFields` 静默丢弃）。
  前缀下不属于字段的键（`@Value`/`@Scheduled` 用，如 `yichen.webhook.poll-interval-ms`、
  `yichen.console.ledger.lock-timeout-ms`）合法，但必须都能被 `@Value` 精确读到——与 ADR 0143 的口径咬合，
  两边不一致就会一边漏判一边误报。守卫 4 类 / 20 键 / 50 叶子键；豁免 `ALLOWED_MISSING` 必须写理由且
  **未命中差异即报失效**（同 ADR 0146 的 `compose-default-ok` 精神）。首跑报 **3 条真实缺口**
  （`yichen.ledger.integrity.enabled`/`scan-limit`/`alert-threshold` 三个键全缺），补 yml
  （默认值与代码一致：`false`/`200`/`1`，行为不变、可用 `YICHEN_LEDGER_INTEGRITY_*` 覆盖）后
  终态 22 个键、22 组默认值全对齐、前缀无冲突、10 个非字段键都由 `@Value` 读到；反向验证六处全红。
  CI 加在 docs job 的「校验配置项有代码读它」之后；`docs/operations.md` 同步说明三个键的位置与环境变量名。
  不校验类型（类型错会 BindException 启动即失败，属「会炸」不属「静默」），不引入
  `spring-boot-configuration-processor`（只给 IDE 提示、不解决一致性）
- M104 控制台写操作请求体三方一致（ADR 0152）：`@RequestBody` 绑定 record 时 Spring 对**不认识的键直接忽略**——
  前端把 `reason` 写成 `note`、或契约写 `reason` 而后端叫 `note`，HTTP 全绿、页面提示成功、后端字段是 `null`；
  前端 270 例单测全 mock `http`（断言自己构造的对象）、`vue-tsc` 只保证前端自洽、`OpenApiContractTest` 只比路径与方法。
  以**「方法 + 路径」为唯一锚点**对齐三方（不猜类型名：`ConsoleLoginRequest` ↔ `LoginRequest`、同一
  `AddPlanPriceRequest` ↔ 控制台 `AddPlanPriceConsoleRequest` 与开放 API `AddPriceRequest` 两个不同 record 都真实存在）：
  前端取 `http.post/put/patch` 的第二实参（对象字面量取键、标识符回溯所属函数形参类型——内联对象类型取键、
  类型名查 `types.ts` 递归合并 `extends`、`X[]` 取元素并标记数组形态；`get`/`delete` 第二参是 axios config 不算体），
  契约取该操作 `requestBody` 的 schema `properties`（数组取 `items`，读 `required: false`），后端取
  `@RequestBody Type` 的 record 组件名（`List<X>` 取 `X`，`@RequestBody String` 原始报文是唯一白名单）。
  三方两两字段相等 + 形态一致；契约有 `requestBody` ⇔ 后端有 `@RequestBody`；`required: false` 时前端不传为合法；
  前端传了体而契约没写也报。四条解析守卫（调用 ≥ 80 / 带体写调用 ≥ 20 / 契约控制台 requestBody ≥ 20 /
  后端控制台 @RequestBody ≥ 20）。**显式豁免** `ALLOWED_FRONTEND_OMIT` 必须写理由且**未命中差异即报失效**
  （同 ADR 0146 的 `compose-default-ok` 精神）。首跑 3 处核完为 **0 缺陷**：rotate 是 `required: false`（落成通用规则）、
  plans 的 `periodDays` 是 ADR 0046 起的账期旧字段兼容（显式豁免，前端只发 `periodUnit + periodLength`）；
  自修两处解析器错：① GET/DELETE 的第二实参是 axios config 被当成请求体（42 处误判有体）、
  ② 对象类型换行分隔字段 `code: string; name: string` 只取到首键。反向验证六处全红。CI 加在 console job 的
  响应字段校验之后；不校验字段类型 / `required` / 可空 / Java 校验注解，不做开放 API（前端不在本仓）
- M103 控制台前端类型与响应契约字段双向一致（ADR 0151）：前端 270 例单测把 `http` 全量 mock（返回的是测试自己
  按 TS 类型手写的对象）、`vue-tsc` 只校验前端自洽、`OpenApiContractTest` 与 M94 / M99 只比「路径 + 方法」——
  「后端返回了契约没写」「契约写了前端没写」「前端靠 `extends` 带上后端不返回的字段」三种漂移四道关卡全绿，
  线上取字段拿到 `undefined`。**首跑抓到 3 处真实缺陷**：`Invoice` 缺 `kind`（`ConsoleViews.InvoiceRow` 第三字段就是它）、
  `LedgerIntegrityFinding` 缺 `redundantEntryNo` + `entryNos`、`PaymentDetail` 契约缺 `refunds` / `merchantId` 且前端
  `PaymentDetail extends ConsolePayment` 多出后端详情不返回的 `manualReview`。新增
  `scripts/check_console_types_contract.py`：契约侧只在 `properties:` 块内取缩进 8 的字段（**兼容 `name: {type: string}`
  行内 flow**——契约里大量这种写法，首版只认独占一行导致 80 个同名结构里误报 20 处「契约多」）、前端侧 `extends`
  递归合并后逐个结构双向差集、两类差异分开措辞，三条守卫（schema ≥ 100 / interface ≥ 80 / 同名 ≥ 70）防解析器静默退化；
  **只比同名结构**（`Refund` ↔ `ConsoleRefund` 自动配对不可靠）、**只比字段名不比类型与可空性**、不展开 `allOf`。
  前端 `PaymentDetail` 改为显式 12 字段不继承（已确认 `PaymentDetailView.vue` 不读 `manualReview`，只有列表页读）。
  反向验证四处全红（契约删 `Invoice.kind`、TS 删 `PaymentDetail.merchantId`、恢复 `extends`、interface 全改名触发守卫）。
  CI 加在 console job 的路径校验之后（带 `working-directory: .`，脚本在仓库根）；不校验字段类型、枚举取值、`allOf` 组合
- M101 发布坐标必须一致（ADR 0149）：同一条发布链路把名字手抄四五遍——镜像地址（`release.yml` 用
  `ghcr.io/${GITHUB_REPOSITORY,,}` 动态推导、`README.md` 手写 `ghcr.io/<owner>/yichen-pay`）、`Dockerfile` 的
  `ARG APP_VERSION` 与根 pom 版本、`release.yml` 的 `build-args`、Release 资产名（`shasum` 与 `files:` **两处**）、
  `SECURITY.md` 的漏洞报告入口。写错全是静默的：CI 四 job 与 Release 照常绿，只有用户 `docker pull` 404、
  或安全报告落到不存在的页面——仓库改名后 GHCR 与文档都不会自动跟。**首跑就抓到两处真实缺陷**：README 写
  `ghcr.io/rock/…`、SECURITY.md 写 `github.com/rock/…`，而本仓库是 `limengcanyu/yichen-pay`
  （M6-4 手抄之后一直没有校验点），已改成本仓库地址。新增 `scripts/check_release_coordinates.py`：五条判定
  （Dockerfile 默认 `APP_VERSION` == 根 pom 版本；`release.yml` 必须把标签版本传给 `APP_VERSION`；sdk 派生的 jar 名与
  release 里两处路径一致；文档里真实 `ghcr.io/…` == `ghcr.io/<origin 的 owner/repo>`；文档里 `github.com/<X>/yichen-pay`
  的 owner 正确）+ 四条守卫。**期望值从 `git remote get-url origin` 取而不是写死 owner**——写死会让仓库再改名时
  脚本与文档一起错、依然全绿（与 `release.yml` 的 `GITHUB_REPOSITORY` 同源）；`<owner>`/`*`/`$` 占位符跳过，
  `github.com` 那条只收 repo 名等于本仓库的链接以免误伤外部仓库。反向验证四处全红（Dockerfile 默认版本改错、
  删 build-args、sdk 加 `finalName`、文档无真实镜像坐标）；开发中修掉自己的解析错误：sdk pom 的**第一个**
  `<artifactId>` 是 `<parent>` 里的父 POM 名，首版据此把 release.yml 的正确路径判成失配（同 0142/0143/0146/0148 的
  「第一版解析器漏东西」）。CI 加在 docs job 的观测栈校验之后；不校验 tag 规则、镜像可启动性、OCI 标签取值、
  compose 的本地 `image: yichen-pay:local`
- M102 ADR 索引与 ADR 文件双向一致（ADR 0150）：`docs/adr/index.md` 是 ADR 的**唯一**导航入口（单篇不塞 nav），
  而 `mkdocs build --strict` 只校验 nav，「写了 ADR 但忘加索引行」「索引行文件名手抄错」「表格顺序乱」「编号断号」
  「正文 1186 处 `ADR NNNN` 交叉引用失效」全都不影响构建、exit 0，只是那篇决策在文档站里没人能找到。
  **首跑抓到真实缺陷**：149 行里 10 处乱序——0092 排在 0093 之后、0127–0136 整段倒序堆在 0145–0149 之后、
  0120 掉到表格最后一行，都是历次「插新行」时位置算错留下的（「最新决策」看起来停在中途）。
  新增 `scripts/check_adr_index.py`：六条判定（文件↔索引双向、行内编号 == 文件名前四位、编号 0001 起连续无空洞无重复、
  表格行严格升序、状态取值在文末声明的四种内、交叉引用可溯源）+ 三条守卫（目录为空 / index 不存在 / 一行表格都解析不出）；
  **只报不自动修**——排序能自动做，但「编号空洞」只有人知道缺的是索引行还是 ADR 文件；一次性把 10 处乱序按编号重排
  （只动表格行，表头与文末约定不动）。反向验证五处全红（删 0149 索引行、把 0149 提到表格最前、把 0148 行号改成 0147、
  在某篇里临时写不存在的编号、临时建 `0999-tmp.md`）。**又一次自指踩坑**：写 ADR 0150 时把验证用的不存在编号原样写成
  `ADR` 后跟四位数字，被自己的第 6 条判定抓成失效引用，改成「`ADR` 0999」形式后通过——同 ADR 0149「叙述历史错误地址
  时省略仓库名」。CI 加在 docs job 的发布坐标校验之后；不校验 ADR 正文质量、不要求单篇进 nav、不校验「被替代」关系双向
- M97 compose 的环境变量必须被配置读到（ADR 0145）：一条配置穿三跳——`yml 的 ${NAME:默认值}` → `compose 的 environment` → `容器进程环境`，前两跳已有门禁（ADR 0143/0144），**中间这跳没人守**。compose 把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` 时容器照常启动、`/actuator/health` 照常 UP、yml 的占位符取到空默认值，`ApiKeyFilter` 判定密钥为空 → **API 鉴权被静默关闭**，`docker compose config` 与全部 CI 步骤都不报。新增 `scripts/check_compose_env.py`：只取 `app` 服务的 `environment`（`postgres` 的 `POSTGRES_*`、`observability` profile 的变量不进 Spring 环境），每个变量名必须作为 `${NAME}` 出现在 `application*.yml`；**只做 compose → yml 单向**（yml 声明 `${NAME:默认值}` 而 compose 没设，是 spring-boot:run / docker run / k8s 的正常形态）；解析用缩进不引 YAML 解析器，映射与 `- NAME=value` 两种写法都认；三条空集守卫（找不到 `app` 服务、environment 解析到 0 个变量、yml 里 0 个占位符）。当前 18 个变量命中 68 个占位符，零既存问题。反向验证四处三红一绿：拼错 `YICHEN_API_KYE`（报行号）、新增孤儿变量、列表写法仍 OK、服务改名触发守卫；不查两边默认值是否一致、不查反向、不覆盖 env_file 与 k8s manifest。CI 加在 `docs` job（M96 那步之后）
- M96 无默认值的占位符必须在 yml 里有定义（ADR 0144）：收口 M95「刻意不查反向」的缺口。`${yichen.x}` **不写默认值**时，yml 缺这个键不是静默失效而是**启动直接崩**（`Could not resolve placeholder`），而且失败点在起 `@SpringBootTest` 上下文或 起容器时。`scripts/check_config_keys.py` 扫占位符时多看匹配结束的下一个字符：紧跟 `}` 说明没默认值，进 `no_default`，要求它是 `application*.yml` 的**叶子键**（叶子才可能有值）；`${yichen.x:}` 的空默认值算已定义（键已在 application context 里、启动不会崩，环境变量只管取值）。两条检查共用一个脚本一条 CI 步骤（读同一份 yml 与同一批 Java 文件），但失败信息分两条：孤儿键修法是删 yml 或加读取点，裸键修法是补 yml 定义。当前只有 `yichen.stripe.secret-key`、`yichen.stripe.webhook-secret` 两个裸键，都绑在 `${STRIPE_*:}` 上，零既存问题属提前量。反向验证三处两红一绿：改 `@Value` 键名并去默认值报出具体键、删 yml 的 `secret-key` 行报出精确键名、给裸键补空默认值后裸键计数 2→1
- M95 application.yml 里的每个配置项都必须有代码读它（ADR 0143）：Spring 对「yml 写了没人读」完全沉默——
  键名拼错后 `@Value` 的默认值接管，`@ConfigurationProperties`（未加 `@Validated`、`ignoreUnknownFields`
  默认 `true`）把没对上的键直接忽略、字段停在 Java 侧默认值，于是运维改了 yml、重启、行为没变且没有一行
  日志。这是 M92（规则/测试/文档名字对齐）、M93（指标名溯源）、M94（前端路径命中契约）之后的第四例
  「两处该一致的地方没人检查」。新增 `scripts/check_config_keys.py`：扫 `application*.yml` 里所有
  `yichen.*` **叶子键**（跳过注释、列表项、多行块），要求每个键能被三种读取形态之一解释——任意位置的
  `${yichen.x}` 占位符（覆盖 `@Value` 与 `@Scheduled`，嵌套 `${yichen.reconciliation.provider:
  ${yichen.gateway:fake}}` 由同一正则逐次命中）、`@ConditionalOnProperty`（`prefix` + `name` 拼接、
  `{"a","b"}` 按逗号拆）、`@ConfigurationProperties(prefix)` 下逐段对字段（同文件所有 `private <Type>
  <name>`，含内部类）。**只做 yml → 代码一个方向**：63 个占位符键里多数在 yml 中并不出现，靠 `@Value`
  默认值与测试 properties 活着，反向校验会逼着抄第二份真相。**两边都做 camelCase → kebab 归一化**
  （relaxed binding 两种写法都合法，字段名 → 键名是 camel→kebab 映射，只归一化一侧必然对不上）。
  沿用 M94 的空集守卫：yml 扫不到 `yichen.*`、Java 扫不到读取点都直接 FAIL；筛选用 `startswith("yichen.")`
  带点号——把根键改成 `yichenX` 后 kebab 化得到 `yichen-x.…`，带点号才能正确落到守卫而不是报 61 个孤儿。
  当前 `[OK] 61 个 yml 叶子键全部可溯源：占位符/条件注解 67 个键，@ConfigurationProperties 4 个前缀`，
  **零既存孤儿，属防回归门禁而非修 bug**；不查反向、不校验值类型与单位、不引 YAML 解析器、
  不覆盖 `application-test.yml`、不碰 `server.*`/`spring.*`/`management.*`。CI `docs` job 在 M93 那步之后
  加「校验配置项有代码读它」。反向验证六处：yml 把 `lock-timeout-ms` 写成 `lock-timeout` 红；yml 新增
  `yichen.refund.max-attempts` 红；**最有价值的一条——Java 侧把 `@Value("${yichen.audit.retention.days:180}")`
  改成 `...day`（代码改名、yml 没跟）立刻报 `yichen.audit.retention.days` 没人读**；两条空集守卫分别报
  「没有解析到任何 yichen.* 叶子键」「Java 源码里没有解析到任何配置读取点」；正向一条：yml 写
  `maxRequestBodyBytes` 仍 OK。另如实记一条**无效验证**：在 `yichen.console` 下加 `username`（比真实键
  `yichen.console.admin.username` 少一层）仍 OK——`@ConfigurationProperties` 的字段集合是平铺的，
  层级错误查不出，要堵得做真正的字段树解析，成本与收益不成比例，列为已知限制。首轮还踩了自己的坑：
  `@ConditionalOnProperty` 的参数已先被 `(prefix|name|value)="([^"]+)"` 取走引号内的值，再用带引号的正则
  二次提取必然为空，4 个开关键（`dev-endpoints-enabled`/`audit.retention.enabled`/`rate-limit.enabled`/
  `reconciliation.scheduler-enabled`）被判孤儿，改成「直接按逗号拆 name 的值」后归零——与 ADR 0142 的
  `>>` 同型：解析器的第一版总是漏东西，而且漏得安静
- M94 控制台前端调用的接口路径必须命中契约（ADR 0142）：`OpenApiContractTest` 自 M5-1 起守「控制器
  映射 ↔ `docs/openapi.yaml`」双向相等，但这条链上**前端这一跳没人守**——`console.ts` 里 103 处
  `http.get/post/put/patch/delete(...)` 的路径是手写字面量，前端 270 例单测全部 mock 了 `http`，断言的是
  「拿到响应后页面怎么渲染」，路径对不对完全不在范围内；`lint` / `format:check` / `build` 更不可能知道
  后端有什么路径。所以「后端把 `/api/console/ledger/entries` 改名、前端忘了跟」可以一路通过 `test` /
  `docs` / `console` / `docker` 四个 job，上线后才在浏览器里 404——这是 M92/M93 那类「静默失效」在 HTTP
  接口侧的同一形态。新增 `scripts/check_console_api_paths.py`：前缀**从源码读**（正则取 `http.ts` 的
  `baseURL`，不写死），扫 `src/api/*.ts` 全部调用的首参，把 `${encodeURIComponent(id)}` 与契约的
  `{invoiceId}` 都归一化成 `{}` 再抹平斜杠，要求拼上前缀后命中 `openapi.yaml` 的 `paths`（路径键按缩进
  2 空格的 yaml 行级窄正则取，不引 YAML 解析器）。**第一版写 `(?:<[^>]*>)?\(` 是个坑**：`PageResult<T>`
  这种嵌套泛型是 `>>`，`[^>]*` 吃到第一个 `>` 后期望 `(` 撞上第二个 `>`，回溯失败，103 处只抓 91 处、
  12 个分页接口全部静默漏检且照样输出 `[OK]`——改成 `\b[^(]*?\(`（吃到第一个左括号）后全抓。据此给脚本
  加了 M92/M93 都没有的**空集守卫**：「一个都没扫到」「一个都没解析到」直接 FAIL，因为正则被写坏时最可能
  的结局是全过。只做「前端 → 契约」一个方向（契约里 92 条控制台路径不必都被前端用到，有些给运维脚本与
  开放 API），也不从控制器反推前端该调什么（「契约 ↔ 控制器」已被 `OpenApiContractTest` 保证）；不校验
  方法与路径的搭配、不校验查询参数与 body 字段、不做语义（改成另一个真实存在的路径仍 OK）。CI `console`
  job 在 `npm run build` 之后加一步（`working-directory: .`）。首跑 `[OK] 103 处控制台调用
  （DELETE/GET/POST/PUT）全部命中契约：91 个不同路径，前缀 /api/console`，零误报；反向验证五处，四处
  如期变红（前端拼错 `summery`、契约侧把 `/ledger/entries` 改成 `/ledger/entry`、改 `baseURL` 为
  `/api/console-v2` 后 103 处全红、两条空集守卫分别报「没有解析到任何 http 调用」「没有解析到任何路径」），
  一处**无效**如实记录（把调用改成契约里真实存在的 `/payments` 仍 OK，正是「只查存在性」的设计边界）；
  另单独验了归一化等价性（`${encodeURIComponent(id)}` → `${id}` 仍 OK）。顺带记一笔不修的事：`docs/adr/
  index.md` 的历史排序是乱的（0136/0135 在 0141 之后、0120 在 0127 之后），本轮只在 0141 后追加一行，
  不引无关大 diff
- M93 告警与面板引用的指标名可溯源到注册点（ADR 0141）：ADR 0139 记过「`A > B` 空集让告警永远不响」，
  指标名写错是同一类故障——PromQL 对不存在的指标不报错、只返回空集，指标在 Java 侧改名或删除后告警
  静默不再触发、面板画空线，而 `promtool check rules`（只校语法）、`promtool test rules`（用的是测试
  文件里**伪造的序列**，不知道生产代码注册了什么）、`mkdocs build`、任何 Java 测试都不会失败。
  M92 的自检只管「四处名字互相对齐」，仍假定这些名字本身是对的。代价最大的一次是 M88：`LockMetrics`
  注册 `Counter.builder("yichen.lock.timeouts")`、告警写 `increase(yichen_lock_timeouts_total[10m])`，
  Micrometer 点号名 → Prometheus 下划线名 + `_total` 这层映射全靠人脑。现在：
  ① 新增 `scripts/check_metric_names.py`：扫 `yichen-pay-app/src/main` 与 `yichen-pay-core/src/main`
  全部 `*.java` 的 `Counter|Gauge|Timer|DistributionSummary.builder("字面量")`（`re.DOTALL`，因为
  `BacklogMetrics` 有把指标名挪到下一行的写法）当指标字典，要求 `alerts.yml` 与面板 `expr` 里每个
  `yichen_*` 都能溯源到一个注册点；
  ② **归一化反着做——剥类型后缀而不是正向展开**：正向展开要先判断每个注册点是 Counter 还是 Gauge，
  而 PromQL 本来就允许裸名查 Counter（`yichen_payments` 会匹配 `yichen_payments_total` /
  `_created`），所以对引用名循环剥 `_total` `_created` `_sum` `_count` `_bucket` `_info` `_max` `_min`
  再与「注册名点转下划线」比对，脚本因此不需要理解类型；
  ③ 只扫 `expr`、只扫非注释行：面板标题/description 里的指标名是给人读的说明，改了不影响查询，
  扫进来只产生无意义约束；`alerts.yml` 跳过 `#` 行（`yichen_refunds_total` 就只在注释与面板里出现）；
  ④ **只查一个方向**：引用必须存在；注册了没人用不算问题——`alerts.yml` + 面板只用到 67 个里的
  17 + 9 个，其余留给排障手查，反向校验会逼着每个指标都上告警；
  ⑤ CI docs job 在 M92 的一致性检查之后再加一步；不并入 `check_alert_coverage.py`（一个查「名字是否
  对齐」、一个查「名字是否真实存在」，失败含义不同，合在一起会互相淹没）。
  反向验证五处：`alerts.yml` 指标名少个 `s` → 红、面板 `channel_errors_total`→`channel_error_total`
  → 红、**Java 侧 `yichen.lock.timeouts`→`yichen.locks.timeouts` → 红**（正是 M88 那种人工映射会写错
  的方向）、Java 侧 `yichen.webhook.enabled`→`enable` → 红；**另记为无效验证**：改 `alerts.yml` 的
  `yichen_refunds_total` 仍 OK，因为该名字只出现在注释与面板里、替换没落到被校验的位置。首跑
  `67 个注册指标 / 17 + 9 个引用全部可溯源`，零误报。
  已知限制：只认字面量（当前全部是字面量）、剥后缀是启发式（若注册名本身以 `_total` 结尾会混淆）、
  只覆盖 `yichen_` 前缀（第三方指标不查）、类型变了（Gauge↔Counter）看不出来、面板 description 里的
  指标名不校验；设计取舍见 `docs/adr/0141-metric-name-traceability.md`
- M92 告警规则、语义测试与运维文档的一致性自检（ADR 0140）：M91 把 14 条告警全部纳入测试后，
  「一条告警在仓库里有四处落点」这件事暴露出来——规则 `alerts.yml`、语义测试 `alerts_test*.yml`、
  `docs/operations.md` 的处置表、面板 JSON 的 `yichen:` 引用，全靠人工同步。而 `promtool check rules`
  只看语法、`promtool test rules` 只看**已经写了的**规则，两者都不会因为「新增告警没写测试」「删告警没改
  文档」「改名只改一半」失败；其中**文档表格与面板引用**此前完全无人守护。现在：
  ① 新增 `scripts/check_alert_coverage.py`（无第三方依赖），校验五类关系：每条 `alert` 在测试文件里有
  `alertname` 断言、在 `operations.md` 告警处置表里有一行；每条 `record` 在记录规则表里有一行；面板所有
  `expr` 里引用的 `yichen:` 序列都在 `record` 集合里；反向——测试 / 文档 / 面板里出现 `alerts.yml` 没有的
  名字同样报错；
  ② **只做名字级覆盖，不碰语义**：脚本回答「有没有被覆盖」，`promtool test rules` 回答「覆盖得对不对」，
  分工不能混；也不校验 `summary`/`description` 与本页「触发条件」的自然语言一致性——硬比会逼着文档写成
  规则表达式的复述，可读性反而下降（文案一致性仍由 ADR 0139 的 `exp_annotations` 守着）；
  ③ 不引 YAML 解析依赖，用锚定行首的窄正则：解析不到任何 `alert` 时脚本直接失败，比宽松解析更不容易静默通过；
  文档表格靠**两套命名约定**区分（告警行 `| \`Yichen...\` |`、记录规则行 `| \`yichen:...\` |`），不靠表格
  位置，所以 `yichen_rate_limit_rejected_total` 这类下划线指标名与 `journal_entry` 这类表名不会误认；
  ④ CI 的 docs job 在 promtool 两步之后、文档构建之前加一步 `python3 scripts/check_alert_coverage.py`
  （先保证规则能加载、语义成立，再保证四处名字对齐）；
  ⑤ 反向验证五处：新增 `YichenCanaryProbe` 不动测试文档 → 报缺测试+缺文档、测试里 `YichenRefundProcessingStuck`
  断言全改名 → 报缺测试+测试多余、文档表 `YichenChannelErrors` 少个 `s` → 报缺文档+文档多余、面板改引
  `yichen:lock_timeouts:limit` → 报面板引用不存在、还原后全绿。**首轮记下一个无效验证**：只改测试里某一个
  case 的 `alertname` 时脚本仍报 OK——同告警还有其他 case 断言、覆盖未真丢，这是脚本的正确行为，反过来约束了
  验证方式（要改名就全改）。
  已知限制：名字级校验不能替代语义校验；依赖 `Yichen` / `yichen:` 两套命名约定（破例会漏检，换名要先改正则）；
  同告警在文档表里写两行不报错（集合去重）；`alertname` 出现在注释里也会计入；脚本只读不写、不自动修复；
  设计取舍见 `docs/adr/0140-alert-coverage-self-check.md`
- M91 阈值也是记录规则、告警规则测试全覆盖（ADR 0139）：M90 把窗口与聚合收敛了，但阈值 20 仍是两处
  （告警判定 + 面板参考线），而规则测试只有锁超时一条样例，另外 13 条仍只过语法检查。现在：
  ① 新增 `yichen:lock_timeouts:threshold = vector(20)`，告警改判
  `yichen:lock_timeouts:10m > scalar(yichen:lock_timeouts:threshold)`、面板 B 读同一条序列——窗口、聚合、
  阈值都只剩一处；剩下的一处是面板 `fieldConfig.thresholds` 的 20（Grafana 阈值不能引用查询结果），
  它只决定曲线颜色、不决定是否告警；② **`scalar()` 是实测出来的，不是随手写的**：左边带 `zone`、右边无标签，
  `A > B` 按标签全等匹配得到空集——语法合法、`promtool check rules` 通过、**告警永远不响**（比误报更难发现）；
  `A > on() B` 能匹配但 Prometheus 把结果标签裁剪成 on 列表，**`zone` 消失**、描述里「先看 zone」变空话；
  `A > ignoring(zone) B` 匹配正确但多个 zone 撞同一条阈值 → `many-to-one matching must be explicit` 加载即报错；
  只有 `scalar()` 标签完整、无歧义。代价是阈值序列若多样本则变 NaN 静默失效，靠记录规则与测试双重兜底；
  ③ 测试从 1 条扩到 14 条全覆盖，每条至少「不满足为空 + 满足且过 `for` 后触发且标签齐」两个断言，按形态分四组：
  `for` 持续时间（AppDown / OutboxDeadBacklog / WebhookBacklogAlerting）、`enabled` 前置
  （OutboxPendingStuck / PaymentRecoverParked / ChargeUnknownParked / LedgerIntegrityFindings，
  **开关关掉时指标再难看也不许响**——这几条指标关任务后会停在旧值）、秒数阈值（RefundProcessingStuck /
  ReconciliationTicketsOpen）、`increase` 窗口与阈值（ChannelErrors / RateLimitRejected /
  MerchantQuotaRejected / LockTimeouts）；④ **第二个坑：test case 级 `interval` 不改采样间隔**（实测写
  `interval: 1h` 后序列仍按文件级 1m 采样，`eval_time: 2h` 时样本已过期、规则「看似永不触发」，会得出错误结论），
  所以 `for: 26h` 的 `YichenLedgerIntegrityBlind` 单独放 `alerts_test_long_for.yml`，靠文件级
  `evaluation_interval: 1h` 把 1560 轮降到 27 轮，CI 两个文件都跑。反向验证三处全被拦住：窗口 `[10m]`→`[1h]`
  让低速序列也越线、删掉 `enabled` 前置让关闭态断言红、阈值 `vector(20)`→`vector(30)` 让越线断言红。
  已知限制：面板上色的 20 仍是第二处（只影响颜色）、`scalar()` 在阈值缺失时静默失效、14 条文案钉进
  `exp_annotations` 改文案必须同步改测试（有意为之）、两个测试文件、`promtool test rules` 不检查覆盖率
  （新规则不写测试不报错）。`promtool check rules` 16 rules（14 告警 + 2 记录规则）；
  设计取舍见 `docs/adr/0139-threshold-recording-rule-and-full-rule-tests.md`
- M90 锁超时的口径收敛到记录规则、规则可被测试（ADR 0138）：M89 自己留下一条限制——阈值 20 与窗口 10m
  在 `alerts.yml` 与面板 JSON 各写一遍。其中**窗口**才是最容易被写错的那个：`[5m]` 与 `[10m]` 在告警里差
  一倍，在面板上只是曲线矮一半，看图的人看不出来。现在：
  ① 新增记录规则 `yichen:lock_timeouts:10m = sum by (zone) (increase(yichen_lock_timeouts_total[10m]))`，
  放在 `alerts.yml` 新增的 group `yichen-pay-recording`（`prometheus.yml` 的 `rule_files` 只挂一个路径，
  少一个挂载点少一处漂移；代价是文件名比内容窄，改名要牵动 compose/文档/CI，不值得）；
  ② `YichenLockTimeouts` 改判 `yichen:lock_timeouts:10m > 20`、面板 A 查询改画同一条序列——**窗口与聚合
  只剩一处**；③ **阈值仍是两处**（告警判定 20、面板 `vector(20)` 虚线），但面板那条已降级为纯视觉参考，
  面板 `description` 与 `docs/operations.md` 都写明「判定唯一来源是 `alerts.yml`」；把阈值也编码成 0/1 越线
  记录规则能让数值只剩一处，代价是表达式从 `> 20` 变成 `== 1`，读规则的人再也看不出「超过多少」，不划算；
  ④ 更根本的一半：规则文件从 M29 起从未被测试过，`promtool check rules` 只校语法——窗口写错、阈值少个 0、
  `for: 5m` 变 `0m` 全都能过。新增 `deploy/observability/alerts_test.yml`，用 `promtool test rules` 喂合成
  序列断言：每分钟 +1 → 记录规则给 10 且告警不触发；每分钟 +3 且三个 `target` 同 `zone` → 按 zone 求和
  （console 60 / recovery 30）、告警在 `for: 5m` 满足后 firing 并带 `zone` 标签；**不测 20/21 边界**
  （`increase()` 对窗口首尾外推，边界结果取决于样本相位，测出来的是相位不是逻辑），边界由人读规则确认。
  注意 `alert_rule_test` 要求 `exp_annotations` 与文案**逐字相等**，以后改 summary/description 必须同步改
  测试（有意为之：告警文案是给人看的最后一道，让它也受约束比让它悄悄漂移好）；
  ⑤ CI 的 `docs` 任务加「校验告警规则语法」「校验告警规则语义」两步，镜像固定 `prom/prometheus:v3.17.0`
  （与本地、compose 同版本，配置校验上本地绿 CI 红最难查）。反向验证：记录规则窗口改 `5m` → 期望值从 10
  变 5、用例红；阈值改 `30` → 告警不再触发、用例红；两处都被拦住。已知限制：阈值仍两处、`alerts.yml` 名字
  比内容窄、规则测试测不到真实抓取（`/actuator/prometheus` 是否真暴露该指标由集成测试保证）、重启后新序列
  要等一个窗口才有值（面板初期空白不是故障）。`promtool check rules` 从 14 → 15 rules；
  设计取舍见 `docs/adr/0138-lock-timeout-recording-rule.md`
- M89 锁超时的面板收口与测试容器归属（ADR 0137）：M88 有了计数器与告警，但告警只回答「总量过线了」，
  接着要人自己回答「现在多少、哪个 zone、是不是在恶化」——在 Prometheus 里手敲。比多敲几次更麻烦的是
  **口径会不一致**：人凭印象敲成 `[5m]`、阈值凭印象写成 10，就会得出「面板没超、告警却在响」，然后去
  怀疑规则。面板与告警必须读同一句话。现在：
  ① 第 9 个面板加在既有 `yichen-pay-overview.json` 最后一行（锁超时与退款卡单、对账工单同属运行态健康，
  另开一张表意味着出事时多点一次，ADR 0029 决策 4「只做一张总览」仍成立）；② A 查询
  `sum by (zone) (increase(yichen_lock_timeouts_total[10m]))` 与 `YichenLockTimeouts` **同指标同窗口同阈值**，
  另加 `vector(20)` 虚线阈值（`fieldConfig.defaults.thresholds` + `custom.thresholdsStyle=dashed`），
  面板自己就能回答「过线了没有」；③ **用 `increase` 不用原始计数器**：计数器进程内累计、重启归零
  （ADR 0136 限制 1），画原值每次发布后曲线掉 0，看起来像「问题自己好了」；④ **只按 zone 拆不按 target 拆**：
  三条线一屏扫完，`recovery` 长期非零就是「有事务长期持着那一行、卡单永不收敛」；`target` 是点进去看的
  事，五条线画一起会让人先数颜色再想问题。已知限制 4 条：多实例按 zone 求和看不到单实例、面板不区分
  target（定位要回 `/actuator/prometheus`）、**阈值 20 在 `alerts.yml` 与面板 JSON 各写一遍**（改一个忘
  另一个就会重现本 ADR 想避免的不一致；收敛到 recording rule 是正解但要新增规则并被监控，暂不做）、
  面板只在 `--profile observability` 下可见。验收：`python3 -m json.tool` 合法 + **起一次性 Grafana
  `yichen-pay-grafana-check` 真加载**（`/api/health` ok、日志无 dashboard 解析错误、
  `GET /api/dashboards/uid/yichen-pay-overview` 返回 9 个面板且 expr 与 alerts.yml 逐字一致）后删除。
  **附带工程债**：`AbstractPostgresIntegrationTest` 的容器加 `.withLabel("io.yichen.project","yichen-pay")`，
  `CONTRIBUTING.md` 写明清理只按该标签（`docker rm -f $(docker ps -aq --filter "label=io.yichen.project=yichen-pay")`）
  ——本机多仓并行时全机级 `label=org.testcontainers=true` 会连带删掉别的仓正在跑的容器；本仓临时库统一
  `yichen-pay-` 名字前缀。`docs/operations.md` 补指标字典「等锁超时」一节与 `YichenLockTimeouts` 处置行；
  设计取舍见 `docs/adr/0137-lock-timeout-panel.md`
- M88 锁等待超时的计数与告警（ADR 0136）：ADR 0134 / 0135 加了三处上限却没有任何计数——补偿任务的 WARN
  混在几千行日志里，「这一轮跳过两张」和「跳过五十张」长得一样；控制台的 409 被前端消化成一句 toast，
  服务端除了那行 `log.warn` 什么也没留下。而锁超时的价值恰恰在**频率**：偶发是正好撞上，持续是**有事务
  长期持锁**（忘了提交，或把渠道 HTTP 调用包进了事务——M4-0 明确禁止的形态又回来了），`recovery` 侧每轮
  都超时意味着卡单永不收敛。现在：
  ① 新 `app.metrics.LockMetrics`，计数器 `yichen.lock.timeouts` 带两个标签——`zone`（`api` / `console` /
  `recovery`，**按驱动方分不按项目分**：三者处置完全不同）与 `target`（`payment` / `refund` / `unknown`），
  基数固定 5 种组合；② 新 `app.lock.LockScope` 枚举把这 5 组固定下来（`API_REFUND` / `CONSOLE_PAYMENT` /
  `CONSOLE_REFUND` / `CONSOLE_UNKNOWN` / `RECOVERY_REFUND`），红冲只知道单号、按「支付单 → 退款单」试时
  类型未知**不猜**，记 `CONSOLE_UNKNOWN`；③ 计数点放在 `StatementLockTimeout.translate` 而不放各调用点——
  所有上限都从这一个方法过，将来加第四处自动带上计数（M87 抽这个组件时没想过指标，正好是它该发挥作用
  的地方），且只在命中 SQLState `55P03` / `40P01` 时才计数，否则「连接断了」也会被算成一次锁等待；
  ④ `LedgerTargetLock` 去掉了对 `JdbcClient` / `@Value` 的直接依赖，改注入 `StatementLockTimeout`（上限值仍由
  它自己从 `yichen.console.ledger.lock-timeout-ms` 读），`lock` 先判 scope 再 apply；⑤ `completeRefund` /
  `doCompleteRefund` 加 `LockScope` 参数，同一段回写靠调用点区分 `API_REFUND` / `RECOVERY_REFUND` /
  `CONSOLE_REFUND`——这正是「按驱动方分」的落地：同一条代码路径，补偿在等和人在等要分开看；
  ⑥ `alerts.yml` 加 `YichenLockTimeouts`：`increase(yichen_lock_timeouts_total[10m]) > 20`、`for: 5m`、
  warning（20 次的依据：一次人工点击最多产生 1 次，10 分钟 20 次就是「二十次点不进去」或「二十张单被跳过」；
  再加 5 分钟确认避开一次批量点击）；⑦ **不记录「谁在占着」**：要 `pg_locks` 联查 `pg_stat_activity`，
  属运维视角，DB 账号也未必有权限（ADR 0134 限制 3 已划的边界，这里只补频率不补根因）。
  已知限制 4 条：进程内累计重启归零（所以用 `increase` 不比绝对值）、只统计「等到上限放弃」不统计「等到了
  但很慢」、多实例各自计数求和（判断趋势而非数单据）、告警阈值不区分 zone（要看细分去面板按 zone 拆曲线）。
  测试：`LedgerLockTimeoutIntegrationTest` 三例各加计数断言（红冲 → `console/unknown`、补账 →
  `console/payment`、不占锁的正常路径断言**不变**），`RefundReplayLockTimeoutIntegrationTest` 三例（补偿 →
  `recovery/refund`、同批只记一次、手动重放 → `console/refund` 而不是 recovery）；都取「用例开始时的基线
  （同一 Spring 上下文共享 registry）再比增量」。**反向验证**：把 `metrics.timeout(scope)` 注释掉 →
  四个带计数的用例全红（`expected: <1.0> but was: <0.0>`），标签也都对。契约与前端零改动；`promtool`
  规则数 13 → 14；设计取舍见 `docs/adr/0136-lock-timeout-metrics.md`
- M87 退款卡单重放的等锁上限（ADR 0135）：ADR 0134 把回调排除在等锁上限之外，理由写的是「渠道驱动、
  渠道自己有超时与重试」；漏了一类驱动方——**本地定时器**。`RefundRecoverScheduler` 每 60s 跑
  `recoverStaleRefunds()`，回写时要锁退款单行（与退款补账争同一行，ADR 0127），在此之前它是无限等的：
  一张被占住的退款单不是「这一张慢一点」，而是整轮挂在 `SELECT … FOR UPDATE` 上、下一轮压根不开始、
  还握着一个连接——比控制台那次更隐蔽，没人看着页面转圈，只有调度日志少了几轮。现在：
  ① 把 M86 的 `SET LOCAL` 与 SQLState 判断抽到 `app.lock.StatementLockTimeout` + `app.lock.LockTimeoutException`
  （包不能放 `infrastructure.persistence`，`app.console` 被架构测试禁止直接依赖持久化层），
  `LedgerTargetLock` 改为委托——那段判断踩过坑（Spring 按 JDBC `errorCode` 匹配，PG 行锁超时的
  `errorCode` 是 0，实际抛 `UncategorizedSQLException`），两处各写一遍必然再错一次；
  ② `doCompleteRefund` 加锁前 apply `yichen.refund.lock-timeout-ms`（默认 3000，`<=0` 关闭）；
  ③ `recoverStaleRefunds` 单列一支 `catch (LockTimeoutException)`：跳过这张、继续下一张、WARN
  「退款单被占用，本轮跳过」（原来的 `catch (RuntimeException)` 已经不会中断整批，单列只是为了日志
  能把「排不上队」和「真出错」分开）；④ 手动重放 `replayRefund` 不吞，交给 `ApiExceptionHandler` → 409。
  **立了一条判据替代特例清单**：等待上限加在「谁在等」这一侧，看这次等待有没有上游超时兜底——
  人点的、本地定时器的都要加，外部渠道驱动的（回调）不加。**同时撤回上一轮「结算出账也在锁批次行」
  的猜测**：全仓 `FOR UPDATE` 只有凭证行、业务单行、退款单行、支付单行四处，结算走乐观锁 `version`，
  不存在无限等的面。测试 `RefundReplayLockTimeoutIntegrationTest` 3 例（占锁时补偿放弃且状态不变、
  同批一张被占另一张照常收敛、手动重放抛冲突）；反向验证：上限设 0 → 三例全红。契约与前端零改动；
  设计取舍见 `docs/adr/0135-refund-replay-lock-timeout.md`
- M86 人工入口的等锁上限（ADR 0134）：ADR 0127 / 0133 的已知限制都写着「不做锁等待超时」，理由是自己
  的事务毫秒级。漏掉的是对手方——PostgreSQL 的 `lock_timeout` 默认 0（无限等），占着这一行的可能是
  另一个管理员、一个慢的结算事务，或同一个管理员重复点击，每一个都占着一个 HTTP 线程 + 一个数据库
  连接，攒起来能把 Hikari（默认 10）吃光：一张单的行锁升级成整个控制台连不上。现在
  `LedgerTargetLock` 在**任何加锁语句之前**执行 `SET LOCAL lock_timeout = <ms>`
  （`yichen.console.ledger.lock-timeout-ms`，默认 3000，`<=0` 关闭并退回 ADR 0127 行为），
  只覆盖控制台两个人工入口（补账 `post`、红冲 `reverse`）——**回调路径不加**：回调由渠道驱动、
  渠道自己有超时与重试，在本地提前放弃只会让渠道重试更多次，而「等多久算合理」该由渠道超时决定。
  用 `SET LOCAL` 不用 `SET`：连接池复用连接，会话级参数会泄漏到后面毫不相干的查询上，变成一个
  看不见的全局上限。**只捕获 `DataAccessException` 里 SQLState 为 `55P03`（lock_not_available）/ `40P01`
  （deadlock_detected）的**，翻译成新增的 `LedgerLockTimeoutException` → `ApiExceptionHandler` 映射 409；
  不能用 `CannotAcquireLockException` 判断——Spring 的错误码表按 JDBC `errorCode` 匹配，而 PG 行锁超时
  的 `errorCode` 是 0，实际抛的是 `UncategorizedSQLException`（这条是实测踩出来的，别改回去）。
  409 而不是 503：只有这一张单被占着，控制台其余功能正常，「与另一个操作冲突」才是事实；
  不自动重试：这是人在点，静默重试会把「点了一次」变成人看不见的补偿动作。测试
  `LedgerLockTimeoutIntegrationTest` 3 例（占锁时红冲/补账在预算内放弃且不留凭证、不占锁时红冲照常落），
  上限压到 400ms；反向验证：把上限设 0 → 前两例红、第三例仍绿。契约与前端零改动（前端已有 409 提示）；
  设计取舍见 `docs/adr/0134-manual-entry-lock-timeout.md`
- M85 红冲参与业务单行锁（ADR 0133）：补上 ADR 0127 已知限制 4。漏记窗口是「人工凭证已提交 → 管理员红冲
  （未提交）→ 回调在锁内读到人工凭证仍生效 → 跳过 `JE-PAY-` → 红冲提交」，账上归零而钱已到，回调不会再来。
  抽出 `app.console.LedgerTargetLock`（`lock(targetType,targetId)` 与 `lockByOrderNo(orderNo)`，
  后者按「支付单 → 退款单」尝试、都找不到返回 `false`——凭证是孤儿，没有并发对手，不该卡住冲账），
  `ManualLedgerEntryService.lockTarget` 改为委托它，两个入口共用一把锁，免得一边改成锁退款单另一边还在锁支付单。
  `LedgerReversalService.reverse` 加 `@Transactional`，顺序固定为「读凭证拿 `subject_no`（无锁）→
  锁业务单行 → 锁凭证行（`LedgerEntryRepository.lockEntry`，`SELECT … FOR UPDATE`）→ 判已冲 → 写红冲」，
  与补账、回调同向，不死锁。**凭证行锁的职责被实测收窄**：同单凭证两把锁互为冗余（分别去掉任一，
  同单并发用例仍绿），凭证行锁不可替代的只有孤儿凭证（锁不到业务单行，只剩主键 `ON CONFLICT DO NOTHING`
  静默吞掉、接口回 200 却没写）。已知限制：不改变「回调先、红冲后」的结果（账上归零、缺口台账重新暴露、
  人工再补，ADR 0128 允许；红冲是人的判断，程序不能替人决定顺手补自动凭证）；不锁 `manual_review` 行；
  不做锁等待超时（同 ADR 0127）。测试 `LedgerReversalLockIntegrationTest` 4 例（回调持锁→红冲阻塞、
  红冲持锁→回调阻塞且提交后补写 `JE-PAY-`、同单并发红冲一成功一 409、孤儿凭证并发红冲一成功一 409），
  每例都断言「确实阻塞过」；两次反向验证：去掉业务单锁 → 用例 1/2 红，去掉凭证行锁 → 孤儿用例红。
  契约与前端零改动；设计取舍见 `docs/adr/0133-reversal-participates-target-lock.md`
- M84-3 结算凭证纳入 `subject_no`（ADR 0132）：ADR 0128 让凭证身份落在 `subject_no` 上，结算出账
  （`JE-SETTLE-`）与冲红（`JE-UNSETTLE-`）留空，理由是「批次号与业务单号不是一个体系」。留空的代价是
  三处不一致：按单取家族对结算批次要另走 `settlement_batch.journal_entry_no` 反查；孤儿扫描只剩结算两支
  还在 `substring` 剥号；读表的人看到空列会以为结算凭证没有归属。`SettlementPosting.settled/reversed`
  改用带 `subjectNo` 的构造，值是批次号（凭证号不变，唯一索引与幂等不动），**这一列的语义放宽为
  「凭证归属的单据号」**——单据类型由凭证号前缀与单据表判断，**不加 `subject_type`**：前缀有六种组合，
  类型列就是一份必须与它保持同步的冗余枚举，漂移后果是「按错了表去 join」这类静默错误。
  `LedgerPort.JournalEntry` 的 3 参构造保留但注释收紧（现在六类生产凭证都有归属）。
  V37 `V37__backfill_settlement_subject.sql` 只回填 `subject_no IS NULL` 的行（`JE-SETTLE-` 10 字符
  → `substring FROM 11`、`JE-UNSETTLE-` 12 字符 → `FROM 13`，与 V36 的 `length + 1` 写法一致），
  可重复执行；回填**不校验**剥出的批次号是否还在——批次被删正是孤儿扫描要报的账。
  孤儿扫描的结算两支（结算出账、结算冲红）改成与人工补账支同构的
  `COALESCE(je.subject_no, substring(je.entry_no FROM %3$d/%4$d))`，`order_id` 与 `LEFT JOIN
  settlement_batch sb ON sb.id = …` 同步改；**不动 join 的其余条件**（冲红支仍要求
  `sb.reversal_entry_no = je.entry_no`，`settlement_batch.journal_entry_no` 仍是出账事实来源，两套口径并存）。
  `findEntryNosBySubject(批次号)` 现在能取回一正一反两张，`manualEntrySequence` 对非 MANUAL 前缀返回 0
  所以结算凭证混进家族列表不影响补账序号。测试：`SettlementPostingTest` +2 断言、`SettlementPayoutIntegrationTest`
  与 `SettlementReversalIntegrationTest` 各 +1 断言落库、`SettlementEntrySubjectIntegrationTest` 5 例
  （家族两张、出账孤儿列优先、冲红孤儿列优先、列空回退、批次在则不报）、
  `JournalSubjectBackfillIntegrationTest` 2 例（直接执行迁移文件验回填与幂等，不抄 UPDATE）。
  设计取舍见 `docs/adr/0132-settlement-entry-subject-no.md`
- M84-2 巡检行的凭证下钻（ADR 0131）：动机是 ADR 0129 的已知限制写着「需要下钻时走
  `/api/console/ledger/entries/{entryNo}`」，而**该端点从未存在**（`/api/console/ledger/entries/*` 只有
  `POST .../reverse`），等于把限制记在一张不存在的门牌上。`LedgerIntegrityFinding` 加 `entryNos`，
  六支巡检 SQL 各自 `STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no)`、Java 侧 `splitEntryNos`
  拆（不在前端按单号反推：那要把六种前缀规则抄一遍）；新增**批量**端点
  `GET /api/console/ledger/entries?entryNos=A,B`（不做单张：一行通常 2–3 张凭证，单张会打成一串串行往返），
  返回 `LedgerEntryDetail`（借贷合计、`reversed`、`reversible`、`lines` 分录），`reversible` 由服务端算
  （`JE-MANUAL-` 前缀且未红冲），与 `LedgerReversalService` 的准入同一条规则；前端 `el-table`
  `type="expand"` 行展开（下钻是「看这一行的细节」，抽屉是「离开列表」），展开才请求并按凭证号串缓存，
  人工凭证可就地红冲（`ElMessageBox.prompt` 收原因，成功后清缓存 + `load()`）。
  **参数必须整体 URL 编码**：补账重补的凭证号形如 `JE-MANUAL-PO-1#2`，`#` 未编码会被当 fragment 分隔符，
  后面的号连同后续逗号项一起丢、接口安静地少返回——写测试时先用 `URLEncoder` 再交给 `RestTemplate`
  的字符串重载会被二次编码，要用 `UriComponentsBuilder` 生成 `URI` 提交。归集粒度各支不同（本 ADR 不改）：
  支付、退款、结算出账、结算冲红、无源红冲五支仍是 `GROUP BY je.entry_no`（一张凭证一行、`entryNos` 恒单张），
  只有人工补账支按单归集、是唯一可能多张的一支。测试 `LedgerEntryLookupIntegrationTest` 6 例 +
  `LedgerIntegrityRowEntriesIntegrationTest` 5 例 + 前端 4 例；设计取舍见
  `docs/adr/0131-ledger-integrity-entry-drilldown.md`
- M83-5 孤儿扫描覆盖人工补账与业务红冲（ADR 0129）：`ORPHAN_ENTRY` 六支——支付、退款、结算出账、
  结算冲红、人工补账、业务红冲。人工补账支的单号取 `je.subject_no`（`COALESCE(subject_no, split_part(substring(entry_no FROM manualOffset), '#', 1))`
  兜住迁移期空值），**不能**用 `substring` 剥凭证号：ADR 0128 的 `#n` 会让剥出单号变成 `PO-1#2`、join 必然落空；
  同时 `LEFT JOIN payment_order` 与 `LEFT JOIN refund_order` 两边都连（单号格式不是类型来源），
  `GROUP BY subject_no` 让一单多凭证只报一行、借方合计求和、时间取 `MAX(created_at)`；红冲支
  `LEFT JOIN journal_entry orig ON orig.entry_no = substring(entry_no FROM reversalOffset)`，只判原凭证在不在，
  `order_id` 给被冲的凭证号，不继承原凭证的孤儿判定（否则同一件事两行）。`orderType` 加 `MANUAL` / `REVERSAL`
  （前端 `orderTypeLabel` 加「补账」「红冲」），**不新增 `LedgerIntegrityIssue` 枚举**——处置动作一样，加值只让
  `byIssue` 与指标 tag 翻倍；`checkedPayments/Refunds/Settlements` 不动，但孤儿扫描自己的 `checkedEntries`
  必须把两支计入（`EntryCount` 加 `extra` 字段并入同一个 `COUNT(*) FILTER`），否则页面少报覆盖面。
  `${...}` SQL 占位用 `%5$d`（manualOffset）/ `%6$d`（reversalOffset），偏移量仍从 `PaymentPosting` 常量算。
  测试 `LedgerOrphanManualEntryIntegrationTest` 4 例（直接写 `journal_entry`/`journal_line` 造孤儿；
  既有巡检三类 27 例全绿），前端 `LedgerIntegrityView.spec.ts` 加 1 例标签断言
- M83-4 凭证按业务单号归集与补账重新入账（ADR 0128）：M81 的补账凭证号固定 `JE-MANUAL-<单号>`，
  红冲不改「账上有没有凭证」，红冲后想重补一律 409（只能改库）。根因不是那一个判断，是**凭证身份靠
  凭证号字符串推导**：`hasAnyEntry` 三个精确值、台账 `jm.entry_no = 前缀 || 单号`、巡检四条精确值、
  商户净额 `substring` 反解单号再 join 业务表——一旦同一单能有第二张人工凭证四处全失效，
  `substring` 还会得到 `PO-X#2` 这种假单号让净额静默少算。改法：① `journal_entry` 加
  `subject_no VARCHAR(64)`（V36 回填支付/退款/人工及其红冲 + 部分索引），凭证号只做人读前缀；
  ② `LedgerPort.JournalEntry` 加 `subjectNo`（3 参紧凑构造保留给结算凭证，`subjectNo=null`），
  新增 `findEntryNosBySubject(subjectNo)`；③ 人工凭证序号化 `JE-MANUAL-<单号>[#2…]`——`#` 作分隔符，
  业务单号含 `-` 用 `-` 会与单号边界歧义，第一张不带序号；序号在**业务单行锁内**推 max+1
  （`PaymentPosting.manualEntrySequence` 按数字解析，不能字符串排序，`#10` 会排在 `#9` 前），
  `post` 后必须回查 `ledger.exists`（`ON CONFLICT DO NOTHING` 撞号会静默成功）；④ 补账前置拆两问：
  `hasAutoEntry`（`JE-PAY-`/`JE-REFUND-` 精确）与 `hasLiveManualEntry`（`subject_no` + `JE-MANUAL-` 前缀
  + 未被红冲），后者为 false 才放行；⑤ 台账 `jm` 改 `LEFT JOIN LATERAL` 取最新一张（长度倒序防 `#10`），
  `HAS_LEDGER_ENTRY` 改成「最新一张未被红冲」——红冲后缺口**重新出现**，与「账上没钱了」一致；
  ⑥ 巡检两支 join 与商户净额 `ref_id` 改按家族，人工链用 `#` 作边界（`PO-1` 不误命中 `PO-10`），
  `ref_id` 保留 `COALESCE(subject_no, split_part(regexp_replace(...)))` 兜底。
  **ADR 0124 第 3 条被显式推翻**：当时拒绝改口径的致命理由是「重补撞主键被静默吞掉」，
  序号化 + 回查之后不成立。约束：`LedgerEntryRepository.find` 必须把 `subject_no` 读回来，
  否则红冲凭证继承不到单号、家族查询漏掉红冲。测试 `ManualEntryReentryIntegrationTest` 4 例 +
  `LedgerReversalIntegrationTest` 缺口断言改新口径。app 548 → **552**

- M83-3 补账与回调按业务单行串行化（ADR 0127）：M83-2 的避让是「先查再写」，两侧都没对业务单行加锁，
  补账与回调同时命中同一单时双方都可能读到「对方还没写」，双记窗口仍在。已有设施都挡不住——乐观锁只
  保护状态推进，凭证表不能加「同单最多一张」唯一约束（红冲与重新补账都要再写一张），幂等键只作用在
  创建扣款层。改法：`PaymentOrderRepository` / `RefundOrderRepository` 各加 `findByIdForUpdate`
  （`SELECT * FROM xxx WHERE id = :id FOR UPDATE`，只读方法原样保留，不替换），回调侧
  `applyNotification`（`requirePaymentOrderForUpdate`）与 `doCompleteRefund` 改加锁读——两处本就在
  `TransactionTemplate` 内，加锁不引入新事务；补账侧 `ManualLedgerEntryService.post` 加 `@Transactional`，
  **先 `lockTarget` 锁业务单行再判 `hasAnyEntry`**，顺序绝不能反（反了等于先查一张可能被别人抢先写进来的
  表，再锁单行，等于没锁）。锁顺序固定「业务单行 → 凭证表」，四条路径（补账、支付回调、退款完成、
  回调里的账单回写）无环。结果由锁决定而非时序：后到一方读到的一定是已提交凭证，于是要么 409 不补账、
  要么跳过自动记账。回调事务内无外部 HTTP，等锁毫秒级，不做锁等待超时。已知限制：红冲与回调的并发
  未覆盖（红冲锁的是凭证行）。测试 `ManualEntryLockIntegrationTest` 2 例：两线程 + 两 `CountDownLatch`
  造真实阻塞，先 `get(350ms)` 断言超时（不阻塞就是锁没生效，后置断言会变成幸运时序下的假绿），
  release 后再断「只有一张凭证」——补账先持锁则回调跳过 `JE-PAY-` 且状态仍推进到 `SUCCEEDED`，
  回调先持锁则补账 409 且不留半张凭证。app 546 → **548**

- M83-2 自动记账避让已生效的补账凭证（ADR 0126）：M81 只拦「先回调、后补账」（`hasAnyEntry` → 409），
  反方向「先补账、渠道后回调成功」在 `applyNotification` / `doCompleteRefund` 的成功分支没有守卫，
  两条分支都无条件 `ledger.post(...)`，同一笔钱变成 `JE-MANUAL-` + `JE-PAY-` 双记，`1101` / `2201`
  翻倍、商户待结算净额一起抬高，会真的多付钱。改法：`LedgerPort` 增加只读 `exists(entryNo)`
  （`JdbcLedgerRepository` 主键点查，端口的语义只是「凭证在不在」，前缀规则留在 `PaymentPosting`），
  两条成功分支记账前调 `manualEntryEffective(targetType, targetId)` = `exists(JE-MANUAL-<单号>)` 且
  `!exists(JE-REVERSAL-JE-MANUAL-<单号>)`，成立则跳过记账并计
  `yichen.ledger.posting_skipped{reason=manual_entry}`（`PayMetrics.ledgerPostingSkipped`）+ WARN。
  **只跳过记账一行**：`markSucceeded` / `applyRefund`、Outbox、`markInvoicePaid`、订阅恢复、
  `yichen.payments{result=succeeded}` 照常——回调送达的是资金事实，因为账记过就让单卡在 `PAYING`
  比原问题更难收拾。**已红冲不避让**：人工那张净额已被冲成 0，自动凭证正好把账补回来，判的是净额
  而不是凭证存在，与 M83-1 巡检同一口径（否则把双记修成漏记）。退款侧一处改动覆盖三条入口
  （自动补偿、控制台重放、扣款回查都走 `doCompleteRefund`）。M81 的 `hasAnyEntry` 反向拦截保持原样，
  两个方向合起来才闭环。已知限制：避让是「先查再写」，两侧都没对支付单行加锁，补账与回调同时命中
  同一单的极小窗口内仍会双记，靠巡检 `AMOUNT_MISMATCH` + 人工红冲兜底；红冲后重新补账（`JE-MANUAL-`
  号被占、`hasAnyEntry` 仍 true）与孤儿扫描覆盖人工/红冲凭证留作后续。测试
  `ManualEntryAutoPostingIntegrationTest` 4 例（补账后回调不写 `JE-PAY-` 且净额仍一笔、红冲后回调
  补回 `JE-PAY-`、无人工凭证照常记账、退款侧重放避让），断言口径用 `1101` / `2201` 净借方与
  `yichen.ledger.posting_skipped` 计数差值；契约与前端零改动
- M83-1 账本巡检承认人工凭证与红冲（ADR 0125）：M81 的 `JE-MANUAL-` 与 M82 的 `JE-REVERSAL-` 都不在逐笔链
  的三个前缀里，于是「台账说已入账、巡检说凭证缺失」「账本欠商户一笔、商户净额说没有」两处矛盾同时存在。
  改法是把「凭证是否存在」换成「借贷净额」：支付链候选 `JE-PAY-` / `JE-MANUAL-` / 各自 `JE-REVERSAL-`，
  退款链同理，净借方 = 本位凭证借方合计 − 红冲凭证借方合计；判定顺序变成缺失 → 不平 → **已红冲** → 金额不符，
  新增 `REVERSED_ENTRY`（有红冲且净额为 0），追加在枚举末尾以保住 `byIssue` 前五项位置（`types.ts` 与
  `LedgerIntegrityView.vue` 的 `ISSUES` 同步）。红冲后借贷仍相等、净额为 0，若不先判红冲会落成
  `AMOUNT_MISMATCH`，把人从「重新补账」误导成「改数」——这与 ADR 0124 的「红冲不改变缺口口径」不冲突：
  那说的是台账「有没有人处理过」，这里说的是「账上还有没有这笔钱」，两个口径各自都对。
  商户待结算净额同样改：`2201` 分录增加 `MANUAL` / `MANUAL_REVERSAL` 两类，归属靠 join `payment_order` /
  `refund_order` 命中判断（不看单号前缀），四类压成有符号金额求和，红冲靠借贷方向自然相抵。
  已知限制：孤儿扫描仍不看人工与红冲凭证；「先补账、后渠道回调」仍会写出一张 `JE-PAY-` 造成双记，
  回调避让（M83-2 已补）、红冲后重新补账留作后续。测试 `LedgerIntegrityManualEntryIntegrationTest` 5 例
  （补账后不再报缺失、红冲报 `REVERSED_ENTRY` 且金额给净额 0、人工凭证被改坏报不平、退款链同样认、
  六类分桶顺序），`LedgerIntegrityIntegrationTest` 的分桶断言 5 → 6
- M82 补账凭证的红冲（ADR 0124）：M81 的已知限制「补错了不能撤」，唯一办法是进库删凭证——绕过审计，
  余额还会凭空变化。会计标准做法是**追加反向凭证**：`JE-REVERSAL-<原凭证号>`，分录条数、科目、金额
  照抄后 `DEBIT ↔ CREDIT` 互换，原凭证不删不改。`PaymentPosting` 加 `REVERSAL_ENTRY_PREFIX` 与
  `reversal(JournalEntry, Instant)`（反转由原凭证决定，调用方不能传金额）。**只允许 `JE-MANUAL-`**：
  自动凭证记的是渠道事实，人冲它等于抹掉「钱到底动了没有」，自动凭证错了走业务路径。新增
  `LedgerEntryRepository`（读凭证 + `isReversed`，只读不进 `core.port`，`LedgerPort` 保持只能写）与
  `LedgerReversalService`（前缀 409 → 不存在 404 → 已冲 409 → 反转入账），端点
  `POST /api/console/ledger/entries/{entryNo}/reverse`（`ConsoleLedgerController`，独立前缀而不是塞进
  `/manual-reviews/**`——红冲对象是凭证不是结案），请求体只有原因（`trim` 后 1–200，超长 400 不截断），
  审计 `MANUAL_ENTRY_REVERSE`。**安全配置**：`POST /api/console/ledger/**` 必须 `hasRole("PLATFORM_ADMIN")`
  且排在 `/**` 之前。**最容易做错的一处**：红冲**不**改变缺口口径——`hasLedgerEntry` / `hasAnyEntry`
  保持原样，否则 `hasAnyEntry` 放行、`ledger.post` 撞 `ON CONFLICT (entry_no) DO NOTHING` 静默成功，
  出现「界面喊你补、点了说成功、账上什么都没写」的死路（ADR 0124 第 3 条）。台账 `LOG_FROM` 加三个
  红冲 join（`jrp/jrr/jrm = :reversalPrefix || jp/jr/jm`），`LEDGER_ENTRY_NO` 出参 + `ENTRY_REVERSED`
  用 `CASE WHEN` 逐候选判断（不能直接 `COALESCE` 布尔：`false AND …` 非 NULL 会让后面的候选永远轮不到）。
  Flyway `V35` 把 `journal_entry.entry_no` / `journal_line.entry_no` 放宽到 `VARCHAR(128)`——红冲多套
  一层前缀，`JE-REVERSAL-JE-MANUAL-PO-<uuid>` 会越过原来的 64。前端台账对
  `isAdmin && hasLedgerEntry && !entryReversed && ledgerEntryNo.startsWith('JE-MANUAL-')` 的行给「红冲」，
  `ElMessageBox.prompt` 必填原因，成功后刷新；结论列显示「已入账（已红冲）」灰标。测试
  `LedgerReversalIntegrationTest` 5 例（红冲结构与台账标记且缺口口径不变、重复冲 409、自动凭证 409、
  404 与原因 400、商户 403 + 未登录 401）；spec 12 例（+2：按钮可见性、确认框带原因提交）。

- M81 线下已结的补账凭证（ADR 0123）：M80 只让缺口**可见**，没有出口——撤销结案语义反了
  （运营明明处理过），补账原来只能直接写库、绕过校验与审计。约束刻意收紧到不能再紧：只接受
  `MANUAL_SETTLED`；**金额、科目、方向全部照抄单据、请求体无参数**，人能决定的只有「补不补」。
  `PaymentPosting` 加 `MANUAL_ENTRY_PREFIX = "JE-MANUAL-"` 与 `manualSettledPayment` /
  `manualSettledRefund` 两个工厂方法（方向分别同 `paymentSucceeded` / `refundSucceeded`，
  借贷平衡由 `LedgerPort.JournalEntry` 构造器兜底）。`ManualLedgerEntryService.post(reviewId)` 的
  前置条件逐条 409：已撤销 / 结论不是 `MANUAL_SETTLED` / `reviews.hasAnyEntry(targetId)` 为真
  （三前缀 `JE-PAY-` + `JE-REFUND-` + `JE-MANUAL-` 任一存在——渠道后来回调成功会写 `JE-PAY-`，
  那时补账就是重复记账）/ 金额为 0；金额与币种从 `query.findPayment` / `query.findRefundDetail`
  取，**不接受请求体**。`LedgerPort.post` 本身 `ON CONFLICT DO NOTHING`，前置检查给明确 409，
  唯一主键只做兜底。端点 `POST /api/console/manual-reviews/{id}/ledger-entry`（返回
  `ConsoleViews.ManualLedgerEntryView`），审计 `MANUAL_ENTRY_POST`（`target_type = MANUAL_LEDGER_ENTRY`、
  `target_id = 凭证号`）。**安全配置关键**：该 POST 必须排在 `manual-reviews/*/revoke` 所在的
  `authenticated()` 组**之前**声明 `hasRole("PLATFORM_ADMIN")`——Spring 按声明顺序匹配，晚一行商户
  就能给自己补账。M80 的 `LOG_FROM` 再加一个无条件 `LEFT JOIN journal_entry jm ON jm.entry_no =
  :manualPrefix || mr.target_id`，`HAS_LEDGER_ENTRY` 变三前缀 `COALESCE`，`list` / `overview` 的
  参数同步补 `manualPrefix`；补账后 `hasLedgerEntry` 转 true、`settledUnbooked` 减一，不需要任何
  状态列（凭证本身就是完成标记）。前端台账操作列对「已结 + 未撤销 + 无凭证」的行给「补账」按钮
  （`canPostEntry`，含 `isAdmin`），确认框写明凭证号与两个科目，成功后 `reload()`。测试
  `ManualLedgerEntryIntegrationTest` 5 例（支付补账两条分录借贷平衡且缺口消失并留审计、退款方向
  相反且重复补 409 仍只有一张凭证、`CHANNEL_ABSENT` 与撤销后均 409、已有 `JE-PAY-` 时 409、
  商户 403 且不动账本 + 未登录 401 需先取 CSRF）；`ManualReviewLogView.spec.ts` 10 例（+2：按钮
  只对管理员与符合条件行出现、确认框文案与提交后刷新）。**不做红冲**：补错不能撤销这张凭证。

- M80 线下已了结的账本留痕核对（ADR 0122）：M49 账本巡检只扫**成功**单据（支付 `SUCCEEDED` /
  `PARTIALLY_REFUNDED` / `REFUNDED`、退款 `SUCCEEDED`），而 M77 结案的单都停在 `PAYING` / `PROCESSING`——
  巡检天然看不见；M79 之后这批单又退出全部自动重放，于是「人说资金已在系统外处理完、账上一个分录都没有」
  可以完全静默。**只核 `MANUAL_SETTLED`**：四个结论里只有它声称资金动过，`CHANNEL_ABSENT` 天然无凭证
  （算进来就是天天报警），`CHANNEL_CONFIRMED` / `OTHER` 不是终局、收敛靠回写。实现全在既有台账上：
  `ManualReviewRepository.LOG_FROM` 补两个 `LEFT JOIN journal_entry jp/jr`（按 `mr.target_type` 分别挂
  `jp.entry_no = :payPrefix || mr.target_id` / `jr.entry_no = :refundPrefix || mr.target_id`，
  前缀取 `PaymentPosting.PAYMENT_ENTRY_PREFIX` / `REFUND_ENTRY_PREFIX`——与 M49 巡检同源，不写第二套规则），
  `HAS_LEDGER_ENTRY = COALESCE(jp.entry_no, jr.entry_no) IS NOT NULL` 同时供 `LOG_COLUMNS` 与 `logWhere` 用；
  count 语句改成 `"SELECT COUNT(*) " + LOG_FROM + where`（unbooked 过滤依赖 join），`list` / `overview` 都补
  `params.put("payPrefix"/"refundPrefix", ...)`。`LogQuery` 加 `unbooked`（保留 6 参便捷构造，老调用点不动），
  `unbooked=true` 时 where 追加 `mr.revoked_at IS NULL AND mr.conclusion = 'MANUAL_SETTLED' AND NOT
  HAS_LEDGER_ENTRY`；`ManualReviewLogRow` 加 `hasLedgerEntry`、`ManualReviewLogOverview` 加
  `settledUnbooked`（`COUNT(*) FILTER (... AND NOT HAS_LEDGER_ENTRY)`）。`ConsoleManualReviewController.list`
  加 `@RequestParam(required = false) Boolean unbooked` 透传（`Boolean.TRUE.equals`）。前端台账汇总从 4 格扩到
  5 格，第五格是 `<button>`（红色数字 + 「点击只看这批」），点击切 `filters.unbooked` 并回第一页；
  过滤栏加「只看未入账」`el-checkbox`；`MANUAL_SETTLED` 且 `!hasLedgerEntry` 的行在结论列加红色「未入账」
  徽标（`showUnbooked`）。**只回答「有没有」**：不生成调整凭证、不自动平账（同 ADR 0070 / M54 的取舍），
  缺口数不会自己降，只有补账或撤销结案能让它降。测试
  `ConsoleManualReviewUnbookedIntegrationTest` 4 例（`MANUAL_SETTLED` 无凭证命中且汇总计一、补
  `JE-PAY-<单号>` 后缺口闭合而结论不变、`CHANNEL_ABSENT` 无凭证不算缺口、退款走 `JE-REFUND-` 前缀且撤销后
  缺口消失）；`ManualReviewLogView.spec.ts` 8 例（+3：第五格数字、点格切换过滤并可再点退出、只有已结无凭证
  才标「未入账」）。表结构零改动，openapi `ManualReviewLogRow` 加 `hasLedgerEntry`、`ManualReviewLogOverview`
  加 `settledUnbooked`、list 加 `unbooked` 参数（`paths` 仍 116）

- M79 终局结案退出自动重放（ADR 0121）：M77/M78 把「人怎么想」记全了，但后台不知道人做过判断——
  四条自动重放/回查的候选 SQL 只认单据状态，于是人标完 `CHANNEL_ABSENT` / `MANUAL_SETTLED` 后 Job 仍会把
  同一张单拾起来：轻则白折腾渠道，重则 `MANUAL_SETTLED` 被用原单号再扣/再退一次（幂等键 24 小时窗口外
  就是一次真实资金动作）。**按结论分级，不落列**：`ManualReviewConclusions`（app 根包）承载四个字面量 +
  `TERMINAL = [CHANNEL_ABSENT, MANUAL_SETTLED]` + `isTerminal`；`CHANNEL_CONFIRMED` 与 `OTHER` 保留重放
  （幂等、能让本地收敛，收敛后 M78 台账的 `activeSettled` 才会计到）。四条候选各加
  `NOT EXISTS (SELECT 1 FROM manual_review mr WHERE mr.target_type = ... AND mr.target_id = <单表>.id
  AND mr.revoked_at IS NULL AND mr.conclusion IN (:terminal))`：`JdbcRefundOrderRepository.findStaleProcessing`、
  `JdbcPaymentOrderRepository.findUnknownCharges` / `findParkedUnknownCharges` / `findRecoverablePayments`；
  条件用参数传 `TERMINAL`，不在四处写字面量（漏改一个不会报错）。**撤销即恢复**：`revoked_at` 非空后条件
  不成立，单据自然回候选集，不需要补偿任务。`core.port` 接口签名不变（判定是仓储内部的事）。积压计数
  （`countUnknownChargesBefore` / `countByStatus`）刻意不加过滤——它们度量「还有多少单在等」，结案一变就掉
  会让看板误以为悬置真的少了；表达「人已处理」的数字是 M77 的 `unreviewed` 系列与 M78 台账两数，不造第三个口径。
  台账 `ManualReviewLogRow` 加 `stopsRetry`（`STOPS_RETRY = (mr.revoked_at IS NULL AND mr.conclusion IN
  (:terminal))`，`list()` 里 `params.put("terminal", TERMINAL)`，count 语句不带该参数），前端结论列显示
  「已停自动重放 / 参与自动重放」两个 `el-tag`，`ManualReviewAction.vue` 对话框按选中结论显示后果（终局红字）；
  成功提示按结论区分。测试 `ManualReviewStopsRetryIntegrationTest` 3 例（终局退款退出候选且撤销回归、
  观察性结论不阻断、支付悬置与扣款未知同退且积压计数不变）+ M78 台账 3 条 `stopsRetry` 断言 +
  `ManualReviewAction.spec.ts` 3 例 + `ManualReviewLogView.spec.ts` +1。表结构零改动，openapi 只在
  `ManualReviewLogRow` 加一个必填布尔（`paths` 仍 116）

- M78 人工结案台账（ADR 0120）：M77 把结案做成了「写得进去」的记号，但三处列表都按单据组织，
  只显示当前生效那条，于是三个问题无人能答——上周谁把哪些单结掉了（跨跑道跨时间检索）、结完之后单据
  到底收敛了没有、撤销过的还能不能看到。新增 `GET /api/console/manual-reviews` 按**结案记录**分页：
  `manual_review mr` 左连 `payment_order po`（PAYMENT）、`refund_order ro`（REFUND）、再左连
  `payment_order rp`（退款取商户），一行把结案本体 + 撤销三列 + 单据现状（`orderStatus` / `stillStuck` /
  `amountMinor` / `currency` / `merchantId`）并排给出。**必须 LEFT JOIN**：台账是历史视图，单据行缺失时
  后几列为空但行照常返回。`stillStuck` 服务端算（支付 `PAYING`、退款 `PROCESSING`），与三条跑道的
  计数 SQL 同源，不让前端各自解释状态。`GET .../summary` 一次 `COUNT(*) FILTER` 给四数：
  `active` / `revoked` / `activeStuck`（生效且单据仍悬置）/ `activeSettled`（生效且已收敛）——
  后两个数才是「结案有没有用」：`activeStuck` 高说明渠道确实没结果、该推对账平账；`activeSettled` 高
  说明结案按得太早。`activeStuck`/`activeSettled` 都要求单据行存在，缺失不算「已收敛」，否则清洗掉的
  历史会被记成兑现。过滤 `status` 只认 `ACTIVE` / `REVOKED`（专指结案有效性，不指单据状态），
  其他值 `normalizeReviewStatus` 归 null 当不筛，避免前端拼错整页 400；`from`/`to` 按 `created_at`
  闭开；`merchantId` 仅管理员可用，商户用户强制本商户。表结构零改动（V34 的
  `idx_manual_review_created` / `idx_manual_review_target` 够用），**不往 `manual_review` 冗余
  `merchant_id`**（同 ADR 0037 不冗余 `customer_id` 的取舍：宁可 join，也别让归属有两处口径）；只读不写
  审计（结案/撤销本身 M77 已记），不做导出与批量。前端新增 `/manual-reviews`（菜单「人工结案」）：
  汇总四格 + 台账表（结案时间带「已 N 天」、结论徽标、单据现状 `仍悬置`/`已收敛`、撤销列显示时间/人/原因）+
  行内「撤销」复用 M77 端点、单号跳支付详情或退款详情。测试 `ConsoleManualReviewLogIntegrationTest` 4 例
  （台账字段与倒序、过滤与非法状态词、汇总区分 stuck/settled、商户切片与未登录 401），
  前端 `ManualReviewLogView.spec.ts` 4 例；openapi paths 114 → 116
- M77 悬置单的人工结案标记（ADR 0119）：M71–M76 把三类悬置做到了「可见 → 可动 → 可回看」，但
  `stillStuck` 长期等于 `orders` 时运营**没有出口**——这类单往往核对清楚了也必须留在原地（钱在渠道、等对账）。
  补「可收口」记号：新表 `manual_review`（V34，`target_type` 只 `PAYMENT` / `REFUND`、`target_id` VARCHAR(64)
  对单据主键、`conclusion` 四值 CHECK、`note` 0–512、撤销三列 `revoked_at/revoked_by/revoke_reason`、
  部分唯一索引 `uk_manual_review_active` 保证同单最多一条生效标记）。**表只进 `app.console`，不进 `core.port`**
  ——它是运营记号不是领域状态。**结案不动单据状态**：支付单仍 `PAYING`、退款单仍 `PROCESSING`；直接改状态
  属于「解决」，会释放账单在途名额（ADR 0035 禁盲判失败）或支付单的退款额度（ADR 0117 同理），把账实差异藏起来。
  口径分两层：客观量 Gauge（`yichen.payments.recover.parked`、`yichen.billing.charge.unknown.parked`、
  `yichen.refund.processing[.oldest.seconds]`）**语义不变、结案后不降**；新增动作量
  `…recover.unreviewed`、`…charge.unknown.unreviewed`、`yichen.refund.processing.unreviewed[.oldest.seconds]`，
  **`alerts.yml` 三条告警切到 unreviewed**，客观量留给面板。前置条件：单据仍在对应跑道未完成状态否则 409，
  重复结案 409（服务层先查 + 唯一索引兜底）；撤销只写三列不物理删，撤销后单重回未结案计数与告警。
  `ManualReviewService` 的 `markPayment` 走 `findPayment`、`markRefund` 走 `findRefundDetail` 先做归属与取状态；
  `DataIntegrityViolationException` 转 409。`ConsoleQueryRepository` 抽 `REVIEW_COLUMNS` 与 `PAYMENT_REVIEW_JOIN` /
  `REFUND_REVIEW_JOIN`（**JOIN 常量必须以 `\n` 开头**：文本块末行不带换行，拼出 `r.payment_order_idLEFT JOIN`
  会直接 500，M77 踩过），`UNREVIEWED_*` / `REVIEWED_*` 用 `EXISTS` / `NOT EXISTS` 子句后置拼接，
  `countParked` 一次算六个计数、`countStalled` 多算 `unreviewed`、`countManualActions` 的 `still_stuck` 也排除已结案。
  `listPayments` / `findPayment` 改 `SELECT po.*` 并给 where/order by 全部加 `po.` 前缀（否则 `created_at`/`id`
  歧义），`appendStalled` 改成带前缀。端点三个：`POST /api/console/payments/{id}/manual-review`、
  `/refunds/{id}/manual-review`（body `MarkManualReviewRequest`）、`POST /api/console/manual-reviews/{id}/revoke`；
  商户自助（不动钱），越权与不存在统一 404，审计 `MANUAL_REVIEW_MARK` / `MANUAL_REVIEW_REVOKE`。
  前端抽 `ManualReviewAction.vue`（结论下拉 + 备注 textarea 的对话框、撤销用 prompt 收原因），三张列表
  （支付、退款、扣款尝试）各加「人工结案」列；总览 `parked` 每类给 `reviewed*`，界面做减法显示「还要人管几张」。
  测试：`ConsoleManualReviewIntegrationTest` 6 例（结案后状态不变且未结案数归零、悬置摘要 `parked` 不变而
  `unreviewed` 归零、非悬置 409 / 重复 409、撤销回到 1 且再撤销 409 + 两条审计 + `revoke_reason` 落库、
  结论与备注 400、越权 404 且不落标记 / 未登录 401）；前端 +6（三个列表各 1–2 例、总览 1 例），
  前端 **247** 例。openapi 加 3 个 path 与 3 个 schema、5 处属性，path 111 → **114**

- M76 人工介入的效果回看（ADR 0118）：M71–M75 让三类悬置「看得见、点得动」，但**动作之后的结果没人看**——
  运营点完只剩那一次 outcome 与刷新后的行，「昨天点了十几次有没有用」「这类单是不是点了也没救」只能翻审计页。
  总览加 `manualActions`：`ConsoleViews.ManualActionStat(attempts, orders, stillStuck)` +
  `OverviewManualActions(paymentRecover, chargeRecover, refundReplay)`，`ConsoleOverviewView` 追加一个字段。
  **数据取审计表**（三个 action 早已落 `audit_log`），不新建表也不加计数器——Prometheus 的计数器没有单号，
  回答不了「动了 5 次还剩 2 张」。三个数不能合并：`attempts` 是审计条数、`orders` 是按单号去重的张数、
  `stillStuck` 是其中当前仍在悬置的张数；次数涨而单据数不涨 = 在反复点同一张，`stillStuck` 长期等于
  `orders` = 按钮救不了。`stillStuck` **按当前状态判定**（支付/扣款 `PAYING`、退款 `PROCESSING`），
  **不叠** `recover.after-hours` / `processing-timeout` 那层阈值——那是「自动机制该不该接手」的界限，
  这里问的是「动过之后有没有走出去」；代价是掺入刚点完、渠道还没回话的单，刻意接受。
  商户切片**不取 `audit_log.merchant_id`**（管理员操作时它是空串），而是 join 目标单据取真实归属，
  平台代商户动过的手在商户视角里也可见。窗口 `yichen.console.overview.manual-action-window-hours`
  默认 24、`<= 0` 时三项全 0；起点在控制器算好（`ConsoleQueryRepository.overview` 多收 `manualSince`），
  SQL 里仍不出现 `now()`。前端并进「悬置未收口」卡片底部一行，不加第八个区块；全 0 时只说「近 24h 无人工介入」。
  测试：`ConsoleOverviewIntegrationTest` +2（8 例：同单点两次计 2 次 1 张仍 1 张未收敛、窗口外不计、
  单据转终态后 `stillStuck` 归零；管理员代操作沿单据归属切片、商户只看到自己那张），
  `OverviewView.spec.ts` +2。openapi 只加 `OverviewManualActions` / `ManualActionStat` 两个 schema
  与 `ConsoleOverview.manualActions` 属性，**path 数不变（111）**

- M70-2 多版本月度对账单的版本标识：补发一旦用起来，同商户同月同币种就会有两三份，而列表里它们长得
  一样，运营只能靠生成时间猜哪份是当前口径。版本是**派生**值、不落库：分组键 `(merchant_id, month, currency)`
  （`month` 由 `month_start`/`month_end_exclusive` 唯一决定，且被 `idx_settlement_month_statement_period`
  `(merchant_id, month, currency, generated_at DESC)` 覆盖），按 `(generated_at, id)` 升序编号从 1 起算，
  `versionNo == versionCount` 即最新。**不用窗口函数**：`ROW_NUMBER/COUNT OVER` 要先算整表窗口再过滤，
  列表带 `LIMIT 20` 也照样全表扫；改成两个相关子查询（`versionCount` 数同组行数、`versionNo` 数「不晚于自己的份数」，`<=` 里带 `id` 保证同毫秒稳定），每次只在组内数几行。`ConsoleQueryRepository` 加
  `monthStatementVersions(merchantId, month, currency, limit)`（列表批量，过滤/排序/limit 与
  `SettlementMonthStatementRepository.list` **逐项一致**，否则两批行对不上；对不上的行用 `(1,1)` 兜底
  而不是抛 500）与 `monthStatementVersion(statementId)`（详情单条），共享 `MONTH_STATEMENT_VERSION_COLUMNS`；
  `ConsoleViews.SettlementMonthStatementView` 尾部加 `versionNo` / `versionCount`，控制器 `list` 先查版本
  再 `toView(statement, version)`，`toView(statement)` 改为委托单条版本查询（详情也要说得出第几版——
  只标列表等于点进去就丢）。前端 `SettlementListView` 月报历史表在「对账单号」后加「版本」列：
  `versionCount > 1` 才显示、最新标 `vN 最新`（绿）、其余标 `vN 旧版`（灰），`versionCount == 1` 显示 `-`；
  **措辞刻意不用「失效/作废」**——旧版仍是当时发给商户的有效凭证，只是不再代表当前口径。无迁移、无新端点、
  新增四件套（console 视图、openapi schema 两字段、前端类型与列）；测试 `SettlementMonthStatementIntegrationTest`
  +1（补发一版后列表 2/2 与 1/2、详情报 1/2、另一币种仍是 1/1，app **481 → 482**）+
  `SettlementListView.spec.ts` +1（前端 **224 → 225**）；设计取舍见 `docs/adr/0111-month-statement-versions.md`
- M70-1 体检到补发的动作闭环：纯前端，**后端与契约零改动**（复用单户出单端点）。体检对话框的异常行操作列
  在 `DRIFT` 行多一个「补发」，`GONE` 行不给——那个商户那个月那个币种已经没有资金流，单户生成会被
  `SettlementMonthStatementGenerator` 直接拒掉（ADR 0100 决策 3），摆一个按下去必然 409 的按钮只是把后端约束
  翻成挫败感。补发调 `generateMonthStatement({merchantId, currency, month})`，三样全部取自该行，不用人再填；
  端点本身已经幂等（内容没变返回既有那份）、只增不改、带归属校验与 `SETTLEMENT_MONTH_STATEMENT` 审计，
  所以不新增 `.../drift-scan/repair` 端点，避免把同一段逻辑抄第二遍还漏掉审计。区分两种结果不靠新字段：
  **返回的单号与当前行不同 = 新建了**，toast 出新旧两个单号；**相同 = 内容其实没变**（体检结论已过时或别人刚
  补发过），只给 warning「先重新体检」，不谎报成功。补发前 `ElMessageBox.confirm` 说清「追加一份新的、旧单不改
  不删、发给商户只发新的那份」——风险不是钱，是商户手里出现两份数字不同的对账单。动作后
  `Promise.all([refreshScan(), loadMonthStatements()])` 重拉，不在本地改行（体检结论只在那次扫描成立）；
  刷新失败降级成 warning「已补发，但刷新失败……请手动重跑体检」，不让一次刷新失败盖掉已经成功的补发。
  `repairingStatementId` 记当前行，按钮只在该行转圈并阻止并发；`openScan` 抽出 `refreshScan` 供两处复用，
  `resetScan` 顺手清该状态。体检因此不再是「纯只读」，但补发**不改任何已有数据**、只追加一份新快照，
  与 ADR 0104「覆盖表的缺失行就地补出单」性质相同；冲红、作废、改快照仍然不给。测试 `SettlementListView.spec.ts`
  +3（补发参数取自该行且新单号如实报出并重拉两次、拿到同一单号只提示、`GONE` 行无补发但有自检），
  前端 **221 → 224**；设计取舍见 `docs/adr/0110-drift-scan-repair.md`
- M69-0 镜像构建的依赖下载韧性：CI 的 docker job 已经两次把流水线打成红的，两次都不是代码问题——
  `构建镜像` 步 49 秒退出（上一轮成功时这一步 117 秒，说明没走到编译就断在下载依赖），本地同一条命令
  `BUILD SUCCESS 2m22s`。根因有两条且都与缓存有关：① `Dockerfile` 给 `/root/.npm` 挂了
  `--mount=type=cache`，CI 用 `cache-to: type=gha,mode=max` 把这块内容一起导出，npm 缓存是内容寻址的
  tarball 库，其中一条损坏就会让 `npm ci` 在解包阶段稳定失败（`EINTEGRITY`），而**重试救不回本地文件**；
  ② npm 默认 `fetch-retries=2`、退避上限 1 分钟，registry 抖两下就放弃。改法：**去掉 `/root/.npm`
  缓存挂载**（保留 `/root/.m2`——它的失败信息明确、重建要下几百兆），代价是每次多下几十秒前端依赖；
  build 阶段加 `NPM_CONFIG_FETCH_RETRIES=5` / `NPM_CONFIG_FETCH_RETRY_MINTIMEOUT=20000` /
  `NPM_CONFIG_FETCH_RETRY_MAXTIMEOUT=120000` / `NPM_CONFIG_AUDIT=false` / `NPM_CONFIG_FUND=false`
  （audit 与 fund 是纯装饰性的额外 registry 往返，漏洞扫描由 Trivy 与定时 Dependabot 负责，ADR 0085），
  Maven 显式 `-Dmaven.wagon.http.retryHandler.count=3`（写出来是为让「会重试」在 Dockerfile 里可读）；
  **CI 的 `cache-from/cache-to` 不动**——它缓存的是构建层，命中时整步跳过，收益是分钟级，问题只出在
  挂在里面的 npm tarball。验收：本地 `docker build --no-cache` 在干净缓存下构建成功（7m35s，`BUILD SUCCESS`，
  镜像 452MB，验证去掉挂载后不依赖任何本地残留）。**不写 `continue-on-error`、不加 `paths-ignore`**：
  「镜像能构建」是发布前置条件，这个 job 的结论必须可信；设计取舍见
  `docs/adr/0109-image-build-download-resilience.md`
- M49-1 账单与账本一致性巡检：`GET /api/console/billing/ledger-integrity?limit=` 取最近 N 条（默认 200、上限 1000，
  支付链与退款链各算）成功的支付单/退款单，按凭证号规则 `JE-PAY-<单号>` / `JE-REFUND-<单号>` 左连
  `journal_entry` + `journal_line`，比对借方合计与单据金额。**账本没有业务外键，关联靠凭证号前缀**
  （`PaymentPosting` 是唯一生成点，改规则必须同步巡检）；差异枚举 `LedgerIntegrityIssue`
  （`MISSING_ENTRY` / `UNBALANCED_ENTRY` / `AMOUNT_MISMATCH`）顺序即判定顺序：缺失 0 金额若不先判缺失，
  会全部误报成金额不符、把处置从「补账」导向「改数」；**支付链必须查
  `status IN ('SUCCEEDED','PARTIALLY_REFUNDED','REFUNDED')` 三个状态**——只查 `SUCCEEDED` 漏掉全部退过款的单，
  只查 `SUCCEEDED + REFUNDED` 漏掉部分退款的单（首版踩过，集成测试当场抓到 `checkedPayments=0`）；
  `checkedPayments` / `checkedRefunds` 是**扫描条数**不是差异数（无差异时也必须非 0，否则看不出巡检跑没跑），
  内部用私有 `record LedgerScan(findings, checked)` 分开；`byIssue` 三类固定全量返回（0 也在）；
  只读、不写审计、不提供补账动作；**安全配置刻意不补精确路径**，让它落到 `/api/console/billing/**` 的
  `PLATFORM_ADMIN`（与 ADR 0045/0062 相反：那里是漏补导致商户 403，这里是刻意不给商户），
  `ConsoleSecurityConfig` 已留注释防后人误加；`Math.clamp` 别误用 `ConsoleSupport.pageSize`（那是 1..100）；
  测试 `LedgerIntegrityIntegrationTest` 8 例（凭证齐全无差异、删凭证报缺失而非金额不符、双分录同改报金额不符、
  单分录改报不平、退款链缺凭证、部分+全额退款都在范围、商户 403、未登录 401）；
  `@BeforeEach` 清残留要把 `PARTIALLY_REFUNDED` 一起置 `CLOSED`，否则上一轮的部分退款单会污染下一轮的
  `checkedPayments`；设计取舍见 `docs/adr/0063-ledger-integrity-check.md`
- M49-2 账本巡检控制台页面：纯前端，**后端与契约零改动**。新增 `/billing/ledger-integrity` 路由
  （`meta.admin`，侧边进「平台管理」组，图标 `DataLine`）与 `LedgerIntegrityView.vue`：顶部先给
  「已巡检支付单 / 已巡检退款单 / 差异总数 / 三类差异」六块数字（覆盖面在前，问题量在后，
  `checked*` 为 0 时不能相信「差异 0」），下面明细表给单据类型、单号、商户、应记金额、凭证借方合计、
  差异标签与时间。差异文案与配色在展示层 `ISSUE_META`（`MISSING_ENTRY`/`UNBALANCED_ENTRY` 危险、
  `AMOUNT_MISMATCH` 警示），后端只给枚举，同 `STALL_REASONS` 的做法；`limit` 选择器 100/200/500/1000
  就是它的「翻页」（接口是最近 N 条，不是分页游标）；**页面没有任何写操作**，不提供补账/忽略/标记已处理；
  `PAYMENT` 行跳 `payment-detail`，`REFUND` 行当时没有详情页——先 `ElMessage.info` 报出单号再跳 `/refunds`，
  不要假装列表能自动筛好（`RefundListView` 不读 query；M50-1 已补详情页并改为直跳 `refund-detail`）；
  `api/types.ts` 加
  `LedgerIntegrityIssue` / `LedgerIntegrityFinding` / `LedgerIntegrityBucket` / `LedgerIntegrityView`，
  `api/console.ts` 加 `getLedgerIntegrity(limit)`；测试 `LedgerIntegrityView.spec.ts` 6 例（默认 limit、
  六块数字与三桶占位、差异明细、空态、切换窗口重拉、两类单号跳转）；设计取舍见
  `docs/adr/0064-ledger-integrity-view.md`
- M50-1 退款单详情页：`GET /api/console/refunds/{id}` 返回**本体 + 来源支付单摘要 + 凭证摘要**三块
  （`ConsoleViews.RefundDetailView` / `PaymentBrief` / `LedgerBrief`，`withLedger` 补链同
  `InvoiceDetailView.withChargeAttempts`）。退款单**没有 `merchant_id`**，商户归属沿 `payment_order_id`
  `JOIN payment_order` 继承（与 `listRefunds` 同一条路径），越权与不存在统一 404。
  凭证号前缀从字面量收敛为常量：`PaymentPosting.PAYMENT_ENTRY_PREFIX` / `REFUND_ENTRY_PREFIX`，
  记账端、巡检 SQL 与详情查询三处同源；**巡检 SQL 里前缀要用 `params.put("payPrefix", ...)` 参数绑定**，
  不要拼进 text block（首版写 `... = '""" + 前缀 + """' || po.id`，text block 开分隔符后必须换行，
  编译期才报错）。
  **凭证为 `null` 只是「未入账」，不是异常**：只有退款成功才记账，`PROCESSING` / `FAILED` 本来没有凭证，
  页面按状态给中性文案，`SUCCEEDED` 缺凭证才提示「可能漏记」并指向账本巡检——详情页不重复实现判定
  （口径只在 ADR 0063 的巡检）。
  **安全配置零改动**：`/api/console/refunds` 与 `/refunds/{id}` 都落在末尾 `/api/console/**` 的
  `authenticated()`，没有精确匹配声明参与优先级，既不要补进 `PLATFORM_ADMIN`（退款是商户自己的钱），
  也不用补进 `authenticated()` 精确组（ADR 0045/0062 的坑只出现在前面有精确匹配抢走路径时）。
  前端新增 `RefundDetailView.vue` 与路由 `refunds/:id`（name `refund-detail`），`RefundListView` 的退款单号
  从纯文本改成链接，`LedgerIntegrityView` 的 `REFUND` 行改直跳详情，`ConsoleLayout.pageTitle` 加
  「退款详情」（`/refunds/` 必须排在 `/refunds` 之前）；`api/types.ts` 加 `PaymentBrief` /
  `LedgerBrief` / `RefundOverview`，`api/console.ts` 加 `getRefundDetail`；测试
  `RefundDetailIntegrationTest` 4 例（本体+支付摘要+凭证、删凭证后 `ledger` 为空但状态照实、商户切片 404、
  未登录 401）+ `RefundDetailView.spec.ts` 7 例 + `LedgerIntegrityView.spec.ts` 退款跳转改判；设计取舍见
  `docs/adr/0065-refund-detail.md`
- M50-2 支付详情的退款记录：`GET /api/console/payments/{id}` 的返回从 `ConsolePayment` 扩成
  `ConsolePaymentDetail`——**原有字段一个不改，只追 `refunds`**，契约用 `allOf: [ConsolePayment] + refunds` 表达，
  所以是向后兼容扩展，旧消费方不用动（控制器返回类型换成 `ConsoleViews.PaymentDetailView`，
  由 `findPaymentDetail` 先走既有 `findPayment` 做租户切片、未命中直接空，再取退款行）。
  退款行投影抽成 `REFUND_COLUMNS` + `REFUND_FROM` + `mapRefund`，**退款列表与支付详情共用一份**——
  同 `CHARGE_ATTEMPT_COLUMNS` 的教训，加字段漏改一处就是运行时 `rs.getString` 抛异常。
  退款记录按 `created_at DESC, id DESC` 倒序、`LIMIT 200`（`REFUND_DETAIL_LIMIT`）：一笔支付理论上能退上万次，
  详情页不承担全量导出。**空态分两种**——`refundedMinor = 0` 是「还没退过款」，`refundedMinor > 0` 却取不到行
  只可能是被上限截断，文案改提示去退款列表；把截断读成「没退过」会把资金状态看反。
  **安全配置零改动**：路径没变，照旧落 `/api/console/**` 的 `authenticated()` + `tenantScope`。
  前端 `PaymentDetailView.vue` 加「退款记录」表（退款单号链接跳 `refund-detail`、金额、状态、渠道退款号、
  失败原因、时间），`api/types.ts` 加 `PaymentDetail extends ConsolePayment`，`getPayment` 返回类型换成它；
  这个页面此前**没有任何前端测试**，本轮一并补上 `PaymentDetailView.spec.ts` 6 例；设计取舍见
  `docs/adr/0066-payment-detail-refunds.md`
- M50-3 退款列表按支付单过滤：`GET /api/console/refunds` 加可选 `paymentId`，与 `status` 是**可组合的
  等值条件**（`r.payment_order_id = :paymentId`），`ConsoleQueryRepository.listRefunds` 签名变为
  `(merchantId, status, paymentId, page, size)`。**越权命中的支付单返回空列表，不返回 404**——列表语义下
  「没有退款」与「不是你的支付单」是同一件事，返回 404 会逼前端为两种空写分支，且 `payment_order_id`
  是随机 ID，空结果不泄露存在性。不开 `/payments/{id}/refunds` 子资源：状态过滤、分页、商户切片都在
  列表用例里，新端点等于复制第三份同语义 SQL（支付详情已自带 200 条，ADR 0066）。
  前端把 `paymentId` 当**锁定上下文**而不是普通筛选项：初值取 `route.query.paymentId`，筛选栏用
  `el-tag closable` 显示「仅看支付单 PO-…」（运营不会手输单号，所以不做输入框），关闭时清参数并
  `router.replace({ query: {} })`（不清 URL 的话刷新会又粘回来）；空态文案随之改成「这笔支付还没有退款」。
  支付详情页脚常驻「在退款列表中查看」（跳 `refunds` 带 `paymentId`），**不做条件渲染**——只在截断时
  出现会让「为什么有时没链接」变成新问题。spec 里 `el-tag` 的 `close` 事件签名带 `MouseEvent`，
  `$emit('close')` 无参会触发 Vue 事件校验告警，要 `$emit('close', new MouseEvent('click'))`。
  `RefundListView` 此前无前端测试，本轮补 `RefundListView.spec.ts` 5 例（首屏分页、锁定收窄与标签、
  关闭标签清 query、锁定空态文案、状态筛选重查）＋ `PaymentDetailView.spec.ts` 回程 +1；
  设计取舍见 `docs/adr/0067-refund-list-by-payment.md`
- M51-1 支付与退款按日趋势：新增 `GET /api/console/stats/daily?from=&to=&merchantId=`，每天返回
  `date` / `paidCount` / `paidMinor` / `failedCount` / `refundedCount` / `refundedMinor` 六个标量。
  **日界跟对账同一个时区**：`(created_at AT TIME ZONE :zone)::date`，`zone` 从
  `yichen.reconciliation.zone`（默认 `Asia/Shanghai`）读，区间边界用该时区的 `[from 00:00, to+1 00:00)`；
  若统计自定 UTC 或服务器时区，同一笔支付会在对账页与统计页落到不同日期，先得解释口径差异。
  支付成功的三个状态 `SUCCEEDED` / `PARTIALLY_REFUNDED` / `REFUNDED` 都计入实收（只查 `SUCCEEDED`
  会漏掉全部退过款的单，同 ADR 0063 的坑）；失败单只计笔数不计金额。支付与退款各自 `GROUP BY` 后在
  **一条 SQL** 里 `FULL OUTER JOIN`，用 `COUNT(*) FILTER` / `SUM(...) FILTER` 一次算多状态——不用两条
  查询在 Java merge（两次快照 + 漏填标量）。**空日由控制器补 0**（`dailyStats` 只返回有数据的日），
  横轴才不会被有数据的天压扁。默认 `to=今天`、`from=to-6`，上限 92 天，越界与 `from>to` 都是 400
  （`ResponseStatusException`，不走 `ApiExceptionHandler`）。**不预计算比率**（分母口径留给展示层）、
  多币种按分直接相加不折算（同 ADR 0056 口径）。`ConsoleStatsController` 的 zone 注入照
  `ConsoleReconciliationController` 的 `@Value` 构造参数范式；`/api/console/stats/**` 落
  `/api/console/**` 的宽匹配 `authenticated()`，**`ConsoleSecurityConfig` 零改动**；
  但 `OpenApiContractTest` 的控制器清单**必须手工加 `ConsoleStatsController`**——那个列表是白名单，
  漏加会报「spec 有、控制器没有」的假差异。前端 `PaymentListView.vue` 顶部加趋势区：三块合计数字 +
  每天两根柱（实收绿、退款黄，高度按区间内单日最大值归一，0 值不画柱），有支付失败的天在柱下加红点，
  `title` 给当天五个数字；7/30 天用 `el-radio-group` 只换区间参数，**不引入图表库、不做点击下钻**；
  该页此前无前端测试，本轮补 `PaymentListView.spec.ts` 6 例；设计取舍见 `docs/adr/0068-daily-stats.md`
- M51-2 列表日期区间与趋势下钻：`GET /api/console/payments` 与 `/refunds` 各加可选 `from` / `to`
  （`LocalDate` + `@DateTimeFormat(ISO.DATE)`，**都含端点**），与 `status`、`merchantOrderNo`、`paymentId`
  是**可组合条件**而非互斥模式（运营会问「这三天里失败的支付」）。SQL 写成
  `created_at >= :fromTs AND created_at < :toTs`，边界由 `yichen.reconciliation.zone` 换算成
  `Timestamp`，**与按日趋势同一口径**——口径不一致会让「图上 3 笔」点进去对不上，这种差异极难自查；
  `null` 保持不设边界（允许只给一端）。两端都给且 `from > to` 返回 400，校验收敛到
  `ConsoleSupport.requireOrderedDays`，`ConsoleStatsController` 也改用它（原先自己判）。**列表不设跨度
  上限**（分页已限返回量；92 天上限只对趋势有意义）。退款按 `r.created_at` 归日，不跟支付日。
  `ConsolePaymentQueryController` 构造注入 `@Value("${yichen.reconciliation.zone:Asia/Shanghai}")`，
  与 `ConsoleStatsController` 同一范式；安全配置零改动。前端：趋势柱按语义各自下钻——点实收柱在本页
  锁定那天（`router.replace` 带 query + 重查，不重挂组件），点退款柱 `push` 到 `refunds` 带同一区间；
  `paidCount === 0` / `refundedCount === 0` 的柱**不可点**（空结果会误导成「页面坏了」）。两个列表把
  区间读成锁定标签（单日只显示一天，不写「A ~ A」），关闭只清日期并保留 `paymentId`（`syncQuery()`
  统一把锁定条件写回地址栏）；支付页的「重置」会连区间一起清（重置语义就是回全量）。
  测试 `ListDateRangeIntegrationTest` 6 例（单日左闭右开、上海 00:30 归今天、区间与状态可组合且单端开放、
  退款按退款日且与 paymentId 可组合、from>to 两列表都 400、商户切片与未登录 401）+
  `PaymentListView.spec.ts` 10 例（+4：点实收柱锁定、点退款柱跳转、空柱不可点、URL 锁定与关闭）+
  `RefundListView.spec.ts` 7 例（+2：区间标签单日写法、关闭区间保留 paymentId）；
  设计取舍见 `docs/adr/0069-list-date-range.md`
- M52-1 对账差异按日趋势：`GET /api/console/reconciliation/daily`（`from`/`to`/`merchantId`，语义完全复用
  ADR 0069 的区间与 0068 的空日补 0），每天给 `batches` / `matched` / `localOnly` / `channelOnly` /
  `amountMismatch` / `statusMismatch` / `openTickets`。**按 `recon_batch.biz_date` 归日，不用 `created_at`**：
  批次可被重跑，重跑会换创建时间但不该换天，否则「重跑一次」会把历史某天的差异搬到今天；`biz_date` 是 DATE
  列，也没有 0068 那种 `AT TIME ZONE` 换日问题。**以 `recon_batch` 为主表 LEFT JOIN `recon_item`**——
  零差异批次（`total_count = 0`）必须出现，「跑了对账一条不差」和「没跑对账」是两件事，用明细做主表会把它
  悄悄吞掉。明细与工单**各起一个按 biz_date 聚合的子查询再左连接**，三表一次连会按工单数放大明细计数
  （测试里同一明细挂两张工单专门钉这条）。`COUNT(*) FILTER (WHERE diff_type = ...)` 一次算五种类型。
  商户视角两处不同：`batches` 用 `COUNT(DISTINCT i.batch_id)`、且 **LEFT JOIN 换成 JOIN**——左连接会让没本
  商户明细的批次也冒一行 0，等于告诉商户「平台那天还跑了别的批次」；管理员用 `COUNT(DISTINCT b.id)`。
  `openTickets` 只数 `status = 'OPEN'`，是**当前快照**（历史日后来处理掉的会减），ADR 和接口描述都写明，
  免得下次当 bug 修。`92`/`7` 从 `ConsoleStatsController` 挪到 `ConsoleSupport.MAX_TREND_DAYS` /
  `DEFAULT_TREND_DAYS` 共用：两个趋势页各自定义默认窗口，用户会看到「支付看 7 天、对账看 30 天」的怪现象。
  `ConsoleSecurityConfig` 零改动（`/api/console/**` 已是 `authenticated()`）；`OpenApiContractTest` 白名单
  不用动（控制器已在）。测试 `ReconciliationDailyIntegrationTest` 6 例（两天聚合与空日补 0、零差异批次可见、
  工单只数 OPEN 且不放大明细、商户切片与越权无效、区间 400、未登录 401；直接插三张表，真实对账路径已由
  `ReconciliationIntegrationTest` 覆盖）；设计取舍见 `docs/adr/0070-reconciliation-daily.md`
- M52-2 对账趋势下钻：`GET /api/console/reconciliation/batches` 加可选 `bizDate`（`@DateTimeFormat(ISO.DATE)`），
  **精确单日不是区间**——对账的钻取单位就是「这一天这批」，区间语义留在趋势端点；`listReconBatches` 与
  `listMerchantReconBatches` 都加这个条件，商户那条仍按本商户明细重算汇总。**坑（已踩）**：第一版在
  text block 后面拼 `" WHERE biz_date = :bizDate"`，空条件时拼成 `FROM recon_batch
ORDER BY` 看似没事，
  但带条件时 `:bizDate` 前后缺空格导致 PG 报 `syntax error at or near "biz_date"`；改成
  `(CAST(:bizDate AS date) IS NULL OR biz_date = CAST(:bizDate AS date))` 后彻底不拼字符串——与 ADR 0062
  的 `:merchantIdGROUP` 是同一类错误，**拼接 SQL 的条件一律优先用「NULL 即不过滤」表达**。前端
  `ReconciliationListView` 顶部加趋势区：四类差异在柱内按当天占比堆叠（`flex-direction: column-reverse`
  + 每段 `height: value/total`）、差异为 0 但有批次的天画 2px 灰细柱（`.is-clean`，表示「跑了且对平」，
  不画假数据）、`openTickets > 0` 落红点；点柱 `router.replace({query:{bizDate}})` 锁定该日并重查，
  `batches === 0` 不可点（空列表容易被当成页面坏了，同 ADR 0069）；列表上方 `el-tag closable` 显示
  「仅看 X 的业务日」，关闭清 query 回全量。趋势样式与 `PaymentListView` 各自 scoped 一份——
  **第三处出现时应抽 `DailyTrendPanel` 组件**，本轮不抽以免动已验收的支付页。测试
  `ReconciliationBatchDateFilterIntegrationTest` 3 例（管理员过滤且 total 跟着走、商户切片与别人批次不可见、
  非法日期 400 与未登录 401）+ `ReconciliationListView.spec.ts` 9 例（+4：趋势合计与堆叠柱、点柱锁定、
  空柱不可点、URL 锁定与关闭；既有 5 例的 `listBatches` 断言补 `bizDate: undefined`）；
  设计取舍见 `docs/adr/0071-reconciliation-drilldown.md`
- M53-1 差异工单独立列表：`GET /api/console/reconciliation/tickets`（`status` / `diffType` / `page` / `size`），
  **`OPEN` 优先排序**再按 `created_at DESC, id DESC`——列表用途是「还没结的差异」，不是按时间浏览历史；
  `recon_diff_ticket` 没有 `merchant_id`，商户切片走 `recon_item.merchant_id`（与 ADR 0070 同口径），
  `CHANNEL_ONLY` 且匹配不上本地单的无主流水只对平台可见。**部分推翻 ADR 0071 的「不做工单独立页」**：
  趋势把差异条数放到首屏后，「哪条没结」不能靠翻批次找。**坑（本段踩了两个）**：①`String from =
  """FROM …"""` + `where` + `"""ORDER BY …"""` 拼成 `WHERE 1 = 1ORDER BY`，PG 报
  `trailing junk after numeric literal at or near "1ORDER"`——**text block 会吃掉首个换行**，拼接处必须
  显式补 `"\n"`（ADR 0071 是同一个坑的另一种形态，结论不变：能不用字符串拼 SQL 就别拼，要拼就把分隔符
  写成常量而不是指望 text block 的缩进）；②openapi 里 `ReconTicket` 已被批次详情占用，列表行 schema 必须
  叫 `ReconTicketRow` / `ReconTicketRowPage`，重名会被 `OpenApiContractTest` 的校验告警拦下。
  前端新增 `/reconciliation/tickets` 页面与「差异工单」菜单（`Warning` 图标），**路由必须声明在
  `reconciliation/:batchId` 之前**——Vue Router 按声明顺序匹配，否则 `tickets` 会被当成批次号；`pageTitle`
  的 `startsWith('/reconciliation/tickets')` 也要排在统配之前，`isActive` 要把 tickets 从「对账批次」里排除。
  列表页只读（处理动作仍在批次详情），`localAmountMinor` 为 null 表示渠道独有、不能当 0；测试
  `ReconTicketListIntegrationTest` 4 例（OPEN 优先与投影字段、状态与类型过滤各自与叠加、商户切片含无主流水、
  未登录 401）+ `ReconciliationTicketView.spec.ts` 5 例（首屏与金额备注、状态筛选、类型筛选、批次跳转、空态）；
  设计取舍见 `docs/adr/0072-recon-ticket-list.md`
- M53-2 差异工单批量处理：`POST /api/console/reconciliation/tickets/resolve`（body
  `ConsoleViews.ResolveTicketsRequest{ticketIds, remark}`），ids 去重后 1..200、`remark` trim 后 1..200 字——
  **批量必留依据**，单条端点仍允许空备注（既有行为不动）。`ReconciliationService.resolveTickets` 逐条独立、
  **不加 `@Transactional`**：一条撞并发就整批回滚会把「20 条失败 1 条」变成「一条都没处理」；返回
  `BatchResolveResult{resolved, skipped, missing}` 三段 id（已处理算幂等跳过，不是失败；返回 id 而不是
  计数，前端要按结果勾掉成功的）。`JdbcReconciliationRepository.findTicketsByIds`（一条 `IN` 查询，
  空入参直接返回空列表，避免拼出 `IN ()`）顶替 200 次单查；`mapTicket` 复用单查的映射。审计按工单逐条写
  `RECON_TICKET_RESOLVE`（target 是工单号、detail 前缀 `batch:`），skipped / missing 不写。
  **权限必须显式并列**：`ConsoleSecurityConfig` 里 `tickets/*/resolve` 是精确匹配，不覆盖
  `tickets/resolve`，漏配就落到 `/api/console/**` 的 `authenticated()`，商户能关掉任意工单（ADR 0045 /
  0062 同款坑，本轮一并修掉）。前端工单页加 `type="selection"` 列（`row-key="id"`、`selectable` 只放行
  `OPEN`）+「批量处理」按钮（未选禁用、显示选中数）+ `el-dialog` 备注必填，提交后 toast 三段结果并刷新，
  `load()` 里清空 `selected`（翻页后旧勾选不在当前页）。**本段踩的坑**：①测试类 javadoc 里写
  `{@code tickets/*/resolve}` 会因 `*/` 提前结束注释，编译报「需要 class、interface、enum 或 record」，
  要写成 `&#42;` 或绕开星号；②`ReconciliationSchedulerTest` 的两个匿名 `ReconciliationService` 替身
  必须补新抽象方法，否则 testCompile 直接失败；③未登录用例要先 `GET /api/console/auth/csrf` 带 token 再
  POST，否则被 CSRF 拦成 403 而不是 401（M41-1 同款）。测试 `ReconTicketBatchResolveIntegrationTest` 5 例
  （部分成功三段+备注 trim+逐条审计、重复 id 去重、商户 403 且状态不变、参数校验三类 400、未登录 401）+
  `ReconciliationTicketView.spec.ts` 8 例；
  设计取舍见 `docs/adr/0073-recon-ticket-batch-resolve.md`
- M54-1 工单账龄与积压：`GET /api/console/reconciliation/tickets/aging` 走
  `ConsoleQueryRepository.reconTicketAging(merchantId, asOf)`，**只读投影不进 `ReconciliationService`**
  （与 `listReconTickets` 同层）。四档 `LT_1D` / `D1_3` / `D3_7` / `GT_7` **固定全量返回、0 也在**（同
  ADR 0062）；`oldestOpenSeconds` 无待处理时为 `null` 不是 0。账龄基准是控制器注入的 `Clock` 的 `Instant`
  传参，**不用 SQL 的 `now()`**——否则测试只能靠 `now() - interval` 反推，「压了 10 天」和「实现算错」
  会一起错。金额口径 `COALESCE(local, channel, 0)`：本地优先、本地为空取渠道、**两侧不相加**（金额不一致
  是同一笔钱的两条记录）；只统计 `OPEN`；商户切片走 `recon_item.merchant_id`，无主工单只平台可见。
  两条 SQL：分桶聚合（`GROUP BY` 的 bucket 表达式在 SQL 里算）+ 总数/最老（与分桶混写要窗口函数，
  不值得）。**本段踩的两个坑**：①`WHEN t.created_at > :asOf - INTERVAL '1 day'` 里 JDBC 参数类型被
  推断成 interval，PG 报 `operator does not exist: timestamp with time zone > interval`，必须写
  `CAST(:asOf AS timestamptz)`；②`:merchantId` 后直接接 text block 的 `GROUP BY` 粘成
  `merchantIdGROUP`（AGENTS.md 已记过两次的坑），where 两侧要显式补 `"\n"`。测试造数据也用 Java 算好
  `Timestamp` 传参，`make_interval(?, ?)` 会因参数类型无法推断直接语法错误。前端工单页顶部一行五块
  （待处理 + 四档），账龄**不受列表状态筛选影响**（它是全部待处理的快照，筛出来的是子集）。
  测试 `ReconTicketAgingIntegrationTest` 4 例（四档与单侧金额、空态 null 与四档全 0、商户切片含无主、
  未登录 401）+ `ReconciliationTicketView.spec.ts` 10 例；
  设计取舍见 `docs/adr/0074-recon-ticket-aging.md`
- M55-1 工单详情与处置时间线：`GET /api/console/reconciliation/tickets/{ticketId}` 走
  `ConsoleQueryRepository.findReconTicketDetail(ticketId, merchantId)`，**三查询组装**（工单行 + 批次摘要 +
  审计时间线），不新增仓储端口、不改表。工单投影与 `listReconTickets` 完全一致（同一字段列表），避免详情与
  列表两套口径；`batch` 用原始 `recon_batch` 行**不按商户重算**（批次汇总对平台与商户含义不同，重算口径在
  批次列表）；`timeline` 直接读 `audit_log` 的 `target_type='RECON_TICKET'` + `target_id`，按
  `created_at, id` **正序**（审计页是倒序），没有记录给 `[]`——**不新建工单流水表**，审计已经是状态变更的
  唯一留痕点，写两处不一致时没人知道信哪条；也**不扩 `AuditLogRepository.list` 的过滤参数**（那是审计页的
  契约，多一维会牵动前端与 openapi）。路由与精确匹配的 `tickets/aging` 共存，PathPattern 按具体性排序不会
  误命中。越权与不存在**统一 404**，无主工单只平台可见；只读不写审计。**`ConsoleSecurityConfig` 无需改动**
  （GET 落 `/api/console/**` 的 `authenticated()`，商户读本商户）。测试造数据注意：`recon_batch` 有
  `matched + diff = total` 约束，写 `insertBatch(3, 2)` 却只插 1 张工单会让「批次摘要」断言自相矛盾
  ——造数据与断言必须同源。前端工单列表加「工单号」列（短号 + 复制）点进
  `/reconciliation/tickets/:ticketId`（路由必须声明在 `reconciliation/tickets` 之后、`reconciliation/:batchId`
  之前），详情页只读：工单信息、来源批次（链到批次详情）、处理时间线，**不放处理按钮**（处理仍在批次详情与
  列表）。设计取舍见 `docs/adr/0075-recon-ticket-detail.md`
- M55-2 工单回指本地单据：详情加 `localOrder`（`kind` / `orderNo` / `status` / `createdAt`，ADR 0076）。
  `recon_item.biz_no` 就是本地单的渠道号字段（`payment_order.channel_trade_no` /
  `refund_order.channel_refund_no`，`JdbcReconciliationRepository` 造本地侧流水用的也是这两个），所以反查
  精确；但两列有索引**无唯一约束**，`findLocalOrder` 必须同时带 `provider`（从批次取）与商户切片
  （`po.merchant_id`），命中多条 `ORDER BY created_at DESC LIMIT 1`——只按单号查会返回别的商户/渠道的单。
  退款单表没有 `provider` / `merchant_id`，从所属支付单 `JOIN payment_order` 取，不冗余。本地没有这张单
  （`CHANNEL_ONLY`）返回 `null` 而不是空对象/报错，前端显示「无本地单（渠道独有）」且不给链接。方法返回
  `Optional<ReconLocalOrder>`、调用处 `orElse(null)`——写成裸类型再 `.optional()` 编译不过。
  测试 `ReconTicketDetailIntegrationTest` 加 2 例（支付单反查 + 本地无单为 null、退款单经支付单取渠道）；
  前端详情页「本地单号」行按 `kind` 跳 `payment-detail` / `refund-detail`，spec +3 例。
  设计取舍见 `docs/adr/0076-recon-ticket-local-order.md`
- M57-4 批次按渠道筛选：`GET /api/console/reconciliation/batches` 加 `provider` **等值可选**筛选，
  与 `bizDate` 相乘——`(biz_date, provider)` 是批次唯一键，两个条件一起才钉死单批；**未知渠道返回 0 条而不是
  400**（渠道是数据不是枚举，适配器可插拔，白名单会让新渠道「筛不出还报错」）。条件写成
  `(CAST(:provider AS text) IS NULL OR provider = :provider)`，不在 text block 后拼 `WHERE`（ADR 0071 的坑）；
  `ConsoleQueryRepository.listReconBatches` 签名加 `provider`，**平台侧 COUNT + 明细、商户侧 COUNT + 明细
  四条 SQL 都要加**，漏一条会让 total 与列表不一致、分页错位。**不新增索引**：`uk_recon_batch
  (biz_date, provider)` 前缀已可用，`provider` 基数极低。前端 `ReconciliationListView` 筛选条改为常驻
  （原本 `v-if="bizDate"` 时才出现），加渠道输入框，`syncQuery()` 改成按需拼 `bizDate` + `provider` 两个
  query（原来是 `bizDate ? {bizDate} : {}` 三目）；换渠道要 `page = 0`，否则停在上一筛选的页码上看到空表；
  渠道用输入框不做下拉候选端点（同 ADR 0081）。`openapi.yaml` 的 `paths` 仍 84，只加参数。
  测试：`ReconBatchProviderFilterIntegrationTest` 4 例（管理员按渠道 + 与 bizDate 相乘 + 越界分页、
  未知渠道 0 条 + 空白串当未传 + 大小写敏感、商户视角按渠道切、未登录 401）；前端
  `ReconciliationListView.spec.ts` 从 8 例到 11 例（输入渠道回第 1 页并写地址栏、URL 带渠道首屏即生效且
  清空回全量、业务日与渠道叠加），4 处既有 `toHaveBeenCalledWith` 精确断言补 `provider: undefined`。
  设计取舍见 `docs/adr/0082-console-recon-batch-provider-filter.md`
- M58-1 未支付支付单的关单：`CLOSED` 状态、`PaymentOrder.close()`、`PaymentGateway.close()` 从 M0/M1 起
  就在，但**没有任何用例与端点**，未支付的单只能永远挂在 `CREATED` / `PAYING`。新增
  `POST /api/payments/{id}/close` 与 `PaymentApplicationService.closePayment(merchantId, orderNo)`：
  `CREATED` / `PAYING` 走关单，`FAILED` / `CLOSED` **幂等返回**当前单（不再打渠道），已支付与退款中抛
  `PaymentCloseRejectedException` → 409（应走退款）。**顺序是「先渠道、后本地」，与退款相反**：关单没有资金
  流出，先落本地 `CLOSED` 会造出「渠道仍可支付、本地已关闭」窗口，而迟到的成功回调在 `CLOSED` 上不被接受；
  先关渠道最坏只是「渠道关了、本地还 PAYING」，可重试。`channelTradeNo` 为空时不调渠道直接关闭；渠道不可重试
  异常（Stripe 的 `payment_intent_unexpected_state`）转 409、本地不动，可重试异常（5xx/429/IO）原样抛 502。
  `StripePaymentGateway.close` 因此不再走通用 `postForm`：2xx 成功，4xx 且 `error.payment_intent.status =
  canceled` 视为已关闭（幂等），其它 4xx 不可重试。`FakePaymentGateway.close` 记已关闭集合，交易号
  `uncancelable-` 前缀抛不可重试异常供测试覆盖失败路径。**关单后迟到的成功通知不复活单据**：`applyNotification`
  遇到 `CLOSED` + `succeeded` 只记 WARN 与 `yichen.payments.late_callbacks`（新增 Counter；
  `yichen.payments` 增 `result=closed`），资金差异交给对账 `CHANNEL_ONLY` + 工单，不加表不加字段。
  鉴权/限流/CSRF 前缀（`/api/payments/**`）已覆盖，无需改安全配置。测试：`PaymentCloseIntegrationTest` 7 例
  （渠道与本地双关 + 指标、幂等、迟到回调保持 CLOSED 且不记账、已支付 409、渠道拒绝后仍 PAYING、
  `CREATED` 无交易号直接关、商户越权 404）+ `StripeCloseTest` 4 例（2xx、已 canceled 幂等、已 succeeded
  不可重试、5xx 可重试）。设计取舍见 `docs/adr/0083-payment-order-close.md`
- M58-2 控制台关单入口：`POST /api/console/payments/{id}/close` 挂在 `ConsolePaymentQueryController`
  （类注释改成「查询 + 关单」），直接调同一个 `closePayment(merchantId, orderNo)`，控制台只多做商户切片与审计，
  **不实现第二套「管理端强制关」**——强制关会绕过渠道撤销，正是 ADR 0083 要避免的窗口。权限 `authenticated()`
  （商户自助，关单不动钱；与「重扣仅 `PLATFORM_ADMIN`」的不对称是刻意的），并在 `ConsoleSecurityConfig` 里
  **显式声明** `POST /api/console/payments/*/close`：不声明也会落到 `/api/console/**` 的同一条规则，写出来是防止
  日后把 `/api/console/payments/**` 收成管理员时把商户的止损手段一起收走。审计 `PAYMENT_CLOSE`（`target_type
  = PAYMENT_ORDER`），**幂等重复关单也各记一条**（审计记动作不记状态变化，同 M36-1 重复出账），`merchantId`
  取 `tenantScope`（管理员为 NULL）。前端 `PaymentListView` 操作列只对 `CREATED` / `PAYING` 显示「关单」
  （`ElMessageBox.confirm` 写明会先撤销渠道意图），**失败也 `load()`**——409 说明单子刚被回调推到成功，
  列表该显示真实状态。测试 `ConsolePaymentCloseIntegrationTest` 4 例（管理员关单 + 审计一条、商户关本商户成功
  而越权 404 且状态不变、已支付 409、未登录 401——**未登录用例必须把 csrf 响应的 cookie 与 token 成对带上**，
  只给 header 会被 CSRF 拦成 403，测的就不是「未登录」）+ `PaymentListView.spec.ts` 3 例（确认后调用并刷新、
  已支付无按钮、取消不发请求）。设计取舍见 `docs/adr/0084-console-payment-close.md`
- M59-1 依赖与漏洞巡检常态化（纯 CI/配置，无 Java 改动，ADR 0085）：新增 `.github/dependabot.yml`
  （maven `/`、npm `/yichen-pay-console`、github-actions、docker 四生态，每周一错峰跑，`open-pull-requests-limit`
  5 / docker 3，**不开 auto-merge**）与 `.github/workflows/vulnerability-scan.yml`。分工：CI 的 `docker`
  任务是**合并门禁**（有可修复 HIGH/CRITICAL 就红），巡检任务只**发现**——每天 UTC 19:00（北京 03:00）+
  `workflow_dispatch` + `push` 命中 `**/pom.xml`、`package-lock.json`、`Dockerfile` 时触发，`exit-code: 0`
  从不红，出 SARIF 传 Code scanning（`continue-on-error: true`，Security 未开启不能让巡检变红），
  报告同时写 job summary 与 `trivy-report` artifact。扫描对象是**构建出的镜像**而非 `pom.xml`：漏洞实际在
  fat jar 的 `BOOT-INF/lib` 与基础镜像的 OS 包里，必须与 CI 同一口径。Dependabot 分组按「升级链」聚
  （`spring` / `testcontainers` / `jackson`、`vue` / `tooling`），其余保持独立 PR——Spring 与 Vue 全家桶
  拆开升只会互相冲突。本机没有 actionlint，验收用容器跑：
  `docker run --rm -v "$PWD":/repo -w /repo rhysd/actionlint:latest -color`，无输出即通过；
  真实触发靠 `push` 的 paths 条目，推送后看首轮 run。文档：`docs/operations.md` 加「依赖与漏洞巡检」
- M59-2 集成测试共享 PostgreSQL 容器（ADR 0086）：新增 `AbstractPostgresIntegrationTest`（public 抽象类，
  `app` 包），容器是 `protected static final` + static 块 `start()`，**不用 `@Testcontainers` / `@Container`**
  （那两个的语义是随类启停，正是要摆脱的），由 Ryuk 在 JVM 退出后回收；基类 `@BeforeEach` 按
  `information_schema` **动态取表名**后 `TRUNCATE ... RESTART IDENTITY CASCADE`（保留
  `flyway_schema_history`），表清单不写死，加迁移不用回来改。**踩坑**：truncate 会清掉两样「平台不变量」——
  `V7` 迁移插入的 `MRC-DEFAULT` 与 `ConsoleAdminBootstrap`（`ApplicationRunner`）启动时插入的 `USR-ADMIN`，
  而大量用例假设它们存在（登录、租户回落默认商户），首版直接 truncate 导致 `DailyStatsIntegrationTest`
  4 例 401；修法是清空后立刻重放这两条（默认商户用 SQL 复刻 V7、管理员直接注入 bean 调 `run(...)`）。
  73 个 IT 类删掉三件套改 `extends`，唯一保留 `POSTGRES` 引用的是
  `ChargeUnknownResolveJobIntegrationTest`（`@BeforeAll` 读库时间）。只共享容器、不共享上下文：
  各类仍自己声明 `@SpringBootTest(properties=...)`。效果：容器启动 73→1、全量迁移 73 遍→1 遍，
  同批后续类从十几秒降到 1.6–3 秒；`mvn verify` 一次跑完不再是抖动源，AGENTS「4 类一批」的说法作废
  小节（两条通道对照表 + 处置顺序 + 本地复现命令）、`docs/adr/0085-...md`、adr 索引补齐 0083–0085
- M59-3 首批 Dependabot PR 验收（纯配置/依赖版本，无业务代码改动）：配置推送后 GitHub 开出 17 个 PR，
  **12 个按「本地验证 → 推送 → 四 job 全绿」合并**——CI actions 5 个（checkout v7、upload-artifact v7、
  setup-java v6、login-action v4、deploy-pages v5）、Maven 插件与 wrapper 3 个（jacoco 0.8.16、surefire 3.7.0、
  wrapper 3.10.3）、Spring Boot 4.1.3→4.2.1 与 Jackson 2.21.8→2.23.1、前端 element-plus 2.14.10 与
  typescript-eslint 8.76.0。**三个坑**：①多个 PR 改同一文件时不能连续 `git merge --squash`（第二次会因工作树
  不干净失败），第 2 个起改用 `sed` 直接改并单独 commit；②commit message 里中文括号紧跟 `$n` 会被 bash 当变量名
  一部分，产生非法 UTF-8 message，改用纯 ASCII 描述；③`pom.xml` 里 Spring Boot BOM 升到 4.2.1 后其
  `tomcat.version` 正好也是 `11.0.30`（与既有 CVE 覆盖一致，无需再调），Jackson BOM 是 3.1.9（`tools.jackson`），
  项目 SDK 仍走 Jackson 2 且用 `${jackson.version}` 显式声明，两条线互不影响。**Docker 两个基础镜像
  （`maven:3.10.2-eclipse-temurin-27`、`eclipse-temurin:25-jre`）在 `dependabot.yml` 里 `ignore`**：构建镜像升到
  JDK 27 会让 spotless 阶段的 google-java-format 直接崩（本地 JDK 25 已复现 `NoSuchMethodError`），且违反
  「构建与运行同为 JDK 21」与 digest 固定基线（ADR 0006），只能人工升级。剩余前端三个大版本组
  （vue/pinia 组、tooling 组含 vite 8 / vitest 5 / typescript 7、jsdom 25→31）留在里程碑推进，
  理由与迁移边界见 ADR 0085 决策 5
- M59-4 第二批 Dependabot PR（增量）：`github/codeql-action/upload-sarif` 3→4（`vulnerability-scan.yml` 唯一一处）、
  `archunit-junit5` 1.4.1→1.5.1、前端 `prettier` 3.10.2→3.10.3。验收：`ArchitectureTest` 6 例 +
  `OpenApiContractTest` 2 例、前端 `format:check`、`actionlint`（容器）全通过。**`spotless-maven-plugin` 2.44→3.12
  未合**：它跨主版本，会连带改变默认的 `google-java-format` 版本与格式基线，属于「会重排全仓 Java 代码」的变更，
  需单独立项（先跑 `spotless:check` 看差异面再决定）
- M59-5 `spotless-maven-plugin` 2.44.2→3.12.0：**格式基线没变**，因为格式化内核是 `palantirJavaFormat`
  且版本仍固定 2.50.0，跨主版本改的是插件自身。验收方式就是先单独跑 `spotless:check`（换版本后仍 0 差异）
  再跑全量 `verify`（388+11 全绿）。**本地 Docker 资源不足时会伪装成代码问题**：这一轮第一次 verify 出现
  202 处 `ConnectException: Connection refused`，原因是 24 个用户容器 + 16.8GB 构建缓存把资源吃满，
  `docker builder prune -f` + 清理 `label=org.testcontainers=true` 残留后重跑即全绿；判定代码是否有问题前
  先看报错是不是容器起不来
- M60-1 前端构建与测试栈升级（ADR 0087）：`vite` 6.4→8.4、`@vitejs/plugin-vue` 5.2→6.1、`vitest` 2.1→5.1、
  `jsdom` 25→31，CI 的 `setup-node` 20→22（vite 8 engines 是 `^20.19.0 || >=22.12.0`）。**背景**：Dependabot 的
  `vue` / `tooling` 两组不能直接合并——`vue-router@5` 的 peer 是 `vite ^7.3.0 || ^8.0.0`，先合 #12 会 `npm ci`
  直接 ERESOLVE；而 `typescript-eslint`（8.77.0 仍如此）peer 是 `typescript >=4.8.4 <6.1.0`，**TS 7 无法与 lint
  共存**，故 `dependabot.yml` 的 npm 段对 `typescript` 加 `semver-major` ignore，分组也从 `vue`/`tooling` 改为
  `vue`（vue/`vue-*`/`@vue/*`/pinia）/ `build`（vite/vitest/`@vitejs/*`/`@vitest/*`/jsdom）/ `lint`
  （eslint/`eslint-*`/`@typescript-eslint/*`/typescript-eslint/prettier），与三层升级路线一一对应。
  vite 8 默认换 rolldown 打包，产物体积告警提示变成 `build.rolldownOptions.output.codeSplitting`（配置无需改）。
  验收：前端四项全绿（173 例、lint、format:check、build，build 2.38s）。**坑**：CI 的 `console` job 走
  `setup-node@v7`（已改 22）能过，但 `docker` job 里的 console 构建来自 `frontend-maven-plugin` 自带的
  `nodeVersion`（`yichen-pay-app/pom.xml`，原 `v20.18.1`），它不满足 vite 8 的 `^20.19.0`，镜像构建在
  `mvn -DskipTests package` 阶段直接失败（run 139 的 annotation：`buildx failed ... exit code: 1`）。
  修法是把 `nodeVersion` 升到 `v22.23.2`、`npmVersion` 到 `10.9.8`（与本地一致），**两个 node 来源
  （CI action 与 Maven 插件）必须同步改，漏一个 docker job 就红**
- M60-2 Vue 运行时与类型检查升级（ADR 0087）：`vue` 3.5.13→3.5.48、`vue-router` 4.5→5.7.6、
  `pinia` 2.3→4.1.1、`vue-tsc` 2.2→3.4.4，**零业务代码改动**。`npm ci` 现在能过是因为 M60-1 已把 vite 抬到 8
  （`vue-router@5` 的 peer 是 `vite ^7.3.0 || ^8.0.0`，M60-1 之前单独合 #12 会 ERESOLVE）；
  `pinia 4` 只移除 Vue 2 支持，本项目 store 是 setup 风格（`defineStore('auth', () => {...})`），
  `vue-router 5` 的 `createRouter` / `createWebHistory` / `beforeEach` / `:pathMatch(.*)*` 用法均未变，
  唯一实测差异是 `vue-tsc` 3.x 的类型检查无新增报错。验收：前端四项全绿（173 例、lint、format:check、build）
- M60-3 lint 工具与 TypeScript minor 升级（ADR 0087）：`eslint` 9.39→10.17、`eslint-plugin-vue` 9.33→10.14、
  `typescript` 5.6.3→5.9.3（minor，ADR 0087 只拦 major）。**坑**：`eslint-plugin-vue@10` 的 peer 是
  `vue-eslint-parser ^10.5.1`，而项目原来只有 9.x 的解析器（由 plugin-vue 9 传递带入），直接
  `npm install eslint-plugin-vue@10` 会 ERESOLVE，且**先 `npm remove` 再装**也报同样的冲突——
  必须把 `vue-eslint-parser@^10.5.1` 一起显式声明为 devDependency 才解得开。`eslint.config.js` 的
  flat config 写法（`tseslint.config(...)` + `pluginVue.configs['flat/essential']`）在 v10 语义未变，零代码改动。
  验收：前端四项全绿（173 例、lint、format:check、build）
- M61-1 账本一致性巡检定时化与告警（ADR 0088）：新增 `app.ledger.LedgerIntegrityMonitor` +
  `LedgerIntegrityProperties`（`yichen.ledger.integrity.enabled` 默认 **false**、`scan-limit` 默认 200、
  `alert-threshold` 默认 1），`@Scheduled(cron = "${yichen.ledger.integrity.cron:0 40 4 * * ?}")` 每天 04:40，
  方法内先看 `enabled` 再跑（cron 排在已有 01:30 对账 / 03:00 逾期 / 03:30 审计清理 / 04:30 逾期收口之后）。
  **扫描直接调 `ConsoleQueryRepository.ledgerIntegrity(null, limit)`，不复制 SQL**——M49 的凭证号关联与三类
  差异判定顺序是踩过坑才对的（ADR 0063「只查 SUCCEEDED 导致 checkedPayments=0」），两份实现必然漂移；
  这条依赖方向（app.ledger → app.console）是刻意接受的分层让步，ArchitectureTest 未约束 app.ledger，
  **但不要据此往 app.ledger 里继续塞 console 依赖**。指标六条：Gauge `findings` / `scanned` / `alerting` /
  `enabled`（`enabled` 用 `Gauge.builder(..., properties, p -> p.isEnabled() ? 1 : 0)`，否则关闭巡检时
  规则无法区分「没扫到」与「没启用」）、Counter `runs` / `findings.detected{issue}` / `alerts`；
  `findings` 必须与 `scanned` 一起读，`scanned=0` 时 `findings=0` 不是健康信号。告警沿用
  `WebhookBacklogMonitor` 的状态切换模式（进入 WARN + `alerts++`、恢复 INFO、持续只 DEBUG）；
  `findings.detected` 按 issue 打 tag（补账 vs 查改数是两种处置）。**只发现不处置**：不补账、不开工单、
  不写审计、不改单据状态。`scan-limit` 用私有 `clampLimit` 收进 1..1000（不能复用
  `ConsoleSupport.pageSize`，那是 1..100），**0 会让 SQL 空扫并静默变成「健康」**。
  `deploy/observability/alerts.yml` 补 `YichenLedgerIntegrityFindings`（critical，`enabled==1 and findings>0`
  持续 30m）与 `YichenLedgerIntegrityBlind`（warning，`enabled==1 and scanned==0` 持续 26h），
  `docs/operations.md` 补指标表与处置行。测试 `LedgerIntegrityMonitorIntegrationTest` 5 例
  （健康巡检 scanned=1/findings=0、告警只在切换时累加且恢复归零、limit=0 被收进 1、阈值放宽到 2 不告警、
  开关关闭时 `scheduledCheck()` 不执行）；**`findings.detected` 跨用例共用同一 registry，只能断言增量**
  （`detectedBefore + 1`）；基类每个方法前已全量 truncate，`@BeforeEach` 不要重复 UPDATE 残留单据，
  只需复位 properties 并空跑一次 `checkOnce()` 清掉上一轮的告警状态。
- M61-2 巡检补「孤儿凭证」方向（ADR 0089）：M49 的巡检**从业务单出发**，结构上查不到反向——
  `payment_order` 被误删而凭证 `JE-PAY-<单号>` 还在时，单据列表、对账、运营总览、M61-1 的定时巡检
  全部一致地「看起来正常」，账本里却多出一笔钱。新增 `LedgerIntegrityIssue.ORPHAN_ENTRY`（**排第四**：
  前三条的顺序约束只作用于单据侧，孤儿是独立的反向扫描，放末尾不动前三个位置也就稳住了 `byIssue` 的数组顺序），
  `ConsoleQueryRepository.orphanEntryFindings` 从 `journal_entry` 出发、`substring(entry_no FROM 偏移)` 剥出单号、
  `LEFT JOIN` 支付单/退款单，业务单 `IS NULL` 即孤儿；偏移由 `PaymentPosting` 前缀常量算出。
  **踩坑：偏移量不能用 text block `+` 拼接**——text block 吃掉行尾空格，`FROM ` 与数字粘成 `FROM8`
  直接 `syntax error at or near "FROM8"`（8 个既有用例一起 500）；改用 `.formatted(payOffset, refundOffset)`
  的 `%1$d` / `%2$d`。偏移量也不要做成绑定参数：PostgreSQL 在 `substring` 位置推断不出参数类型。
  **孤儿不参与商户切片**：凭证没有 `merchant_id`，`merchantId != null` 时直接返回空，绝不把全平台孤儿
  塞进某个商户视图（控制台端点与运营总览的管理员视图都传 `null`，能看到）。`LedgerIntegrityView` 加
  `checkedEntries`（匹配凭证号前缀的凭证条数）——只报孤儿数不给分母就分不清「没有孤儿」和「没扫凭证」。
  差异行 `expectedAmountMinor = 0`（单据不存在）、`actualAmountMinor` 为凭证借方合计，方向与 `MISSING_ENTRY`
  相反，前端一眼可辨；`merchantId` 为 `null`。前端 `LedgerIntegrityView.vue`：`ISSUES` / `ISSUE_META` 同步加
  第四项（查不到 key 会退化成英文枚举名 + 无配色，是静默降级，必须一起改），数字区加「已巡检凭证」，
  **孤儿行只渲染纯文本单号不给链接**（单号指向的单据不存在，点进去必然 404），表头「单据创建时间」改「创建时间」。
  `LedgerIntegrityMonitor` 的 `detectedByIssue` 改为遍历 `LedgerIntegrityIssue.values()` 而不是写死三类，
  否则新枚举不会进指标。测试：`LedgerIntegrityIntegrationTest` 10 例（新增支付单被删 → 孤儿且方向相反、
  退款单被删 → 孤儿且不能被同时算成缺失；原第一例 buckets 断言 3 → 4）、`LedgerIntegrityView.spec.ts` 7 例
  （新增孤儿行无链接无跳转）；前端 174 例全绿。
- M61-3 全账试算平衡与科目净额（ADR 0090）：M49 与 M61-2 都只看**最近 N 条**，一张三个月前被改坏的分录
  不在窗口里、也不让任何单据状态异常，就此成为盲区。补一条不依赖单号规则、不依赖窗口、不需要业务外键的
  算术校验：**全表借方合计必须等于全表贷方合计**（逐币种）。`GET /api/console/billing/ledger-trial-balance?limit=`
  （`PLATFORM_ADMIN`，与巡检同权限），`ConsoleQueryRepository.ledgerTrialBalance` 四条 SQL：全表
  `journal_entry` / `journal_line` 条数、按 `currency` 的借贷合计、全表借贷不等的凭证（`GROUP BY je.entry_no`
  + `HAVING`，与窗口无关）、按 `(account_code, currency)` 的借贷合计。**按币种分组不可省**：`amount_minor`
  跨币种相加是错的，`journal_line` 没有汇率表也不做折算，每个币种各自平衡。**科目净额就是余额**——
  1101 借减贷为应收未结算、2201 贷减借为应付商户，两者互为相反数是正常的，所以科目级只展示不断言
  （资产类借贷相等反而说明记错）。**空凭证不算不平**：`LEFT JOIN` 后零分录凭证是 `0 = 0`，它的问题是
  「单据金额对不上 0」，归 `AMOUNT_MISMATCH` / `ORPHAN_ENTRY`，试算平衡只回答算术自洽不重复报。
  科目中文名走 `ChartOfAccounts` 常量映射，未知编码给 `null`、前端回落显示编码，新增科目不必改 SQL。
  前端并入 `/billing/ledger-integrity` 页（不新增路由与菜单）：首屏 `Promise.all` 并发拉两个接口，
  区间块给全表凭证/分录、逐币种借贷与差额（非 0 标红）、不平凭证数，下面两张表分别是科目净额与不平凭证明细。
  **`limit` 语义不同**：巡检的 `limit` 是扫描窗口，这里的 `limit` 只限制不平凭证明细条数，聚合结果与之无关，
  所以刻意拆成两个端点而不是给同一个 `limit` 两种含义。测试：`LedgerTrialBalanceIntegrationTest` 6 例
  （空账零值、支付退款后借贷相等且科目净额互为相反数、删贷方分录后全表不平衡、**窗口外的坏凭证巡检看不到
  而试算平衡能看到**、未知科目名为 null、未登录 401）、`LedgerIntegrityView.spec.ts` 10 例（新增试算平衡
  数字与科目净额、不平衡标红与明细、未知科目回落）；后端 395 → 401 例、前端 174 → 177 例。
- M61-4 商户待结算净额（ADR 0091）：试算平衡给的是全平台净额，但账本没有商户维度
  （`journal_line` / `journal_entry` 都没有 `merchant_id`），回答不了「这 12 万欠的是谁」。商户信息其实
  已经存在，只是没连起来：凭证号 → 单号 → `payment_order.merchant_id`。`GET /api/console/billing/merchant-balances?limit=`
  （`PLATFORM_ADMIN`，同巡检/试算平衡），`ConsoleQueryRepository.merchantBalances` 一条 SQL：
  `WITH tagged` 按前缀拆出 `(is_payment, order_id)`、`WITH attributed` 把支付链直连 `payment_order`、
  退款链走 `refund_order → payment_order`（**`refund_order` 没有 `merchant_id`，也不该加**：退款必然依附
  支付单，冗余一份商户一旦支付单归属变了就自相矛盾），再按 `(merchant_id, currency)` 聚合。
  **只取 `2201` 一条分录链**——每张凭证在该科目恰好一行，取两个科目会翻倍；收/退款按 `is_payment`
  区分而不是看借贷方向（方向是记账细节，单据种类才是业务语义）。一行给收款、退款、净额、凭证数：
  只给净额会丢掉「大进大出」与「几乎没量」的区别。**孤儿凭证归不了商户**（`LEFT JOIN` 出 `NULL` 直接排除），
  所以各行净额之和可能小于全表 `2201` 净额，差额正好是孤儿——页面必须写这句话，否则两个页签对不上会被当 bug。
  **不拆 1101 / 2201**：按记账规则同额对冲，两者必然相等，不等就是单边凭证，已由 `UNBALANCED_ENTRY` 与
  全表不平衡报出，再报一次是噪声。`ORDER BY abs(net) DESC` 是为排优先级；`limit` 截断用内存 `subList`
  （商户 × 币种行数很小，比再跑一遍全表聚合去数商户更省），`checkedMerchants` 不受 `limit` 影响。
  前端并入 `/billing/ledger-integrity` 页第三块（不新增路由），`Promise.all` 改三路并发；
  **差异表的商户列就地显示该商户净额**，用 `Map`（`merchantId|currency`）在客户端 join，查不到显示
  「待结算未知」而不是 0——0 与「不知道」在运营语境里是两件事。测试：`MerchantBalanceIntegrationTest` 6 例
  （空账、收款减退款与凭证数、孤儿不计入、「按净值倒序 + limit 只截行不影响商户计数」、退款沿原支付单
  归属不落到默认商户、未登录 401）、`LedgerIntegrityView.spec.ts` 12 例；后端 401 → 407 例、前端 177 → 179 例。
  **踩坑**：`fk_payment_merchant` 让「商户被删除」造不出来，原本想测的「名称为空」用例改成了
  「退款归属原商户」——`merchantName` 仍按可空建模（只读投影不该依赖另一张表的约束保证自己非空）。
- M64-2 月度对账单（ADR 0100）：月报是查询，商户月底发给财务的单据不能变，所以把该月口径冻结成快照。
  一张单据 = 商户 + 币种 + 月份，`settlement_month_statement` + `_item` 两张只增不改表（V33，含
  `ck_settlement_month_statement_net/_range/_counts` 三条约束与两条 `(merchant_id, generated_at DESC)` 索引）。
  **口径不复制**：把 M64-1 写在 `ConsoleQueryRepository` 的 `settlementMonthly` / `monthlyUnion` / `monthlyWhere`
  （108 行）整体抽成 `app.settlement.SettlementMonthlyQuery`（`@Repository`，`report(...)` 返回
  `Report`/`Bucket`/`Event` 领域 record），月报控制器改为注入它 + 新增 `toView(...)` 映射——月报与对账单
  共用一段 SQL，不会各算一套。七条决策：①**事件指纹幂等** =（事件数, 出账合计, 冲红合计），`findByFingerprint`
  命中则返回既有那份，数字变了才补发；②该月该币种没有净额 > 0 的批次时 409（`SettlementRejectedException`），
  不出全零空单；③明细一行一条事件（方向、批次、批次状态、期间、净额、出账/冲红凭证号、发生时间），
  排序按发生时间；④CSV 逐行冗余 + BOM，与批次对账单同规矩；⑤`authenticated` + `tenantScope`，商户用户请求体里的
  `merchantId` 被忽略、管理员**必须显式传否则 400**，`merchantExists` 不存在 404，越权与不存在统一 404，
  生成写审计 `SETTLEMENT_MONTH_STATEMENT`（历史与详情只读不写）；⑥`month` 必填（`YearMonth.parse` 失败 400），
  不默认当前月；⑦**不做结账锁月**，只保证已发出的那份不变。端点：`POST`/`GET
  /api/console/settlements/monthly/statements`、`GET /api/console/month-statements/{id}`、
  `GET /api/console/month-statements/{id}/export.csv`——`month-statements` 前缀刻意避开批次对账单的
  `/statements/{id}`。`ConsoleSecurityConfig` **无需改动**（`/api/console/**` 已是 `authenticated`，
  且 POST `/settlements/monthly/statements` 不匹配 `/settlements/*/settle` 等单段通配）。前端在结算页月报抽屉
  底部加「月度对账单」小节：币种下拉（选项来自当月桶，`allow-create` 兜底）、生成按钮、历史表（单据号/月份/
  币种/净额/事件/商户/生成时间/CSV），`loadMonthly` 里顺带拉历史并把币种默认成当月第一个桶。
  **踩坑**：①`SettlementMonthStatementIntegrationTest` 的 CSV 断言最初对全部行 `allMatch`，被表头命中，
  改 `.skip(1)`；②`unique(String)` 不能在子类再私有定义（父类 `SettlementDiffGateSupport` 已有 package-private
  同名方法，编译报「正在尝试分配更低的访问权限」）；③前端 `downloadStatement` 与批次对账单的同名函数冲突
  （`Identifier has already been declared`），月度那份改名 `downloadMonthStatement`；④openapi 手工改完必须
  `yaml.safe_load` 验证，`paths` 从 99 → 102（`monthly/statements` 的 POST 与 GET 共用一条路径）。
  测试：`SettlementMonthStatementIntegrationTest` 6 例（按商户+币种出单与 CSV、出单即冻结+补发、指纹幂等、
  空月份 409、商户切片/400/401、跨月冲红各归各月）+ `SettlementListView.spec.ts` 3 例；后端 451 → 457 例、
  前端 200 → 203 例
- M64-1 结算月报（ADR 0099）：结算一直是「一批一单」，商户月底要的却是「这个月总共结了多少、含哪几批、
  有没有退回来的」，以前只能一批一批下 CSV 手工加。做法是**纯查询**，不新增表、不落快照、不改结算链：
  `GET /api/console/settlements/monthly?month=YYYY-MM` 与 `/monthly/export.csv` 两条路径，月份缺省取
  当前月（按 `yichen.reconciliation.zone`），`YearMonth.parse` 失败 400、`limit` 默认 200 上限 1000。
  口径七条：①**不落快照**——对账单是凭证必须冻结，月报是「现在看是什么样」，落快照会出现「同一月两份不一样，
  哪份算数」，真要锁死得做结账锁月，本组件不做；②**按资金发生时间归月**，出账计 `settled_at`、冲红计
  `reversed_at`，`netMinor = settledMinor - reversedMinor`，跨月冲红让同一批次在两个月各出现一次（方向相反）；
  ③**只统计净额 > 0**（净额 0 不产生凭证，同 ADR 0094 口径）；④月份边界取 `yichen.reconciliation.zone`，
  UTC 会让上海 00:00–08:00 的出账掉到上月；⑤币种各自汇总不折算（同 ADR 0056/0090）；⑥CSV 与对账单同规矩
  （一行一条事件、元信息逐行冗余、最小货币单位、UTF-8 BOM）；⑦`authenticated` + `tenantScope`、商户不存在 404、
  只读不写审计。实现上 `ConsoleQueryRepository.settlementMonthly` 用两条 `UNION ALL` 分支（出账 / 冲红）加外层
  聚合，`totals` 单独查一次因此在 `limit` 截断事件后仍然完整；控制器靠「字面量优先于路径变量」压过
  `/settlements/{batchId}`——**不能改写成 `/settlements/{month}`**，否则批次详情会被月报抢走。
  **踩坑**：①文本块 `+` 拼接吃到行尾换行，SQL 变成 `0UNION ALL`，报 `trailing junk after numeric literal`，
  改成显式 `settle + where + "\n" + reverse + where`；②币种桶按 `currency` 升序（CNY 在 USD 前），想断言
  USD 第一会失败；③默认商户名是「默认商户」不是测试里随手写的名字；④前端 spec 里 `ElDatePicker` 内部也有
  `ElInput`，判断「商户输入框不存在」要按占位文案而不是组件计数。测试 `SettlementMonthlyReportIntegrationTest`
  5 例（当月按币种分桶 + 事件流 + CSV BOM、跨月冲红各归各月且当月净额为负、零额批次不进、按商户切片 +
  404 + 未登录 401、月份边界按上海时区算），前端 `SettlementListView.spec.ts` +4（月报抽屉按币种汇总与方向、
  换月与商户收窄、下载 CSV、批次号进详情）；后端 446 → 451 例、前端 196 → 200 例，openapi `paths` 97 → 99。
- M63-3 结算差异的事后复核（ADR 0098）：闸门只管按下 `settle` 那一刻，日终对账补跑、渠道流水晚到、
  闸门被降级成告警时出的账，钱已经在商户手里，事后没有任何地方会提。做法是挂进既有的账本一致性巡检，
  新增 `LedgerIntegrityIssue.SETTLED_WITH_DIFFS`（**排在枚举最后**，前四类顺序与 `byIssue` 数组位置一律不动，
  否则控制台分桶顺序与既有断言全乱），复用定时、指标（monitor 遍历枚举自动建 counter，新加值不用改采集）、
  告警与控制台的按商户过滤。判定口径与闸门一字不差（同商户、币种相同或明细没记币种、
  `biz_date ∈ [periodStart, periodEnd)`、只数 `OPEN`），差异数用 `LATERAL` 子查询现算、不落库——工单关掉
  下一轮巡检它自己就消失，落库反而要维护状态。`ConsoleViews.LedgerIntegrityFinding` 加可选 `detail`
  （金额类为 null，本类写「N 条未闭合差异（LOCAL_ONLY,AMOUNT_MISMATCH）」），`expected/actual` 保持既有语义
  （应记净额 / 凭证借方合计），两列相等不代表漏报：这一类不是「账记错了」，是「钱付了、数没核干净」。
  只报 `SETTLED`：`REVERSED` 的钱已经冲回，再报就是永远消不掉的噪音；`DRAFT`/`CONFIRMED` 闸门按设计不拦，
  也就不在事后名单里。与金额类差异并存时**不合并**——处置动作不同，一个要补账，一个要回去关差异或追渠道退款。
  `settledWithDiffFindings` 的 `where` 拼 `" WHERE sb.status = 'SETTLED'"` 且商户分支尾随空格
  （text block 拼接吃行尾空格的 `merchantIdGROUP` 坑，本组件又踩了一次）。
- M63-2 出账前的对账差异闸门（ADR 0097）：M62 的结算闭环只保证「账本内部一致」，与对账线零耦合——
  一个业务日明明有 `LOCAL_ONLY` / `AMOUNT_MISMATCH` 的工单开着，照样能生成、确认、出账，把钱划出去，
  而错了只能冲红：账能冲回来，钱已经在商户手里。闸门只设在 `settle`（生成只是圈凭证、确认是商户自助，
  都不动钱）；判定一条 SQL：`recon_diff_ticket` join `recon_item`（`merchant_id` = 批次商户、
  `currency` 相同**或明细没记币种**）join `recon_batch`（`biz_date ∈ [periodStart, periodEnd)`）、
  只数 `OPEN`；有差异则 409 并在报文里带条数与类型分布，`yichen.settlement.require-clean-reconciliation`
  默认 `true`，配成 `false` 只记 WARN 并放行（渠道长期挂账这类差异关不掉，硬拦会把人逼去改库；
  放行只能靠审计对齐）。详情响应加 `blockers`（`openDiffTickets` / `diffTypes` / `enforced`），
  控制台抽屉直接红字提示，不让运营按了按钮才知道。新增 `SettlementDiffGate`（只读计数端口）+
  `JdbcSettlementDiffGate` + `SettlementDiffPolicy`（策略单独成 bean，出账用例与详情视图读同一个开关，
  不各读一遍配置各写一个默认值）；`SettlementApplicationServiceImpl` 构造器多两个依赖（现有测试都是
  Spring 装配，不涉及手写构造）。**坑**：`recon_diff_ticket` 没有商户与币种，必须 join 到 `recon_item` 才切得动；
  `Date.valueOf(...)` 绑 `biz_date`（`LocalDate` 直接绑过不了）。测试 `SettlementDiffGateIntegrationTest` 4 例 +
  `SettlementDiffAdvisoryIntegrationTest` 1 例（两个上下文共用一个抽象基类造数，避免复制登录/CSRF 那套辅助）+
  前端 +2（195 例）；openapi 新增 `SettlementBlockerView` 并给 `SettlementDetailView` 加必填 `blockers`
  （paths 仍 97）；设计取舍见 `docs/adr/0097-settlement-diff-gate.md`
- M63-1 结算对账单（ADR 0096）：M62 把结算做成闭环（生成 → 确认 → 出账 → 冲红 → 重生成），但最后一米是空的——
  运营算完账还得手工整理一份发给商户核对。批次本身当不了对账单：它会被冲红、同区间会重新生成、作废会释放明细，
  下载时实时读会让商户手里的旧文件「自己变了」。所以**对账单是快照**：`settlement_statement` +
  `settlement_statement_item` 两张只增不改的表（没有 update/delete 路径），生成时把批次头（金额、**生成时刻的状态**、
  结算/冲红凭证号）与逐笔明细整份复制。五条决策：①只允许 `CONFIRMED`/`SETTLED`/`REVERSED`，`DRAFT` 的数还会变、
  `VOID` 已作废，都 409；②一个批次可生成多份（补发），每份独立，旧的不作废；③CSV 一行一条明细、元信息逐行冗余
  （两段式在 Excel 里列不对齐、脚本要先跳行），金额保持最小货币单位正数、方向交给 `明细类型`，带 UTF-8 BOM；
  ④全部端点 `authenticated` + `tenantScope`，越权与不存在统一 404（对账单不动钱，不需要出账那一档权限），
  生成写审计 `SETTLEMENT_STATEMENT`；⑤单号 `SS-` + 8 位随机串，同 `STL-` 不把业务含义压进主键。商户名不进快照
  （归属以 `merchantId` 为准），视图里实时取。新增 `ConsoleSettlementStatementController`（必须在
  `OpenApiContractTest` 硬编码清单里登记，否则契约测试直接失败）；`ConsoleViews` 加三个视图 record。
  **坑**：`JdbcClient` 绑定 `Instant` 会抛「无法推测实例 java.time.Instant 的 SQL 类型」，必须 `Timestamp.from(...)`。
  测试 `SettlementStatementIntegrationTest` 5 例（快照字段与行号、冲红后旧快照不变新快照 REVERSED、CSV BOM 与逐行
  元信息、DRAFT/VOID 409、商户自助与越权 404 与未登录 401）+ 前端 +2（193 例）；openapi paths 94 → 97；
  设计取舍见 `docs/adr/0096-settlement-statement.md`
- M62-4 结算冲红（ADR 0095）：M62-2 把 `SETTLED` 定成「不许作废」，于是金额错了巡检能报、系统内却没有纠错路径
  （ADR 0093/0094 的已知限制）。账务标准做法是**冲红**：不改历史分录，另写一张反向凭证抵消，然后重新生成批次再出账。
  七条决策：①反向凭证用**独立前缀** `JE-UNSETTLE-<批次号>`，绝不复用 `JE-SETTLE-`——否则巡检剥出 `RV-<批次号>`
  会把商户净额算错、还给孤儿扫描造两条假孤儿；②借 `1101` / 贷 `2201`，金额固定取批次净额，请求体只有原因，
  冲掉多少必须等于当初付了多少；③`SETTLED → REVERSED` 是唯一迁移且 `REVERSED` 也是终态（一张凭证只能冲一次），
  原因必填 1–200 字（`reversal_reason`，与作废原因同取舍）；④冲红释放明细（`released_at`）并让
  `uk_settlement_period` 排除 `REVERSED`，同区间可重新生成；⑤`merchantBalances` 的 `settled` 改成
  **结算类凭证「借方合计 - 贷方合计」**，一个表达式同时吃掉出账与冲红，不必为冲红写第二个分支；⑥巡检覆盖面从
  `SETTLED` 扩到 `SETTLED`+`REVERSED`（原结算凭证仍在账上要验），`REVERSED` 且有反向凭证的再单独验反向凭证，
  孤儿扫描加第四段 `JE-UNSETTLE-`（`LEFT JOIN settlement_batch ON sb.id = 剥出批次号 AND sb.reversal_entry_no = je.entry_no`），
  `settle_count` 计入两种前缀；⑦冲红仅 `PLATFORM_ADMIN`（与出账同权限，动钱）。零净额批次出账本来无凭证，冲红也不产凭证、
  只转状态。**领域校验顺序**：`SettlementBatch.reverse` 先判状态机再判参数，否则对 `DRAFT` 冲红会抛
  `IllegalArgumentException`（凭证号校验先命中）而不是 `IllegalStateTransitionException`。`SettlementBatch.restore`
  扩到 18 参（`reversedAt` / `reversalEntryNo` / `reversalReason`）。测试 core 5 例 + ledger 2 例（现 5）+
  `SettlementReversalIntegrationTest` 5 例 + 巡检测试 +3（反向凭证被改/被删/伪造孤儿）+ 前端 +2（191 例）；
  openapi paths 93 → 94；设计取舍见 `docs/adr/0095-settlement-reversal.md`
- M62-3 结算链进巡检（ADR 0094）：巡检此前只覆盖 `JE-PAY-` / `JE-REFUND-`，出账凭证与批次净额是否一致没有任何
  自动比对（M62-2 的已知限制），而这是账本唯一「钱真流出去了」的链路。**只加第三条链、不新增差异类型**：
  `SETTLEMENT` 复用既有四类，`LedgerIntegrityIssue` 与 `byIssue` 四桶顺序零改动，只把 `orderType` 扩成三值。
  覆盖面只算 `status='SETTLED' AND paid_minor - refunded_minor > 0`——`DRAFT`/`CONFIRMED` 没动钱、零额批次按
  设计无凭证（ADR 0093 决策 5），扫进来会制造永远抹不掉的 `MISSING_ENTRY`；`expected` 取**批次净额**而不是
  同商户 2201 余额差（余额差会混入同商户其他期间的凭证，永远对不上单一批次）。孤儿扫描加第三段 `UNION ALL`
  （`JE-SETTLE-` 剥批次号后 `LEFT JOIN settlement_batch`，偏移量由 `SettlementPosting.PAYOUT_ENTRY_PREFIX`
  用 `formatted` 填入），`settle_count` 并入 `checkedEntries`。`ConsoleViews.LedgerIntegrityView` 新增
  `checkedSettlements`；前端巡检页加「已巡检结算批次」卡片，差异行 `SETTLEMENT` 标签为「结算」、点击只跳
  `/settlements` 列表页（批次没有独立详情路由，详情是列表里的抽屉）；openapi 同步三处，paths 仍 93。
  **坑**：拼接 `WHERE ... > 0` 与以换行开头的 `GROUP BY` 文本块时必须留行尾空格，否则粘成 `0GROUP BY`
  直接 500（本次 13 个巡检测试全红都是它）；`checked*` 断言别数全局，同容器里别的类留下的批次会让数字漂，
  按自己造的批次 id 在 findings 里定位。测试 `LedgerSettlementIntegrityIntegrationTest` 5 例 + 前端 +1；
  设计取舍见 `docs/adr/0094-settlement-ledger-integrity.md`
- M62-2 结算出账（ADR 0093）：账本第一次**真实减少负债与资产**，所以全部取舍都以「错了能不能看出来、
  会不会付两遍」为准。出账记**借 `2201` 商户待结算 / 贷 `1101` 渠道应收**——钱一直在渠道账户里，`1101`
  就是那笔钱的资产科目，**不新设 `1002 银行存款`**（多设科目只是让同一笔钱在两个资产科目间倒一次手）。
  凭证号 `JE-SETTLE-<批次号>` 由批次号推导（同 `JE-PAY-`/`JE-REFUND-` 的幂等思路），批次表加
  `uk_settlement_entry_no`（部分唯一）挡「两个批次共用一张凭证」；重复出账**靠状态机 409**，索引只是最后一道防线。
  `Flyway V30` 给 `settlement_batch` 加 `settled_at` / `journal_entry_no`，重建 `ck_settlement_status` 多一态
  `SETTLED`，并加 `ck_settlement_settled`（已结算必有时间、未结算两个字段皆空）。状态机 `CONFIRMED → SETTLED`，
  **`SETTLED` 是终态、不许作废**（钱已划走，改数走冲红而不是假装没发生）；`DRAFT` 直接出账等于跳过运营确认，409。
  **不调用渠道打款**：钱由运营线下划出，回来点出账登记，所以请求体为空、金额固定取批次净额（要改就作废重生成，
  让「实际付了多少」与「当时确认了多少」永远是同一个数）。**负净额不出账**（409，批次留 `CONFIRMED` 等人工冲抵，
  静默置已结算会让账上少一笔应收）；**净额为零出账但不写凭证**（`settled_at` 有值、`journal_entry_no` 为空，
  凭证不允许零金额分录）。**商户净额投影必须扣已出账**：M61-4 原本 `payable = 收款 - 退款`，出账后不扣会把同一笔钱
  同时算成「已付」与「还欠着」，运营照着再付一遍——所以 `merchantBalances` 的 `tagged` 加 `JE-SETTLE-` 前缀分支、
  `kind` 改成三值、结算凭证剥批次号后 `LEFT JOIN settlement_batch` 取商户（结算凭证没有业务单），
  `MerchantBalanceRow` 加 `settledMinor`、`payable = paid - refunded - settled`。出账仅 `PLATFORM_ADMIN`
  （确认是商户自助不动钱，出账动余额，与生成/作废同档）。前端结算页加「出账」（仅 `CONFIRMED` 行）、
  `SETTLED` 行不再给作废按钮、抽屉展示出账时间与结算凭证；巡检页净额表加「已出账」列。
  测试 `SettlementPayoutIntegrationTest` 5 例（凭证借贷科目与金额 + 净额归零、DRAFT/重复出账 409、负净额 409 且状态不变、
  零额无凭证、商户 403 / 未登录 401）+ ledger `SettlementPostingTest` 3 例 + 前端 `SettlementListView.spec.ts` +3。
  **踩坑**：未登录用例必须先取 CSRF **并带上 csrf 响应下发的 Cookie**，只带 `X-XSRF-TOKEN` 头会被 CSRF 拦成 403
  （只取 token 不带 cookie 同样 403），带全才看得到 401。
- M62-1 结算批次（ADR 0092）：M61-4 让运营看见了「欠多少」，但那是一次查询，不是单据——没有固定下来、
  可追溯的凭证集合，就不敢往外付钱。M62 是账本第一次「往外走」，所以**本步骤刻意只单据化，不动钱**：
  不写凭证、不改 `2201` 余额、不打款。`settlement_batch`（头）+ `settlement_item`（逐凭证，`entry_no` 指向
  `journal_entry`）两张表（Flyway `V29`）；`core.settlement.SettlementBatch` 的净额是 `paid - refunded`
  **派生值不落库**（三个数分别存就有三种互相不一致的可能），`SettlementStatus` 只到 `DRAFT → CONFIRMED`、
  `DRAFT|CONFIRMED → VOID`（`CONFIRMED` 是「这批数运营认了」，是运营确认与资金动作之间的分界线，M62-2 的出账
  只允许从它发起）。**`settlement_item.entry_no` 的部分唯一索引（`WHERE released_at IS NULL`）是「同一笔钱
  不能付两遍」的物理保证**——唯一性放在 `entry_no` 而不是 `(batch_id, entry_no)`；生成时冲突一律 409 并列出
  占用凭证号，**不静默跳过**（跳过让批次金额小于商户预期，而响应是成功的）。作废是状态不删明细（原因必填、
  记审计），但把该批明细打上 `released_at` 释放凭证，同区间可重新生成；`uk_settlement_period` 也是部分唯一
  索引（`WHERE status <> 'VOID'`），否则区间选错就再也修不回来。**期间用业务日半开区间** `[periodStart, periodEnd)`
  按 `yichen.reconciliation.zone` 换算，与日终对账同口径（瞬时会让同一句话在两个人手里算出不同结果）；
  **净额可为负**（退款按凭证发生时间归期），禁止负额会逼运营造「凑单」。候选凭证沿用 M61-4 的归属链路
  （凭证号前缀 → 单号 → `payment_order.merchant_id`，退款经 `refund_order → payment_order`），
  仓储只管瞬时区间、业务日换算留在应用层。端点挂在 `/api/console/settlements`（**刻意不挂 `/billing/**`**，
  躲开那组 `PLATFORM_ADMIN` 规则，ADR 0045/0062 的坑）：列表/详情/确认对商户开放并按 `tenantScope` 切片
  （确认不扣钱，越权 404），生成与作废仅 `PLATFORM_ADMIN`，三个动作分别写 `SETTLEMENT_GENERATE` /
  `SETTLEMENT_CONFIRM` / `SETTLEMENT_VOID` 审计。前端新增 `/settlements` 页与「结算」菜单：列表给收款/退款/
  净额（负值标红）/凭证数/状态，点批次号开抽屉看逐凭证明细并明确提示「未产生出账凭证」，生成对话框按业务日
  填区间。测试：`SettlementBatchIntegrationTest` 7 例（汇总与明细、空区间 409 与重复生成 409、负净额、
  重复确认 400、作废释放后重新生成且旧批次明细仍在、商户切片与越权 404 且商户不能生成、未登录 401）、
  `SettlementListView.spec.ts` 6 例；后端 407 → 414 例、前端 179 → 185 例。
  **踩坑**：①可空过滤参数写成 `:p IS NULL` 会让 PostgreSQL 无法推断类型（`could not determine data type`），
  未传条件时直接 500，必须 `CAST(:p AS VARCHAR)`；②`uk_settlement_period` 一开始没加 `WHERE status <> 'VOID'`，
  作废后重生成撞唯一索引——「作废要能重新生成」必须在索引层面表达。
- M57-3 差异工单的处置留痕：`recon_diff_ticket` 加 `resolved_by` / `resolved_at`（Flyway `V28`），**与
  `updated_at` 解耦**——`updated_at` 是「这行最后被改」，补写备注也会推后它（ADR 0039 在订阅上踩过），拿它当
  处置时间会把「补了一句话」读成「刚处理完」。**迁移从 `audit_log` 回填历史处理人**：
  `target_type='RECON_TICKET' AND action='RECON_TICKET_RESOLVE'` 按 `ORDER BY a.id LIMIT 1` 取最早一条
  （首次处理的才是「谁处理的」），`resolved_at` 用 `updated_at` 近似；审计可能已被保留期任务清掉
  （ADR 0026），回填不到保持 `NULL`，前端显示「历史工单」而不是造假时间。写入只发生在 `resolveTicket` 的
  `OPEN → RESOLVED` 那一次（SQL 带 `WHERE status='OPEN'`，重复处理幂等不改写留痕）。操作人由调用方传入：
  `ReconciliationService` 加 `resolveTicket(String, String, String operator)` /
  `resolveTickets(List<String>, String, String operator)`，原签名变 default 委托 `api`；控制台传
  `authentication.getName()`，空值存 `NULL` 而非字符串 `unknown`。列表加 `resolvedBy` **精确等值**筛选
  （不做 LIKE，`zhang` 不该命中 `zhangwei`），`ConsoleQueryRepository.listReconTickets` 加参数与
  `AND t.resolved_by = :resolvedBy`；**列表与详情两处 SELECT 与 rowMapper 都要加两列**（首版只改了带
  `"""` 结尾的列表 SQL，详情接口 500、`ReconTicketDetailIntegrationTest` 5 例失败）。
  `openapi.yaml` 的 `paths` 仍 84，`ReconTicketRow` 加两字段 + 列表加 `resolvedBy` 参数。
  测试：`ReconTicketResolutionTrailIntegrationTest` 4 例（控制台写处理人与时间 + 列表按处理人筛、重复处理
  幂等不改写、批量同一操作人、开放 API 记 `api`）、`ConsoleIntegrationTest.adminResolvesTicketIdempotently`
  补 `resolvedBy=admin` 与两种筛选断言；`ReconciliationSchedulerTest` 两个匿名桩补新抽象方法（不加编译不过）。
  前端：工单列表加「处置」列（处理人 + 时间两行）与按处理人筛选输入框，详情页「工单概览」加处理人/处置时间；
  spec +4 例（列表渲染处置列、筛选把 `resolvedBy` 传给接口、详情展示处理人、历史工单标注）。
  设计取舍见 `docs/adr/0081-recon-ticket-resolution-trail.md`
- M57-2 重跑对比的历史留痕：新增只增不改的 `recon_rerun_log`（Flyway `V27`），字段
  `previous_batch_id` / `new_batch_id` / `biz_date` / `provider` / `previous_diff_count` / `diff_count` /
  `closed_count` / `opened_count` / `changed_count` / `unchanged_count` / `truncated` / `operator` /
  `created_at`。**两个批次号都不加外键**：旧批次在本次重跑里被删、新批次下次重跑也会被删，加 FK 要么挡住
  删除、要么级联把日志清掉；它们可能指向已不存在的批次，这是设计前提。**只存计数不存明细**（明细快照会变成
  可能与当前批次不一致的历史，ADR 0079 已论证）。写入点在 `ReconciliationServiceImpl.rerunBatch` 内，与删除/
  复算同一事务：成功必有一条、失败一条都没有。`ReconciliationService` 加 `rerunBatch(String, String operator)`
  与 `rerunLogs(LocalDate, int)`，原 `rerunBatch(String)` 变 default 方法委托 `api`（开放 API 无用户身份，
  控制台传 `authentication.getName()`）。查询按业务日而非批次：`GET /api/console/reconciliation/rerun-logs`
  （`bizDate` 必填、`limit` 默认 20 夹到 1..200），`JdbcReconciliationRepository.findRerunLogs` 按
  `created_at DESC, id DESC` 排序；`ConsoleSecurityConfig` 把 `rerun-logs` 与 `statements` 并列为
  `PLATFORM_ADMIN`（漏了就会落到 `/api/console/**` 的 `authenticated()`，商户能看全平台重跑历史）。
  `openapi.yaml` 的 `paths` 从 83 变 84，新增 `ReconRerunLog` schema。前端 `ReconciliationDetailView` 在工单区
  之后加「重跑记录」小节（仅 `auth.isAdmin`），`load()` 末尾 `await loadRerunLogs()`，读失败静默退化为空表
  （辅助信息不该让批次本体报错）。测试：`ReconRerunLogIntegrationTest` 4 例（计数与对比一致 + 操作人、
  同日两次倒序且旧批次确实已删、开放 API 记 `api` 且其它业务日为空、`limit` 夹取与 `bizDate` 空拒绝）、
  `ConsoleIntegrationTest` 3 处（管理员查得到 `previousBatchId`/`newBatchId`/`operator=admin`、商户 403、
  未登录 401；`seed()` 加 `DELETE FROM recon_rerun_log`）；前端 `ReconciliationDetailView.spec.ts` 从 2 例
  增至 4 例。设计取舍见 `docs/adr/0080-recon-rerun-log.md`
- M57-1 对账批次重跑前的差异对比：`rerunBatch` 在删旧批次**之前**把 `recon_item` 读成内存快照
  （`findItems(batchId, null)`，含 `MATCHED`），复算后再读新批次，按 `kind|bizNo` 对齐切出四组：
  `closed`（旧差异 → `MATCHED`，或该项已不存在给 `toDiffType=null`）、`opened`（`fromDiffType` 为 `null`
  或 `MATCHED`）、`changed`（类型变了）、`unchangedCount`（只计数）。**快照必须保留 `MATCHED`**：只留差异项
  会让「已对平」与「该项不存在」混成同一个 `null`，而这两件事对运营完全不同（首版踩过，集成测试当场抓到）。
  两条恒等式 `closed + changed + unchanged = previousDiffCount`、`opened + changed + unchanged = diffCount`
  是给运营和测试的对账口径。**不新增表**：对比是一次动作的结果，落表会变成可能与当前批次不一致的历史快照。
  明细每组上限 200 条（`RERUN_DETAIL_LIMIT`）、超限 `truncated=true` 但计数是真实值；`compare` / `truncate`
  都是私有静态方法，`key` 补了 `String` 重载（`ReconItem.kind()` 是字符串，流水侧是枚举）。
  **开放 API 契约不动**：`ReconciliationController` 只取 `result.batch()`；控制台
  `POST /api/console/reconciliation/batches/{batchId}/rerun` 返回 `RerunResult` 并把四组计数写进审计 detail。
  `openapi.yaml` 的 `paths` 仍 83，新增 `RerunResult` / `RerunComparison` / `RerunDiffChange` 三个 schema，
  控制台端点 200 改成 `RerunResult`。`ConsoleSecurityConfig` 零改动。前端新增
  `components/RerunComparisonDialog.vue`（四块数字 + 两条恒等式文案 + 三张前后对照表 + 截断提示；
  `toDiffType=null` 显示「不在本次范围」而非「一致」），`ReconciliationDetailView` 重跑后先弹对比再
  `router.replace` 到新批次；`api/console.ts` 的 `rerunBatch` 返回 `RerunBatchResult`。
  测试：`ReconciliationRerunComparisonIntegrationTest` 4 例（闭合/新开/变化/未变同场 + 两条恒等式、
  旧项消失 `to=null`、无差异重跑全 0、新批次可查）、`ReconciliationIntegrationTest.rerunBatchClosesDiff...`
  补对比断言、`ConsoleIntegrationTest` 断言响应含 `comparison` 与审计 detail 含 `closed=`；
  前端 `RerunComparisonDialog.spec.ts` 6 例 + 新建 `ReconciliationDetailView.spec.ts` 2 例。
  设计取舍见 `docs/adr/0079-recon-rerun-comparison.md`
- M56-2 运营总览的下钻：纯前端，**后端与契约零改动**（不新增端点、不加参、`paths` 仍 83）。六张卡片点进
  列表时各带「让数字对得上」的那一个维度：今日支付/退款带 `from=<bizDate>&to=<bizDate>`（用具体日期而非
  `today=1`，链接可复现，且直接复用 M51-2 的区间参数与锁定标签）、对账积压带 `status=OPEN`、Webhook 积压按
  pending 优先再 dead（`PENDING` 还有救，`DEAD` 已放弃）、扣款停滞带 `status=FAILED`、账本巡检无参；
  概览是聚合视图故不传单号，也**不传 `merchantId`**（切片由登录身份决定，URL 带商户号等于让人能看到别人数据）。
  目标页（`ChargeAttemptView` / `WebhookDeliveryView` / `ReconciliationTicketView`）只在初始化读一次
  `route.query`，之后用户改筛选不回写 URL；概览的 `from/to` 与 `webhookDrilldown` 用 `computed<Record<string,
  string>>` 显式标注，`return {}` 一律走 `NO_QUERY` 常量——写成三元或裸 `{}` 会推断出 `{status?: undefined}`
  而不满足索引签名（vue-tsc 直接报 TS2769）。spec：`OverviewView` 6→8 例（四块跳转带参、PENDING/DEAD/空
  三态），`ChargeAttemptView` 12→13、`ReconciliationTicketView` 11→12，`WebhookDeliveryView` 新建 2 例
  （此前无 spec）；前端合计 20 文件 / 153 例。设计取舍见 `docs/adr/0078-overview-drilldown.md`
- M56-1 控制台运营总览：`GET /api/console/overview` 一次返回六个区块（今日支付/退款、对账积压、账本巡检、
  Webhook 积压、扣款停滞），全部**复用既有只读投影**（`webhookDeliverySummary` / `summarizeChargeStalls` /
  `ledgerIntegrity` + 两条自己写的计数 SQL），不新增表、不改领域、不写审计。核心决策是「概览不定义第二套
  口径」：任何区块改了统计方式必须同步这里，否则首页与列表互相打脸。「今日」由注入的 `Clock` + 对账时区算
  半开区间（测试要能造「昨天的单不算今天」）；支付按 `created_at`、退款按 `refund_order.created_at`，金额只
  累加成功，中间态只计笔数；退款单无 `merchant_id`，商户切片经 `payment_order` join。`ledger` 给扫描条数 +
  差异条数：都为 0 时前端显示「最近无单据可巡检」而不是「一切正常」。首页只放跳转不放动作（「一键重扣」这类
  按钮不能出现在最易误点的位置）。**顺带修掉一个潜伏 bug**：`paymentLedgerFindings` / `refundLedgerFindings`
  的商户分支 `where.append(" AND po.merchant_id = :merchantId")` 没有尾随空格，拼文本块时粘成
  `merchantIdGROUP`——此前账本巡检只给管理员（`merchantId` 恒为 null）从未触发，概览对商户切片调用当场暴露；
  两处都补了空格（同 AGENTS 记录的 `merchantIdGROUP` 坑）。`ConsoleSecurityConfig` 无需改动（`/overview`
  落 `/api/console/**` 的 `authenticated()`）。前端新增 `/overview` 并把默认首页从 `/payments` 改过来，
  六块卡片（账本差异标红、商户不显示账本巡检入口），spec 6 例；后端 `ConsoleOverviewIntegrationTest` 5 例
  （今日口径与昨日排除、只数 OPEN 与 oldest 为 null、Webhook 与扣款停滞、账本扫描数与差异数、商户切片 + 401）。
  设计取舍见 `docs/adr/0077-console-overview.md`
- 验收命令坑（M48-1 发现，务必遵守）：`-Dtest='A+B'` 在 surefire 3.5.6 + `-Dsurefire.failIfNoSpecifiedTests=false`
  下会**静默不跑任何测试**仍报 `BUILD SUCCESS`。单次跑多个测试类必须用逗号 `-Dtest='A,B'`，
  且跑完要确认输出里有 `Tests run:` 行
- M47-2 扣款停滞原因归因：新增 `ChargeStallReason`（`PAUSED` / `IN_FLIGHT` / `NO_PAYMENT_METHOD` /
  `EXHAUSTED` / `RETRY_WAIT`）与 `ChargeStallReasonResolver`（`@Component`，只吃投影标量、不查库），
  优先级 `PAUSED` 先于 `IN_FLIGHT` 先于缺支付方式先于耗尽，与 `SubscriptionChargeJob.attempt` 的短路顺序对齐；
  阶梯长度从 `yichen.billing.charge.retry-delays-days` 读，`parseStages` 抽成静态方法由任务与解析器共用
  （job 的 `parseDelays` 删除）；`ConsoleViews.ChargeAttemptRow` 加 `stallReason`，
  **扣款尝试的 select 列抽成 `CHARGE_ATTEMPT_COLUMNS` + `CHARGE_ATTEMPT_FROM` 常量**，列表与两处详情尝试链共用，
  根治 M47-1「加字段漏改详情链 → `rs.getString` 抛异常 → 详情接口 500」那类回归；新增列：
  `i.status AS invoice_status`、`COUNT(*) FILTER (WHERE po.status='FAILED') OVER (PARTITION BY po.invoice_id)`、
  同款 `PAYING` 计数、`EXISTS` 取 `ACTIVE` 支付方式（窗口函数在 WHERE 之后算，按 `status` 过滤不失真）；
  前端扣款尝试页新增「停滞原因」列（`PAUSED` 警示色、`EXHAUSTED`/`NO_PAYMENT_METHOD` 危险色），
  重扣条件再收 `stallReason !== 'NO_PAYMENT_METHOD'`，该行显示「待绑卡」；
  openapi `ChargeAttempt` 加 `stallReason`（paths 仍 73）；测试 `ChargeStallReasonIntegrationTest` 4 例
  （等待重试、阶梯耗尽、解绑支付方式、暂停优先）+ `ChargeAttemptView.spec.ts` +1；
  设计取舍见 `docs/adr/0060-charge-stall-reason.md`
- M47-1 暂停状态的运营可见性：`ConsoleViews.ChargeAttemptRow` 在 `subscriptionId` 后加
  `subscriptionStatus`，`ConsoleQueryRepository.listChargeAttempts` 的 select 补 `s.status AS subscription_status`
  ——**复用已有 `JOIN subscription`**（ADR 0038 商户切片就是靠它），不加子查询/第二个 join，计数查询不动；
  原样透出订阅状态字符串，不在后端做「是否冻结」二次判断（判定只有 `PAUSED` 一条，放展示层不易与状态机脱节）；
  前端扣款尝试页订阅号后显示状态，`PAUSED` 行标「暂停冻结」、重扣按钮条件收成
  `FAILED && isAdmin && subscriptionStatus !== 'PAUSED'` 并改显示「暂停中」（后端 409 仍保留，前端隐藏只减少白跑）；
  订阅详情在 `PAUSED` 时用 `el-alert` 提示「恢复前不会发起扣款」，新增 `.text-warning` 工具类；
  **账单投影 `Invoice` 不加订阅状态**——它与开放 API 共用，加字段等于扩开放契约；
  不做按订阅状态筛选扣款尝试（两个 `status` 参数并存会混淆语义）；
  openapi `ChargeAttempt` 加 `subscriptionStatus`（paths 不变 73）；测试 `SubscriptionPauseChargeFreezeIntegrationTest` +1
  （ACTIVE → PAUSED 两态透出）+ `ChargeAttemptView.spec.ts` +1、`SubscriptionDetailView.spec.ts` +1；
  设计取舍见 `docs/adr/0059-pause-visibility.md`
- M46-2 暂停期间的扣款冻结：`JdbcInvoiceRepository.findOpenDueBefore` 的 join 从
  `s.status <> 'CANCELED'` 改为 `s.status NOT IN ('CANCELED', 'PAUSED')`——**不能顺势收窄成
  `IN ('ACTIVE','TRIALING')`**：ADR 0039 已踩过这个坑，会掐掉 `PAST_DUE` 换卡后扣款恢复的路径；
  `SubscriptionChargeJob.attempt` 在 `attempts > retryDelaysDays.size()` 之前再判一次 `PAUSED` 返回
  `SKIPPED`（并发兜底，位置放错会把「暂停」误判成「阶梯耗尽」）；暂停期不产生 `FAILED` 支付单，
  所以尝试序号不变，恢复后 `due_at` 已过期会被自然重拾、幂等键 `PAY-<账单号>-A<n>` 接着走，
  暂停前已耗尽阶梯的账单恢复后首轮转 `PAST_DUE`（暂停不豁免欠费）；`ChargeAttemptRetryService.retry`
  把 `CANCELED` 拦截扩成 `CANCELED` / `PAUSED` 并列（消息区分「已取消」「已暂停」，→ 409），
  人工重扣不能绕过冻结；前端不改（靠 409 消息提示）；无新端点、无迁移、无新指标；
  测试 `SubscriptionPauseChargeFreezeIntegrationTest` 2 例（冻结后恢复扣款与幂等键 A1、暂停不消耗阶梯
  且人工重扣被拒）+ `SubscriptionPauseChargeBatchIntegrationTest` 1 例（`charge.batch-size=1` 下
  更早的暂停账单不占位）；设计取舍见 `docs/adr/0058-pause-charge-freeze.md`
- M46-1 订阅暂停与恢复：`SubscriptionStatus` 加 `PAUSED`，白名单只与 `ACTIVE` 互通
  （`PAUSED → CANCELED` 保留），`Subscription.pause(Instant)` / `resume(Instant)`；
  暂停只允许 `ACTIVE` 且未登记到期取消（`trialEnd` 在跑的 `TRIALING` 不允许），记 `paused_at`、账期不动；
  恢复按 `shift = max(0, now - paused_at)` 整体平移 `currentPeriodStart/End`，不重开当期、不折算、不退款，
  账期规则与锚定日不变；`resume` 显式要求 `PAUSED`，`PAST_DUE → ACTIVE` 仍走扣款成功路径；
  `paused_at` 独立成列（V25）而不复用 `updated_at`（后者有多个写入方，与 ADR 0039 借用它的前提不同），
  V26 重建 `ck_subscription_status` 允许 `PAUSED`；三个定时任务零改动：
  `SubscriptionBillingJob` 只扫 `ACTIVE`、`InvoiceOverdueJob` 只处理 `ACTIVE`、`PastDueClosureJob` 只扫 `PAST_DUE`，
  而 `SubscriptionChargeJob` 的扫描与阶梯规则由 M46-2 / ADR 0058 收口为「暂停期间冻结扣款」；
  `issueInvoice` 在非 `TRIALING`/`ACTIVE` 时抛 `IllegalStateTransitionException` → 400；
  控制台 `POST /api/console/billing/subscriptions/{subscriptionId}/pause|resume`（审计
  `SUBSCRIPTION_PAUSE` / `SUBSCRIPTION_RESUME`），`ConsoleSecurityConfig` 把两个 POST 并入 M36-1 那组
  `authenticated()` 并排在 `/api/console/billing/**` 的 `PLATFORM_ADMIN` 之前；`ConsoleViews.SubscriptionRow` /
  `SubscriptionDetailView` 加 `pausedAt`；开放 API 不提供暂停（运营动作）；
  前端订阅列表「暂停」（仅 `ACTIVE` 且未登记到期取消）/「恢复」（仅 `PAUSED`）与暂停状态筛选，
  暂停行不再给出账入口，详情页展示「暂停于」；测试 core `SubscriptionTest` +2、
  `SubscriptionPauseIntegrationTest` 2 例（暂停冻结账期 + 顺延恢复出账、控制台审计与 400/404/401）；
  设计取舍见 `docs/adr/0057-subscription-pause.md`
- M45-2 账单金额概览：`GET /api/console/billing/invoices/summary` 一次返回
  `{totalCount, totalAmountMinor, byStatus[], byKind[]}`，`ConsoleQueryRepository.invoiceSummary`
  只打一条 `GROUP BY i.status, i.invoice_kind` 的交叉表，在 Java 里折叠成两个分桶并累加总计，
  **不是把分页当页金额相加**；筛选只收 `subscriptionId` / `merchantId` / `kind`（`status` 是分桶维度，
  不作为参数），租户切片复用 `ConsoleSupport.tenantScope`，查询不写审计；金额为原始求和，
  作废账单计入总计并单独成桶，不做净额抵扣与币种换算；路径 `invoices/summary` 与
  `invoices/{invoiceId}` 并存，Spring 字面量优先，安全配置无需改动（`invoices/*` 已 authenticated）；
  控制台账单页顶部按全部/待支付/已支付/补差四块展示（`summaryCards`），随 `kind` 与 `subscriptionId`
  刷新、随 `status` 不变；测试 `ConsoleInvoiceSummaryIntegrationTest` 4 例（聚合与分桶、kind 过滤与
  400、商户切片与跨商户 200 不越权、未登录 401）+ `InvoiceListView.spec.ts` +1；
  设计取舍见 `docs/adr/0056-invoice-summary.md`
- M45-1 账单按类型过滤：开放 API `GET /api/subscriptions/{id}/invoices?kind=PERIOD|PRORATION` 与控制台
  `GET /api/console/billing/invoices?kind=` 都支持可选 `kind`，不传即不过滤；`InvoiceRepository` 加
  `default findBySubscriptionId(subscriptionId, kind, limit)`（默认内存过滤，`JdbcInvoiceRepository` 覆盖为
  `CAST(:kind AS VARCHAR) IS NULL OR invoice_kind = CAST(:kind AS VARCHAR)`，**必须 CAST**，否则 PostgreSQL
  推不出裸参数类型报 `could not determine data type of parameter`），`limit` 在过滤后生效；
  `SubscriptionApplicationService.listInvoices(subscriptionId, kind, limit, scope)` 新重载，旧签名委托；
  控制台 `ConsoleQueryRepository.listInvoices` 加 `kind` 拼 `AND i.invoice_kind = :kind`；
  两个端点都用 `InvoiceKind` 枚举接收，非法值由框架转 400；前端 `InvoiceListView` 加「类型」列
  （`PERIOD → 账期`、`PRORATION → 补差`）与筛选下拉，`InvoiceQuery` 加 `kind` 并导出 `InvoiceKind` 类型；
  测试 `InvoiceKindFilterIntegrationTest` 3 例（service 过滤、开放 API 过滤 + 400、控制台过滤 + 400，
  控制台用例需 `yichen.console.admin.username/password` 配置才好登录）+ `InvoiceListView.spec.ts` +1；
  设计取舍见 `docs/adr/0055-invoice-kind-filter.md`
- M44-1 降级立即生效并按剩余时间退差价：`ACTIVE` 降级时先取当前账期 `kind=PERIOD` 账单，
  `PAID` 且带 `paymentOrderId` 才立即降级并退款，`OPEN`/`DRAFT`/不存在仍按 ADR 0051 期末登记；
  `BillingProration.downgradeRefund` = `remaining(旧价) - remaining(新价)`（clamp ≥0，<1 分不建退款单），
  `Subscription.downgradePlanNow` 与 `upgradePlanNow` 对称（仅 `ACTIVE`、要求金额严格下降、清空待生效）；
  `changePlan` 在事务内校验可退余额（`支付单金额 - 已退金额`，不足 409 `PlanChangeRejectedException`）并落降级，
  退款走 `TransactionSynchronization.afterCommit` 调用既有 `PaymentApplicationService.refund`
  （幂等键 `PLAN-<账单号>-<目标价目ID>`，两阶段 + 账本冲回 + `refund.succeeded/failed` 事件），
  渠道失败只记 ERROR 不回滚套餐；`PlanChangeQuote` 加 `refundAmountMinor`，`effective` 新增 `NOW_REFUND`；
  **不重开账单、不按天退款、不用差额抵扣下期**；测试 core `BillingProrationTest` +2、`SubscriptionTest` +2 +
  `DowngradeRefundIntegrationTest` 4 例（立即退款、未付仍登记、余额不足 409、报价三态）；
  设计取舍见 `docs/adr/0054-downgrade-refund.md`
- M43-1 撤销待生效的换套餐登记：领域方法 `Subscription.cancelPendingPlanChange`（ADR 0051 已就位，
  无登记时空操作、不刷新 `updatedAt`）补上入口——`SubscriptionApplicationService.cancelPendingPlanChange(
  id, scopeMerchantId)` 用 `requireSubscription` 做存在性与商户归属校验（越权 404），
  无 `pendingPlanCode` 或状态非 `ACTIVE` 抛 `PlanChangeRejectedException` → 409（不静默成功）；
  开放 API `DELETE /api/subscriptions/{id}/plan-change`、控制台
  `DELETE /api/console/billing/subscriptions/{subscriptionId}/plan-change`（审计
  `SUBSCRIPTION_PLAN_CHANGE_CANCEL`，detail 记撤销后的套餐与金额）；**安全配置必须把该 `DELETE` 与
  取消/结束试用/换套餐同组声明 `authenticated()` 并排在 `/api/console/billing/**` 的 `PLATFORM_ADMIN`
  之前**；只清空待生效三字段，不动套餐、金额、账期，不产生账单与退款；控制台订阅详情「待生效」行加
  「撤销」（`ElMessageBox.confirm`，成功后重新拉详情）；测试 core `SubscriptionTest` 2 例 +
  `CancelPlanChangeIntegrationTest` 3 例（撤销后期末仍按原套餐出账、无登记 409、越权 404、
  控制台审计与未登录 401）；设计取舍见 `docs/adr/0053-cancel-pending-plan-change.md`
- M42-3 升级立即生效并按秒折算补差：core 新增 `InvoiceKind`（`PERIOD` / `PRORATION`）与
  `BillingProration`（`remaining` / `upgradeDelta`，纯整数按秒折算 `(amount×remaining + total/2)/total`），
  两侧先折算再相减；`Subscription.upgradePlanNow` 只允许 `ACTIVE` 且新价更高，立即替换
  `planCode` / 金额 / `planPriceId` 并清空待生效登记；`invoice.invoice_kind`（V24，默认 `PERIOD`，
  带 CHECK，`Invoice` 加不可变的 `kind`，读写走 `JdbcInvoiceRepository`）；`InvoiceWriter.issueProration`
  生成独立补差账单（账期 `[now, 当前账期结束)`、`dueAt = now` 交 `SubscriptionChargeJob` 当轮扣、
  `kind=PRORATION`，补差为 0 时不落账单但套餐照常切换）；`changePlan` 按「`TRIALING` 立即 /
  `ACTIVE` 且新价更高立即补差 / 其余期末登记」分流，`requirePlanForChange` 统一做商户、在售、在售价目、
  币种、等价与状态校验；新增 `quotePlanChange` 与 `PlanChangeQuote`（`effective` = `NOW` / `NEXT_PERIOD`），
  开放 API `GET /api/subscriptions/{id}/plan-quote`、控制台
  `GET /api/console/billing/subscriptions/{subscriptionId}/plan-quote`（`ConsoleSecurityConfig` 的 GET
  规则 `subscriptions/*` 只匹配一层，两段的 `plan-quote` 必须显式声明 `authenticated()`）；
  `InvoiceDetail` 与控制台账单行/详情均加 `kind`；**仍不折算当期正账单、不退差价、不重开账单**，
  降级退款留后续；测试 core `BillingProrationTest` 6 例 + `SubscriptionTest` 2 例 +
  `UpgradeProrationIntegrationTest` 5 例；设计取舍见 `docs/adr/0052-upgrade-proration.md`
- M42-2 订阅换套餐：`Subscription.planCode` 由 final 改可变，新增 `planPriceId` /
  `pendingPlanCode` / `pendingAmount` / `pendingPlanPriceId` 四个字段，`restore` 加 18 参主实现（旧
  12/13/14 参重载委托）；新增 `changePlanNow`（仅 `TRIALING`，立即替换并清空待生效）、
  `schedulePlanChange`（仅 `ACTIVE`，只登记待生效）、`cancelPendingPlanChange`，`advancePeriod` 先应用
  pending 再推进账期，`cancel` 与到期取消都清空 pending；V23 加 `pending_plan_code` /
  `pending_amount_minor` / `pending_plan_price_id` 三列 + FK 与两约束；`SubscriptionApplicationService.changePlan`
  校验商户归属、套餐在售、在售价目、币种、等价拒绝（`PlanChangeRejectedException` → 409）后按状态分流；
  开放 API `POST /api/subscriptions/{id}/plan`、控制台 `POST /api/console/billing/subscriptions/{id}/plan`
  （审计 `SUBSCRIPTION_PLAN_CHANGE`），控制台订阅行与详情补三字段（`pendingEffectiveAt` 取当前账期结束）；
  **不折算、不退款、不重开账单**，proration 留 M42-3；测试 `SubscriptionTest` 4 例 +
  `SubscriptionPlanChangeIntegrationTest` 4 例 + `ConsoleSubscriptionPlanChangeIntegrationTest` 2 例；
  设计取舍见 `docs/adr/0051-subscription-plan-change.md`

- M42-1 试用到期收口：新增 `TrialExpiryJob`（`yichen.billing.trial-expiry-cron`，默认每小时第 15 分钟），
  扫 `TRIALING` 且 `trial_end <= asOf` 的订阅（`SubscriptionRepository.findTrialExpired` /
  `countTrialExpired`），逐条用 `InvoiceWriter.issueCurrentPeriod` 确保当前账期有账单；有支付方式时
  `dueAt = asOf` 让 `SubscriptionChargeJob` 当轮命中、订阅保持 `TRIALING`，无支付方式时 `dueAt` 用默认值
  并在 `yichen.billing.trial-grace-days`（默认 14，`<= 0` 只出账不转逾期）内保持 `TRIALING`，超期
  `markPastDue` 转 `PAST_DUE`；`SubscriptionStatus` 白名单新增 `TRIALING → PAST_DUE`（语义：试用到期无卡
  或试用期扣款失败），`SubscriptionChargeJob.markExhausted` 同时覆盖 `TRIALING`；指标
  `yichen.billing.trial.invoiced/grace/past_due/skipped/failures` + Gauge `trial.due` 每轮处理完重算；
  不新增表、不改账单状态；测试 `TrialExpiryJobIntegrationTest` 5 例（含「出账 → 扣款成功转 ACTIVE」与
  「重复执行不重复出账」）+ `SubscriptionTest` 状态机用例改写；设计取舍见
  `docs/adr/0050-trial-expiry-closure.md`

- M41-2 自然月账期：新增 `core.billing.PeriodUnit`（`DAY` / `MONTH`）与值对象 `BillingPeriod`
  （`length` 1–120，`nextEnd(start, anchorDay, zone)`：`DAY` 平移天数，`MONTH` 按 `YearMonth` 推进、
  日号取 `min(锚定日, 当月天数)`）；`Plan` 的 `int periodDays` 换成 `BillingPeriod period`，
  `Subscription` 加可空 `billingPeriod` / `periodAnchorDay`（旧 `create` / `restore` 签名保留为委托）；
  V22 把 `plan.period_days` 重命名为 `period_length` 并加 `period_unit`（默认 `DAY`），
  `subscription` 加 `period_unit` / `period_length` / `period_anchor_day`（都可空，不回填存量，配
  `ck_subscription_period_pair` / `ck_subscription_anchor_required` 等约束）；
  `SubscriptionBillingJob` 有快照按快照推进、没有快照沿用 `Duration` 等长平移，新增
  `yichen.billing.zone`（默认 `Asia/Shanghai`），`PlanApplicationServiceImpl` 与计费任务共用；
  `createSubscriptionFromPlan` 抄套餐账期并以 `startAt` 的日号作锚定日；
  `CreateSubscriptionCommand` / `SubscriptionDetail` 加 `period` / `periodAnchorDay` / `periodUnit` /
  `periodLength`；开放 API 与控制台建套餐请求改 `periodUnit` + `periodLength`（`periodDays` 保留为
  `DAY` 别名，`PlanController.resolvePeriod` 统一解析，都缺 400），`PlanDetail` / `PlanRow` 改暴露
  `periodUnit` + `periodLength`；控制台订阅详情投影 `SubscriptionRow` / `SubscriptionDetailView` 加账期三字段；
  前端 `Plan` / `CreatePlanInput` 换字段，`PlanListView` 账期列 `formatPeriod`（「1 个月」/「30 天」）、
  新建表单加「账期单位」单选（默认自然月 1 个月），`SubscriptionDetailView` 新增「计费周期」项
  （「1 个月（每月 31 日）」/「按当前账期长度滚动（存量订阅）」）；测试 `BillingPeriodTest` 7 例 +
  `NaturalMonthBillingIntegrationTest` 2 例（锚定日推进与按月套餐建订阅），
  `PlanIntegrationTest` 断言改 `periodUnit` / `periodLength`；设计取舍见
  `docs/adr/0049-natural-month-billing-period.md`

## 合规红线（不可突破）

- 本项目是技术中间件，不做资金存管、清算、备付金
- 不实现「平台代收再分给商户」的二清逻辑
- 不存储卡号、CVV、完整 PAN，只允许保存渠道返回的 token
- 不添加任何为绕过监管而存在的功能

## 技术栈

| 项 | 选择 |
|---|---|
| 语言 | Java 21 |
| 构建 | Maven 3.9+（`./mvnw` 固定 3.9.9），多模块 |
| 框架 | Spring Boot 4（M1 引入，领域层保持纯 Java；M7 后升级以修复依赖漏洞） |
| 数据库 | PostgreSQL，迁移用 Flyway |
| 数据访问 | Spring `JdbcClient` 手写 SQL，不用 JPA |
| 缓存与锁 | Redis |
| 测试 | JUnit 5 + Testcontainers |
| 许可证 | Apache-2.0 |

## 模块与依赖方向

```
yichen-pay-core  ←  yichen-pay-ledger
                 ←  yichen-pay-app
                 ←  yichen-pay-adapter-stripe

yichen-pay-sdk（独立模块，无内部依赖）
```

- `yichen-pay-core`：领域模型、状态机、端口接口，**禁止依赖任何框架**
- `yichen-pay-ledger`：复式记账模型
- `yichen-pay-app`：用例编排
- `yichen-pay-adapter-stripe`：渠道适配器

禁止反向依赖：core 不得 import app、adapter 或 ledger。

## 包名

```
io.github.rock.yichen.pay.<module>.<layer>
```

## 核心领域模型

| 聚合 | 状态 |
|---|---|
| `PaymentOrder` 支付单 | 已实现 |
| `RefundOrder` 退款单 | 已实现 |
| `JournalEntry` 记账凭证 | 已实现 |
| `Subscription` 订阅 | 已实现 |
| `Invoice` 账单 | 已实现 |
| `Plan` 套餐 | 已实现 |
| `PlanPrice` 价目版本 | 已实现 |

详见 `docs/domain-model.md`。

## 硬性编码规则

1. **金额**：`long` 最小货币单位（分），禁止 `double` / `float`，统一用 `Money` 值对象
2. **状态**：只能走 `PaymentStatus` / `RefundStatus` 白名单；先 `ensureTransition` 校验，再赋值
3. **不变量**：在值对象或聚合构造器中校验（非空、非负、借贷平衡），不要散落在 service 层
4. **幂等**：所有写入口必须带幂等键，最终由数据库唯一索引兜底
5. **领域层纯净**：core 模块不得引入 Spring、JPA、Jackson 等
6. **语言**：注释和文档用中文，标识符用英文
7. **提交物**：不提交 `target/`、`.idea/`、`*.iml`
8. **架构决策**：新决策写入 `docs/adr/NNNN-*.md`
9. **状态机变更**：必须同时改代码、`docs/state-machine.md` 和测试
10. **最小改动**：不做未被要求的重构，不提前抽象
11. **并发**：聚合更新必须带 `version` 乐观锁；退款先落库再调渠道，禁止先打款后记账
12. **口径搬家必须同批搬守卫的溯源点**：把字面量收进枚举/常量类时，凡是以 `literals` 规则扫这些
    文件的守卫域（`check_status_labels.py` 的 `DOMAINS`、`check_state_machine_doc.py`、
    `check_enum_sources.py`）必须同批改到新来源。已连续三期踩同一个坑：M121 `DiffType`、
    M122 `TicketStatus`、M123 `MerchantStatus`（豁免里的 5 个取值就是被搬走的审计动作名，搬完
    立刻报「豁免失效」）与 `AuditAction` 域本身。改完先单独跑这几个脚本，别等到全量 verify。

> 具体编码风格、前端约定与评审清单见 [docs/code-style.md](docs/code-style.md)。

## 测试规范

**分层**

- `core`：纯单元测试，不启动 Spring，不连数据库
- `app` / `adapter`：集成测试，用 Testcontainers 起 PostgreSQL，禁止依赖本机数据库
- 集成测试类一律 `extends AbstractPostgresIntegrationTest`（ADR 0086）：整个 JVM 共用一个
  PostgreSQL 容器，基类在每个测试方法前 truncate 全部业务表并重放平台种子（默认商户 + 管理员），
  **不要再写 `@Testcontainers` / `@Container` / `@DynamicPropertySource` 三件套**；
  需要直连数据库时用基类的 `POSTGRES`
- 外部渠道：只有在无法本地化时才 mock，领域对象禁止 mock

**写法**

- 类名 `<被测对象>Test`，方法名用英文，`@DisplayName` 用中文描述行为
- 结构按 Given / When / Then，一个用例只验证一个行为
- 断言具体值（`assertEquals(Money.ofMinor(100, CNY), ...)`），不用 `assertNotNull` 糊弄
- 异常用 `assertThrows` 并断言异常类型，必要时断言异常信息
- 时间用固定 `Instant`，禁止依赖 `Instant.now()` 造成不可重复
- 每个状态迁移至少覆盖一个合法用例和一个非法用例
- 测试必须可重复、可并行、不依赖执行顺序和网络

**排错**

- 失败先读第一条错误和 surefire 报告，不要盲目重跑
- 修复后必须重跑整个模块，确认没有连带失败
- **本机为了走外部数据库给 `AbstractPostgresIntegrationTest` 打的临时补丁（`YICHEN_TEST_PG_URL`
  分流、`jdbcUrl()` / `dbUsername()` / `dbPassword()` 访问器）绝不能进入提交**：CI 上没有这些方法，
  `test-compile` 会直接找不到符号，`test` 与 `docker` 两个 job 一起挂（M71-1 踩过，一轮 CI 白跑）。
  回滚补丁后必须再跑一次 `./mvnw -Dskip.console=true -DskipTests clean test-compile` 确认符号都在，
  再 commit——本地 surefire 绿不代表 CI 能编译，因为本地那次是靠补丁跑完的

## 常用命令

本机默认 JDK 为 25，编译与测试必须使用 JDK 21；Maven 通过仓库自带 `./mvnw` 调用，无需本机安装：

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)

./mvnw test                                                    # 全部测试（含 Testcontainers 集成测试）
./mvnw -pl yichen-pay-core test                                # 单模块测试
./mvnw -pl yichen-pay-core -Dtest=PaymentOrderTest test        # 单个测试类
./mvnw package -DskipTests                                     # 打包
./mvnw spotless:apply                                          # 格式化 Java（palantir-java-format，必须 JDK 21）
./mvnw spotless:check                                          # 校验 Java 格式（verify 阶段自动执行，必须 JDK 21）
./mvnw -Dskip.console=true test                                # 跳过控制台构建，只跑后端（首次构建会下载 Node 并 npm ci）
docker compose up -d                                        # 启动本地 PostgreSQL
./mvnw -pl yichen-pay-app spring-boot:run                      # 启动服务
.venv-docs/bin/mkdocs build --strict                        # 构建文档站（需先 pip install -r requirements-docs.txt）
```

**spotless 也必须在 JDK 21 下跑**：在 JDK 25 下 palantir-java-format 会抛
`NoSuchMethodError: Log$DeferredDiagnosticHandler.getDiagnostics()`，看起来像格式问题、其实是插件与 JDK 不兼容；
用 `| tail` 看结果时还会被尾部 WARNING 顶掉真实错误，判断成败要 `echo ${PIPESTATUS[0]}` 而不是 `$?`。

前端检查在 `yichen-pay-console` 目录执行：

```bash
npm ci
npm run test           # Vitest 单元测试
npm run lint           # ESLint 静态检查
npm run format:check   # Prettier 格式校验
npm run build          # vue-tsc 类型检查 + 构建
```

> 本机 Docker 为 29，已不支持 Docker API 1.32。surefire 里固定 `api.version=1.44`，
> 如换到旧版 Docker 需下调该值。surefire 同时把 Ryuk 重连超时调到 120s，避免 Docker Desktop
> 网络抖动被误判为测试会话结束、把 PostgreSQL 测试容器提前回收。

## 文档索引

- `README.md`：定位、合规声明、Roadmap
- `docs/domain-model.md`：聚合、字段、不变量、幂等规则
- `docs/state-machine.md`：支付、退款、订阅三张状态机
- `docs/openapi.yaml`：HTTP API 唯一契约（OpenAPI 3）
- `docs/code-style.md`：编码风格、前端约定与评审清单
- `docs/security-audit.md`：M4 安全审计结论与部署约束
- `docs/adr/`：架构决策记录
- 根目录：`CONTRIBUTING.md`、`CODE_OF_CONDUCT.md`、`SECURITY.md`

## 与 AI 协作的约定

- 改代码前先读相关 docs 和既有实现，不要凭空新增抽象
- 保持改动最小，不做未被要求的重构
- 每个新能力配套测试；测试失败先读第一条错误
- 不确定的架构选择先提出来，写 ADR 再实施
- 完成一个里程碑就更新本文件的「当前进度与下一步」
