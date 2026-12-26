#!/usr/bin/env python3
"""校验前端字面量联合与契约字段 enum 双向一致（ADR 0167）。

契约 `docs/openapi.yaml` 里字段带 `enum` 时，外部调用方会按它写 switch / 校验；前端
`src/api/types.ts` 里同一字段若写成 `'A' | 'B'` 的字面量联合，就等于给同一组取值写了第二份
定义。两份定义一旦不同：

- **契约少、前端多**：后端确实会返回第 3 个值（如人工补账凭证 `MANUAL`、无源红冲 `REVERSAL`），
  契约没声明 → 按契约生成 SDK / 写校验的外部调用方把这个值当未知，抛错或静默丢弃；
- **前端少、契约多**：TS 类型收窄 → `switch` 永远走不到那个分支，运行时拿到未声明的值也不报错。

现有三道守卫都不碰这里：`check_console_types_contract`（ADR 0151）只比**字段名**集合，
`check_contract_enums`（ADR 0156）比的是契约 enum ↔ 后端状态域，`check_status_labels`
（ADR 0155）比的是后端状态 ↔ 前端标签表。字面量联合的**取值集合**没人比。

R1 前端写成字面量联合的字段，契约同名字段必须有 enum（否则前端的取值域是孤证）。
R2 两边取值集合必须相等（`null` / `undefined` 是可空性，由 ADR 0157 守，这里不参与比较）。
R3 契约有 enum、前端写宽类型（`string` / `number`）不算错——类型更宽不丢信息，只计数。
R4 下限：命中字段数、契约 enum 数、同名结构数、联合写法数都要有下限，防解析器退化到
   「一条都没扫到」时输出漂亮 OK（ADR 0165）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"
TYPES = ROOT / "yichen-pay-console" / "src" / "api" / "types.ts"

SCHEMA_KEY = re.compile(r"^ {4}([A-Za-z][A-Za-z0-9_.\-]*):\s*$")
PROPS = re.compile(r"^ {6}properties:\s*$")
FIELD = re.compile(r"^ {8}([A-Za-z_][A-Za-z0-9_]*):\s*(.*)$")
IFACE = re.compile(r"^export interface (\w+)")
TS_FIELD = re.compile(r"^ {2}([A-Za-z_][A-Za-z0-9_]*)\??:\s*(.+?);?\s*$")
QUOTED = re.compile(r"'([^']*)'")
FLOW_ENUM = re.compile(r"enum:\s*\[([^\]]*)\]")
INLINE_ENUM = re.compile(r"^enum:\s*\[([^\]]*)\]\s*$")

MIN_SCHEMAS = 100
MIN_SPEC_ENUMS = 40
MIN_COMMON = 70
MIN_TS_UNIONS = 15


def parse_spec():
    """返回 (schema -> {field: 取值集合 或 None})，带 enum 的字段值为集合。"""
    lines = SPEC.read_text(encoding="utf-8").split("\n")
    fields: dict[str, dict[str, set[str] | None]] = {}
    schema = None
    in_props = False
    field = None
    field_indent = 0
    block_enum: set[str] | None = None
    block_enum_indent = -1
    for line in lines:
        m = SCHEMA_KEY.match(line)
        if m:
            schema = m.group(1)
            fields.setdefault(schema, {})
            in_props = False
            field = None
            block_enum = None
            continue
        if schema is None:
            continue
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip())
        if PROPS.match(line):
            in_props = True
            field = None
            continue
        if not in_props:
            continue
        # 块状 enum 的数组项：`- VALUE`
        if block_enum is not None and indent > block_enum_indent and line.lstrip().startswith("- "):
            value = line.lstrip()[2:].strip().strip("'\"")
            if value and value != "null":
                block_enum.add(value)
            continue
        if block_enum is not None and indent <= block_enum_indent:
            block_enum = None
        if indent <= 6:
            in_props = False
            field = None
            continue
        f = FIELD.match(line)
        if f:
            field = f.group(1)
            field_indent = indent
            rest = f.group(2).strip()
            fields[schema].setdefault(field, None)
            flow = FLOW_ENUM.search(rest)
            if flow:
                values = {v.strip().strip("'\"") for v in flow.group(1).split(",") if v.strip()}
                fields[schema][field] = {v for v in values if v != "null"}
            elif rest == "" or rest.startswith("{"):
                pass  # 可能在下方的缩进行里
            continue
        if field is None or indent != field_indent + 2:
            continue
        inline = INLINE_ENUM.match(line.strip())
        if inline:
            values = {v.strip().strip("'\"") for v in inline.group(1).split(",") if v.strip()}
            fields[schema][field] = {v for v in values if v != "null"}
            continue
        if line.strip() == "enum:":
            block_enum = set()
            block_enum_indent = indent
            fields[schema][field] = block_enum
    return fields


def parse_ts():
    """返回 interface -> {field: 字面量取值集合 或 None}。"""
    table: dict[str, dict[str, set[str] | None]] = {}
    current = None
    for line in TYPES.read_text(encoding="utf-8").split("\n"):
        m = IFACE.match(line)
        if m:
            current = m.group(1)
            table.setdefault(current, {})
            continue
        if current and line.startswith("}"):
            current = None
            continue
        if not current:
            continue
        f = TS_FIELD.match(line)
        if not f:
            continue
        literals = {v for v in QUOTED.findall(f.group(2)) if v not in ("null", "undefined")}
        table[current][f.group(1)] = literals or None
    return table


def main() -> int:
    if not SPEC.exists() or not TYPES.exists():
        print(f"[FAIL] 找不到 {SPEC.relative_to(ROOT)} 或 {TYPES.relative_to(ROOT)}")
        return 1

    spec = parse_spec()
    ts = parse_ts()

    spec_enum_fields = sum(1 for fields in spec.values() for v in fields.values() if v)
    common = set(spec) & set(ts)

    problems: list[str] = []
    if len(spec) < MIN_SCHEMAS:
        problems.append(f"契约只解析出 {len(spec)} 个 schema（下限 {MIN_SCHEMAS}），先确认文件结构没变")
    if spec_enum_fields < MIN_SPEC_ENUMS:
        problems.append(
            f"契约里只认出 {spec_enum_fields} 个带 enum 的字段（下限 {MIN_SPEC_ENUMS}），"
            "先确认 enum 仍写在 properties 之下"
        )
    if len(common) < MIN_COMMON:
        problems.append(f"同名结构只有 {len(common)} 个（下限 {MIN_COMMON}），命名约定或解析口径变了")

    unions = 0
    wide = 0
    equal = 0
    for schema in sorted(common):
        for field, literals in ts[schema].items():
            if not literals:
                continue
            unions += 1
            spec_values = spec[schema].get(field)
            if spec_values is None:
                problems.append(
                    f"{schema}.{field} 在前端写成字面量联合 {sorted(literals)}，"
                    "契约里这个字段没有 enum——前端的取值域是孤证，任何人都无法核对它是否完整"
                )
                continue
            if literals == spec_values:
                equal += 1
                continue
            only_spec = sorted(spec_values - literals)
            only_ts = sorted(literals - spec_values)
            detail = []
            if only_ts:
                detail.append(f"契约缺 {only_ts}（后端会返回、契约没声明，外部调用方会当成未知值）")
            if only_spec:
                detail.append(f"前端缺 {only_spec}（TS 收窄，switch 永远走不到）")
            problems.append(f"{schema}.{field} 取值集合不一致：" + "；".join(detail))

    for schema in sorted(common):
        for field, spec_values in spec[schema].items():
            if not spec_values:
                continue
            if ts[schema].get(field) is None:
                wide += 1

    if unions < MIN_TS_UNIONS:
        problems.append(
            f"前端只认出 {unions} 处字面量联合（下限 {MIN_TS_UNIONS}），先确认解析口径没退化"
        )

    if problems:
        for problem in problems:
            print(f"[FAIL] {problem}")
        return 1

    print(
        f"[OK] 前端字面量联合与契约 enum 双向一致：同名结构 {len(common)} 个，"
        f"前端 {unions} 处字面量联合全部命中契约 enum 且取值相同（{equal} 处相等）；"
        f"契约 {spec_enum_fields} 个 enum 字段，其中 {wide} 个前端写宽类型（不丢信息，只计数）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
