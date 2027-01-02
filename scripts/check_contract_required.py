#!/usr/bin/env python3
"""校验契约声明的必填字段与前端类型「能不能缺」一致（ADR 0157，显式别名覆盖见 ADR 0256）。

`docs/openapi.yaml` 的 `required` 是给使用方的承诺：「这个字段一定在响应里」。前端
`types.ts` 的可选标记（`field?`）是给自己的承诺：「这个字段可能不在」。两边说的是
同一件事，但没有任何东西比对它们：

- **契约说必填、前端标可选**：前端到处写 `?.` 和 `|| '-'`，把「一定在」的字段当成
  「可能不在」，真出现缺失时页面静默显示占位符，没人发现上游已经坏了；
- **契约说可缺、前端当必填**：前端直接 `.map` / `.toFixed()`，真机上一旦缺字段就是
  `TypeError`，而单测 270 例全部 mock 掉 `http`、lint、build、契约守卫四道关卡全绿。

ADR 0151（M103）只比字段**名**，ADR 0156（M108）比枚举**取值**，可选性是同一条链上
剩下的最后一维。M103 从 ADR 0186 起已经用 `ALIASES` 显式别名把 `ConsoleRefund → Refund`
这类改名结构纳入了字段名比对，但本脚本（ADR 0157）一直只取同名交集：别名配对上的
required / nullable 从未被核对过。实测首跑抓到 10 处真漂移：`Refund` / `RefundDetail`
漏写必填的 `merchantOrderNo`、`Plan.merchantId` 前端写成了可选可空、而
`SubscriptionPaymentMethod` 整个 schema 连 `required` 都没声明。ADR 0256 把配对口径
收敛到与 M103 同一张 `ALIASES` 表，并要求配对响应 schema 必须显式声明 `required`。

判定口径：

1. 配对集合 = 同名结构 ∪ `check_console_types_contract.ALIASES`（单一来源，不另抄表）；
   同名与别名都必须逐字段核对；
2. 配对的响应 schema 必须显式声明 `required`——没写 `required` 不再当成「不表态」放过，
   而是报红，否则整张 schema 的可缺性没有任何东西可核对（`SubscriptionPaymentMethod`
   正是这样逃过的）；
3. `required` 且非 `nullable` ⇒ 前端必须 `field: T`（不可 `?`，也不可 `| null`）；
4. `required` 且 `nullable` ⇒ 前端必须 `field: T | null`（不可 `?`）：字段一定出现，
   只是值可能为 null——写成可选会让 `JSON` 里那个键的存在性也变成「可能没有」；
5. 非 `required` ⇒ 前端必须可缺（`field?` 或 `| null`），写成必填即报。

退出码：0 = 一致，1 = 有不一致（逐条列出后果），2 = 解析器退化 / 配对表失效（守卫）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"
TYPES = ROOT / "yichen-pay-console" / "src" / "api" / "types.ts"

sys.path.insert(0, str(ROOT / "scripts"))
import check_console_types_contract as types_contract  # noqa: E402  ADR 0256 配对别名单一来源

SCHEMA_KEY = re.compile(r"^    ([A-Za-z][A-Za-z0-9_.\-]*):\s*$")
PROPS = re.compile(r"^      properties:\s*$")
REQUIRED = re.compile(r"^      required:\s*(.*)$")
FIELD_8 = re.compile(r"^ {8}([A-Za-z_][A-Za-z0-9_]*):")
# 接口声明可能跟在一行 javadoc 之后（types.ts 的 PaymentBrief 就是 `/** ... */ export interface`）
IFACE = re.compile(r"(?:^|\*/)\s*export interface (\w+)(?:<[^>]*>)?(?: extends (\w+))?")
TS_FIELD = re.compile(r"^([A-Za-z_][A-Za-z0-9_]*)(\??):\s*(.+)$")
NULLABLE = re.compile(r"(^|\|)\s*null\s*($|\|)")
TS_NULL = re.compile(r"(^|\|)\s*null\s*($|\|)")

MIN_SCHEMAS = 100
MIN_INTERFACES = 80
MIN_COMMON = 70
MIN_PAIRS = 110
MIN_ALIAS_PAIRS = 30
MIN_REQUIRED_PAIRS = 110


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


def build_pairs(
    common: list[str],
    interfaces: dict[str, tuple[dict[str, tuple[bool, bool]], str | None]],
    spec_fields: dict[str, set[str]],
) -> tuple[list[tuple[str, str]], list[tuple[str, str]], list[str]]:
    """返回 (全量配对, 别名配对, 配对表失效项)；别名表来自 M103，不在这里另抄一份。"""
    pairs: list[tuple[str, str]] = [(name, name) for name in common]
    seen_pairs = set(pairs)
    alias_pairs: list[tuple[str, str]] = []
    broken: list[str] = []
    for ts_name, targets in types_contract.ALIASES.items():
        names = (targets,) if isinstance(targets, str) else tuple(targets)
        if not names:
            broken.append(f"别名 {ts_name} 没有指向任何 schema")
            continue
        if ts_name not in interfaces:
            broken.append(f"别名 {ts_name} 在 types.ts 里没有这个 interface")
            continue
        if ts_name in common:
            broken.append(f"{ts_name} 在契约里有同名 schema，别名与同名配对撞车")
            continue
        for schema_name in names:
            if schema_name not in spec_fields:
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

    pairs, alias_pairs, broken = build_pairs(common, interfaces, spec_fields)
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

    declared_pairs = [(ts_name, schema_name) for ts_name, schema_name in pairs if spec_required[schema_name]]
    if len(declared_pairs) < MIN_REQUIRED_PAIRS:
        print(
            f"[FAIL] 配对结构里只有 {len(declared_pairs)} 对声明了 required（预期 ≥ {MIN_REQUIRED_PAIRS}），"
            "解析器或契约结构变了"
        )
        return 2

    def label(ts_name: str, schema_name: str) -> str:
        return ts_name if ts_name == schema_name else f"{ts_name}（契约 {schema_name}）"

    problems: list[str] = []
    for ts_name, schema_name in pairs:
        if not spec_required[schema_name]:
            problems.append(
                f"{label(ts_name, schema_name)}：契约 schema {schema_name} 没有声明 required——"
                "响应结构必须显式给出必填集合，否则前端类型与契约的可缺性无从核对"
            )

    required_fields = 0
    nullable_required = 0
    for ts_name, schema_name in declared_pairs:
        keys = spec_required[schema_name] & spec_fields[schema_name]
        nullable = spec_nullable[schema_name]
        ts_side = resolved(ts_name, interfaces, set())
        for field in sorted(keys):
            if field not in ts_side:
                continue  # 字段本身缺失由 ADR 0151 的脚本报
            required_fields += 1
            optional_in_ts, null_in_ts = ts_side[field]
            where = f"{label(ts_name, schema_name)}.{field}"
            if field in nullable:
                nullable_required += 1
                if optional_in_ts:
                    problems.append(
                        f"{where}：契约是 required + nullable（键一定在、值可为 null），"
                        f"types.ts 标了 `?`——前端会把「键不存在」也当成合法情况，"
                        f"应改成 `{field}: <T> | null`"
                    )
            else:
                if optional_in_ts:
                    problems.append(
                        f"{where}：契约要求必填（非 nullable），types.ts 标了 `?`——"
                        f"前端把一定存在的字段当可能缺失，页面会静默显示占位符，应去掉 `?`"
                    )
                elif null_in_ts:
                    problems.append(
                        f"{where}：契约是必填且非 nullable，types.ts 写了 `| null`——"
                        f"前端为不存在的缺失留了分支，要么契约该标 `nullable: true`，要么前端该去掉 `| null`"
                    )

    # 反方向：契约声明了 required 列表，那么不在列表里的字段就是「可能缺」，前端不能当必填。
    for ts_name, schema_name in declared_pairs:
        ts_side = resolved(ts_name, interfaces, set())
        for field, (optional_in_ts, null_in_ts) in sorted(ts_side.items()):
            if field not in spec_fields[schema_name] or field in spec_required[schema_name]:
                continue
            if not (optional_in_ts or null_in_ts):
                problems.append(
                    f"{label(ts_name, schema_name)}.{field}：契约没写进 required（即可能缺失），"
                    f"types.ts 却是必填非空——真机上缺字段就是 `TypeError`，"
                    f"应改成 `{field}?:` 或补进契约的 required"
                )

    if problems:
        print(f"[FAIL] 契约的 required 与前端可选性有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 契约 required 与前端可选性一致：")
    print(
        f"  配对结构 {len(pairs)} 对（同名结构 {len(common)} 个 + 显式别名 {len(alias_pairs)} 对；"
        f"其中 {len(declared_pairs)} 对声明了 required），"
        f"逐个字段核对 {required_fields} 个必填字段的「可缺性」"
    )
    print(
        f"  其中 required + nullable 的 {nullable_required} 个字段，前端一律写成 `field: T | null`（不可写成可选）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
