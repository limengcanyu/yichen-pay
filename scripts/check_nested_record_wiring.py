#!/usr/bin/env python3
"""record 的嵌套对象与数组元素必须与契约 schema 接线一致（ADR 0255）。

M203 / M204 / M206 把 record 的顶层字段守住了，但对象字段与数组字段只检查了「有没有」：
`PaymentDetailView.refunds` 从 `List<RefundRow>` 改成 `List<PaymentRow>`、`SettlementDetailView.statement`
从 `SettlementStatementView` 换成另一张已存在的 schema、`allOf` 可空对象改了 `$ref`、或
`List<String>` 的 items 类型漂移，顶层守卫仍然全绿——因为被引用的 record 各自仍能与自己的
schema 配对，只是「这个字段指向谁」断线了。请求体侧 M206 同样只检查数组字段是容器，不核对元素
类型；嵌套对象字段只检查字段名存在。

本脚本以 M203 / M204 / M206 的「已配对 record」并集为锚点（ConsoleViews 全量 + 控制器响应闭包 +
请求体根 record，递归展开嵌套字段引用到的 record），只核对非标量字段的接线：

  R1 配对闭包：三类根 record 合并后，对象字段 / 数组元素引用到的 record 也必须能找到定义并配对
     契约 schema；找不到定义、同名多定义且字段不同、或没有配对 schema，直接报红。
  R2 对象字段：Java record 字段 ↔ 契约字段 `$ref`（或单 `$ref` 的 `allOf` 可空包装）必须指向
     该 record 对应的 schema；Java 是数组 / 标量而契约非标量、或 Java 是 record 而契约是数组 /
     内联对象 / 组合结构，都报红。
  R3 数组字段：Java `List<T>` / `Set<T>` / `Collection<T>` / `T[]` ↔ 契约 `type: array`；
     - T 是 record：`items.$ref` 必须指向 T 对应的 schema；
     - T 是标量（String / int / Integer / long / Long / boolean / Boolean / LocalDate / Instant）：
       `items` 必须是匹配的标量 schema（或 String 上的字符串枚举 `$ref`），类型 / format 不匹配即报红；
     - Java 不是容器而契约是数组，或容器元素类型不支持，都报红。
  自证下限（ADR 0165）：配对 record ≥ 140（146）、非标量字段 ≥ 65（72）、对象字段 ≥ 28（32）、
     数组元素 record ≥ 30（33）、标量数组 ≥ 6（7）；低于下限或解析失败 exit 2，接线不一致 exit 1。

只读脚本，不修改任何文件。CI 在 console job 里运行（与 M203 / M204 / M206 同组）。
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
import check_console_view_shapes as view_shapes  # noqa: E402  ADR 0251 类型族与 record 解析单一来源
import check_controller_response_shapes as response_shapes  # noqa: E402  ADR 0252 响应闭包与别名
import check_request_body_shapes as request_shapes  # noqa: E402  ADR 0254 请求体别名与 record 解析

SCALAR_JAVA = {
    "String",
    "int",
    "Integer",
    "long",
    "Long",
    "boolean",
    "Boolean",
    "LocalDate",
    "Instant",
}

MIN_RECORDS = 140
MIN_NESTED_FIELDS = 65
MIN_OBJECT_FIELDS = 28
MIN_ARRAY_RECORD_FIELDS = 30
MIN_SCALAR_ARRAY_FIELDS = 6

ARRAY_TYPE = re.compile(r"^(?:[A-Za-z_$][A-Za-z0-9_$]*\.)?(List|Set|Collection)\s*<\s*(.+?)\s*>$")
IDENTIFIER_TYPE = re.compile(r"^(?:[A-Za-z_$][A-Za-z0-9_$]*\.)*[A-Za-z_$][A-Za-z0-9_$]*$")
JSON_REF_PREFIX = "#/components/schemas/"


def build_aliases() -> dict[str, str]:
    aliases = dict(view_shapes.ALIASES)
    for source, table in (
        ("M204", response_shapes.ALIASES),
        ("M206", request_shapes.REQUEST_ALIASES),
    ):
        for record, schema in table.items():
            if record in aliases and aliases[record] != schema:
                raise ValueError(
                    f"别名冲突：{record} 在 M203 指向 {aliases[record]}，在 {source} 指向 {schema}"
                )
            aliases[record] = schema
    return aliases


def java_container(java_type: str) -> tuple[str, str | None]:
    """返回 (形态, 元素类型)：形态为 scalar / array / object / unsupported。"""
    clean = " ".join(java_type.strip().split())
    if clean in SCALAR_JAVA:
        return "scalar", None
    if clean.endswith("[]"):
        element = clean[:-2].strip()
        return ("unsupported", element) if not element else ("array", element)
    match = ARRAY_TYPE.fullmatch(clean)
    if match:
        element = match.group(2).strip()
        if "<" in element or "," in element:
            return "unsupported", element
        return "array", element
    if IDENTIFIER_TYPE.fullmatch(clean):
        return "object", clean
    return "unsupported", clean


def schema_ref_name(schema: object) -> tuple[str | None, str | None]:
    """取对象字段的 schema 引用名；支持直接 `$ref` 与单 `$ref` 的 allOf 包装。"""
    if not isinstance(schema, dict):
        return None, f"schema 不是对象：{schema!r}"
    if "$ref" in schema:
        reference = schema["$ref"]
        if isinstance(reference, str) and reference.startswith(JSON_REF_PREFIX):
            return reference[len(JSON_REF_PREFIX) :], None
        return None, f"$ref 不是 components/schemas 引用：{reference!r}"
    if "allOf" in schema:
        entries = schema.get("allOf")
        if (
            isinstance(entries, list)
            and len(entries) == 1
            and isinstance(entries[0], dict)
            and "$ref" in entries[0]
        ):
            reference = entries[0]["$ref"]
            if isinstance(reference, str) and reference.startswith(JSON_REF_PREFIX):
                return reference[len(JSON_REF_PREFIX) :], None
        return None, "allOf 不是单个 $ref 包装，无法核对嵌套 record 接线"
    return None, "没有 $ref，无法核对嵌套 record 接线"


def resolve_record_type(
    type_text: str, current_path: Path, by_name: dict[str, list[tuple[Path, list[tuple[str, str]]]]]
) -> tuple[Path, str, list[tuple[str, str]]] | str:
    """把嵌套字段的 Java 类型名解析成 record 定义；同名同字段可折叠，异种定义要求限定名。"""
    clean = type_text.strip().split(".")[-1]
    qualified = type_text.strip().split(".")
    candidates = by_name.get(clean, [])
    if len(qualified) >= 2:
        qualifier = qualified[-2]
        candidates = [
            (path, fields)
            for path, fields in candidates
            if path.stem == qualifier or path.stem == qualified[0]
        ]
    else:
        local = [
            (path, fields)
            for path, fields in candidates
            if path.resolve() == current_path.resolve()
        ]
        if local:
            candidates = local
    if not candidates:
        return f"类型 `{type_text}` 在 `app` 包找不到 record 定义"
    distinct = {tuple(fields) for _, fields in candidates}
    if len(distinct) > 1:
        where = "、".join(str(path.relative_to(APP_DIR)) for path, _ in candidates)
        return f"类型 `{type_text}` 在多个文件有不同定义（{where}），无法唯一解析"
    path, fields = candidates[0]
    return path, clean, fields


def response_closure_names() -> set[str]:
    """复用 M204 的控制器响应闭包口径：返回闭包里非 ConsoleViews 的 record 名。"""
    _, _, return_idents = response_shapes.controller_returns()
    records_nonconsole = response_shapes.load_records()
    console_names = set(view_shapes.java_records(CONSOLE_VIEWS))
    closure: set[str] = set()
    stack = [
        ident
        for ident in return_idents
        if ident in records_nonconsole and ident not in console_names
    ]
    while stack:
        name = stack.pop()
        if name in closure:
            continue
        closure.add(name)
        for fields in records_nonconsole[name]:
            for _, java_type in fields:
                for ident in response_shapes.TYPE_IDENT.findall(java_type):
                    if (
                        ident in records_nonconsole
                        and ident not in console_names
                        and ident not in closure
                    ):
                        stack.append(ident)
    return closure


def request_root_names(
    by_file: dict[Path, dict[str, list[tuple[str, str]]]],
    by_name: dict[str, list[tuple[Path, list[tuple[str, str]]]]],
) -> set[str]:
    """复用 M206 的请求体端点解析：返回所有结构化请求体根 record 名。"""
    _, endpoints, _ = request_shapes.parse_controllers()
    contract_bodies, _, _ = request_shapes.parse_contract()
    names: set[str] = set()
    for key in set(endpoints) & set(contract_bodies):
        info = endpoints[key]
        if info["body"] is None:
            continue
        body_type = info["body"][0]
        if body_type == "String" or body_type.endswith(".String"):
            continue
        resolved = request_shapes.resolve_record(
            body_type, APP_DIR / str(info["file"]), by_file, by_name
        )
        if isinstance(resolved, str):
            continue
        _, name, _ = resolved
        names.add(name)
    return names


def scalar_item_matches(java_type: str, schema: dict) -> tuple[bool, str]:
    kind = schema.get("type")
    fmt = schema.get("format")
    if java_type == "String":
        return kind == "string" and fmt not in ("date", "date-time"), "type: string"
    if java_type == "LocalDate":
        return kind == "string" and fmt == "date", "type: string, format: date"
    if java_type == "Instant":
        return kind == "string" and fmt == "date-time", "type: string, format: date-time"
    if java_type in ("int", "Integer"):
        return kind == "integer" and fmt in (None, "int32"), "type: integer（int32 / 无 format）"
    if java_type in ("long", "Long"):
        return kind == "integer" and fmt in (None, "int64"), "type: integer（int64 / 无 format）"
    if java_type in ("boolean", "Boolean"):
        return kind == "boolean", "type: boolean"
    return False, f"不支持的标量类型 {java_type}"


def main() -> int:
    try:
        spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
        schemas = ((spec or {}).get("components") or {}).get("schemas") or {}
        aliases = build_aliases()
        console_records = view_shapes.java_records(CONSOLE_VIEWS)
        by_file, by_name = request_shapes.load_record_definitions()
        response_names = response_closure_names()
        request_names = request_root_names(by_file, by_name)
    except (OSError, SystemExit, ValueError, yaml.YAMLError) as error:
        print(f"[FAIL] 嵌套 record 接线解析失败：{error}（ADR 0255）")
        return 2

    roots: dict[str, list[tuple[Path, list[tuple[str, str]]]]] = {}
    for name, fields in console_records.items():
        roots.setdefault(name, []).append((CONSOLE_VIEWS, fields))
    for name in sorted(response_names):
        for path, fields in by_name.get(name, []):
            if path.resolve() != CONSOLE_VIEWS.resolve():
                roots.setdefault(name, []).append((path, fields))
    for name in sorted(request_names):
        for path, fields in by_name.get(name, []):
            roots.setdefault(name, []).append((path, fields))

    problems: list[str] = []
    visited: set[tuple[str, tuple[tuple[str, str], ...]]] = set()
    queue: list[tuple[str, Path, list[tuple[str, str]]]] = []
    for name in sorted(roots):
        for path, fields in roots[name]:
            queue.append((name, path, fields))

    record_count = 0
    nested_fields = 0
    object_fields = 0
    array_record_fields = 0
    scalar_array_fields = 0

    while queue:
        record_name, record_path, fields = queue.pop()
        signature = tuple(fields)
        key = (record_name, signature)
        if key in visited:
            continue
        visited.add(key)
        record_count += 1
        schema_name = aliases.get(record_name, record_name)
        schema = schemas.get(schema_name)
        if not isinstance(schema, dict):
            problems.append(
                f"{record_name}：找不到配对的契约 schema {schema_name}（ADR 0255）"
            )
            continue
        properties = schema.get("properties") or {}
        label = f"{record_path.relative_to(APP_DIR)}:{record_name}（schema {schema_name}）"
        for field, java_type in fields:
            schema_field = properties.get(field)
            if schema_field is None:
                continue  # 字段名缺失由 M203 / M204 / M206 报，这里只管非标量接线
            shape, element = java_container(java_type)
            if view_shapes.is_scalar(schema_field, schemas):
                if shape == "array":
                    problems.append(
                        f"{label}.{field}：Java 是数组 `{java_type}`，契约字段是标量——"
                        "数组 / 对象形态不一致（ADR 0255）"
                    )
                elif shape == "object":
                    problems.append(
                        f"{label}.{field}：Java 是对象 `{java_type}`，契约字段是标量——"
                        "对象 / 标量形态不一致（ADR 0255）"
                    )
                continue

            nested_fields += 1
            if shape == "scalar":
                problems.append(
                    f"{label}.{field}：Java 是标量 `{java_type}`，契约字段是非标量对象 / 数组——"
                    "形态不一致（ADR 0255）"
                )
                continue
            if shape == "unsupported":
                problems.append(
                    f"{label}.{field}：不支持的字段类型 `{java_type}`（ADR 0255）"
                )
                continue

            if shape == "array":
                if not (
                    isinstance(schema_field, dict)
                    and schema_field.get("type") == "array"
                ):
                    problems.append(
                        f"{label}.{field}：Java 是数组 `{java_type}`，契约字段不是 array——"
                        "形态不一致（ADR 0255）"
                    )
                    continue
                items = schema_field.get("items")
                if not isinstance(items, dict) or not items:
                    problems.append(
                        f"{label}.{field}：契约数组缺少 items，无法核对元素类型（ADR 0255）"
                    )
                    continue
                element_name = (element or "").rsplit(".", 1)[-1]
                if element_name in SCALAR_JAVA:
                    scalar_array_fields += 1
                    if "$ref" in items:
                        target = items.get("$ref")
                        target_name = (
                            target[len(JSON_REF_PREFIX) :]
                            if isinstance(target, str) and target.startswith(JSON_REF_PREFIX)
                            else None
                        )
                        definition = schemas.get(target_name) if target_name else None
                        if not (
                            element_name == "String"
                            and isinstance(definition, dict)
                            and definition.get("type") == "string"
                        ):
                            problems.append(
                                f"{label}.{field}：Java 标量数组 `{java_type}` 的契约 items 指向 "
                                f"{target!r}，但 `String` 枚举之外不接受 $ref 元素（ADR 0255）"
                            )
                    else:
                        ok, expected = scalar_item_matches(element_name, items)
                        if not ok:
                            problems.append(
                                f"{label}.{field}：Java `{java_type}` 要求契约 items {expected}，"
                                f"实际 {items}（ADR 0255）"
                            )
                    continue

                array_record_fields += 1
                ref, error = schema_ref_name(items)
                if error:
                    problems.append(
                        f"{label}.{field}：元素 record {element} 的契约 items {error}（ADR 0255）"
                    )
                    continue
                expected = aliases.get(element_name, element_name)
                if expected not in schemas:
                    problems.append(
                        f"{label}.{field}：元素 record {element_name} 没有配对 schema {expected}（ADR 0255）"
                    )
                if ref != expected:
                    problems.append(
                        f"{label}.{field}：数组元素 record {element_name} 应指向 schema {expected}，"
                        f"契约 items 却指向 {ref}——元素接线错了（ADR 0255）"
                    )
                resolved = resolve_record_type(element or "", record_path, by_name)
                if isinstance(resolved, str):
                    problems.append(
                        f"{label}.{field}：数组元素 {element_name} 解析不到 record 定义：{resolved}（ADR 0255）"
                    )
                else:
                    nested_path, nested_name, nested_fields_def = resolved
                    queue.append((nested_name, nested_path, nested_fields_def))
                continue

            # shape == object
            object_fields += 1
            base = (element or "").rsplit(".", 1)[-1]
            expected = aliases.get(base, base)
            ref, error = schema_ref_name(schema_field)
            if error:
                problems.append(
                    f"{label}.{field}：Java 对象字段 {base} 的契约字段{error}（ADR 0255）"
                )
                continue
            if expected not in schemas:
                problems.append(
                    f"{label}.{field}：对象字段 {base} 没有配对 schema {expected}（ADR 0255）"
                )
            if ref != expected:
                problems.append(
                    f"{label}.{field}：对象字段 {base} 应指向 schema {expected}，"
                    f"契约却指向 {ref}——对象接线错了（ADR 0255）"
                )
            target = schemas.get(ref)
            if not isinstance(target, dict):
                problems.append(
                    f"{label}.{field}：契约引用的 schema {ref} 不存在（ADR 0255）"
                )
            resolved = resolve_record_type(element or "", record_path, by_name)
            if isinstance(resolved, str):
                problems.append(
                    f"{label}.{field}：对象字段 {base} 解析不到 record 定义：{resolved}（ADR 0255）"
                )
            else:
                nested_path, nested_name, nested_fields_def = resolved
                queue.append((nested_name, nested_path, nested_fields_def))

    if record_count < MIN_RECORDS:
        problems.append(
            f"只解析到 {record_count} 个配对 record（下限 {MIN_RECORDS}）：解析可能没咬住（ADR 0255）"
        )
    if nested_fields < MIN_NESTED_FIELDS:
        problems.append(
            f"只解析到 {nested_fields} 个非标量字段（下限 {MIN_NESTED_FIELDS}）：解析可能没咬住（ADR 0255）"
        )
    if object_fields < MIN_OBJECT_FIELDS:
        problems.append(
            f"只解析到 {object_fields} 个对象字段（下限 {MIN_OBJECT_FIELDS}）：解析可能没咬住（ADR 0255）"
        )
    if array_record_fields < MIN_ARRAY_RECORD_FIELDS:
        problems.append(
            f"只解析到 {array_record_fields} 个 record 数组字段（下限 {MIN_ARRAY_RECORD_FIELDS}）："
            "解析可能没咬住（ADR 0255）"
        )
    if scalar_array_fields < MIN_SCALAR_ARRAY_FIELDS:
        problems.append(
            f"只解析到 {scalar_array_fields} 个标量数组字段（下限 {MIN_SCALAR_ARRAY_FIELDS}）："
            "解析可能没咬住（ADR 0255）"
        )
    if problems:
        # 区分退化（exit 2）与真实差异（exit 1）：下限失败看上面 appended 的「解析可能没咬住」
        if any("解析可能没咬住" in item for item in problems):
            print(f"[FAIL] 嵌套 record 接线解析退化，共 {len(problems)} 处（ADR 0255）：")
            for item in problems:
                print(f"  - {item}")
            return 2
        print(f"[FAIL] 嵌套对象 / 数组元素与契约 schema 接线不一致，共 {len(problems)} 处（ADR 0255）：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print(
        f"[OK] 已配对 record 的嵌套对象与数组元素全部接线：{record_count} 个 record / "
        f"{nested_fields} 个非标量字段（{object_fields} 个对象、{array_record_fields} 个 record 数组、"
        f"{scalar_array_fields} 个标量数组），对象与数组元素都指向配对 schema（ADR 0255）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
