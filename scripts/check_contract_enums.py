#!/usr/bin/env python3
"""校验 API 契约里的状态取值枚举与后端状态域一致（ADR 0156）。

`docs/openapi.yaml` 是 SDK、文档站与第三方对接的唯一承诺。契约里给 `status` 之类字段写了
`enum`，就是在告诉使用方「只有这些取值」：后端新增一个状态而契约没同步，SDK 反序列化时
直接抛未知值、文档教的取值是旧的；反方向契约写了后端没有的值，使用方按契约写分支永远
匹配不上。这两种都不会让任何构建失败——`OpenApiContractTest` 只校验路径与方法。

检查三条：

1. 契约里的状态枚举必须是某个状态域的**全集**（相等）；
2. 真子集视为漏值，除非在 `EXEMPT` 里逐条写明理由（例如「扣款尝试只可能是支付状态的前五种」），
   且豁免项必须真的被命中，否则报豁免失效；
3. `required` 状态域必须在契约里至少有一处完整枚举，否则这条域对使用方就是无约束的自由字符串。

状态域定义直接复用 `check_status_labels.py`（ADR 0155），避免两处维护两份取值清单。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from check_status_labels import DOMAINS, enum_values, load_domains as load_status_domains  # noqa: E402

REPO = Path(__file__).resolve().parents[1]
CONTRACT = REPO / "docs/openapi.yaml"

# 状态域表之外的补充域：结算明细类型（`SettlementBatch.ItemKind`，嵌套枚举）
EXTRA_DOMAINS = [
    {"name": "SettlementItemKind", "source": "yichen-pay-core/src/main/java/io/github/rock/yichen/pay/core/settlement/SettlementBatch.java", "rule": "enum", "coverage": "advisory"},
]

# 合法的「只开放一部分」：键是取值集合，值是理由。命不中就报豁免失效。
EXEMPT = {
    frozenset({"DRAFT", "CONFIRMED", "VOID"}): "结算批次筛选只开放可操作的三个：SETTLED 已出账、REVERSED 已冲红都是终态，当筛选条件没有意义",
    frozenset({"CREATED", "PAYING", "SUCCEEDED", "FAILED", "CLOSED"}): "扣款尝试只会是支付状态的前五种：REFUNDING / PARTIALLY_REFUNDED / REFUNDED 属于退款链，账单扣款不会走到",
    frozenset({"CONFIRMED", "SETTLED", "REVERSED"}): "结算交付物里的批次状态快照：DRAFT 还没确认不会产出交付物、VOID 作废的不产出",
    frozenset({"SETTLED", "REVERSED"}): "结算事件与月报事件行只有出账与冲红两类，批次状态因此只会是这两个",
    frozenset({"COMPLETED"}): "对账批次在事务内落库，跑失败即异常回滚、不留行，status 只会是 COMPLETED；FAILED 是建表 CHECK 为将来记录失败批次预留的值，当前没有写入点",
    frozenset({"AMOUNT_MISMATCH", "CHANNEL_ONLY", "LOCAL_ONLY", "STATUS_MISMATCH"}): "差异类型筛选与差异工单只有这四类：MATCHED 是「没有差异」，既不会生成工单，也不该出现在差异查询的可选值里",
}

FLOW_RE = re.compile(r"enum:\s*\[([^\]]*)\]")
BLOCK_RE = re.compile(r"enum:\s*\n((?:\s*-\s*[^\s#]+\s*\n)+)")
MIN_ENUMS = 40
MIN_STATE_ENUMS = 8


def contract_enums() -> list[tuple[int, frozenset[str]]]:
    text = CONTRACT.read_text(encoding="utf-8")
    out: list[tuple[int, frozenset[str]]] = []
    for m in FLOW_RE.finditer(text):
        values = frozenset(v.strip().strip("'\"") for v in m.group(1).split(",") if v.strip())
        if values:
            out.append((text.count("\n", 0, m.start()) + 1, values))
    for m in BLOCK_RE.finditer(text):
        values = frozenset(
            line.strip().lstrip("-").strip().strip("'\"")
            for line in m.group(1).splitlines()
            if line.strip()
        )
        if values:
            out.append((text.count("\n", 0, m.start()) + 1, values))
    return out


def load_domains() -> tuple[dict[str, set[str]], dict[str, str], list[str]]:
    """状态域直接来自 `check_status_labels.load_domains()`（enum / check / explicit 三种规则），
    这里只追加契约侧独有的补充域。口径不能再复制第二份——上一版按 `rule == "enum"` 分流、
    其余一律扫字面量，等于把 check / explicit 域又扫成了噪音集合（ADR 0176）。"""
    domains, coverage, errors = load_status_domains()
    for spec in EXTRA_DOMAINS:
        name, rel = spec["name"], spec["source"]
        path = REPO / rel
        if not path.exists():
            errors.append(f"状态域 {name} 的来源不存在：{rel}")
            continue
        raw = enum_values(path)
        if not raw:
            errors.append(f"状态域 {name} 在 {rel} 里解析不到任何取值")
            continue
        domains[name] = set(raw)
        coverage[name] = spec.get("coverage", "required")
    return domains, coverage, errors


def main() -> int:
    if not CONTRACT.exists():
        print(f"[FAIL] 契约不存在：{CONTRACT}")
        return 2
    domains, coverage, errors = load_domains()
    enums = contract_enums()

    if errors:
        for e in errors:
            print(f"[FAIL] {e}")
        return 2
    if len(enums) < MIN_ENUMS:
        errors.append(f"契约里只解析到 {len(enums)} 处枚举，低于守卫下限 {MIN_ENUMS}，解析器可能已失效")
    if errors:
        for e in errors:
            print(f"[FAIL] {e}")
        return 2

    # 三种规则（enum / check / explicit）给出的域都是精确的：advisory 只表示「不要求控制台
    # 给每个取值配文案」，不再意味着「取值集合是噪音」。ADR 0176 废除 literals 后，
    # 上一版「按 coverage 剔除 advisory」的理由（字面量来源不纯、比一比只会误报）已不存在。
    precise = domains

    # 归属到一个域靠「该域独有的取值」：`ACTIVE` 这种多域共有值本身不指向任何域。
    owners: dict[str, set[str]] = {}
    for name, vals in precise.items():
        for value in vals:
            owners.setdefault(value, set()).add(name)

    problems: list[str] = []
    used_exempt: set[frozenset[str]] = set()
    matched_domains: dict[str, int] = {}
    state_enums = 0

    for line, values in enums:
        if any(vals == values for vals in precise.values()):
            state_enums += 1
            name = next(n for n, vals in precise.items() if vals == values)
            matched_domains[name] = matched_domains.get(name, 0) + 1
            continue

        subsets = [(name, vals) for name, vals in precise.items() if values < vals]
        if not subsets:
            # 与任何精确域都不是真子集：要么是另一个域（扣款停滞原因、账本体检问题…），
            # 要么根本不是状态枚举，交给别的检查，这里不猜。
            continue
        state_enums += 1

        if values in EXEMPT:
            used_exempt.add(values)
            continue

        targeted = [
            (name, vals)
            for name, vals in subsets
            if any(owners.get(value) == {name} for value in values)
        ]
        if targeted:
            name, vals = min(targeted, key=lambda item: len(item[1]))
            missing = "、".join(sorted(vals - values))
            problems.append(
                f"契约第 {line} 行的枚举比状态域 {name} 少了 {missing}"
                f"（契约 {len(values)} 个 / 状态域 {len(vals)} 个）；"
                f"若是有意只开放一部分，请在脚本的 EXEMPT 里写明理由"
            )
        else:
            names = "、".join(sorted(name for name, _vals in subsets))
            problems.append(
                f"契约第 {line} 行的枚举 {'/'.join(sorted(values))} 是多个状态域的子集"
                f"（{names}），无法判定它漏了哪个域的值；请补全或加豁免"
            )

    if state_enums < MIN_STATE_ENUMS:
        problems.append(f"契约里只认出 {state_enums} 处状态枚举，低于守卫下限 {MIN_STATE_ENUMS}")

    for values in EXEMPT:
        if values not in used_exempt:
            problems.append(f"EXEMPT 里 {'/'.join(sorted(values))} 的豁免没有命中任何契约枚举，豁免失效")

    required = [name for name in precise if coverage.get(name) == "required"]
    for name in required:
        if name not in matched_domains:
            problems.append(
                f"状态域 {name} 在契约里没有任何完整枚举，使用方看到的是无约束的自由字符串"
            )

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] 共 {len(problems)} 处契约与状态域不一致")
        return 1

    print(
        f"[OK] 契约 {len(enums)} 处枚举里认出 {state_enums} 处状态枚举："
        f"{len(required)} 个 required 状态域在契约里都有完整枚举，"
        f"{len(EXEMPT)} 处「只开放一部分」的豁免均命中且写明理由"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
