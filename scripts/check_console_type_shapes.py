#!/usr/bin/env python3
"""校验控制台前端字段类型形状与契约 schema 一致（ADR 0257）。

M103 / ADR 0151 守住了前端 `types.ts` 与契约的**字段名**，M109 / ADR 0157（M208 / ADR 0256
扩到显式别名）守住了**必填 / 可空性**，M119 / ADR 0167 守住了**字面量联合的取值集合**。
但字段到底写成了什么类型形状没有守卫：

- 契约 `amountMinor` 是 `integer`，前端写成 `string`：TS 编译、前端 mock 单测、lint、build、
  契约守卫四道关卡全绿，真机上 `toFixed` / 数值比较 / 排序会静默失效；
- 契约 `refunds` 是 `array` 且 `items.$ref = Refund`，前端写成单个 `ConsoleRefund` 或
  `ConsoleRefund[]` 换元素类型：字段名与必填性都没变，页面渲染时 `map` 报错或拿到另一个结构；
- 契约 `merchantId` 是 `string`，前端写 `string | null`；或契约 `nullable: true` 而前端
  只写 `string`：多一个空分支、或多一个真机 `null` 导致的 `TypeError`；
- 契约字段带 `enum`（或引用字符串枚举 schema），前端写成另一个字的字面量联合或命名类型
  别名（`LedgerIntegrityIssue`）：字段名、可选性都一致，取值集合却已经漂了；
- 字段引用另一个响应结构（`ReconBatch`、`ConsoleRefund`）时换了目标 schema，M203 / M204 /
  M207 守的是 Java record 与契约，前端与契约之间这一层仍无人核对。

M103 的配对集合（同名结构 + `ALIASES` 显式别名，`check_console_types_contract.py` 是单一来源）
已经现成，本脚本复用它，不另抄一张别名单。

判定口径：

  R1 配对单一来源：同名结构 + `ALIASES` 显式别名；别名逐项反证（interface 存在、目标 schema
     存在、不与同名撞车、不重复），配对表失效 exit 2；
  R2 标量映射：TS `string` ↔ 契约 `string`（`enum` 字段允许写更宽的 `string`）；TS `number`
     ↔ 契约 `integer` / `number`；TS `boolean` ↔ 契约 `boolean`；
  R3 字面量域：TS 字面量联合（含命名类型别名展开）必须与契约字段 `enum` 的取值集合相等，
     报错要指出哪边多了 / 少了哪个值；契约普通 string 字段不接受字面量收窄；
  R4 对象与数组：TS 具名类型引用 ↔ 契约 `$ref`（或单 `$ref` 的 `allOf` 可空包装），别名
     目标按同一张 `ALIASES` 解析；TS `T[]` / `Array<T>` ↔ 契约 `type: array`，元素递归核对
     （对象引用、标量或字符串枚举 `$ref` 都要对上）；
  R5 可空性：契约 `nullable: true` 与 TS `| null` 双向一致（可选标记 `?` 由 ADR 0256 守，
     这里只看值能不能为 null）；
  R6 泛型接口：纯泛型接口（`PageResult<T>`）的 `T[]` 元素允许是任意类型参数，但契约数组
     `items` 仍必须是 `$ref` 对象 schema，数组形态与可空性照常核对；
  R7 自证下限（ADR 0165）：配对结构 ≥ 110（120）、别名配对 ≥ 30（39）、字段 ≥ 800（849）、
     标量字段 ≥ 700、数组字段 ≥ 40、对象引用字段 ≥ 25、字面量字段 ≥ 20、nullable 字段 ≥ 100、
     命名类型别名 ≥ 2（2）；低于下限或 YAML / TS 解析失败 exit 2，形状不一致 exit 1。

只读脚本，不修改任何文件。第 85 个脚本 `check_console_type_shapes.py`，CI 的 console job 里运行。
退出码：0 = 一致，1 = 有不一致（逐条列出后果），2 = 解析器退化 / 配对表失效。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"
TYPES = ROOT / "yichen-pay-console" / "src" / "api" / "types.ts"

sys.path.insert(0, str(ROOT / "scripts"))
import check_console_types_contract as types_contract  # noqa: E402  ADR 0257 配对别名单一来源

IFACE = re.compile(r"(?:^|\*/)\s*export interface (\w+)(?:<([^>]*)>)?(?: extends (\w+))?")
TS_FIELD = re.compile(r"^  ([A-Za-z_][A-Za-z0-9_]*)\??:\s*(.+)$")
TYPE_ALIAS = re.compile(r"^export type\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$")
QUOTED = re.compile(r"'([^']*)'")
IDENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")

MIN_PAIRS = 110
MIN_ALIAS_PAIRS = 30
MIN_FIELDS = 800
MIN_SCALAR_FIELDS = 700
MIN_ARRAY_FIELDS = 40
MIN_REF_FIELDS = 25
MIN_LITERAL_FIELDS = 20
MIN_NULLABLE_FIELDS = 100
MIN_TYPE_ALIASES = 2


class ShapeError(Exception):
    """契约或 TS 里出现了当前映射覆盖不到的类型写法。"""


def parse_ts_type_aliases(lines: list[str]) -> dict[str, frozenset[str] | None]:
    """`export type X = 'A' | 'B'` 的命名类型别名 -> 字面量集合；非字面量别名为 None。"""
    aliases: dict[str, frozenset[str] | None] = {}
    i = 0
    while i < len(lines):
        m = TYPE_ALIAS.match(lines[i])
        if not m:
            i += 1
            continue
        name = m.group(1)
        body = [m.group(2).strip()]
        i += 1
        while (
            i < len(lines)
            and lines[i].strip()
            and not lines[i].startswith("export ")
            and not lines[i].startswith("/**")
            and not lines[i].startswith("}")
        ):
            body.append(lines[i].strip())
            i += 1
        text = " ".join(body).strip().rstrip(";")
        values = QUOTED.findall(text)
        rest = QUOTED.sub("", text)
        if values and all(ch in "| \t" for ch in rest):
            aliases[name] = frozenset(values)
        else:
            aliases[name] = None
    return aliases


def parse_ts_interfaces(
    lines: list[str],
) -> tuple[dict[str, dict[str, str]], dict[str, str | None], dict[str, set[str]]]:
    """interface 名 -> (字段名 -> 类型原文, 父接口名, 泛型参数集合)。"""
    fields: dict[str, dict[str, str]] = {}
    parents: dict[str, str | None] = {}
    generics: dict[str, set[str]] = {}
    current: str | None = None
    current_fields: dict[str, str] = {}
    current_parent: str | None = None
    for line in lines:
        m = IFACE.match(line)
        if m:
            if current:
                fields[current] = current_fields
                parents[current] = current_parent
            current = m.group(1)
            params = set()
            if m.group(2):
                params = {p.strip() for p in m.group(2).split(",") if p.strip()}
            generics[current] = params
            current_fields = {}
            current_parent = m.group(3)
            continue
        if current is None:
            continue
        if line.startswith("}"):
            fields[current] = current_fields
            parents[current] = current_parent
            current = None
            continue
        f = TS_FIELD.match(line)
        if f:
            raw = f.group(2).strip()
            raw = raw.split("/**")[0].strip().rstrip(";").strip()
            current_fields[f.group(1)] = raw
    if current:
        fields[current] = current_fields
        parents[current] = current_parent
    return fields, parents, generics


def resolved_fields(
    name: str,
    fields: dict[str, dict[str, str]],
    parents: dict[str, str | None],
    seen: set[str],
) -> dict[str, str]:
    if name in seen or name not in fields:
        return {}
    seen.add(name)
    merged = dict(fields[name])
    parent = parents.get(name)
    if parent:
        for key, value in resolved_fields(parent, fields, parents, seen).items():
            merged.setdefault(key, value)
    return merged


def ts_shape(
    raw: str,
    generics: set[str],
    type_aliases: dict[str, frozenset[str] | None],
) -> dict[str, object]:
    """把 TS 字段类型解析成形状节点。只支持本仓实际使用的类型语法，未知写法不静默放行。"""
    text = raw.strip().rstrip(";").strip()
    parts = [part.strip() for part in text.split("|")]
    nullable = "null" in parts
    parts = [part for part in parts if part != "null"]
    if not parts:
        return {"kind": "unknown", "nullable": nullable, "raw": raw}
    if all(part.startswith("'") and part.endswith("'") and len(part) >= 2 for part in parts):
        values = frozenset(part[1:-1] for part in parts)
        return {"kind": "literal", "nullable": nullable, "values": values, "raw": raw}
    if len(parts) != 1:
        return {"kind": "unknown", "nullable": nullable, "raw": raw}
    part = parts[0]
    if part in generics:
        return {"kind": "generic", "nullable": nullable, "name": part, "raw": raw}
    if part in ("string", "number", "boolean"):
        return {"kind": part, "nullable": nullable, "raw": raw}
    if part.endswith("[]"):
        return {
            "kind": "array",
            "nullable": nullable,
            "item": ts_shape(part[:-2], generics, type_aliases),
            "raw": raw,
        }
    if part.startswith("Array<") and part.endswith(">"):
        return {
            "kind": "array",
            "nullable": nullable,
            "item": ts_shape(part[6:-1], generics, type_aliases),
            "raw": raw,
        }
    if IDENT.match(part):
        if part in type_aliases:
            values = type_aliases[part]
            if values is None:
                return {"kind": "unknown", "nullable": nullable, "raw": f"{raw}（别名 {part} 不是字面量联合）"}
            return {"kind": "literal", "nullable": nullable, "values": values, "raw": raw}
        return {"kind": "ref", "nullable": nullable, "target": part, "raw": raw}
    return {"kind": "unknown", "nullable": nullable, "raw": raw}


def ref_name(ref: object) -> str:
    if not isinstance(ref, str) or not ref.startswith("#/components/schemas/"):
        raise ShapeError(f"$ref 不是 components/schemas 引用：{ref!r}")
    return ref.rsplit("/", 1)[-1]


def resolve_ref_shape(
    target: str,
    nullable: bool,
    schemas: dict[str, object],
) -> dict[str, object]:
    target_schema = schemas.get(target)
    if not isinstance(target_schema, dict):
        raise ShapeError(f"$ref 指向不存在的 schema：{target}")
    target_nullable = nullable or target_schema.get("nullable") is True
    target_type = target_schema.get("type")
    if target_type == "string" or "enum" in target_schema:
        enum_values = target_schema.get("enum")
        return {
            "kind": "string",
            "nullable": target_nullable,
            "enum": (
                frozenset(v for v in enum_values if v is not None)
                if isinstance(enum_values, list)
                else None
            ),
            "raw": target,
        }
    if target_type in ("integer", "number"):
        return {"kind": "number", "nullable": target_nullable, "raw": target}
    if target_type == "boolean":
        return {"kind": "boolean", "nullable": target_nullable, "raw": target}
    return {"kind": "ref", "nullable": target_nullable, "target": target, "raw": target}


def contract_shape(schema: object, schemas: dict[str, object]) -> dict[str, object]:
    """把契约字段 schema 解析成形状节点（支持内联标量、$ref、单 $ref 的 allOf、数组）。"""
    if not isinstance(schema, dict):
        raise ShapeError(f"字段 schema 不是对象：{schema!r}")
    nullable = schema.get("nullable") is True
    if "allOf" in schema:
        entries = schema.get("allOf")
        if not isinstance(entries, list) or len(entries) != 1 or not isinstance(entries[0], dict):
            raise ShapeError(f"不支持的 allOf 写法：{schema.get('allOf')!r}")
        inner = entries[0]
        if "$ref" not in inner:
            raise ShapeError(f"allOf 包装里没有 $ref：{inner!r}")
        return resolve_ref_shape(
            ref_name(inner["$ref"]), nullable or inner.get("nullable") is True, schemas
        )
    if "$ref" in schema:
        return resolve_ref_shape(ref_name(schema["$ref"]), nullable, schemas)
    schema_type = schema.get("type")
    if schema_type == "string":
        enum_values = schema.get("enum")
        return {
            "kind": "string",
            "nullable": nullable,
            "enum": (
                frozenset(v for v in enum_values if v is not None)
                if isinstance(enum_values, list)
                else None
            ),
        }
    if schema_type in ("integer", "number"):
        return {"kind": "number", "nullable": nullable}
    if schema_type == "boolean":
        return {"kind": "boolean", "nullable": nullable}
    if schema_type == "array":
        items = schema.get("items")
        if not isinstance(items, dict) or not items:
            raise ShapeError("数组字段缺少 items，无法核对元素类型")
        return {"kind": "array", "nullable": nullable, "item": contract_shape(items, schemas)}
    raise ShapeError(f"不支持的契约字段形状：{schema!r}")


def contract_desc(shape: dict[str, object]) -> str:
    nullable = " | null" if shape["nullable"] else ""
    kind = shape["kind"]
    if kind == "string":
        enum_values = shape.get("enum")
        base = f"string<{','.join(sorted(enum_values))}>" if enum_values else "string"
        return base + nullable
    if kind in ("number", "boolean"):
        return f"{kind}{nullable}"
    if kind == "ref":
        return f"{shape['target']}{nullable}"
    if kind == "array":
        return f"{contract_desc(shape['item'])}[]{nullable}"
    return str(shape)


def compare_shape(
    ts: dict[str, object],
    cs: dict[str, object],
    alias_targets: dict[str, str | tuple[str, ...]],
) -> list[str]:
    """返回该字段的不一致原因列表；空列表 = 形状一致。"""
    where = f"TS={ts.get('raw', '?')} 契约={contract_desc(cs)}"
    if ts["kind"] == "unknown":
        return [f"无法解析前端类型写法（{where}）"]
    if ts["nullable"] != cs["nullable"]:
        ts_null = "可 null" if ts["nullable"] else "不可 null"
        cs_null = "可 null" if cs["nullable"] else "不可 null"
        return [f"可空性不一致：前端 {ts_null}，契约 {cs_null}（{where}）"]

    kind = ts["kind"]
    if kind == "string":
        if cs["kind"] != "string":
            return [f"标量类型不一致：前端 string，契约 {contract_desc(cs)}"]
        return []
    if kind == "literal":
        if cs["kind"] != "string":
            return [f"标量类型不一致：前端字面量联合，契约 {contract_desc(cs)}"]
        if cs.get("enum") is None:
            return ["前端写成了字面量联合，契约是普通 string（取值域没有来源，任何人无法核对是否完整）"]
        ts_values = ts["values"]
        cs_values = cs["enum"]
        if ts_values == cs_values:
            return []
        only_ts = sorted(ts_values - cs_values)
        only_cs = sorted(cs_values - ts_values)
        detail = []
        if only_ts:
            detail.append(f"契约缺 {only_ts}")
        if only_cs:
            detail.append(f"前端缺 {only_cs}")
        return ["字面量取值集合不一致：" + "；".join(detail)]
    if kind == "number":
        if cs["kind"] != "number":
            return [f"标量类型不一致：前端 number，契约 {contract_desc(cs)}"]
        return []
    if kind == "boolean":
        if cs["kind"] != "boolean":
            return [f"标量类型不一致：前端 boolean，契约 {contract_desc(cs)}"]
        return []
    if kind == "ref":
        if cs["kind"] != "ref":
            return [f"对象引用不一致：前端引用 {ts['target']}，契约 {contract_desc(cs)}"]
        target = ts["target"]
        if target == cs["target"]:
            return []
        mapped = alias_targets.get(target)
        names = (mapped,) if isinstance(mapped, str) else tuple(mapped or ())
        if cs["target"] in names:
            return []
        return [f"对象引用不一致：前端引用 {target}，契约指向 {cs['target']}"]
    if kind == "array":
        if cs["kind"] != "array":
            return [f"数组形态不一致：前端是数组，契约 {contract_desc(cs)}"]
        return [f"数组元素：{item}" for item in compare_shape(ts["item"], cs["item"], alias_targets)]
    if kind == "generic":
        if cs["kind"] != "ref":
            return [f"泛型元素 T 只接受契约对象 schema 的 $ref，实际 {contract_desc(cs)}"]
        return []
    return [f"未知的 TS 类型节点（{where}）"]


def build_pairs(
    interfaces: dict[str, dict[str, str]],
    schemas: dict[str, object],
    common: list[str],
) -> tuple[list[tuple[str, str]], list[tuple[str, str]], list[str]]:
    pairs: list[tuple[str, str]] = [(name, name) for name in common]
    seen_pairs = set(pairs)
    alias_pairs: list[tuple[str, str]] = []
    broken: list[str] = []
    for ts_name, targets in types_contract.ALIASES.items():
        names = (targets,) if isinstance(targets, str) else tuple(targets)
        if not names:
            broken.append(f"别名 {ts_name} 没有指向任何 schema")
            continue
        if len(set(names)) != len(names):
            broken.append(f"别名 {ts_name} 重复登记了同一个 schema：{names}")
            continue
        if ts_name not in interfaces:
            broken.append(f"别名 {ts_name} 在 types.ts 里没有这个 interface")
            continue
        if ts_name in common:
            broken.append(f"{ts_name} 在契约里有同名 schema，别名与同名配对撞车")
            continue
        for schema_name in names:
            if schema_name not in schemas:
                broken.append(f"别名 {ts_name} 指向的契约 schema {schema_name} 不存在")
                continue
            pair = (ts_name, schema_name)
            if pair in seen_pairs:
                broken.append(f"配对 {ts_name} ↔ {schema_name} 被登记了两次")
                continue
            pairs.append(pair)
            seen_pairs.add(pair)
            alias_pairs.append(pair)
    return pairs, alias_pairs, broken


def main() -> int:
    if not SPEC.exists() or not TYPES.exists():
        print(f"[FAIL] 找不到 {SPEC.relative_to(ROOT)} 或 {TYPES.relative_to(ROOT)}")
        return 1

    try:
        spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    except yaml.YAMLError as exc:
        print(f"[FAIL] {SPEC.relative_to(ROOT)} YAML 解析失败：{exc}")
        return 2
    schemas = ((spec or {}).get("components") or {}).get("schemas") or {}
    if not isinstance(schemas, dict):
        print("[FAIL] 契约 components.schemas 不是映射，解析器口径失效")
        return 2

    lines = TYPES.read_text(encoding="utf-8").split("\n")
    type_aliases = parse_ts_type_aliases(lines)
    interfaces, parents, generics = parse_ts_interfaces(lines)

    if len(schemas) < 100:
        print(f"[FAIL] 契约只解析出 {len(schemas)} 个 schema（预期 ≥ 100），解析器或文件结构变了")
        return 2
    if len(interfaces) < 80:
        print(f"[FAIL] types.ts 里只解析出 {len(interfaces)} 个 interface（预期 ≥ 80），解析器或文件结构变了")
        return 2
    if len([v for v in type_aliases.values() if v]) < MIN_TYPE_ALIASES:
        print(
            f"[FAIL] types.ts 里只解析出 {len([v for v in type_aliases.values() if v])} 个命名类型别名"
            f"（预期 ≥ {MIN_TYPE_ALIASES}），解析器或文件结构变了"
        )
        return 2

    common = sorted(set(schemas) & set(interfaces))
    if len(common) < 70:
        print(f"[FAIL] 只有 {len(common)} 个同名结构（预期 ≥ 70），命名约定或解析口径变了")
        return 2
    pairs, alias_pairs, broken = build_pairs(interfaces, schemas, common)
    if broken:
        print("[FAIL] 配对表失效：")
        for item in broken:
            print(f"  - {item}")
        return 2
    if len(pairs) < MIN_PAIRS:
        print(f"[FAIL] 只配对了 {len(pairs)} 对结构与 schema（预期 ≥ {MIN_PAIRS}），配对口径退化")
        return 2
    if len(alias_pairs) < MIN_ALIAS_PAIRS:
        print(f"[FAIL] 显式别名只配对了 {len(alias_pairs)} 对（预期 ≥ {MIN_ALIAS_PAIRS}），别名表退化")
        return 2

    problems: list[str] = []
    field_count = 0
    scalar_fields = 0
    array_fields = 0
    ref_fields = 0
    literal_fields = 0
    nullable_fields = 0
    generic_arrays = 0
    for ts_name, schema_name in pairs:
        label = ts_name if ts_name == schema_name else f"{ts_name}（契约 {schema_name}）"
        schema = schemas[schema_name]
        props = schema.get("properties") if isinstance(schema, dict) else None
        if not isinstance(props, dict):
            problems.append(f"{label}：契约 schema 没有 properties，无法核对字段类型")
            continue
        ts_fields = resolved_fields(ts_name, interfaces, parents, set())
        for field in sorted(props):
            if field not in ts_fields:
                continue  # 字段缺失由 ADR 0151 / 0256 的脚本负责
            field_count += 1
            try:
                cs = contract_shape(props[field], schemas)
                ts = ts_shape(ts_fields[field], generics.get(ts_name, set()), type_aliases)
            except ShapeError as exc:
                problems.append(f"{label}.{field}：{exc}")
                continue
            if ts["nullable"]:
                nullable_fields += 1
            kind = ts["kind"]
            if kind in ("string", "number", "boolean"):
                scalar_fields += 1
            elif kind == "literal":
                literal_fields += 1
            elif kind == "ref":
                ref_fields += 1
            elif kind == "array":
                array_fields += 1
                if ts["item"]["kind"] == "generic":
                    generic_arrays += 1
            for reason in compare_shape(ts, cs, types_contract.ALIASES):
                problems.append(f"{label}.{field}：{reason}")

    if field_count < MIN_FIELDS:
        print(f"[FAIL] 只核对了 {field_count} 个字段的类型形状（预期 ≥ {MIN_FIELDS}），配对或解析退化")
        return 2
    if scalar_fields < MIN_SCALAR_FIELDS:
        print(f"[FAIL] 标量字段只核对到 {scalar_fields} 个（预期 ≥ {MIN_SCALAR_FIELDS}），解析口径退化")
        return 2
    if array_fields < MIN_ARRAY_FIELDS:
        print(f"[FAIL] 数组字段只核对到 {array_fields} 个（预期 ≥ {MIN_ARRAY_FIELDS}），解析口径退化")
        return 2
    if ref_fields < MIN_REF_FIELDS:
        print(f"[FAIL] 对象引用字段只核对到 {ref_fields} 个（预期 ≥ {MIN_REF_FIELDS}），解析口径退化")
        return 2
    if literal_fields < MIN_LITERAL_FIELDS:
        print(f"[FAIL] 字面量字段只核对到 {literal_fields} 个（预期 ≥ {MIN_LITERAL_FIELDS}），解析口径退化")
        return 2
    if nullable_fields < MIN_NULLABLE_FIELDS:
        print(f"[FAIL] 可空字段只核对到 {nullable_fields} 个（预期 ≥ {MIN_NULLABLE_FIELDS}），解析口径退化")
        return 2

    if problems:
        print(f"[FAIL] 控制台前端字段类型与契约有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 控制台前端字段类型形状与契约一致：")
    print(
        f"  配对结构 {len(pairs)} 对（同名 {len(common)} + 显式别名 {len(alias_pairs)} 对），"
        f"逐字段核对 {field_count} 个字段："
        f"标量 {scalar_fields} / 字面量 {literal_fields} / 对象引用 {ref_fields} / 数组 {array_fields}"
        f"（含泛型数组 {generic_arrays}）"
    )
    print(f"  可空字段 {nullable_fields} 个与契约 nullable 双向一致；对象引用按同一张 ALIASES 解析")
    return 0


if __name__ == "__main__":
    sys.exit(main())
