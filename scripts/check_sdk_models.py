#!/usr/bin/env python3
"""校验 SDK 数据模型与契约 schema 双向一致（ADR 0184）。

ADR 0183 守住了 SDK 的端点与协议字面量，但没管**数据形状**。`yichen-pay-sdk` 的四个 record 是接入方
解析响应用的唯一模型，与契约 `components.schemas` 是两处独立手抄。`YichenPayClient` 的 `ObjectMapper`
显式关掉 `FAIL_ON_UNKNOWN_PROPERTIES`（服务端加字段不该炸客户端，这个取舍是对的），代价是**字段改名或
缺失完全静默**：`amountMinor` 被改成 `amount`，接入方拿到的 `long amountMinor` 就是 `0`，然后按 0 记账。
请求方向反着：Spring 默认开未知字段失败，SDK 多送字段被 400；少送 `idempotencyKey` 后端拿到 null，
幂等直接失效、重试变成重复下单。

判定：

  R1 字段名双向：SDK record 组件集合 == 契约 schema 的 properties 键集合；
  R2 必填性：SDK 用基本类型（long / int / boolean）的字段必须在契约 required 里——否则服务端不返回时
     Jackson 给 0，静默算错钱（反向不做：String 在 Java 里本就可空，从类型上判定不了）；
  R3 类型映射：契约 type/format ↔ Java 类型，映射表固定，**遇到表里没有的组合直接报红**，
     静默跳过等于没写；
  R4 两侧都必须真实抽到：schema 找不到、record 解析不出组件，都按「解析口径失效」报红（ADR 0165）；
  R5 登记表 ↔ 目录双向：`model/` 下每个 record 都必须在 `SCHEMA_FOR_CLASS` 登记，也不许登记不存在的类。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
MODEL_DIR = ROOT / "yichen-pay-sdk/src/main/java/io/github/rock/yichen/pay/sdk/model"

# SDK 类名 -> 契约 schema 名。显式写出来，因为 SDK 的类名是给接入方看的，不一定等于契约里的名字：
# 开放 API 的支付单详情在契约里叫 OpenPaymentDetail（与控制台的 PaymentDetail 刻意分开），SDK 侧
# 沿用 PaymentDetail 这个名字不破坏既有接入方。
SCHEMA_FOR_CLASS = {
    "CreatePaymentRequest": "CreatePaymentRequest",
    "RefundRequest": "RefundRequest",
    "IdResponse": "IdResponse",
    "PaymentDetail": "OpenPaymentDetail",
}

PRIMITIVES = {"long", "int", "boolean"}

MIN_PAIRS = 4
MIN_FIELDS = 18

RECORD = re.compile(r"\brecord\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(")
ANNOTATION = re.compile(r"@[A-Za-z_][A-Za-z0-9_.]*(?:\([^)]*\))?\s*")


class Unsupported(Exception):
    """契约里出现了类型映射表覆盖不到的写法。"""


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


def sdk_records() -> dict[str, list[tuple[str, str]]]:
    """类名 -> [(字段名, Java 类型)]。"""
    records: dict[str, list[tuple[str, str]]] = {}
    for path in sorted(MODEL_DIR.glob("*.java")):
        text = path.read_text(encoding="utf-8")
        for match in RECORD.finditer(text):
            name = match.group(1)
            fields: list[tuple[str, str]] = []
            for component in split_components(text, match.end()):
                cleaned = ANNOTATION.sub("", component).strip()
                pieces = cleaned.rsplit(None, 1)
                if len(pieces) != 2:
                    raise SystemExit(f"{path.name} 的组件解析不出「类型 名称」：{component!r}")
                java_type, field = pieces
                fields.append((field, java_type))
            records[name] = fields
    return records


def java_type(schema: dict, schemas: dict) -> str:
    """契约 schema 片段 -> 期望的 Java 类型。表外组合抛 Unsupported，不静默放过。"""
    if "$ref" in schema:
        target = schema["$ref"].rsplit("/", 1)[-1]
        definition = schemas.get(target)
        if definition is None:
            raise Unsupported(f"$ref 指向不存在的 schema {target}")
        if any(k in definition for k in ("allOf", "oneOf", "anyOf")):
            raise Unsupported(f"$ref 指向组合 schema {target}，本脚本不支持嵌套展开")
        if definition.get("type") == "string":
            return "String"
        raise Unsupported(f"$ref 指向 {target}（type={definition.get('type')}），映射表未覆盖")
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
    if kind == "array":
        return "List<…>"
    raise Unsupported(f"type={kind!r} / format={fmt!r} 不在映射表里")


def main() -> int:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = (spec.get("components") or {}).get("schemas") or {}
    records = sdk_records()

    if len(SCHEMA_FOR_CLASS) < MIN_PAIRS:
        print(f"[FAIL] 登记表只有 {len(SCHEMA_FOR_CLASS)} 对，少于 {MIN_PAIRS}，脚本读错了结构")
        return 2

    problems: list[str] = []

    unregistered = sorted(set(records) - set(SCHEMA_FOR_CLASS))
    if unregistered:
        problems.append(
            f"SDK model 目录里这些 record 没在 SCHEMA_FOR_CLASS 登记，等于没人守：{unregistered}（ADR 0184）"
        )
    dangling = sorted(set(SCHEMA_FOR_CLASS) - set(records))
    if dangling:
        problems.append(f"SCHEMA_FOR_CLASS 登记的类在 model 目录里不存在：{dangling}（登记表过期）")

    total_fields = 0
    for class_name, schema_name in SCHEMA_FOR_CLASS.items():
        fields = records.get(class_name)
        if not fields:
            continue  # 已在 dangling 里报过
        schema = schemas.get(schema_name)
        if not isinstance(schema, dict):
            problems.append(f"{class_name}：契约里找不到 schema {schema_name}（ADR 0184）")
            continue
        if any(key in schema for key in ("allOf", "oneOf", "anyOf")):
            problems.append(
                f"{class_name}：schema {schema_name} 用了组合结构（allOf/oneOf/anyOf），"
                "本脚本不支持嵌套展开——请显式展开，否则它会被当成空结构读过去（ADR 0165）"
            )
            continue
        properties = schema.get("properties") or {}
        required = set(schema.get("required") or [])
        if not properties:
            problems.append(f"{class_name}：schema {schema_name} 一个字段都没解析到（结构异常）")
            continue

        total_fields += len(properties)
        sdk_names = {name for name, _ in fields}
        for missing in sorted(set(properties) - sdk_names):
            problems.append(
                f"{class_name}：契约有 {missing}、SDK 模型没有——反序列化静默丢掉这个字段（ADR 0184）"
            )
        for extra in sorted(sdk_names - set(properties)):
            problems.append(
                f"{class_name}：SDK 模型有 {extra}、契约没有——响应方向永远为 null，请求方向会被后端 400（ADR 0184）"
            )

        for field, sdk_type in fields:
            if field not in properties:
                continue
            if sdk_type in PRIMITIVES and field not in required:
                problems.append(
                    f"{class_name}.{field}：SDK 用基本类型 {sdk_type}，但契约没把它列进 required——"
                    "服务端不返回时 Jackson 给 0/false，静默算错（ADR 0184）"
                )
            try:
                expected = java_type(properties[field], schemas)
            except Unsupported as error:
                problems.append(f"{class_name}.{field}：{error}（ADR 0184）")
                continue
            if expected == "List<…>":
                if not sdk_type.startswith("List<"):
                    problems.append(
                        f"{class_name}.{field}：契约是数组，SDK 是 {sdk_type}——类型不匹配（ADR 0184）"
                    )
            elif sdk_type != expected:
                problems.append(
                    f"{class_name}.{field}：契约类型映射到 {expected}，SDK 是 {sdk_type}——类型不匹配（ADR 0184）"
                )

    if total_fields < MIN_FIELDS:
        problems.append(
            f"四组模型只解析出 {total_fields} 个字段，少于 {MIN_FIELDS}：解析可能没咬住（ADR 0184）"
        )

    if problems:
        print(f"[FAIL] SDK 数据模型与契约 schema 不一致：{len(problems)} 处（ADR 0184）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] SDK 数据模型与契约 schema 双向一致：{len(SCHEMA_FOR_CLASS)} 组、{total_fields} 个字段，"
        "字段名双向相等、基本类型字段均在 required 里、类型映射逐字段成立，登记表与 model 目录双向齐平"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
