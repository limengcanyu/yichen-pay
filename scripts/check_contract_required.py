#!/usr/bin/env python3
"""校验契约声明的必填字段与前端类型「能不能缺」一致（ADR 0157）。

`docs/openapi.yaml` 的 `required` 是给使用方的承诺：「这个字段一定在响应里」。前端
`types.ts` 的可选标记（`field?`）是给自己的承诺：「这个字段可能不在」。两边说的是
同一件事，但没有任何东西比对它们：

- **契约说必填、前端标可选**：前端到处写 `?.` 和 `|| '-'`，把「一定在」的字段当成
  「可能不在」，真出现缺失时页面静默显示占位符，没人发现上游已经坏了；
- **契约说可缺、前端当必填**：前端直接 `.map` / `.toFixed()`，真机上一旦缺字段就是
  `TypeError`，而单测 270 例全部 mock 掉 `http`、lint、build、契约守卫四道关卡全绿。

ADR 0151（M103）只比字段**名**，ADR 0156（M108）比枚举**取值**，可选性是同一条链上
剩下的最后一维。

判定口径：

1. 只比同名结构（同 ADR 0151 的取舍：名字不同时无法可靠配对，硬配会误报）；
2. 只比契约**显式声明了 `required`** 的结构——没写 `required` 不等于「所有字段都可缺」，
   那只是契约没表态，拿它做基准会把半个仓库打红；
3. `required` 且非 `nullable` ⇒ 前端必须 `field: T`（不可 `?`，也不可 `| null`）；
4. `required` 且 `nullable` ⇒ 前端必须 `field: T | null`（不可 `?`）：字段一定出现，
   只是值可能为 null——写成可选会让 `JSON` 里那个键的存在性也变成「可能没有」；
5. 非 `required` ⇒ 前端必须可缺（`field?` 或 `| null`），写成必填即报。

退出码：0 = 一致，1 = 有不一致（逐条列出后果），2 = 解析器退化（守卫）。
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
REQUIRED = re.compile(r"^      required:\s*(.*)$")
FIELD_8 = re.compile(r"^ {8}([A-Za-z_][A-Za-z0-9_]*):")
IFACE = re.compile(r"^export interface (\w+)(?:<[^>]*>)?(?: extends (\w+))?")
TS_FIELD = re.compile(r"^([A-Za-z_][A-Za-z0-9_]*)(\??):\s*(.+)$")
NULLABLE = re.compile(r"(^|\|)\s*null\s*($|\|)")
TS_NULL = re.compile(r"(^|\|)\s*null\s*($|\|)")

MIN_SCHEMAS = 100
MIN_INTERFACES = 80
MIN_COMMON = 70
MIN_REQUIRED_SCHEMAS = 60


def spec_schemas() -> tuple[dict[str, set[str]], dict[str, set[str]], dict[str, set[str]]]:
    """schema 名 -> (字段, required 字段, nullable 字段)。"""
    fields: dict[str, set[str]] = {}
    required: dict[str, set[str]] = {}
    nullable: dict[str, set[str]] = {}
    lines = SPEC.read_text(encoding="utf-8").split("\n")
    current: str | None = None
    in_props = False
    last_field: str | None = None
    i = 0
    while i < len(lines):
        line = lines[i]
        m = SCHEMA_KEY.match(line)
        if m:
            current = m.group(1)
            fields.setdefault(current, set())
            required.setdefault(current, set())
            nullable.setdefault(current, set())
            in_props = False
            last_field = None
            i += 1
            continue
        if current is None:
            i += 1
            continue
        r = REQUIRED.match(line)
        if r:
            # 两种写法：`required: [a, b]` 与 `required:` 换行后跟 `[a, b,` 续行。
            buf = r.group(1).strip()
            while not buf.endswith("]") and i + 1 < len(lines):
                i += 1
                buf += " " + lines[i].strip()
            inner = buf.strip()
            if inner.startswith("["):
                inner = inner[1:]
            if inner.endswith("]"):
                inner = inner[:-1]
            required[current].update(v.strip() for v in inner.split(",") if v.strip())
            in_props = False
            i += 1
            continue
        if PROPS.match(line):
            in_props = True
            last_field = None
            i += 1
            continue
        if in_props:
            indent = len(line) - len(line.lstrip())
            if line.strip() and indent <= 6:
                in_props = False
                last_field = None
            elif indent == 8:
                f = FIELD_8.match(line)
                if f:
                    last_field = f.group(1)
                    fields[current].add(last_field)
                    # 行内 flow 写法：`name: {type: string, nullable: true}`
                    if "nullable: true" in line:
                        nullable[current].add(last_field)
            elif indent >= 10 and last_field and "nullable: true" in line:
                nullable[current].add(last_field)
        i += 1
    return fields, required, nullable


def ts_interfaces() -> dict[str, tuple[dict[str, tuple[bool, bool]], str | None]]:
    """interface 名 -> ({字段: (是否带尾部 `?`, 是否含 `| null`)}, 父接口名)。

    `?` 与 `| null` 是两件事：前者说「键可能不在」，后者说「键在、值可能是 null」。
    契约侧的 `required` 与 `nullable` 正是这两个维度的镜像，分开记才能分别判定。
    """
    result: dict[str, tuple[dict[str, bool], str | None]] = {}
    current: str | None = None
    fields: dict[str, bool] = {}
    parent: str | None = None
    for line in TYPES.read_text(encoding="utf-8").split("\n"):
        m = IFACE.match(line)
        if m:
            if current:
                result[current] = (fields, parent)
            current, fields, parent = m.group(1), {}, m.group(2)
            continue
        if current is None:
            continue
        if line.startswith("}"):
            result[current] = (fields, parent)
            current = None
            continue
        f = TS_FIELD.match(line.strip())
        if f:
            fields[f.group(1)] = (f.group(2) == "?", bool(TS_NULL.search(f.group(3))))
    if current:
        result[current] = (fields, parent)
    return result


def resolved(
    name: str, table: dict[str, tuple[dict[str, tuple[bool, bool]], str | None]], seen: set[str]
) -> dict[str, tuple[bool, bool]]:
    """含 `extends` 继承的字段表；子接口的声明优先。"""
    if name in seen or name not in table:
        return {}
    seen.add(name)
    own, parent = table[name]
    merged = dict(own)
    if parent:
        for key, flags in resolved(parent, table, seen).items():
            merged.setdefault(key, flags)
    return merged


def main() -> int:
    if not SPEC.exists() or not TYPES.exists():
        print(f"[FAIL] 找不到 {SPEC.relative_to(ROOT)} 或 {TYPES.relative_to(ROOT)}")
        return 1

    spec_fields, spec_required, spec_nullable = spec_schemas()
    interfaces = ts_interfaces()

    if len(spec_fields) < MIN_SCHEMAS:
        print(f"[FAIL] 契约里只解析出 {len(spec_fields)} 个 schema（预期 ≥ {MIN_SCHEMAS}），解析器或文件结构变了")
        return 2
    if len(interfaces) < MIN_INTERFACES:
        print(f"[FAIL] types.ts 里只解析出 {len(interfaces)} 个 interface（预期 ≥ {MIN_INTERFACES}），解析器或文件结构变了")
        return 2

    common = sorted(set(spec_fields) & set(interfaces))
    if len(common) < MIN_COMMON:
        print(f"[FAIL] 只有 {len(common)} 个同名结构（预期 ≥ {MIN_COMMON}），命名约定或解析口径变了")
        return 2

    declared = [name for name in common if spec_required[name]]
    if len(declared) < MIN_REQUIRED_SCHEMAS:
        print(f"[FAIL] 同名结构里只有 {len(declared)} 个声明了 required（预期 ≥ {MIN_REQUIRED_SCHEMAS}），解析器或契约结构变了")
        return 2

    problems: list[str] = []
    required_fields = 0
    nullable_required = 0
    for name in declared:
        keys = spec_required[name] & spec_fields[name]
        nullable = spec_nullable[name]
        ts_side = resolved(name, interfaces, set())
        for field in sorted(keys):
            if field not in ts_side:
                continue  # 字段本身缺失由 ADR 0151 的脚本报
            required_fields += 1
            optional_in_ts, null_in_ts = ts_side[field]
            if field in nullable:
                nullable_required += 1
                if optional_in_ts:
                    problems.append(
                        f"{name}.{field}：契约是 required + nullable（键一定在、值可为 null），"
                        f"types.ts 标了 `?`——前端会把「键不存在」也当成合法情况，"
                        f"应改成 `{field}: <T> | null`"
                    )
            else:
                if optional_in_ts:
                    problems.append(
                        f"{name}.{field}：契约要求必填（非 nullable），types.ts 标了 `?`——"
                        f"前端把一定存在的字段当可能缺失，页面会静默显示占位符，应去掉 `?`"
                    )
                elif null_in_ts:
                    problems.append(
                        f"{name}.{field}：契约是必填且非 nullable，types.ts 写了 `| null`——"
                        f"前端为不存在的缺失留了分支，要么契约该标 `nullable: true`，要么前端该去掉 `| null`"
                    )

    # 反方向：契约声明了 required 列表，那么不在列表里的字段就是「可能缺」，前端不能当必填。
    for name in declared:
        ts_side = resolved(name, interfaces, set())
        for field, (optional_in_ts, null_in_ts) in sorted(ts_side.items()):
            if field not in spec_fields[name] or field in spec_required[name]:
                continue
            if not (optional_in_ts or null_in_ts):
                problems.append(
                    f"{name}.{field}：契约没写进 required（即可能缺失），types.ts 却是必填非空——"
                    f"真机上缺字段就是 `TypeError`，应改成 `{field}?:` 或补进契约的 required"
                )

    if problems:
        print(f"[FAIL] 契约的 required 与前端可选性有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 契约 required 与前端可选性一致：")
    print(
        f"  同名结构 {len(common)} 个（其中 {len(declared)} 个声明了 required），"
        f"逐个字段核对 {required_fields} 个必填字段的「可缺性」"
    )
    print(
        f"  其中 required + nullable 的 {nullable_required} 个字段，前端一律写成 `field: T | null`（不可写成可选）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
