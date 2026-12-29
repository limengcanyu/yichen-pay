#!/usr/bin/env python3
"""校验脚本自身的登记簿：引入 ADR 点名、CI 位置、现在时总数、序号（ADR 0209）。

`scripts/check_*.py` 是这个仓库唯一的质量基础设施，到 M160 共 51 个。「有哪些守卫、谁设计的、
在哪跑、序号是几」此前没有单一登记簿，五条事实各自漂移且都不报错：

- `check_page_items_contract.py` 的 docstring 写「（ADR 0188）」，而 0188 正文一次都没写这个
  脚本的名字——「这个文件为什么存在」只能靠读它自己的 docstring；
- ADR 0198 / 0199 写「进 CI 的 test job」，实际两个脚本都在 `console` job。去 `test` 的日志里
  找这一步永远找不到，最自然的结论是「它没跑」（实际跑了，只是别处）；
- `docs/operations.md` 写「`scripts/check_*.py` 这 50 个脚本」，真实 51——这是现在时定义句，
  不是历史叙述；
- 27 个脚本被写成「第 N 个脚本」，序号 25–51 连续且 max 51 == 总数 51，而这只是巧合：加脚本
  不写序号、删脚本不改序号，都没有东西会红。

判定七件事：

1. R1 脚本 → 引入 ADR 点名：docstring 里**第一个** `ADR NNNN`（本仓库惯例是首句）指向的 ADR
   正文必须出现该脚本名。取第一个而不是任意一个：docstring 普遍顺带引用四五个相邻 ADR，
   「任意一个点名」等于「随便引一篇就行」；
2. R2 脚本 → CI 引用恰好一次，并解析出所在的 job（喂给 R4）。0 次 = 纯摆设；2 次 = 白烧时间，
   或者搬家时旧步骤没删干净（会在新 job 里因缺前置依赖而红）；
3. R3 docstring 的引入 ADR 编号必须存在（ADR 分册、编号重排、误写 0 与 O 都会指空）；
4. R4 文档声明的 CI job 必须与实际一致：同一行内同时出现脚本名与 `(test|docs|console|docker) job`
   的，声明的 job 必须等于 R2 解出的实际 job。指向退役脚本的声明跳过（那是历史叙述）。
   不做跨行配对：ADR 0166/0167/0168/0173 的写法是「CI 的 console job 末尾加一步『校验……』」，
   句中不出现脚本名，猜不了（ADR 0165 同族：宁可不查，也不猜）；
5. R5 现在时总数：只认 `` `scripts/check_*.py` 这 N 个脚本 `` 这一种句式，N 必须等于脚本总数。
   不泛化到「N 个校验脚本」——文档里有大量历史叙述（「全仓体检 21 个脚本」「在此之前 45 个脚本
   全绿」），泛化正则要么长期红、要么养几十条白名单（ADR 0178 的教训）；
6. R6 序号唯一且 max(N) == 脚本总数（登记簿的锚：加脚本不写序号、删脚本不改序号都会红）。
   退役脚本走 RETIRED 显式登记（ADR 0186 同族）：键必须是真实历史名、值必须是现役脚本，
   退役名不得与现役重名。序号 1–24 从未写过，不追溯（同 ADR 0206 对 CHANGELOG 的取舍）；
7. R7 自证计数（ADR 0165）：脚本 ≥ 45、CI 引用数 == 脚本数、ADR 点名 ≥ 45、序号声明 ≥ 20、
   同行 job 声明 ≥ 10。任一项不足退出码 2，解析器退化时不许报 OK。

退出码：0 全部对齐；1 有差异（逐条列出后果）；2 解析器退化（扫到的条数低于下限）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
CI = ROOT / ".github" / "workflows" / "ci.yml"
ADR_DIR = ROOT / "docs" / "adr"

# 退役脚本 → 接管者（ADR 0175：check_status_literals 扩成 check_column_domains）。
# 键必须是真实历史名（否则是僵尸豁免），值必须是现役脚本（接管者必须还在）。
RETIRED: dict[str, str] = {"check_status_literals": "check_column_domains"}

DOC_FILES = [
    *(sorted((ROOT / "docs").glob("*.md"))),
    *(sorted((ROOT / "docs" / "adr").glob("*.md"))),
    ROOT / "README.md",
    ROOT / "AGENTS.md",
    ROOT / "CHANGELOG.md",
]

# 「第 N 个（校验）脚本 `xxx.py`」——序号声明
ORDINAL = re.compile(r"第\s*(\d+)\s*个(?:校验)?脚本\s*`(?:scripts/)?(check_[a-z0-9_]+)\.py`")
# 「`scripts/check_*.py` 这 N 个脚本」——现在时总数定义句
LIVE_TOTAL = re.compile(r"`scripts/check_\*\.py`\s*这\s*(\d+)\s*个脚本")
# 同行 job 声明：脚本名与「X job」在同一行
JOB_AFTER = re.compile(r"(check_[a-z0-9_]+)(?:\.py)?[^。\n]{0,60}?(test|docs|console|docker)\s*job")
JOB_BEFORE = re.compile(r"(test|docs|console|docker)\s*job[^。\n]{0,60}?(check_[a-z0-9_]+)")
ADR_NUM = re.compile(r"ADR\s+(\d{4})")
CI_STEP = re.compile(r"scripts/(check_[a-z0-9_]+)\.py")

MIN_SCRIPTS = 45
MIN_NAMED = 45
MIN_ORDINALS = 20
MIN_JOB_CLAIMS = 10


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def docstring(path: Path) -> str:
    text = read(path)
    first = text.find('"""')
    if first < 0:
        return ""
    second = text.find('"""', first + 3)
    return text[first + 3 : second if second > 0 else len(text)]


