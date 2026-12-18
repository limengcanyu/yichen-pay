# ADR 0044 控制台套餐管理（M37-2）

## 背景

M37-1 把套餐落成了主数据：`plan` 表、`Plan` 聚合、开放 API（`POST /api/plans`、查询、列表）
与 `POST /api/subscriptions/from-plan`。但套餐目前只能通过开放 API 的 `X-API-Key` 维护，
控制台里看不见：

- 运营要在控制台核对「这个商户有哪些套餐、多少钱、多久一结」，只能去翻 API 或查库
- `Plan.archive` 与 `PlanRepository.update` 都已就绪，但没有任何 HTTP 入口，归档只能靠手工 SQL
- 开放 API 的列表没有分页，控制台已有统一的 `PageResponse` 约定

这一期把套餐搬进控制台：列表、创建、归档。**不改领域模型、不加 Flyway 迁移**——领域与表结构在
M37-1 已经够用，缺的只是控制台侧的接线与一个归档用例。

## 决策

### 1. 独立 `ConsolePlanController`，不复用 `ConsoleBillingController`

M26 已按职责拆分控制器（`ConsoleBillingController` 只管订阅、账单与扣款尝试）。套餐是**主数据**，
生命周期与账务动作不同，继续塞进账单控制器只会让它重新膨胀。新控制器路径 `/api/console/plans`，
权限沿用 `/api/console/**` 的「登录即可」，不额外声明 `PLATFORM_ADMIN`。

### 2. 列表复用 `ConsoleQueryRepository` 手写投影，不新增仓储读方法

与订阅、账单列表一致：`listPlans(status, merchantId, page, size)` 直接 `SELECT ... FROM plan`，
外层 `PageResponse<PlanRow>`。理由是不把「控制台分页」这种展示需求渗进 `PlanRepository` 端口——
端口只服务用例，分页、排序、多条件过滤是控制台自己的事（ADR 0040 的同一条取舍）。

### 3. 创建与归档走同一份用例，商户归属取登录上下文

- `POST /api/console/plans`：`merchantId` 取自 `ConsoleSupport.tenantScope(user)`；平台管理员
  可以在 body 里带 `merchantId` 指定归属，不带则落默认商户（与开放 API 一致）
- `POST /api/console/plans/{planId}/archive`：新增 `PlanApplicationService.archivePlan(planId, scope)`，
  先 `requireOwned` 做归属校验（越权与不存在统一 404），再交给 `Plan.archive` 的状态机

商户可以管理自己的套餐：这是自有主数据，不涉及资金、不影响存量订阅（价格在 M37-1 就是快照），
不需要平台管理员逐次审批。归档只影响「能不能建新订阅」，存量订阅照常计费。

### 4. 归档不幂等：已归档再归档返回 400

`Plan.archive` 已按白名单抛 `IllegalStateTransitionException`（`ApiExceptionHandler` 映射 400）。
与账单作废（ADR 0042）保持同一取舍：状态机说不允许就是不允许，不为了「重复点击不报错」把
非法迁移改成返回成功——否则前端永远看不到自己点重了。

### 5. 控制台动作写审计，开放 API 不写

`PLAN_CREATE` / `PLAN_ARCHIVE` 两条审计，`targetType=PLAN`，`merchantId` 记套餐归属。
这与 M37-1 第 7 条并不矛盾：ADR 0043 说的是「开放 API 的写入口不写审计」，而控制台侧的运营动作
（取消订阅、出账、作废、重扣、改配额）一律留痕，套餐的创建与归档属于同一类。

### 6. 不做套餐编辑

改名、改价需要价目版本化（ADR 0043 的后续项），现在能编辑会直接引出「改了价存量订阅怎么办」
这个已经被快照规避掉的问题。控制台第一期只做「创建 / 列表 / 归档」，改价走「归档旧套餐 +
新建套餐」。

## 影响

- `app.billing.PlanApplicationService` + Impl：新增 `archivePlan(planId, scopeMerchantId)`
- `app.console.ConsolePlanController`：`GET /api/console/plans`、`POST /api/console/plans`、
  `POST /api/console/plans/{planId}/archive`
- `app.console.ConsoleQueryRepository.listPlans`、`ConsoleViews.PlanRow` / `CreatePlanConsoleRequest`
- `docs/openapi.yaml`：三个控制台路径 + 创建请求 schema（行复用 `PlanDetail`）
- 前端套餐页与菜单入口由 M37-3 交付（`/billing/plans`、`PlanListView.vue`、侧边「套餐」菜单）
- 测试：控制台创建落登录商户、管理员指定商户、重复 code 409、归档后不能建订阅、
  已归档再归档 400、商户用户越权 404、列表按商户切片

## 后续

- M37-3：控制台套餐页（列表 + 创建表单 + 归档按钮）与菜单
- 套餐改价的价目版本化
- 自然月账期（需重写账期推进算法）
