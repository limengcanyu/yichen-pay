#!/usr/bin/env python3
"""校验 ADR 索引与 ADR 文件双向一致（ADR 0150）。

`docs/adr/index.md` 是 ADR 的唯一导航入口：单篇 ADR 不进 `mkdocs.yml` 的 nav，
`mkdocs build --strict` 只校验 nav 里的链接，不会发现「文件在但索引里没有」，
也不会发现「索引顺序乱了、编号断了、行内编号和文件名对不上」。
这些全都不影响构建，只是让人在文档站里找不到决策记录。

判定六件事：
1. 每个 `docs/adr/NNNN-*.md` 在 index 里都有一行；
2. index 每一行指向的文件都存在；
3. 行内编号 == 文件名前四位；
4. 编号从 0001 起连续，无空洞、无重复；
5. 表格行按编号严格升序（新行插错位置会让「最新决策」看起来停在中途）；
6. 正文里的交叉引用（`ADR NNNN`、`adr/NNNN`）都指向存在的 ADR。

退出码：0 = 一致，1 = 有差异（逐条列出后果）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ADR_DIR = ROOT / "docs" / "adr"
INDEX = ADR_DIR / "index.md"

# 表格行：| [0123](0123-xxx.md) | 标题 | 已采纳 |
ROW = re.compile(r"^\| \[(\d{4})\]\(([^)]+)\) \| (.+?) \| (.+?) \|\s*$")
# 正文交叉引用：`ADR 0125`、`ADR 0125、0126`、`adr/0125`
ADR_REF_WORD = re.compile(r"ADR\s*(\d{4}(?:[、,，]\s*\d{4})*)")
ADR_REF_PATH = re.compile(r"adr/(\d{4})-")
STATUSES = ("提议", "已采纳", "已废弃", "被替代")


def adr_files() -> dict[str, str]:
    """编号 -> 文件名。"""
    return {p.name[:4]: p.name for p in sorted(ADR_DIR.glob("[0-9][0-9][0-9][0-9]-*.md"))}


def main() -> int:
    problems: list[str] = []
    files = adr_files()
    if not files:
        print("[FAIL] docs/adr 下一个 NNNN-*.md 都没有，路径或命名规则变了？")
        return 1
    if not INDEX.exists():
        print("[FAIL] 找不到 docs/adr/index.md")
        return 1

    text = INDEX.read_text(encoding="utf-8")
    rows = [(m.group(1), m.group(2), m.group(4)) for m in map(ROW.match, text.splitlines()) if m]
    if not rows:
        print("[FAIL] index.md 里一行表格都没解析出来（格式变了？）")
        return 1

    # 1 + 3：文件 -> 索引
    indexed = {target for _, target, _ in rows}
    for num, name in files.items():
        if name not in indexed:
            problems.append(f"{name} 没有进 index.md——单篇 ADR 不进 nav，读者在文档站里找不到这篇")

    # 2 + 3：索引 -> 文件
    for num, target, _ in rows:
        if target not in files.values():
            problems.append(f"index.md 的 [{num}]({target}) 指向不存在的文件")
        elif not target.startswith(num):
            problems.append(f"index.md 行内编号 {num} 与文件名 {target} 的前四位不一致（链接会指向另一篇）")

    # 4：连续、无重复
    nums = [num for num, _, _ in rows]
    duplicated = sorted({n for n in nums if nums.count(n) > 1})
    if duplicated:
        problems.append(f"index.md 编号重复：{', '.join(duplicated)}")
    expected = [f"{i:04d}" for i in range(1, len(nums) + 1)]
    disorder = [i for i in range(1, len(nums)) if nums[i] < nums[i - 1]]
    if disorder:
        samples = "、".join(f"第 {i + 1} 行 {nums[i]} 在 {nums[i - 1]} 之后" for i in disorder[:4])
        more = f" 等 {len(disorder)} 处" if len(disorder) > 4 else ""
        problems.append(
            f"index.md 表格行没按编号升序：{samples}{more}"
            "（新行插错位置，「最新决策」会看起来停在中途，编号大的反而靠前）"
        )
    gaps = sorted(set(expected) - set(nums))
    if gaps:
        problems.append(f"index.md 编号不连续，缺 {', '.join(gaps)}——ADR 编号是只增的，空洞说明漏了索引行")

    # 6：交叉引用
    refs = 0
    for path in list(ADR_DIR.glob("*.md")) + sorted((ROOT / "docs").glob("*.md")) + [ROOT / "AGENTS.md", ROOT / "README.md"]:
        if not path.exists():
            continue
        body = path.read_text(encoding="utf-8")
        for group in ADR_REF_WORD.findall(body):
            for ref in re.split(r"[、,，]\s*", group):
                refs += 1
                if ref not in files:
                    problems.append(f"{path.relative_to(ROOT)} 引用了不存在的 ADR {ref}")
        for ref in ADR_REF_PATH.findall(body):
            refs += 1
            if ref not in files:
                problems.append(f"{path.relative_to(ROOT)} 引用了不存在的 adr/{ref}")

    # 状态取值（index.md 文末声明的四种）
    statuses = {status.strip() for _, _, status in rows}
    unknown = sorted(s for s in statuses if s not in STATUSES)
    if unknown:
        problems.append(f"index.md 出现未声明的状态：{', '.join(unknown)}（只允许 {' / '.join(STATUSES)}）")

    if problems:
        print(f"[FAIL] ADR 索引有 {len(problems)} 处问题：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] ADR 索引与文件双向一致：")
    print(f"  ADR 文件：{len(files)} 篇，index.md {len(rows)} 行，编号 0001–{nums[-1]} 连续升序")
    print(f"  状态取值：{len(statuses)} 种，均在 {' / '.join(STATUSES)} 之内")
    print(f"  交叉引用：{refs} 处 `ADR NNNN` / `adr/NNNN` 全部指向存在的记录")
    return 0


if __name__ == "__main__":
    sys.exit(main())
