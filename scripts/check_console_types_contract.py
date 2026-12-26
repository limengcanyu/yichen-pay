#!/usr/bin/env python3
"""校验控制台前端类型与控制台响应契约同名字段的双向一致（ADR 0151）。

前端 270 例单测全部 mock 掉 `http`，`tsc` 只认自己写的类型，`OpenApiContractTest` 比的是
「控制器映射 ↔ 契约」的路径与方法（ADR 0142 / 0147），谁都不会去比对**字段名**。于是：

- 后端返回了、契约没写：外部按契约写代码的调用方拿不到这个字段，文档里也找不到；
- 后端改了字段名、前端类型没改：单测（mock 数据自带旧字段）、lint、build、契约守卫四道关卡全绿，
  真机上页面是空白或 `undefined`。

判定：`docs/openapi.yaml` 的 `components.schemas` 与 `yichen-pay-console/src/api/types.ts` 的
`export interface` 之间，字段集合必须双向相等（TS 侧 `extends` 会递归合并父接口）。

配对方式有两种：

1. **同名**（默认）：契约 schema 名 == interface 名；
2. **显式别名**（`ALIASES`）：名字确实不同、但语义是同一份结构时，在脚本里写死一对并注明理由，
   例如 `ConsoleRefund` ↔ `Refund`。ADR 0151 当初写的是「名字不同无法可靠自动配对，由评审守住」——
   评审守不住：`ConsoleRefund` 是控制台退款表的每一行，字段错了页面直接空白，而它自始至终没有
   任何脚本比对过（ADR 0185）。硬配会误报，**显式登记**不会：别名集合有反证——
   目标 schema 必须存在、两侧名字必须不同、别名的 TS interface 必须存在、且不得与同名配对撞车。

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

# TS interface 名 -> 契约 schema 名。名字不同、结构是同一份的，写在这里并注明理由（ADR 0185）。
# 不加别名 = 不守；这里放进来 = 逐字段双向比。
ALIASES: dict[str, str] = {
    # 控制台退款表的每一行（`ConsoleViews.RefundRow`）。契约里叫 `Refund`，被 `RefundPage.items`
    # 与 `PaymentDetail.refunds` 两处引用；前端为了让「退款行」与「支付行」在命名上对称才叫
    # `ConsoleRefund`，字段与契约完全同构。
    "ConsoleRefund": "Refund",
}


def spec_schemas() -> dict[str, set[str]]:
    """schema 名 -> properties 的一级字段名。

    契约里字段有两种写法：多行（`name:` + 缩进的 type/description）与行内 flow
    （`name: {type: string}`）。只收集 `properties:` 之下、缩进恰好 8 的键，遇到缩进 <= 6
    的键（`required:` / `description:` / 下一个 schema）即离开 properties 块。
    """
    schemas: dict[str, set[str]] = {}
    current: str | None = None
    in_props = False
    for line in SPEC.read_text(encoding="utf-8").split("\n"):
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
    pairs: dict[str, str] = {name: name for name in common}
    for ts_name, schema_name in ALIASES.items():
        if ts_name == schema_name:
            problems.append(f"别名 {ts_name} 的两侧同名，应直接生效于同名配对，不该写进 ALIASES")
            continue
        if schema_name not in schemas:
            problems.append(f"别名 {ts_name} 指向的契约 schema {schema_name} 不存在")
            continue
        if ts_name not in interfaces:
            problems.append(f"别名 {ts_name} 在 types.ts 里没有这个 interface")
            continue
        if ts_name in common:
            problems.append(f"{ts_name} 在契约里有同名 schema，别名与同名配对撞车")
            continue
        pairs[ts_name] = schema_name

    spec_fields = 0
    ts_fields = 0
    for ts_name, schema_name in sorted(pairs.items()):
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
        print(f"  显式别名：{len(ALIASES)} 个（{', '.join(f'{k} → {v}' for k, v in ALIASES.items())}），逐字段双向比")
    print(f"  字段：契约侧 {spec_fields} 个、TS 侧 {ts_fields} 个（TS 含 extends 继承），逐个结构完全相等")
    return 0


if __name__ == "__main__":
    sys.exit(main())
