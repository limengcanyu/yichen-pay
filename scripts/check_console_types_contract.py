#!/usr/bin/env python3
"""校验控制台前端类型与控制台响应契约同名字段的双向一致（ADR 0151）。

前端 270 例单测全部 mock 掉 `http`，`tsc` 只认自己写的类型，`OpenApiContractTest` 比的是
「控制器映射 ↔ 契约」的路径与方法（ADR 0142 / 0147），谁都不会去比对**字段名**。于是：

- 后端返回了、契约没写：外部按契约写代码的调用方拿不到这个字段，文档里也找不到；
- 后端改了字段名、前端类型没改：单测（mock 数据自带旧字段）、lint、build、契约守卫四道关卡全绿，
  真机上页面是空白或 `undefined`。

判定：`docs/openapi.yaml` 的 `components.schemas` 与 `yichen-pay-console/src/api/types.ts` 的
`export interface` 之间，字段集合必须双向相等（TS 侧 `extends` 会递归合并父接口）。

配对方式有三种：

1. **同名**（默认）：契约 schema 名 == interface 名；
2. **显式别名**（`ALIASES`）：名字确实不同、但语义是同一份结构时，在脚本里写死并注明理由，
   例如 `ConsoleRefund` ↔ `Refund`。ADR 0151 当初写的是「名字不同无法可靠自动配对，由评审守住」——
   评审守不住：`ConsoleRefund` 是控制台退款表的每一行，字段错了页面直接空白，而它自始至终没有
   任何脚本比对过（ADR 0185）。硬配会误报，**显式登记**不会：别名集合有反证——
   目标 schema 必须存在、两侧名字必须不同、别名的 TS interface 必须存在、且不得与同名配对撞车。
   一个 interface 可以收多个 schema（`PageResult<T>` ↔ 12 个 `XxxPage`），要求逐个 schema 字段集相等；
3. **显式豁免**（`UNPAIRED_SCHEMAS` / `UNPAIRED_TS`）：确定不需要配对的，逐条写理由。两侧未配对的
   结构必须**全部**登记，新增一个没登记的结构立刻报红——ADR 0151 的漏洞正是「不配对就等于不守，
   而没人知道自己漏了什么」（ADR 0186）。

退出码：0 = 一致，1 = 有差异（逐条列出后果）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"
TYPES = ROOT / "yichen-pay-console" / "src" / "api" / "types.ts"

SCHEMA_KEY = re.compile(r"^    ([A-Za-z][A-Za-z0-9_.\-]*):\s*$")
PROPS = re.compile(r"^      properties:\s*$")
FIELD_8 = re.compile(r"^ {8}([A-Za-z_][A-Za-z0-9_]*):")
IFACE = re.compile(r"^export interface (\w+)(?:<[^>]*>)?(?: extends (\w+))?")
TS_FIELD = re.compile(r"^  ([A-Za-z_][A-Za-z0-9_]*)\??:")

MIN_SCHEMAS = 100
MIN_INTERFACES = 80
MIN_COMMON = 70

# TS interface 名 -> 一个或多个契约 schema 名。名字不同、结构是同一份的，写在这里并注明理由（ADR 0185 / 0186）。
# 不加别名 = 不守；这里放进来 = 逐字段双向比。
ALIASES: dict[str, str | tuple[str, ...]] = {
    # ------------------------------------------------------------------ 退款
    # 控制台退款表的每一行（`ConsoleViews.RefundRow`）。契约里叫 `Refund`，被 `RefundPage.items`
    # 与 `PaymentDetail.refunds` 两处引用；前端为了让「退款行」与「支付行」在命名上对称才叫
    # `ConsoleRefund`，字段与契约完全同构。（ADR 0185）
    "ConsoleRefund": "Refund",
    # 退款详情视图（`ConsoleViews.RefundDetail`）。前端叫 `RefundOverview`，与 `InvoiceOverview`
    # 对齐命名（`*Overview` = 详情页读的投影）。（ADR 0186）
    "RefundOverview": "RefundDetail",
    # ------------------------------------------------------------------ 分页（一个 TS 泛型 ↔ 多个契约 schema）
    # 前端只有一个泛型 `PageResult<T> = {items, total, page, size}`，契约每个列表各写一个 `XxxPage`。
    # 一对多登记：这 12 个 Page schema 的字段集必须逐个与 `PageResult` 相等，
    # 少登记一个 page 或某页多一个字段都会红。（ADR 0186）
    "PageResult": (
        "AuditLogPage",
        "ChannelStatementPage",
        "ChargeAttemptPage",
        "InvoicePage",
        "ManualReviewLogPage",
        "PaymentPage",
        "PlanPage",
        "ReconTicketRowPage",
        "ReconciliationBatchPage",
        "RefundPage",
        "SubscriptionPage",
        "WebhookDeliveryPage",
    ),
    # ------------------------------------------------------------------ 结算
    # `*View` / `*Row` 是后端 record 的名字（`ConsoleViews.SettlementView` 等），
    # 前端省略后缀（`Settlement`）。同一份结构，登记后逐字段比。
    "Settlement": "SettlementView",
    "SettlementStatement": "SettlementStatementView",
    "SettlementStatementItem": "SettlementStatementItemRow",
    "SettlementItem": "SettlementItemRow",
    "SettlementBlocker": "SettlementBlockerView",
    "SettlementMonthStatementCoverage": "SettlementMonthStatementCoverageView",
    "SettlementMonthStatementDriftScan": "SettlementMonthStatementDriftScanView",
    # 重跑结果：后端 record 叫 `RerunResult`，前端叫 `RerunBatchResult`（强调作用于批次）。
    "RerunBatchResult": "RerunResult",
    # ------------------------------------------------------------------ 套餐
    # 契约的 `PlanDetail` / `PlanPriceDetail` 是列表与详情共用的投影，前端直接叫 `Plan` / `PlanPrice`
    # （「套餐」就是这一份数据，没有第二个 `Plan` 概念）。
    "Plan": "PlanDetail",
    "PlanPrice": "PlanPriceDetail",
    # ------------------------------------------------------------------ 账本 / 人工凭证
    # `LedgerReversalView` / `ManualLedgerEntryView` 是后端 record；前端按「调用的返回值」叫
    # `*Result`。
    "LedgerReversalResult": "LedgerReversalView",
    "ManualLedgerEntryResult": "ManualLedgerEntryView",
    # ------------------------------------------------------------------ 支付方式
    # 订阅下挂的支付方式：契约叫 `SubscriptionPaymentMethod`，前端叫 `PaymentMethodDetail`
    # （与列表里的摘要 `PaymentMethodSummary` 区分）。
    "PaymentMethodDetail": "SubscriptionPaymentMethod",
    # ------------------------------------------------------------------ 运营总览与按日趋势
    # `Console*` 前缀是契约给「控制台专属 schema」的命名空间，前端在本仓只服务控制台、不带前缀。
    "ConsoleOverview": "ConsoleOverviewView",
    "DailyStatRow": "ConsoleDailyStatRow",
    "ReconciliationDailyRow": "ConsoleReconciliationDailyRow",
    # 以下两对的字段名完全相同（`from` / `to` / `days`），靠 `days.items` 的类型区分：
    # `ConsoleDailyStats` 装 `ConsoleDailyStatRow`（支付与退款按日），
    # `ConsoleReconciliationDaily` 装 `ConsoleReconciliationDailyRow`（对账差异按日）。
    # 语义配对靠下标那层，字段集比不出来——所以必须人工登记，不能靠「字段集相等」自动猜（ADR 0186）。
    "DailyStatsView": "ConsoleDailyStats",
    "ReconciliationDailyView": "ConsoleReconciliationDaily",
    # ------------------------------------------------------------------ 对账与渠道流水
    # 对账批次：契约 `BatchSummary` 是列表行投影，前端叫 `ReconBatch`。
    "ReconBatch": "BatchSummary",
    # 渠道流水行：契约 `ChannelStatementRow` ↔ 前端 `ChannelStatement`（前端不区分「行」与「流水」）。
    "ChannelStatement": "ChannelStatementRow",
    # 卡单摘要：契约 `ChargeStallSummaryView` ↔ 前端 `ChargeStallSummary`。
    "ChargeStallSummary": "ChargeStallSummaryView",
    # ------------------------------------------------------------------ 账单与订阅详情（ADR 0186 修掉的两处真缺口）
    # 账单详情：契约 `InvoiceDetailView` 曾漏掉 `kind`（后端 `Invoice.kind` 是
    # `Objects.requireNonNull`，即永远非空），补进契约与 required。
    "InvoiceOverview": "InvoiceDetailView",
    # 订阅详情：契约 `SubscriptionDetailView` 曾漏掉账期快照与待生效变更六个字段
    # （periodUnit / periodLength / periodAnchorDay / pendingPlanCode / pendingAmountMinor /
    # pendingEffectiveAt），后端 record 与前端都在用，只有契约没写。
    "SubscriptionOverview": "SubscriptionDetailView",
    # ------------------------------------------------------------------ 杂项响应
    # 账单页顶部的汇总条（`ConsoleViews.InvoiceSummaryView`）↔ 前端 `InvoiceSummary`。
    "InvoiceSummary": "InvoiceSummaryView",
    # 新建 API Key 的返回：契约 `CreateApiKeyResponse` ↔ 前端 `CreateApiKeyResult`
    # （与请求 `CreateApiKeyRequest` 区分，前端用 Input/Result 后缀）。
    "CreateApiKeyResult": "CreateApiKeyResponse",
}

# 契约里确定不需要与前端配对的 schema：名字 -> 理由。新增一个没登记的 schema 立刻报红。
UNPAIRED_SCHEMAS: dict[str, str] = {
    # --- 错误体与通用响应：前端不按类型建模，只读 message / id
    "ErrorResponse": "错误体基型，同上",
    "CsrfToken": "CSRF 令牌响应，前端在 http.ts 里按 any 处理，不进 types.ts",
    "IdResponse": "通用单字段响应（{id}），各接口自己的类型已覆盖语义",
    # --- 单值 schema：前端一律用 string
    "PaymentStatus": "单值 schema（支付状态取值），前端状态字段用 string + 运行期标签映射（ADR 0155）",
    "RefundStatus": "单值 schema，同上",
    # --- 请求体：由 ADR 0152 的 check_console_request_fields 逐键三方比对（前端键 == 契约字段 == 后端 record）
    # 这里不再重复配对：那一层已经覆盖「前端真发出的每个键」，而这里的配对只比字段名集合，
    # 重复登记不会多守住任何东西。开放 API 的请求体（CreatePaymentRequest / RefundRequest）前端不在本仓。
    "AddPlanPriceRequest": "请求体，由 ADR 0152 逐键三方比对",
    "BindPaymentMethodRequest": "请求体，同上",
    "ChangePlanRequest": "请求体，同上",
    "ChannelStatementInput": "请求体，同上（前端类型 StatementImportInput）",
    "ConsoleLoginRequest": "登录请求体，由 console.ts 直接构造，界面只有两个输入框",
    "CreateApiKeyRequest": "请求体，由 ADR 0152 逐键三方比对",
    "CreateFromPlanRequest": "开放 API 请求体，本仓前端不调用",
    "CreateMerchantRequest": "请求体，由 ADR 0152 逐键三方比对",
    "CreatePaymentRequest": "开放 API 请求体，本仓前端不调用（SDK 侧由 ADR 0184 守）",
    "CreatePlanConsoleRequest": "请求体，由 ADR 0152 逐键三方比对（含 periodDays 的显式豁免）",
    "CreatePlanRequest": "开放 API 请求体，本仓前端不调用",
    "CreateSubscriptionRequest": "开放 API 请求体，本仓前端不调用",
    "CreateUserRequest": "请求体，由 ADR 0152 逐键三方比对",
    "GenerateMonthStatementBatchRequest": "请求体，由 ADR 0152 逐键三方比对",
    "GenerateMonthStatementRequest": "请求体，同上",
    "GenerateSettlementRequest": "请求体，同上",
    "IssueInvoiceRequest": "请求体，同上",
    "MarkManualReviewRequest": "请求体，同上",
    "MigratePlanPriceConsoleRequest": "请求体，同上",
    "RefundRequest": "开放 API 请求体，本仓前端不调用（SDK 侧由 ADR 0184 守）",
    "ResolveRequest": "请求体，由 ADR 0152 逐键三方比对",
    "ResolveTicketsRequest": "请求体，同上",
    "ReverseLedgerEntryRequest": "请求体，同上",
    "ReverseSettlementRequest": "请求体，同上",
    "RevokeManualReviewRequest": "请求体，同上",
    "RotateApiKeyRequest": "请求体，同上",
    "UpdateMerchantQuotaRequest": "请求体，同上",
    "UpdateMerchantStatusRequest": "请求体，同上",
    "UpdateWebhookConfigRequest": "请求体，同上",
    "VoidInvoiceRequest": "请求体，同上",
    "VoidSettlementRequest": "请求体，同上",
    # --- 开放 API 的响应：控制台前端不消费
    "OpenPaymentDetail": "开放 API 的支付单详情（ADR 0184），控制台前端不调用该端点",
    # --- 嵌套投影：只出现在别的结构的字段里，前端不单独建类型
    "PaymentBrief": "订阅/账单详情里的来源支付单摘要，前端内联在父类型里用，不单独命名",
}

# 前端侧未配对的 interface：名字 -> 理由。新增一个没登记的 interface 立刻报红。
UNPAIRED_TS: dict[str, str] = {
    # --- 请求体输入：键由 ADR 0152 逐键三方比对
    "AddPlanPriceInput": "请求体，由 ADR 0152 逐键三方比对",
    "BindPaymentMethodInput": "请求体，同上",
    "CreatePlanInput": "请求体，同上",
    "GenerateMonthStatementBatchInput": "请求体，同上",
    "GenerateMonthStatementInput": "请求体，同上",
    "GenerateSettlementInput": "请求体，同上",
    "MarkManualReviewInput": "请求体，同上",
    "MigratePlanPriceInput": "请求体，同上",
    "StatementImportInput": "请求体，同上",
    # --- 查询条件：键由 ADR 0159 与契约 parameters 双向比
    "InvoiceQuery": "列表查询条件，键由 ADR 0159 与契约 query 参数双向比",
    "InvoiceSummaryQuery": "同上",
    "ManualReviewLogQuery": "同上",
    "PlanQuery": "同上",
    "SettlementQuery": "同上",
    "SubscriptionQuery": "同上",
}


TOP_KEY = re.compile(r"^([A-Za-z][A-Za-z0-9_\-]*):\s*$")
SECTION_KEY = re.compile(r"^  ([A-Za-z][A-Za-z0-9_\-]*):\s*$")


def spec_schemas() -> dict[str, set[str]]:
    """schema 名 -> properties 的一级字段名。

    只扫 `components.schemas` 这一段。早先的实现按「4 空格缩进的键」全文件扫，于是
    `paths` 下的 `get` / `post` / `put` / `delete`（同是 4 空格）与 `components.parameters`
    里的定义都被当成 schema 进了统计——4 个假条目让「契约共 N 个 schema」虚高，
    「未配对清单」也混着从来没打算配对的东西（ADR 0186）。

    契约里字段有两种写法：多行（`name:` + 缩进的 type/description）与行内 flow
    （`name: {type: string}`）。只收集 `properties:` 之下、缩进恰好 8 的键，遇到缩进 <= 6
    的键（`required:` / `description:` / 下一个 schema）即离开 properties 块。
    """
    schemas: dict[str, set[str]] = {}
    current: str | None = None
    in_schemas_section = False
    in_props = False
    for line in SPEC.read_text(encoding="utf-8").split("\n"):
        if TOP_KEY.match(line):
            in_schemas_section = False
            current = None
            in_props = False
            continue
        section = SECTION_KEY.match(line)
        if section:
            in_schemas_section = section.group(1) == "schemas"
            current = None
            in_props = False
            continue
        if not in_schemas_section:
            continue
        m = SCHEMA_KEY.match(line)
        if m:
            current = m.group(1)
            schemas.setdefault(current, set())
            in_props = False
            continue
        if current is None or not line.strip():
            continue
        if PROPS.match(line):
            in_props = True
            continue
        if not in_props:
            continue
        if len(line) - len(line.lstrip()) <= 6:
            in_props = False
            continue
        f = FIELD_8.match(line)
        if f:
            schemas[current].add(f.group(1))
    return schemas


def ts_interfaces() -> dict[str, tuple[set[str], str | None]]:
    """interface 名 -> (自身字段, 父接口名)。"""
    result: dict[str, tuple[set[str], str | None]] = {}
    current: str | None = None
    fields: set[str] = set()
    parent: str | None = None
    for line in TYPES.read_text(encoding="utf-8").split("\n"):
        m = IFACE.match(line)
        if m:
            if current:
                result[current] = (fields, parent)
            current, fields, parent = m.group(1), set(), m.group(2)
            continue
        if current is None:
            continue
        if line.startswith("}"):
            result[current] = (fields, parent)
            current = None
            continue
        f = TS_FIELD.match(line)
        if f:
            fields.add(f.group(1))
    if current:
        result[current] = (fields, parent)
    return result


def with_parents(name: str, table: dict[str, tuple[set[str], str | None]], seen: set[str]) -> set[str]:
    if name in seen or name not in table:
        return set()
    seen.add(name)
    fields, parent = table[name]
    return set(fields) | (with_parents(parent, table, seen) if parent else set())


def main() -> int:
    problems: list[str] = []
    if not SPEC.exists() or not TYPES.exists():
        print(f"[FAIL] 找不到 {SPEC.relative_to(ROOT)} 或 {TYPES.relative_to(ROOT)}")
        return 1

    schemas = spec_schemas()
    interfaces = ts_interfaces()

    # 守卫：解析器退化时必须报红，而不是「什么都没比」地报绿
    if len(schemas) < MIN_SCHEMAS:
        print(f"[FAIL] 契约里只解析出 {len(schemas)} 个 schema（预期 ≥ {MIN_SCHEMAS}），解析器或文件结构变了")
        return 1
    if len(interfaces) < MIN_INTERFACES:
        print(f"[FAIL] types.ts 里只解析出 {len(interfaces)} 个 interface（预期 ≥ {MIN_INTERFACES}），解析器或文件结构变了")
        return 1

    common = sorted(set(schemas) & set(interfaces))
    if len(common) < MIN_COMMON:
        print(f"[FAIL] 只有 {len(common)} 个同名结构（预期 ≥ {MIN_COMMON}），命名约定或解析口径变了")
        return 1

    # 配对：同名优先，别名为补充。别名本身也要有反证，否则写错一个名字就等于悄悄不守。
    pairs: list[tuple[str, str]] = [(name, name) for name in common]
    paired_schemas: set[str] = set(common)
    paired_ts: set[str] = set(common)
    for ts_name, targets in ALIASES.items():
        names = (targets,) if isinstance(targets, str) else tuple(targets)
        if not names:
            problems.append(f"别名 {ts_name} 没有指向任何 schema")
            continue
        if len(set(names)) != len(names):
            problems.append(f"别名 {ts_name} 重复登记了同一个 schema：{names}")
            continue
        if ts_name in common:
            problems.append(f"{ts_name} 在契约里有同名 schema，别名与同名配对撞车")
            continue
        if ts_name not in interfaces:
            problems.append(f"别名 {ts_name} 在 types.ts 里没有这个 interface")
            continue
        broken = False
        for schema_name in names:
            if ts_name == schema_name:
                problems.append(f"别名 {ts_name} 的两侧同名，应直接生效于同名配对，不该写进 ALIASES")
                broken = True
                break
            if schema_name not in schemas:
                problems.append(f"别名 {ts_name} 指向的契约 schema {schema_name} 不存在")
                broken = True
                break
            if schema_name in paired_schemas:
                problems.append(f"契约 schema {schema_name} 被两个（组）配对同时登记：{ts_name} 与已有的那个")
                broken = True
                break
        if broken:
            continue
        for schema_name in names:
            pairs.append((ts_name, schema_name))
            paired_schemas.add(schema_name)
        paired_ts.add(ts_name)

    # 未配对的结构必须显式豁免：不配对 ≠ 不需要配对，而「没人知道漏了什么」正是 ADR 0151 的洞。
    unpaired_schemas = sorted(set(schemas) - paired_schemas)
    for name in unpaired_schemas:
        if name not in UNPAIRED_SCHEMAS:
            problems.append(
                f"契约 schema {name} 既没有配对也没有豁免——要么加进 ALIASES、要么在 UNPAIRED_SCHEMAS 里写明不配对的理由"
            )
    for name in sorted(UNPAIRED_SCHEMAS):
        if name not in unpaired_schemas:
            problems.append(f"豁免表里的契约 schema {name} 已经不缺了（已配对或已删除），删掉这条豁免")
    unpaired_ts = sorted(set(interfaces) - paired_ts)
    for name in unpaired_ts:
        if name not in UNPAIRED_TS:
            problems.append(
                f"types.ts 的 interface {name} 既没有配对也没有豁免——要么加进 ALIASES、要么在 UNPAIRED_TS 里写明不配对的理由"
            )
    for name in sorted(UNPAIRED_TS):
        if name not in unpaired_ts:
            problems.append(f"豁免表里的 interface {name} 已经不缺了（已配对或已删除），删掉这条豁免")

    spec_fields = 0
    ts_fields = 0
    for ts_name, schema_name in sorted(pairs):
        spec_side = schemas[schema_name]
        ts_side = with_parents(ts_name, interfaces, set())
        spec_fields += len(spec_side)
        ts_fields += len(ts_side)
        label = ts_name if ts_name == schema_name else f"{ts_name}（契约 {schema_name}）"
        if spec_side == ts_side:
            continue
        if not spec_side:
            problems.append(f"{label}：契约里一个字段都没解析到（schema 结构异常）")
            continue
        contract_only = sorted(spec_side - ts_side)
        ts_only = sorted(ts_side - spec_side)
        if contract_only:
            problems.append(
                f"{label}：契约有 {', '.join(contract_only)}，types.ts 没有——后端返回了但前端类型没写，取字段只能靠断言"
            )
        if ts_only:
            problems.append(
                f"{label}：types.ts 有 {', '.join(ts_only)}，契约没有——外部按契约写代码会漏字段，文档里也查不到"
            )

    if problems:
        print(f"[FAIL] 控制台类型与契约有 {len(problems)} 处字段不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 控制台类型与控制台响应契约双向一致：")
    print(f"  同名结构：{len(common)} 个（契约共 {len(schemas)} 个 schema，types.ts 共 {len(interfaces)} 个 interface）")
    if ALIASES:
        groups = sum(1 for v in ALIASES.values() if not isinstance(v, str))
        print(f"  显式别名：{len(ALIASES)} 组、配对 {len(pairs) - len(common)} 对（其中 {groups} 组是一对多），逐字段双向比")
    print(
        f"  显式豁免：契约侧 {len(UNPAIRED_SCHEMAS)} 个、TS 侧 {len(UNPAIRED_TS)} 个"
        f"（未配对的 {len(unpaired_schemas)} / {len(unpaired_ts)} 全部登记在册，新增未登记即红）"
    )
    print(f"  字段：契约侧 {spec_fields} 个、TS 侧 {ts_fields} 个（TS 含 extends 继承），逐个结构完全相等")
    return 0


if __name__ == "__main__":
    sys.exit(main())
