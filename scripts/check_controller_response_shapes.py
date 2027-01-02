#!/usr/bin/env python3
"""校验控制器返回的 service record 与契约 schema 形状一致（ADR 0252）。

M203 把 `ConsoleViews.java` 里的 117 个控制台视图 record 与契约 schema 全量配对了，但控制台
包之外还有一批响应 record 由控制器直接返回：

  * 开放 API：`PaymentApplicationService.PaymentDetail`（契约 `OpenPaymentDetail`）、
    `SubscriptionApplicationService.SubscriptionDetail` / `InvoiceDetail` / `PlanChangeQuote`、
    `PlanApplicationService.PlanDetail` / `PlanPriceDetail`、`PaymentMethodApplicationService.PaymentMethodDetail`；
  * 对账接口：`ReconciliationService.BatchDetail`（递归带出 `BatchSummary` / `ReconItem` /
    `ReconTicket`）、`RerunResult`（带出 `RerunComparison` / `DiffChange` / `RerunLog`）、
    `BatchResolveResult`；
  * 渠道流水导入 `ChannelStatementImportService.ImportResult`、套餐价目迁移
    `PlanPriceMigrationService.MigrationResult` / `MigrationBatchView`；
  * 控制器自身声明的 `IdResponse`，以及控制台控制器直接返回的上述 service record。

这些 record 不在 `ConsoleViews.java` 里，M203 的守卫看不到；`OpenApiContractTest` 只反射路径与
方法，不读返回类型字段；前端类型守卫只比 TS ↔ 契约，也不看后端 record。于是后端字段改名、
多返回字段或契约漏写时，所有测试、静态守卫与构建全绿。

口径与 ADR 0251 保持一致，但以「控制器方法返回类型」为锚点，避免把只在内部流转的 record
（例如 `AuditLogRepository.AuditLogPage`，控制器实际返回的是 `ConsoleViews.PageResponse`）误当响应：

  R1 登记完备：从 `*Controller.java` 的映射方法返回类型出发，递归展开字段里引用到的 record，
     得到「控制器响应 record 闭包」；闭包内每个 record 必须配对契约 schema——同名自动配对，
     名字不同写在 `ALIASES` 并注明理由；没有配对又没登记别名 = 报红；返回类型里的叶类型名
     （容器 / 框架包装除外）必须在 `app` 包的 record 定义里找得到，否则报红；闭包外同名
     record 不扫。
  R2 字段名双向：record 组件不得有 schema 没有的字段；schema 的 required 字段不得缺席；
     契约可选字段允许列表投影不返回；
  R3 标量字段类型映射：复用 ADR 0251 / 0185 的映射口径（string / date-time / date /
     integer[int64|int32|无 format] / boolean / 字符串枚举 `$ref`），整数族区分 int 与 long；
  R4 基本类型必填：record 用基本类型（long / int / boolean）的字段必须在 schema required 里；
  R5 两侧都必须真实抽到：解析出的控制器数、映射方法数、闭包 record 数、字段数、标量字段数
     低于下限时退出码 2（ADR 0165），不许「0 个响应全合规」；字段/类型不一致退出码 1。

只读脚本，不修改任何文件。CI 在 console job 里运行（与 M203 同组）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
APP_DIR = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app"
CONSOLE_VIEWS = APP_DIR / "console/ConsoleViews.java"
SPEC = ROOT / "docs/openapi.yaml"

sys.path.insert(0, str(ROOT / "scripts"))
import check_console_view_shapes as view_shapes  # noqa: E402  ADR 0251 的类型族与 record 解析单一来源

# 名字与契约 schema 不同的后端响应 record：record 名 -> 契约 schema 名（ADR 0252）。
# 同名自动配对，不在这里重复写；这里只列「名字不同、结构是同一份」的，逐条注明理由。
ALIASES: dict[str, str] = {
    "PaymentDetail": "OpenPaymentDetail",  # 开放 API 支付详情；控制台 PaymentDetail 是 ConsoleViews.PaymentDetailView
    "ImportResult": "StatementImportResult",  # 渠道流水导入结果，契约加 Statement 前缀
    "PaymentMethodDetail": "SubscriptionPaymentMethod",  # 订阅下挂支付方式，契约与前端都叫 Subscription* 语义
    "RerunLog": "ReconRerunLog",  # 对账重跑审计行，契约加 Recon 前缀
    "DiffChange": "RerunDiffChange",  # 重跑前后差异变化，契约加 Rerun 前缀
    "MigrationBatchView": "PlanPriceMigrationBatch",  # 价目迁移批次，契约按 PlanPriceMigration* 命名
    "MigrationResult": "PlanPriceMigrationResult",  # 价目迁移结果，同上
}

MIN_CONTROLLERS = 20
MIN_METHODS = 120
MIN_RECORDS = 18
MIN_FIELDS = 150
MIN_SCALAR_FIELDS = 140

MAPPING = re.compile(r"@(?:Get|Post|Put|Delete|Patch)Mapping\b")
PUBLIC_METHOD = re.compile(
    r"\bpublic\s+"
    r"((?:[A-Za-z_][A-Za-z0-9_$]*\.)*[A-Za-z_][A-Za-z0-9_$]*"
    r"(?:\s*<[^{;()]*?>)?(?:\s*\[\])?)"
    r"\s+[A-Za-z_][A-Za-z0-9_]*\s*\("
)
TYPE_IDENT = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\b")
TYPE_TOKEN = re.compile(r"[A-Za-z_][A-Za-z0-9_$]*(?:\.[A-Za-z_][A-Za-z0-9_$]*)*")
# 控制器签名里合法但不属于响应 record 的类型：容器 / 框架包装 / 标量。ConsoleViews 里的
# record 由 M203 单独覆盖，在 main 里按 console_records 跳过。
IGNORED_RETURN_TYPES = {
    "List",
    "Set",
    "Collection",
    "Map",
    "Optional",
    "ResponseEntity",
    "PageResponse",
    "String",
    "Object",
    "Void",
}


def return_type_names(type_text: str) -> set[str]:
    """把返回类型拆成叶子类型名：`ReconciliationService.BatchDetail` -> `BatchDetail`。"""
    flattened = type_text.replace("<", " ").replace(">", " ")
    names: set[str] = set()
    for token in TYPE_TOKEN.findall(flattened):
        simple = token.rsplit(".", 1)[-1]
        if simple and simple[0].isupper() and simple not in IGNORED_RETURN_TYPES:
            names.add(simple)
    return names


def controller_returns() -> tuple[int, int, set[str]]:
    """返回 (解析到的控制器数, 映射方法数, 返回类型的叶类型名集合)。"""
    controllers = 0
    methods = 0
    idents: set[str] = set()
    for path in sorted(APP_DIR.glob("**/*Controller.java")):
        text = path.read_text(encoding="utf-8")
        matches = list(MAPPING.finditer(text))
        if not matches:
            continue
        controllers += 1
        for index, match in enumerate(matches):
            end = matches[index + 1].start() if index + 1 < len(matches) else len(text)
            signature = PUBLIC_METHOD.search(text, match.end(), end)
            if signature is None:
                continue
            methods += 1
            idents.update(return_type_names(signature.group(1)))
    return controllers, methods, idents


def load_records() -> dict[str, dict[tuple[tuple[str, str], ...], list[str]]]:
    """record 名 -> {字段签名: [出现文件]}；ConsoleViews.java 归 M203 的脚本管，不在这里重复扫。"""
    records: dict[str, dict[tuple[tuple[str, str], ...], list[str]]] = {}
    for path in sorted(APP_DIR.rglob("*.java")):
        if path.resolve() == CONSOLE_VIEWS.resolve():
            continue
        parsed = view_shapes.java_records(path)
        relative = str(path.relative_to(APP_DIR))
        for name, fields in parsed.items():
            signature = tuple(fields)
            records.setdefault(name, {}).setdefault(signature, []).append(relative)
    return records


def main() -> int:
    try:
        controllers, methods, return_idents = controller_returns()
        records = load_records()
        console_records = set(view_shapes.java_records(CONSOLE_VIEWS))
    except SystemExit as error:
        print(f"[FAIL] 控制器响应形状解析失败：{error}（ADR 0252）")
        return 2

    if controllers < MIN_CONTROLLERS or methods < MIN_METHODS:
        print(
            f"[FAIL] 只解析到 {controllers} 个控制器 / {methods} 个映射方法"
            f"（下限 {MIN_CONTROLLERS} / {MIN_METHODS}）：解析可能没咬住（ADR 0252）"
        )
        return 2

    # 闭包：从控制器返回类型中的 record 出发，递归展开字段类型里引用到的非 ConsoleViews record。
    closure: set[str] = set()
    stack = [
        ident
        for ident in return_idents
        if ident in records and ident not in console_records
    ]
    while stack:
        name = stack.pop()
        if name in closure:
            continue
        closure.add(name)
        for fields in records[name]:
            for _, java_type in fields:
                for ident in TYPE_IDENT.findall(java_type):
                    if ident in records and ident not in console_records and ident not in closure:
                        stack.append(ident)

    if len(closure) < MIN_RECORDS:
        print(
            f"[FAIL] 控制器响应 record 闭包只有 {len(closure)} 个（下限 {MIN_RECORDS}）："
            "解析可能没咬住（ADR 0252）"
        )
        return 2

    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = (spec.get("components") or {}).get("schemas") or {}

    problems: list[str] = []
    for ident in sorted(
        ident
        for ident in return_idents
        if ident not in records and ident not in console_records
    ):
        problems.append(
            f"{ident}：控制器方法返回类型在 `app` 包找不到对应的 record 定义——"
            "要么漏了登记，要么返回类型改了名（ADR 0252）"
        )
    for name in sorted(closure):
        signatures = records[name]
        if len(signatures) > 1:
            where = "；".join(
                f"{files[0]} 等 {len(files)} 处" for files in signatures.values()
            )
            problems.append(
                f"{name}：非 ConsoleViews 的 record 有 {len(signatures)} 种不同定义"
                f"（{where}），同名响应无法唯一配对契约（ADR 0252）"
            )
    for record_name, schema_name in ALIASES.items():
        if record_name not in closure:
            problems.append(
                f"{record_name}：ALIASES 登记了但控制器响应闭包里找不到这个 record（ADR 0252）"
            )
        if schema_name not in schemas:
            problems.append(
                f"{record_name}：ALIASES 指向的契约 schema {schema_name} 不存在（ADR 0252）"
            )
        if schema_name == record_name:
            problems.append(f"{record_name}：ALIASES 不应登记同名配对（ADR 0252）")

    paired: dict[str, str] = {}
    for record_name in sorted(closure):
        schema_name = ALIASES.get(record_name, record_name)
        if schema_name not in schemas:
            problems.append(
                f"{record_name}：控制器返回的 record 没有配对契约 schema，也没登记别名——"
                "响应形状没人看（ADR 0252）"
            )
        else:
            paired[record_name] = schema_name

    if problems:
        print(f"[FAIL] 控制器响应 record 与契约 schema 配对不全：{len(problems)} 处（ADR 0252）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        return 1

    total_fields = 0
    scalar_fields = 0
    for record_name, schema_name in sorted(paired.items()):
        fields_list = list(records[record_name])
        if len(fields_list) != 1:
            continue  # 已在上面按重名冲突报出
        fields = list(fields_list[0])
        schema = schemas.get(schema_name)
        if not isinstance(schema, dict):
            problems.append(f"{record_name}：契约里找不到 schema {schema_name}（ADR 0252）")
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
                    f"{record_name}：契约 required 有 {missing}、响应 record 没有——"
                    "契约承诺一定返回，后端却不发这个键（ADR 0252）"
                )
        for extra in sorted(java_names - set(properties)):
            problems.append(
                f"{record_name}：响应 record 有 {extra}、契约没有——后端返回了但文档查不到，"
                "按契约写代码的调用方拿不到（ADR 0252）"
            )

        for field, java_type in fields:
            schema_field = properties.get(field)
            if schema_field is None:
                continue
            if java_type in view_shapes.PRIMITIVES and field not in required:
                problems.append(
                    f"{record_name}.{field}：Java 用基本类型 {java_type}，但契约没把它列进 required——"
                    "要么契约漏了必填，要么这里该用包装类型（ADR 0252）"
                )
            if not view_shapes.is_scalar(schema_field, schemas):
                continue
            try:
                allowed = view_shapes.expected_java(schema_field, schemas)
            except view_shapes.Unsupported as error:
                problems.append(f"{record_name}.{field}：{error}（ADR 0252）")
                continue
            scalar_fields += 1
            if java_type not in allowed:
                problems.append(
                    f"{record_name}.{field}：契约类型映射到 {' / '.join(sorted(allowed))}，"
                    f"record 是 {java_type}——类型不匹配（ADR 0252）"
                )

    degenerate: list[str] = []
    if total_fields < MIN_FIELDS:
        degenerate.append(
            f"配对响应 record 只解析出 {total_fields} 个字段，少于 {MIN_FIELDS}：解析可能没咬住（ADR 0252）"
        )
    if scalar_fields < MIN_SCALAR_FIELDS:
        degenerate.append(
            f"标量字段只解析出 {scalar_fields} 个，少于 {MIN_SCALAR_FIELDS}：类型映射可能没跑（ADR 0252）"
        )
    if degenerate:
        print(f"[FAIL] 控制器响应形状守卫解析退化：{len(degenerate)} 处（ADR 0252）")
        for item in degenerate:
            print(f"  - {item}")
        return 2

    if problems:
        print(f"[FAIL] 控制器响应 record 与契约 schema 不一致：{len(problems)} 处（ADR 0252）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] 控制器响应 record 与契约 schema 一致：{len(paired)} 组 / {total_fields} 个字段"
        f"（{scalar_fields} 个标量逐字段比类型）；{controllers} 个控制器 / {methods} 个映射方法"
        f"递归展开的 {len(closure)} 个 record 全部配对，字段名双向相等（契约可选字段允许投影缺席）、"
        "基本类型字段均在 required 里（ADR 0252）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