def live_scripts() -> list[str]:
    return sorted(p.stem for p in SCRIPTS.glob("check_*.py"))


def ci_jobs(text: str) -> tuple[dict[str, list[str]], dict[str, str]]:
    """返回 ({脚本: [job...]}, {脚本: 首个 job})，注释行不计。"""
    seen: dict[str, list[str]] = {}
    first: dict[str, str] = {}
    job = ""
    in_jobs = False
    for line in text.splitlines():
        stripped = line.strip()
        if stripped == "jobs:":
            in_jobs = True
            continue
        if not in_jobs or stripped.startswith("#"):
            continue
        head = re.match(r"^  ([A-Za-z0-9_-]+):\s*$", line)
        if head:
            job = head.group(1)
        step = CI_STEP.search(line)
        if step:
            name = step.group(1)
            seen.setdefault(name, []).append(job)
            first.setdefault(name, job)
    return seen, first


def adr_files() -> dict[str, Path]:
    return {p.name[:4]: p for p in ADR_DIR.glob("[0-9]*.md")}


def main() -> int:
    scripts = live_scripts()
    if len(scripts) < MIN_SCRIPTS:
        print(f"[FAIL] 只找到 {len(scripts)} 个校验脚本（下限 {MIN_SCRIPTS}）——解析器退化会让 R1/R2 空真")
        return 2

    adrs = adr_files()
    problems: list[str] = []

    # R1 / R3：docstring 首个 ADR 必须存在，且该 ADR 正文点名本脚本
    named = 0
    for name in scripts:
        doc = docstring(SCRIPTS / f"{name}.py")
        nums = ADR_NUM.findall(doc)
        if not nums:
            problems.append(f"R1/R3 缺依据：`{name}` 的 docstring 没有任何 `ADR NNNN`")
            continue
        num = nums[0]
        if num not in adrs:
            problems.append(f"R3 指空：`{name}` 的 docstring 说 ADR {num}，但 `docs/adr/{num}-*.md` 不存在")
            continue
        body = read(adrs[num])
        if name in body:
            named += 1
        else:
            problems.append(
                f"R1 未点名：`{name}` 的引入 ADR {num} 正文一次都没出现这个脚本名"
                "——「它为什么存在」只能靠读它自己的 docstring"
            )

    # R2：CI 引用恰好一次
    seen, first_job = ci_jobs(read(CI))
    for name in scripts:
        hits = seen.get(name, [])
        if len(hits) == 0:
            problems.append(f"R2 未接线：`{name}` 在 `ci.yml` 里一次都没被调用——脚本存在但从不运行")
        elif len(hits) > 1:
            problems.append(
                f"R2 重复接线：`{name}` 在 `ci.yml` 里被调用 {len(hits)} 次"
                f"（{'/'.join(hits)}）——白烧 runner，或搬家时旧步骤没删干净"
            )

    # R4：同行 job 声明必须等于实际 job
    claims = 0
    for path in DOC_FILES:
        if not path.exists():
            continue
        for lineno, line in enumerate(read(path).splitlines(), 1):
            pairs = [(m.group(1), m.group(2)) for m in JOB_AFTER.finditer(line)]
            pairs += [(m.group(2), m.group(1)) for m in JOB_BEFORE.finditer(line)]
            for script, job in pairs:
                claims += 1
                if script in RETIRED:
                    continue
                if script not in first_job:
                    problems.append(
                        f"R4 指空：{path.name}:{lineno} 声明 `{script}` 跑在 `{job}` job，"
                        "但这个脚本不在 ci.yml 的任何步骤里"
                    )
                    continue
                actual = first_job[script]
                if actual != job:
                    problems.append(
                        f"R4 位置不符：{path.name}:{lineno} 说 `{script}` 在 `{job}` job，"
                        f"实际在 `{actual}` job——照文档去 `{job}` 的日志里找，永远找不到"
                    )

    # R5：现在时总数
    totals: list[tuple[str, int, int]] = []
    for path in DOC_FILES:
        if not path.exists():
            continue
        for lineno, line in enumerate(read(path).splitlines(), 1):
            for m in LIVE_TOTAL.finditer(line):
                totals.append((str(path.relative_to(ROOT)), lineno, int(m.group(1))))
    for where, lineno, claimed in totals:
        if claimed != len(scripts):
            problems.append(
                f"R5 总数不符：{where}:{lineno} 写「这 {claimed} 个脚本」，真实 {len(scripts)}"
                "——这句是现在时定义句，照它数会漏掉脚本"
            )

    # R6：序号唯一、max(N) == 总数、退役脚本有现役接管者
    ordinal_map: dict[str, set[int]] = {}
    for path in DOC_FILES:
        if not path.exists():
            continue
        for m in ORDINAL.finditer(read(path)):
            ordinal_map.setdefault(m.group(2), set()).add(int(m.group(1)))
    live_ordinals = {name: nums for name, nums in ordinal_map.items() if name not in RETIRED}
    for name, nums in sorted(live_ordinals.items()):
        if name not in scripts:
            problems.append(
                f"R6 指空：`{name}` 被写成「第 {'/'.join(str(n) for n in sorted(nums))} 个脚本」，"
                "但 `scripts/` 里没有这个文件（删脚本时忘了改叙述，或拼错）"
            )
        if len(nums) > 1:
            problems.append(
                f"R6 多序号：`{name}` 在不同位置被写成第 {sorted(nums)} 个脚本——同一脚本只能有一个序号"
            )
    by_number: dict[int, list[str]] = {}
    for name, nums in live_ordinals.items():
        for n in nums:
            by_number.setdefault(n, []).append(name)
    for n, names in sorted(by_number.items()):
        if len(names) > 1:
            problems.append(f"R6 序号冲突：第 {n} 个脚本同时被 {names} 占用")
    if live_ordinals:
        top = max(n for nums in live_ordinals.values() for n in nums)
        if top != len(scripts):
            problems.append(
                f"R6 锚点断裂：最大序号 {top}，而真实脚本总数 {len(scripts)}"
                "——加脚本没写序号，或删脚本没改序号"
            )
    for old, new in RETIRED.items():
        if old not in ordinal_map and old not in seen:
            problems.append(f"R6 僵尸豁免：RETIRED 里的 `{old}` 在文档与 ci.yml 里都没出现过")
        if new not in scripts:
            problems.append(f"R6 接管者缺失：`{old}` 登记接管给 `{new}`，但后者不是现役脚本")
        if old in scripts:
            problems.append(f"R6 退役名仍在役：RETIRED 里的 `{old}` 还存在于 `scripts/`——该删登记了")

    # R7：自证计数
    ci_total = sum(len(v) for v in seen.values())
    if named < MIN_NAMED:
        problems.append(f"R7 ADR 点名只数到 {named} 个脚本（下限 {MIN_NAMED}）")
    if ci_total != len(scripts):
        problems.append(f"R7 CI 引用数 {ci_total} != 脚本数 {len(scripts)}")
    if len(ordinal_map) < MIN_ORDINALS:
        print(f"[FAIL] 只解析到 {len(ordinal_map)} 条序号声明（下限 {MIN_ORDINALS}）——解析器退化")
        return 2
    if claims < MIN_JOB_CLAIMS:
        print(f"[FAIL] 只解析到 {claims} 处同行 job 声明（下限 {MIN_JOB_CLAIMS}）——解析器退化")
        return 2

    if problems:
        print(f"[FAIL] 校验脚本登记簿有 {len(problems)} 处问题：")
        for item in problems:
            print(f"  - {item}")
        return 1

    top = max(n for nums in live_ordinals.values() for n in nums)
    print("[OK] 校验脚本登记簿完整：")
    print(f"  脚本 {len(scripts)} 个；每个都在 `ci.yml` 里恰好被调用 1 次")
    print(f"  引入 ADR 点名：{named}/{len(scripts)}；docstring 的 ADR 编号全部指向存在的记录")
    print(f"  现在时总数：{len(totals)} 处声明，全部等于 {len(scripts)}")
    print(f"  序号：{len(live_ordinals)} 条现役声明，最大 {top} = 脚本总数，无冲突")
    print(f"  退役登记：{', '.join(f'{o} → {n}' for o, n in RETIRED.items()) or '无'}")
    print(f"  同行 job 声明：{claims} 处，全部与实际所在 job 一致")
    return 0


if __name__ == "__main__":
    sys.exit(main())
