# ADR 0042 控制台账单作废（M36-2）

## 背景

M36-1 让控制台能取消订阅、结束试用与手动出账，但账单出错了没有退路：

- 计费任务出账后订阅改了套餐，旧账期的金额已经不对，只能放任它逾期或人工线下处理
- 运营误触「手动出账」生成了不该有的账单，账单只能一直挂在 `OPEN`
- 客户取消订阅后，未收款的历史账单仍会进入逾期扫描，反复把订阅推到 `PAST_DUE`

账单作废的领域能力在 M2-4 就已具备：`InvoiceStatus` 白名单里有 `DRAFT → VOID` 与
`OPEN → VOID`，`Invoice.voidInvoice(reason, now)` 会写入 `void_reason`，`invoice` 表的
`void_reason` 列在 `V14` 就有了。所以这一期同样是**接线为主**，重点是补上作废的前置校验，
避免资金与应收脱钩。

## 决策

### 1. 领域层零改动，不加 Flyway 迁移

`DRAFT / OPEN → VOID` 已在白名单内，`PAID` 与 `VOID` 是终态（`isTerminal()` 为空迁移集），
`voidInvoice` 与 `void_reason` 列都已存在。这一期只新增用例方法与控制台入口，状态机文档同步补
一条说明。

### 2. 在途支付单存在时拒绝作废（409）

作废前检查 `paymentOrders.findActiveByInvoiceId(invoiceId)`，命中 `CREATED` 或 `PAYING` 就抛
`InvoiceVoidRejectedException` → 409。

理由不是「技术上无法作废」，而是**资金会与应收脱钩**：回调回写对非 `OPEN` 账单是静默跳过
（M30-3 的幂等设计，`markInvoicePaid` 里 `status != OPEN` 直接 return）。如果账单已作废、渠道那边
却真的扣款成功，账本上会有这笔收入、账单却是 `VOID`，只能靠对账抓差异。所以次序是
「先让在途单落定（成功转 `PAID`、失败转 `FAILED`），再作废」——而不是反过来。

### 3. 已支付不可作废，重复作废不幂等

`PAID → VOID` 不在白名单，状态机抛 `IllegalStateTransitionException` → 400。`VOID` 再次作废同样
是 400：作废是**带原因的一次性动作**，重复调用说明前端状态过期，应当报错让人刷新，而不是静默
吞掉第二条原因。

### 4. 作废原因必填，1–200 字

领域 `requireText` 只挡空白，长度上限由用例层挡（`VARCHAR(512)` 留余量，200 是业务约束）。
控制台把原因作为输入框必填项，接口用 `{"reason": "..."}` 提交。

### 5. 作废只作用于账单

不作废订阅、不改订阅状态、不写账本、不触发退款。作废后账单不再进入 `findOpenDueBefore`
（扫描条件是 `OPEN`），自然退出逾期与扣款路径；已收款要退回走既有退款流程（ADR 0032 已记录
「退款不回退账单状态」，这条边界不变）。

### 6. 权限与审计

`POST /api/console/billing/invoices/{invoiceId}/void` 声明为 `authenticated()`，与 M36-1 的三个
动作同一档：作废不产生资金流动，商户可自助；越权由 `BillingMerchantScope.requireOwned` 抛
`NoSuchElementException` → 404。审计类型 `INVOICE_VOID`，资源类型 `INVOICE`，描述里带原因，
商户维度用 `ConsoleSupport.tenantScope(user)`（管理员为 null 表示平台级）。

## 影响

- 新增端点一个，`docs/openapi.yaml` 补路径与 `VoidInvoiceRequest` 契约
- `docs/state-machine.md` 的账单状态机补一句「`DRAFT` / `OPEN → VOID` 需填写原因」
- 控制台账单页操作列加「作废」，仅 `DRAFT` / `OPEN` 行显示，带原因输入
- 测试：作废待支付账单成功、作废草稿成功、已支付 400、重复作废 400、在途单 409、越权 404、
  作废后退出逾期扫描

## 后续

- 账单作废的退款联动（作废同时按比例退已收款）不在本期，需要新的账本科目语义
- 批量作废、按订阅一次性作废全部未收款账单留给后续运营需求
