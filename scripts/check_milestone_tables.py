#!/usr/bin/env python3
"""校验里程碑表与 README Roadmap 双向一致、表格行按编号升序（ADR 0206）。

同一批里程碑有两份人工维护的呈现：`AGENTS.md` 的「项目规划」表与 `README.md` 的「Roadmap」列表，
外加 `CHANGELOG.md` 的逐期条目。每期收尾要手工改五处，其中只有 `docs/adr/index.md` 有守卫
（ADR 0150）。结果是 M147 这一期写进了 AGENTS 表、漏了 README（对外读者以为没做），
以及表尾连续三期插入位置前移造成 `M154 → M157 → M156 → M155` 的逆序。

判定六件事：
1. 双向覆盖：AGENTS 表的编号集合 == README Roadmap 顶层编号集合（两个方向分别报）；
2. 编号连续：从 M0 起无缺口、无重复；
3. 行序升序：AGENTS 表数据行按编号严格升序（README 按阶段分段，不约束顺序）；
4. ADR 溯源：两侧出现的 `ADR NNNN` 都指向存在的 ADR 文件；
5. CHANGELOG 覆盖最近 30 期（早期里程碑从未逐期记，不追溯）；
6. 自证计数（解析器退化即空真，ADR 0165）。

退出码：0 = 一致，1 = 有差异（逐条列出后果）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
AGENTS = ROOT / "AGENTS.md"
README = ROOT / "README.md"
CHANGELOG = ROOT / "CHANGELOG.md"
ADR_DIR = ROOT / "docs" / "adr"

# AGENTS 表数据行：`| M147 | ... | ✅ 已完成 ... |`
AGENTS_ROW = re.compile(r"^\| (M\d+(?:-\d+)?) \|(.+)$", re.MULTILINE)
# README Roadmap 顶层项：`- [x] M147 ...`（子项有缩进，不匹配）
README_ITEM = re.compile(r"^- \[x\] (M\d+(?:-\d+)?) (.+)$", re.MULTILINE)
# ADR 引用：`ADR 0196`、`ADR 0125、0126`
ADR_REF = re.compile(r"ADR\s*(\d{4}(?:[、,，]\s*\d{4})*)")

RECENT_COVERAGE = 30   # CHANGELOG 只守最近 30 期
MIN_AGENTS_ROWS = 155
MIN_README_ITEMS = 155
MIN_BOTH = 155
# 真实 87 处（表行内联 + README 顶层行），阈值留水位：低于 60 说明解析器退化或引用被删空
MIN_ADR_REFS = 60


def section(text: str, heading: str) -> str:
    """截取 `## heading` 到下一个同级标题之间的内容。"""
    start = text.find(f"\n{heading}\n")
    if start < 0:
        return ""
    start += len(heading) + 2
    rest = text[start:]
    nxt = re.search(r"\n## ", rest)
    return rest if nxt is None else rest[: nxt.start()]


def num(label: str) -> int:
    """`M147` / `M42-1` → 147 / 42。"""
    return int(re.match(r"M(\d+)", label).group(1))


def adr_numbers(body: str) -> list[str]:
    out: list[str] = []
    for group in ADR_REF.findall(body):
        out.extend(part.strip() for part in re.split(r"[、,，]", group))
    return out


def main() -> int:
    agents_text = AGENTS.read_text(encoding="utf-8")
    readme_text = README.read_text(encoding="utf-8")
    changelog_text = CHANGELOG.read_text(encoding="utf-8")

    agents_section = section(agents_text, "## 项目规划")
    readme_section = section(readme_text, "## Roadmap")
    if not agents_section or not readme_section:
        print("[FAIL] 找不到 `## 项目规划`（AGENTS.md）或 `## Roadmap`（README.md）段落——"
              "标题被改写时本脚本会静默空转，故直接判红")
        return 1

    agents_rows = [(label, body) for label, body in AGENTS_ROW.findall(agents_section)]
    readme_items = [(label, body) for label, body in README_ITEM.findall(readme_section)]

    problems: list[str] = []

    agents_labels = [label for label, _ in agents_rows]
    readme_labels = [label for label, _ in readme_items]
    agents_set = set(agents_labels)
    readme_set = set(readme_labels)

    # R1 双向覆盖
    only_agents = sorted(agents_set - readme_set, key=num)
    only_readme = sorted(readme_set - agents_set, key=num)
    if only_agents:
        problems.append(
            f"这些里程碑只写在 AGENTS 表里、README Roadmap 没有：{', '.join(only_agents)}——"
            "对外读者按 README 读项目，会把已交付的期当成没做"
        )
    if only_readme:
        problems.append(
            f"这些里程碑只写在 README Roadmap 里、AGENTS 表没有：{', '.join(only_readme)}——"
            "AGENTS 是唯一事实源（表下那条规则），缺行会让下一期的人不知道它已交付"
        )

    # R2 编号连续
    dup = sorted({label for label in agents_labels if agents_labels.count(label) > 1}, key=num)
    if dup:
        problems.append(f"AGENTS 表有重复编号：{', '.join(dup)}")
    nums_sorted = sorted({num(label) for label in agents_labels})
    if nums_sorted:
        missing = [n for n in range(0, nums_sorted[-1] + 1) if n not in nums_sorted]
        if missing:
            problems.append(
                f"AGENTS 表编号不连续，缺 {', '.join('M' + str(n) for n in missing)}——"
                "表格漏行时，后续编号的「上一期」会指向错误的里程碑"
            )
        if nums_sorted[0] != 0:
            problems.append(f"AGENTS 表编号起点不是 M0（是 M{nums_sorted[0]}）")

    # R3 行序升序
    out_of_order = [
        (agents_labels[i - 1], agents_labels[i])
        for i in range(1, len(agents_labels))
        if num(agents_labels[i - 1]) >= num(agents_labels[i])
    ]
    if out_of_order:
        pairs = ", ".join(f"{a} → {b}" for a, b in out_of_order)
        problems.append(
            f"AGENTS 表数据行不是按编号升序：{pairs}——新行插在上一条前面会累积成尾部倒序，"
            "审阅时同一段里「哪期更晚」读反"
        )

    # R4 ADR 溯源
    adr_files = {p.name[:4] for p in ADR_DIR.glob("[0-9][0-9][0-9][0-9]-*.md")}
    refs: list[tuple[str, str]] = []
    for label, body in agents_rows:
        refs.extend((label, n) for n in adr_numbers(body))
    for label, body in readme_items:
        refs.extend((label, n) for n in adr_numbers(body))
    dangling = sorted({f"{label}→ADR {n}" for label, n in refs if n not in adr_files})
    if dangling:
        problems.append(
            f"这些里程碑引用了不存在的 ADR：{', '.join(dangling)}——"
            "表里写一篇没有的决策，比不写更难查（ADR 0150 只扫 ADR 目录内的正文）"
        )

    # R5 CHANGELOG 覆盖最近 N 期
    # 判据必须是「行首条目」形态 `- M157 ...`：全文件搜 `M157` 会被别的条目正文里的引用掩盖
    # （M158 条目正文就描述了「删 M157 条目会红」，那种引用不是条目）。
    recent = [label for label in agents_labels if num(label) > nums_sorted[-1] - RECENT_COVERAGE]
    uncovered = sorted(
        (label for label in recent if not re.search(rf"(?m)^- {re.escape(label)} ", changelog_text)),
        key=num,
    )
    if uncovered:
        problems.append(
            f"最近 {RECENT_COVERAGE} 期里这些没写进 CHANGELOG.md：{', '.join(uncovered)}——"
            "变更条目是对外发布说明的唯一来源"
        )

    # R6 自证计数
    both = len(agents_set & readme_set)
    ref_count = len(refs)
    covered = len(recent) - len(uncovered)
    if len(agents_rows) < MIN_AGENTS_ROWS:
        problems.append(f"AGENTS 表只解析到 {len(agents_rows)} 行（下限 {MIN_AGENTS_ROWS}）——解析器退化会让 R1 空真")
    if len(readme_items) < MIN_README_ITEMS:
        problems.append(f"README Roadmap 只解析到 {len(readme_items)} 项（下限 {MIN_README_ITEMS}）")
    if both < MIN_BOTH:
        problems.append(f"两侧交集只 {both} 期（下限 {MIN_BOTH}）")
    if ref_count < MIN_ADR_REFS:
        problems.append(f"`ADR NNNN` 引用只数到 {ref_count} 处（下限 {MIN_ADR_REFS}）——要么引用被删空，要么写法变了")
    if covered != RECENT_COVERAGE:
        problems.append(f"最近 {RECENT_COVERAGE} 期只核对到 {covered} 期，窗口算错时 R5 会静默放过")

    if problems:
        print(f"[FAIL] 里程碑表有 {len(problems)} 处问题：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 里程碑表与 README Roadmap 双向一致：")
    print(f"  AGENTS 表 {len(agents_rows)} 行、README Roadmap {len(readme_items)} 项，交集 {both} 期，"
          f"编号 M0–M{nums_sorted[-1]} 连续升序")
    print(f"  ADR 溯源：`ADR NNNN` 引用 {ref_count} 处，全部指向存在的记录")
    print(f"  CHANGELOG 覆盖：最近 {RECENT_COVERAGE} 期（M{nums_sorted[-1] - RECENT_COVERAGE + 1}–M{nums_sorted[-1]}）"
          "逐期都有条目；早期里程碑不追溯（ADR 0206）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
