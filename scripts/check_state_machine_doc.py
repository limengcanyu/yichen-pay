#!/usr/bin/env python3
"""docs/state-machine.md 的迁移表必须与后端 `ALLOWED` 白名单双向一致（ADR 0164）。

背景：状态迁移在白名单里实现（每个状态枚举一张 `Map<X, Set<X>> ALLOWED`），未列出的迁移一律
抛 `IllegalStateTransitionException`；`docs/state-machine.md` 是同一份事实的手抄件，而文档开头
自己写着「文档与代码不一致时以代码为准，并立即修正文档」——却没有任何东西检查这件事。
手抄件漂了，构建全绿、文档站照常发布，读者拿到的是一张「按它做就会 400」的图。

首跑抓到两处真实缺口：
  * `SubscriptionStatus` 文档只有 7 条迁移，缺 `PAUSED` 的 3 条（M46-1 加的暂停/恢复从未进文档）；
  * `SettlementStatus` 整章缺失（结算单 5 条迁移只存在于代码里）。

四段判定：
  R1 文档表格里每条 `当前 → 目标` 必须在该域 ALLOWED 里（不许凭空写、不许写错枚举名）；
  R2 ALLOWED 里每条迁移必须在文档表格里（后端新增迁移忘写文档）；
  R3 「终态：A、B」必须恰好等于「出边为空」的状态集合；
  R4 每个带 ALLOWED 的枚举都要在 SECTION_ENUM 映射表里且文档有对应章节。

退出码：0 一致；1 存在缺口。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CORE_ROOT = ROOT / "yichen-pay-core/src/main/java"
DOC = ROOT / "docs/state-machine.md"

# 文档章节标题前缀 → 枚举名。新增带 ALLOWED 的枚举若没进这张表，R4 会报出来（不静默漏管）。
SECTION_ENUM = {
    "支付单": "PaymentStatus",
    "退款单": "RefundStatus",
    "订阅": "SubscriptionStatus",
    "账单": "InvoiceStatus",
    "支付方式": "PaymentMethodStatus",
    "套餐": "PlanStatus",
    "价目版本": "PlanPriceStatus",
    "结算单": "SettlementStatus",
    "差异工单": "ReconTicketStatus",
}

# 单条迁移的聚合，没有 ALLOWED 表（`PaymentMethod.revoke()` 里判断，PaymentMethodTest 覆盖）。
# 只要求章节存在，不参与 R1–R3。
NO_ALLOWED_TABLE = {"PaymentMethodStatus"}

ALLOWED_BLOCK = re.compile(r"Map<(\w+), Set<\1>>\s+ALLOWED\s*=\s*Map\.of\((.*?)\);", re.S)
ENUM_DECL = re.compile(r"^\s*(?:public\s+)?enum\s+(\w+)", re.M)
HEADING = re.compile(r"^## (.+)$")
ROW = re.compile(r"^\|\s*`(\w+)`\s*\|\s*`(\w+)`\s*\|")
TERMINAL = re.compile(r"^终态：([^。]*)")

# 解析下限：真实值 8 个带 ALLOWED 的枚举、文档 9 节共 38 行迁移（M122 加差异工单）。取下限留一点余量，
# 但不能低于「少解析掉一个文件」的程度，否则整类缺口会被当成「解析没咬住」放过（M114 教训）。
MIN_ENUMS = 7
MIN_DOC_ROWS = 29


def split_top_level(text: str) -> list[str]:
    """按顶层逗号切分，括号内的逗号不切（`Set.of(A, B)` 里的逗号属于内层）。"""
    parts: list[str] = []
    depth = 0
    current = ""
    for ch in text:
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append(current)
            current = ""
        else:
            current += ch
    if current.strip():
        parts.append(current)
    return [p.strip() for p in parts if p.strip()]


def backend_allowed() -> dict[str, dict[str, list[str]]]:
    """枚举名 → {源状态: [目标状态, ...]}。"""
    found: dict[str, dict[str, list[str]]] = {}
    for java in sorted(CORE_ROOT.rglob("*.java")):
        match = ALLOWED_BLOCK.search(java.read_text(encoding="utf-8"))
        if match is None:
            continue
        items = split_top_level(match.group(2))
        transitions: dict[str, list[str]] = {}
        for index in range(0, len(items) - 1, 2):
            source = items[index].strip()
            inner = re.search(r"Set\.of\(([^)]*)\)", items[index + 1])
            targets = [t.strip() for t in inner.group(1).split(",") if t.strip()] if inner else []
            transitions[source] = targets
        found[match.group(1)] = transitions
    return found


def core_enums() -> set[str]:
    """core 源码里实际存在的枚举名，用于校验 SECTION_ENUM / NO_ALLOWED_TABLE 没写错名字。"""
    names: set[str] = set()
    for java in sorted(CORE_ROOT.rglob("*.java")):
        names.update(ENUM_DECL.findall(java.read_text(encoding="utf-8")))
    return names


def doc_sections() -> dict[str, dict[str, object]]:
    """章节标题 → {'rows': [(from, to)], 'terminal': [state]}。"""
    sections: dict[str, dict[str, object]] = {}
    current: str | None = None
    for line in DOC.read_text(encoding="utf-8").split("\n"):
        heading = HEADING.match(line)
        if heading:
            current = heading.group(1).strip()
            sections[current] = {"rows": [], "terminal": None}
            continue
        if current is None:
            continue
        row = ROW.match(line)
        if row:
            sections[current]["rows"].append((row.group(1), row.group(2)))
            continue
        terminal = TERMINAL.match(line)
        if terminal:
            # 只取第一个句号前的部分：`终态：`RETIRED`。同一套餐同时只允许一个 `ACTIVE`…`
            sections[current]["terminal"] = re.findall(r"`(\w+)`", terminal.group(1))
    return sections


def section_for(sections: dict[str, dict[str, object]], prefix: str):
    """按标题前缀找章节（标题常带后缀，如「订阅（M2 已建模）」）。"""
    for title, body in sections.items():
        if title.startswith(prefix):
            return title, body
    return None, None


def main() -> int:
    backend = backend_allowed()
    sections = doc_sections()

    if len(backend) < MIN_ENUMS:
        print(f"[FAIL] 只解析到 {len(backend)} 个 ALLOWED 白名单，低于下限 {MIN_ENUMS}——先确认解析是否咬得住")
        for name in sorted(backend):
            print(f"  - {name}")
        return 1
    doc_rows = sum(len(body["rows"]) for body in sections.values())
    if doc_rows < MIN_DOC_ROWS:
        print(f"[FAIL] 文档只解析到 {doc_rows} 行迁移，低于下限 {MIN_DOC_ROWS}——先确认表格解析是否咬得住")
        return 1

    failed = False

    # R4：每个带 ALLOWED 的枚举都要有映射与章节
    unmapped = [name for name in backend if name not in SECTION_ENUM.values()]
    if unmapped:
        failed = True
        print(f"[FAIL] {len(unmapped)} 个带 ALLOWED 的枚举没有进 SECTION_ENUM 映射表（文档里等于没人管）：")
        for name in sorted(unmapped):
            print(f"  - {name}")
        print("\n在脚本的 SECTION_ENUM 与 docs/state-machine.md 里各补一条")

    # 映射表里写错枚举名的两种情形：指向 core 里不存在的枚举，或指向既无 ALLOWED、也不在例外表里的枚举
    enums = core_enums()
    bogus = sorted(e for e in SECTION_ENUM.values() if e not in enums)
    if bogus:
        failed = True
        print(f"[FAIL] {len(bogus)} 个 SECTION_ENUM 映射指向 core 里不存在的枚举（拼错了？）：")
        for name in bogus:
            print(f"  - {name}")
    orphan = sorted(e for e in SECTION_ENUM.values() if e in enums and e not in backend and e not in NO_ALLOWED_TABLE)
    if orphan:
        failed = True
        print(f"[FAIL] {len(orphan)} 个映射到的枚举既没有 ALLOWED 表、也不在 NO_ALLOWED_TABLE 例外表里：")
        for name in orphan:
            print(f"  - {name}")
        print("\n要么给它写 ALLOWED 白名单，要么明确列进 NO_ALLOWED_TABLE（说明为什么只能校验章节存在）")

    # 例外表要真的成立：枚举存在、确实没有 ALLOWED、文档有章节（否则例外就成了躲检查的后门）
    for name in sorted(NO_ALLOWED_TABLE):
        prefix = next((p for p, e in SECTION_ENUM.items() if e == name), None)
        if name not in enums:
            failed = True
            print(f"[FAIL] NO_ALLOWED_TABLE 里的 {name} 在 core 里不存在（改名了？）")
            continue
        if name in backend:
            failed = True
            print(f"[FAIL] {name} 已在 NO_ALLOWED_TABLE 例外表里，但它有 ALLOWED 表——例外必须撤销")
            continue
        if prefix is None:
            failed = True
            print(f"[FAIL] NO_ALLOWED_TABLE 里的 {name} 没有 SECTION_ENUM 映射前缀，等于没人查它的文档")
            continue
        title, body = section_for(sections, prefix)
        if body is None:
            failed = True
            print(f"[FAIL] {name} 在 NO_ALLOWED_TABLE 例外表里，但 docs/state-machine.md 没有对应章节（前缀「{prefix}」）")

    for name in sorted(backend):
        transitions = backend[name]
        prefix = next((p for p, e in SECTION_ENUM.items() if e == name), None)
        if prefix is None:
            continue
        title, body = section_for(sections, prefix)
        if body is None:
            failed = True
            print(f"[FAIL] {name} 在 docs/state-machine.md 里没有章节（映射前缀「{prefix}」）：")
            for source, targets in transitions.items():
                for target in targets:
                    print(f"  - {source} → {target}")
            print("\n补一节 `## {prefix}`，表格列出上面每一条迁移与终态")
            continue
        if name in NO_ALLOWED_TABLE:
            continue

        doc_set = {(s, t) for s, t in body["rows"]}
        back_set = {(s, t) for s, ts in transitions.items() for t in ts}

        extra = sorted(doc_set - back_set)
        if extra:
            failed = True
            print(f"[FAIL] {name}（{title}）：文档写了后端没有的迁移：")
            for source, target in extra:
                print(f"  - {source} → {target}")
            print("\n以代码白名单为准修正文档；若确信这是新迁移，先改 ALLOWED 再改文档")

        missing = sorted(back_set - doc_set)
        if missing:
            failed = True
            print(f"[FAIL] {name}（{title}）：后端有、文档缺的迁移：")
            for source, target in missing:
                print(f"  - {source} → {target}")
            print("\n在文档表格里补上，并检查「终态」那句是否也要改")

        term_back = {s for s, ts in transitions.items() if not ts}
        term_doc = set(body["terminal"] or [])
        if term_back != term_doc:
            failed = True
            print(f"[FAIL] {name}（{title}）：终态与白名单不一致")
            print(f"  - 后端出边为空的状态：{', '.join(sorted(term_back)) or '（无）'}")
            print(f"  - 文档写的终态：{', '.join(sorted(term_doc)) or '（无）'}")

    if failed:
        return 1

    total_edges = sum(len(ts) for transitions in backend.values() for ts in transitions.values())
    print(
        f"[OK] 状态机文档与后端白名单一致：{len(backend)} 个白名单域、{total_edges} 条迁移双向相等；"
        f"终态集合逐个相符；文档 {len([t for t in sections.values() if t['rows']])} 节 {doc_rows} 行；"
        f"{len(NO_ALLOWED_TABLE)} 个单条迁移的域（{', '.join(sorted(NO_ALLOWED_TABLE))}）只校验章节存在"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
