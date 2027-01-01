#!/usr/bin/env python3
"""校验控制台视图 record 与契约 schema 的字段形状一致（ADR 0185，全量扩展见 ADR 0251）。

退款这条链上有三处独立手抄的同一份结构：

  * 契约 `components.schemas.Refund`（被 `RefundPage.items` 与 `PaymentDetail.refunds` 引用）；
  * 后端 `ConsoleViews.RefundRow`（控制台退款表每一行的真实来源）；
  * 前端 `types.ts` 的 `ConsoleRefund`（由 `check_console_types_contract.py` 的显式别名守住）。

ADR 0185 只登记了退款一组，`VIEW_FOR_SCHEMA` 是当时的扩展点。结果 `ConsoleViews.java` 里
117 个 record 只有 1 个被比过：其余 116 个（支付行 / 订单详情 / 对账行 / 总览 / 账本 / 结算 /
月报 / 订阅 / 账单……）在契约里也各有一份同名或别名的 schema，但**后端字段改名、契约没改**
时全部守卫与构建照绿，按契约写代码的调用方拿不到那个字段。ADR 0251 把口径改成「全量覆盖」：

  R1 登记完备：`ConsoleViews.java` 里每个 record 必须被契约 schema 覆盖——同名自动配对；
     名字不同但语义相同的写在 `ALIASES` 并注明理由；没配对又没登记别名 = 报红；
  R2 字段名双向：record 组件不得有 schema 没有的字段（后端返回了、文档查不到）；
     契约 required 字段不得缺席（契约承诺一定在、后端不返回）；契约的**可选**字段允许
     列表投影不返回（如 `PlanRow` 是 `PlanDetail` 的严格子集，price* 三个字段可选）；
  R3 标量字段类型映射：string / date-time / date / integer[int64|int32|无 format] / boolean /
     指向字符串枚举的 $ref；基本类型拆箱（long/Long、int/Integer、boolean/Boolean）分别比较。
     对象、数组、`allOf` 这类复合形状只判存在、不比类型（ADR 0185 的取舍）；
  R4 基本类型必填：record 用基本类型（long / int / boolean）的字段必须在 schema required 里；
  R5 两侧都必须真实抽到：record 解析不出组件、schema 找不到、契约结构退化为空，都按解析
     口径失效报红（ADR 0165）；登记的视图数 ≥ 110、字段数 ≥ 650、标量字段数 ≥ 500。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
CONSOLE_VIEWS = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleViews.java"

# 名字与契约 schema 不同的后端视图：record 名 -> 契约 schema 名（ADR 0251）。
# 同名自动配对，不在这里重复写；这里只列「名字不同、结构是同一份」的，逐条注明理由。
ALIASES: dict[str, str] = {
    # --- 登录 / 用户
    "LoginRequest": "ConsoleLoginRequest",  # 契约加 Console 前缀区分控制台登录
    "CsrfResponse": "CsrfToken",
    "UserView": "ConsoleUser",
    "UserRow": "ConsoleUserRow",
    # --- 支付 / 退款
    "PaymentRow": "ConsolePayment",  # 契约里支付列表行叫 ConsolePayment
    "PaymentDetailView": "PaymentDetail",
    "RefundRow": "Refund",  # 控制台退款表一行，契约复用开放 API 的 Refund（ADR 0185）
    "RefundDetailView": "RefundDetail",
    # --- 统计 / 对账
    "DailyStatRow": "ConsoleDailyStatRow",
    "DailyStatsView": "ConsoleDailyStats",
    "ReconciliationDailyRow": "ConsoleReconciliationDailyRow",
    "ReconciliationDailyView": "ConsoleReconciliationDaily",
    "ReconBatchRow": "BatchSummary",
    "ResolveTicketRequest": "ResolveRequest",
    # --- 商户 / 密钥 / Webhook
    "MerchantRow": "Merchant",
    "ApiKeyRow": "MerchantApiKey",
    "WebhookConfigView": "MerchantWebhookConfig",
    "WebhookDeliveryRow": "WebhookDelivery",
    # --- 计费 / 套餐
    "ChargeAttemptRow": "ChargeAttempt",
    "ChargeRetryResponse": "ChargeRetryResult",
    "PlanRow": "PlanDetail",  # 列表投影是 PlanDetail 的严格子集（price* 三字段可选，列表不返回）
    "AddPlanPriceConsoleRequest": "AddPlanPriceRequest",  # 控制台加价走同一请求体
    "SubscriptionRow": "Subscription",  # 列表投影（契约补齐了账期快照与待变更快照，见 ADR 0251）
    "InvoiceRow": "Invoice",
}

PRIMITIVES = {"long", "int", "boolean"}
INT_FAMILIES = {"int": "int", "Integer": "int", "long": "long", "Long": "long"}
BOOLS = {"boolean", "Boolean"}

MIN_VIEWS = 110
MIN_FIELDS = 650
MIN_SCALAR_FIELDS = 500

RECORD = re.compile(r"\brecord\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(")
ANNOTATION = re.compile(r"@[A-Za-z_][A-Za-z0-9_.]*(?:\([^)]*\))?\s*")


class Unsupported(Exception):
    """契约里出现了类型映射表覆盖不到的标量写法。"""


def split_components(text: str, start: int) -> list[str]:
    """从 record 的 `(` 之后按顶层逗号切组件。泛型尖括号与注解括号都算嵌套。"""
    parts: list[str] = []
    depth = 0
    current: list[str] = []
    for index in range(start, len(text)):
        ch = text[index]
        if ch in "(<[{":
            depth += 1
            current.append(ch)
        elif ch in ")>]}":
            if depth == 0:
                parts.append("".join(current).strip())
                return [p for p in parts if p]
            depth -= 1
            current.append(ch)
        elif ch == "," and depth == 0:
            parts.append("".join(current).strip())
            current = []
        else:
            current.append(ch)
    raise SystemExit("record 的组件列表没有闭合")


def java_records(path: Path) -> dict[str, list[tuple[str, str]]]:
    """record 名 -> [(字段名, Java 类型)]。同一文件里的嵌套 record 一并收。"""
    records: dict[str, list[tuple[str, str]]] = {}
    text = path.read_text(encoding="utf-8")
    for match in RECORD.finditer(text):
        name = match.group(1)
        fields: list[tuple[str, str]] = []
        for component in split_components(text, match.end()):
            cleaned = ANNOTATION.sub("", component).strip()
            # 组件里可能带 javadoc 残留的 `/** ... */`，剥掉再切「类型 名称」
            cleaned = re.sub(r"/\*\*.*?\*/", "", cleaned, flags=re.S).strip()
            pieces = cleaned.rsplit(None, 1)
            if len(pieces) != 2:
                raise SystemExit(f"{path.name} 的组件解析不出「类型 名称」：{component!r}")
            java_type, field = pieces
            fields.append((field, java_type))
        records[name] = fields
    return records


def is_scalar(schema: dict, schemas: dict) -> bool:
    """这个契约片段是不是「标量」（能可靠映射到 Java 基本类型 / String / Instant / LocalDate）。"""
    if any(key in schema for key in ("allOf", "oneOf", "anyOf")):
        return False
    if "$ref" in schema:
        target = schema["$ref"].rsplit("/", 1)[-1]
        definition = schemas.get(target) or {}
        return definition.get("type") == "string" and "allOf" not in definition
    return schema.get("type") in ("string", "integer", "boolean")


def expected_java(schema: dict, schemas: dict) -> set[str]:
    """标量片段的期望 Java 类型族；表外组合抛 Unsupported。"""
    if "$ref" in schema:
        return {"String"}  # 只有字符串枚举会走到这里（is_scalar 已判过）
    kind = schema.get("type")
    fmt = schema.get("format")
    if kind == "string":
        if fmt == "date-time":
            return {"Instant"}
        if fmt == "date":
            return {"LocalDate"}
        return {"String"}
    if kind == "integer":
        if fmt == "int64":
            return {"long", "Long"}
        if fmt == "int32":
            return {"int", "Integer"}
        # 契约未写 format 时，int/long 及其装箱类型都接受，但必须仍是整数族
        return {"int", "Integer", "long", "Long"}
    if kind == "boolean":
        return {"boolean", "Boolean"}
    raise Unsupported(f"type={kind!r} / format={fmt!r} 不在映射表里")


def main() -> int:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = (spec.get("components") or {}).get("schemas") or {}
    records = java_records(CONSOLE_VIEWS)

    if len(records) < MIN_VIEWS:
        print(
            f"[FAIL] ConsoleViews.java 只解析出 {len(records)} 个 record，少于 {MIN_VIEWS}："
            "解析可能没咬住（ADR 0251）"
        )
        return 2

    paired: dict[str, str] = {name: name for name in records if name in schemas}
    paired.update(ALIASES)

    problems: list[str] = []
    for record_name in records:
        if record_name not in paired:
            problems.append(
                f"{record_name}：ConsoleViews.java 里的 record 没有配对契约 schema，也没登记别名——"
                "后端响应形状没人看（ADR 0251）"
            )
    for record_name, schema_name in ALIASES.items():
        if record_name not in records:
            problems.append(
                f"{record_name}：ALIASES 登记了但 ConsoleViews.java 里找不到这个 record（ADR 0251）"
            )
        if schema_name not in schemas:
            problems.append(
                f"{record_name}：ALIASES 指向的契约 schema {schema_name} 不存在（ADR 0251）"
            )
        if schema_name == record_name:
            problems.append(f"{record_name}：ALIASES 不应登记同名配对（ADR 0251）")

    if problems:
        print(f"[FAIL] 控制台视图 record 与契约 schema 配对不全：{len(problems)} 处（ADR 0251）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        return 1

    total_fields = 0
    scalar_fields = 0

    for record_name, schema_name in sorted(paired.items()):
        fields = records.get(record_name)
        if not fields:
            problems.append(f"{record_name}：ConsoleViews.java 里找不到这个 record（ADR 0251）")
            continue
        schema = schemas.get(schema_name)
        if not isinstance(schema, dict):
            problems.append(f"{record_name}：契约里找不到 schema {schema_name}（ADR 0251）")
            continue
        if any(key in schema for key in ("allOf", "oneOf", "anyOf")):
            problems.append(
                f"{record_name}：schema {schema_name} 用了组合结构，本脚本不支持展开——"
                "请显式写 properties，否则会被当成空结构读过去（ADR 0165）"
            )
            continue
        properties = schema.get("properties") or {}
        required = set(schema.get("required") or [])
        if not properties:
            problems.append(f"{record_name}：schema {schema_name} 一个字段都没解析到（结构异常）")
            continue

        total_fields += len(fields)
        java_names = {name for name, _ in fields}
        for missing in sorted(set(properties) - java_names):
            if missing in required:
                problems.append(
                    f"{record_name}：契约 required 有 {missing}、视图 record 没有——"
                    "契约承诺一定返回，后端却不发这个键（ADR 0251）"
                )
            # 契约可选字段允许列表投影不返回（例如 PlanRow 的 price* 三字段）
        for extra in sorted(java_names - set(properties)):
            problems.append(
                f"{record_name}：视图 record 有 {extra}、契约没有——后端返回了但文档查不到，"
                "按契约写代码的调用方拿不到（ADR 0251）"
            )

        for field, java_type in fields:
            schema_field = properties.get(field)
            if schema_field is None:
                continue
            if java_type in PRIMITIVES and field not in required:
                problems.append(
                    f"{record_name}.{field}：Java 用基本类型 {java_type}，但契约没把它列进 required——"
                    "要么契约漏了必填，要么这里该用包装类型（ADR 0185）"
                )
            if not is_scalar(schema_field, schemas):
                continue  # 对象 / 数组 / 组合：只判存在，不比类型（ADR 0185 的取舍）
            try:
                allowed = expected_java(schema_field, schemas)
            except Unsupported as error:
                problems.append(f"{record_name}.{field}：{error}（ADR 0251）")
                continue
            scalar_fields += 1
            if java_type not in allowed:
                problems.append(
                    f"{record_name}.{field}：契约类型映射到 {' / '.join(sorted(allowed))}，"
                    f"record 是 {java_type}——类型不匹配（ADR 0251）"
                )

    degenerate: list[str] = []
    if total_fields < MIN_FIELDS:
        degenerate.append(
            f"配对视图只解析出 {total_fields} 个字段，少于 {MIN_FIELDS}：解析可能没咬住（ADR 0251）"
        )
    if scalar_fields < MIN_SCALAR_FIELDS:
        degenerate.append(
            f"标量字段只解析出 {scalar_fields} 个，少于 {MIN_SCALAR_FIELDS}：类型映射可能没跑（ADR 0251）"
        )

    if degenerate:
        print(f"[FAIL] 控制台视图形状守卫解析退化：{len(degenerate)} 处（ADR 0251）")
        for item in degenerate:
            print(f"  - {item}")
        return 2

    if problems:
        print(f"[FAIL] 控制台视图 record 与契约 schema 不一致：{len(problems)} 处（ADR 0251）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] 控制台视图 record 与契约 schema 一致：{len(paired)} 组 / {total_fields} 个字段"
        f"（{scalar_fields} 个标量逐字段比类型）；ConsoleViews.java 的 {len(records)} 个 record 全部配对，"
        "字段名双向相等（契约可选字段允许列表投影缺席）、基本类型字段均在 required 里（ADR 0251）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
