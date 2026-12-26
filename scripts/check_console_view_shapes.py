#!/usr/bin/env python3
"""校验控制台视图 record 与契约 schema 的字段形状一致（ADR 0185）。

退款这条链上有三处独立手抄的同一份结构：

  * 契约 `components.schemas.Refund`（被 `RefundPage.items` 与 `PaymentDetail.refunds` 引用）；
  * 后端 `ConsoleViews.RefundRow`（控制台退款表每一行的真实来源）；
  * 前端 `types.ts` 的 `ConsoleRefund`（由 `check_console_types_contract.py` 的显式别名守住）。

前端那一侧 ADR 0185 已经接上；**后端视图这一侧此前没有任何守卫**：`OpenApiContractTest` 只反射
控制器的路径与方法（ADR 0142 / 0147），不看返回值里的字段。于是「后端改了 `RefundRow` 的字段名、
契约没改」这种漂移，会让按契约写代码的调用方拿不到那个字段，而所有测试与守卫全绿。

判定（本期只登记退款一组，`VIEW_FOR_SCHEMA` 是扩展点，不假装覆盖全仓）：

  R1 字段名双向：record 组件集合 == schema properties 键集合；
  R2 标量字段类型映射：string / date-time / integer[int64|int32] / boolean / 指向字符串枚举的 $ref。
     对象、数组、`allOf` 这类复合形状**只判存在、不比类型**——它们的形状由各自的 schema 守，
     在这里递归展开只会让本脚本变成第二个契约解析器（取舍写在 ADR 0185）；
  R3 必填性：record 用基本类型（long / int / boolean）的字段必须在 schema required 里，
     否则服务端不返回时前端拿到的就是 undefined；
  R4 两侧都必须真实抽到（record 解析不出组件、schema 找不到，都按解析口径失效报红，ADR 0165）。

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

# 后端视图 record 名 -> 契约 schema 名。加一组 = 多守一份结构；不登记就不是「没问题」，是没人看。
VIEW_FOR_SCHEMA: dict[str, str] = {
    # 控制台退款表的一行（ADR 0066 / 0119）。契约 `Refund` 被 `RefundPage.items` 与
    # `PaymentDetail.refunds` 两处引用，是这份结构的唯一声明处。
    "RefundRow": "Refund",
}

PRIMITIVES = {"long", "int", "boolean"}

MIN_VIEWS = 1
MIN_FIELDS = 8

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
    """这个契约片段是不是「标量」（能可靠映射到 Java 基本类型或 String/Instant）。"""
    if any(key in schema for key in ("allOf", "oneOf", "anyOf")):
        return False
    if "$ref" in schema:
        target = schema["$ref"].rsplit("/", 1)[-1]
        definition = schemas.get(target) or {}
        return definition.get("type") == "string" and "allOf" not in definition
    return schema.get("type") in ("string", "integer", "boolean")


def expected_java(schema: dict, schemas: dict) -> str:
    """标量片段的期望 Java 类型；表外组合抛 Unsupported。"""
    if "$ref" in schema:
        return "String"  # 只有字符串枚举会走到这里（is_scalar 已判过）
    kind = schema.get("type")
    fmt = schema.get("format")
    if kind == "string":
        return "Instant" if fmt == "date-time" else "String"
    if kind == "integer":
        if fmt == "int64":
            return "long"
        if fmt == "int32":
            return "int"
        raise Unsupported("integer 缺 format，无法判定 int32/int64")
    if kind == "boolean":
        return "boolean"
    raise Unsupported(f"type={kind!r} / format={fmt!r} 不在映射表里")


def main() -> int:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = (spec.get("components") or {}).get("schemas") or {}
    records = java_records(CONSOLE_VIEWS)

    if len(VIEW_FOR_SCHEMA) < MIN_VIEWS:
        print(f"[FAIL] 登记表只有 {len(VIEW_FOR_SCHEMA)} 组，少于 {MIN_VIEWS}，脚本读错了结构")
        return 2

    problems: list[str] = []
    total_fields = 0

    for record_name, schema_name in VIEW_FOR_SCHEMA.items():
        fields = records.get(record_name)
        if not fields:
            problems.append(f"{record_name}：ConsoleViews.java 里找不到这个 record（ADR 0185）")
            continue
        schema = schemas.get(schema_name)
        if not isinstance(schema, dict):
            problems.append(f"{record_name}：契约里找不到 schema {schema_name}（ADR 0185）")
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

        total_fields += len(properties)
        java_names = {name for name, _ in fields}
        for missing in sorted(set(properties) - java_names):
            problems.append(
                f"{record_name}：契约有 {missing}、视图 record 没有——契约承诺了后端不返回的字段（ADR 0185）"
            )
        for extra in sorted(java_names - set(properties)):
            problems.append(
                f"{record_name}：视图 record 有 {extra}、契约没有——后端返回了但文档查不到，"
                "按契约写代码的调用方拿不到（ADR 0185）"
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
                expected = expected_java(schema_field, schemas)
            except Unsupported as error:
                problems.append(f"{record_name}.{field}：{error}（ADR 0185）")
                continue
            if java_type != expected:
                problems.append(
                    f"{record_name}.{field}：契约类型映射到 {expected}，record 是 {java_type}——类型不匹配（ADR 0185）"
                )

    if total_fields < MIN_FIELDS:
        problems.append(
            f"登记的结构只解析出 {total_fields} 个字段，少于 {MIN_FIELDS}：解析可能没咬住（ADR 0185）"
        )

    if problems:
        print(f"[FAIL] 控制台视图 record 与契约 schema 不一致：{len(problems)} 处（ADR 0185）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] 控制台视图 record 与契约 schema 一致：{len(VIEW_FOR_SCHEMA)} 组、{total_fields} 个字段，"
        "字段名双向相等、基本类型字段均在 required 里、标量类型映射逐字段成立"
        f"（{'、'.join(f'{k} → {v}' for k, v in VIEW_FOR_SCHEMA.items())}）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
