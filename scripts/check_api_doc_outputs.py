#!/usr/bin/env python3
"""API 文档里复述的控制台路径守卫输出与实跑一致（ADR 0223）。

`docs/api.md` 末尾「契约与前端调用的守卫」把 `check_console_api_paths.py` 的 `[OK]` 输出整段抄进
正文（调用数、方法 + 路径数、路径数、契约操作数、前缀），紧接着的 bullet 又单独复述了「契约里有
N 个控制台操作」。这些数字是手抄的第二事实：前端加删一处调用、契约增删一个控制台操作，路径守卫
自己会红或输出变了，`docs/api.md` 原地不动，文档站与 CI 都不会失败：

  - 前端新增一个调用，守卫输出变成 104 处，正文仍写 103 处；
  - 契约新增一个控制台操作，正文两处都仍写 104 个；
  - 文案被改词（「覆盖」改成「共计」），整段输出已经对不上但没人知道。

判定两段，只读不写：

  R1 整段 `[OK]` 引用：`docs/api.md` 里「当前 `[OK] …`」整段（去空白与反引号后） ==
     `check_console_api_paths.py` 实跑输出的整行（数字与措辞都要一致）；
  R2 bullet 操作数：`只查「前端 → 契约」一个方向：契约里有 N 个控制台操作` 的 N == 实跑输出里
     「契约里控制台的 M 个操作」的 M。

句式各必须恰好命中 1 次（0 次＝措辞被改、2 次＝复制了一份）；依赖脚本返回非 0、输出解析不到、
低于自证下限（调用 ≥ 80、方法 + 路径 ≥ 80、路径 ≥ 70、契约操作 ≥ 80）退出码 2；整段文案不一致、
bullet 数字不一致或句式命中数不是 1 退出码 1。

只读脚本，不修改任何文件。第 66 个脚本 `check_api_doc_outputs.py`，CI 在 docs job 里运行。
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API_DOC = ROOT / "docs/api.md"
GUARD = ROOT / "scripts/check_console_api_paths.py"

MIN_CALLS = 80
MIN_PAIRS = 80
MIN_PATHS = 70
MIN_OPS = 80

CLAIM_OK = re.compile(r"当前\s*`(\[OK\][^`]*?)`", re.DOTALL)
CLAIM_OPS = re.compile(r"只查「前端 → 契约」一个方向：契约里有\s*(\d+)\s*个控制台操作")
ACTUAL = re.compile(
    r"^\[OK\]\s*(\d+)\s*处控制台调用.*?全部命中契约：\s*(\d+)\s*个「方法 \+ 路径」，"
    r"覆盖\s*(\d+)\s*个路径\s*/\s*契约里控制台的\s*(\d+)\s*个操作"
)


def strip_ws(text: str) -> str:
    """去掉反引号与全部空白：Markdown 跨行引用与脚本单行输出在中文语境下可比。"""
    return re.sub(r"\s+", "", text.replace("`", ""))


def one_line(text: str) -> str:
    return " ".join(text.split())


def run_guard(errors: list[str]) -> str:
    if not GUARD.exists():
        errors.append(f"缺少依赖脚本：{GUARD.relative_to(ROOT)}")
        return ""
    proc = subprocess.run(
        [sys.executable, "-B", str(GUARD)],
        cwd=ROOT,
        capture_output=True,
        text=True,
        timeout=120,
    )
    if proc.returncode != 0:
        errors.append(
            f"依赖脚本 `check_console_api_paths` 返回 {proc.returncode}，拿不到单一来源输出："
            f"{(proc.stdout or proc.stderr).strip()[:400]}"
        )
        return ""
    return proc.stdout.strip()


def single(pattern: re.Pattern[str], text: str, label: str, problems: list[str]) -> re.Match[str] | None:
    matches = list(pattern.finditer(text))
    if len(matches) != 1:
        problems.append(f"{label}：`{pattern.pattern}` 命中 {len(matches)} 次（应为 1 次）——措辞变了要同步改脚本")
        return None
    return matches[0]


def main() -> int:
    if not API_DOC.exists():
        sys.exit(f"[FAIL] 缺少文件：{API_DOC.relative_to(ROOT)}")
    doc = API_DOC.read_text(encoding="utf-8")

    errors: list[str] = []
    actual_text = run_guard(errors)
    if errors:
        print("[FAIL] API 文档复述的路径守卫输出无法核对：")
        for e in errors:
            print(f"  - {e}")
        return 2

    actual_match = ACTUAL.search(actual_text)
    if not actual_match:
        print(f"[FAIL] 路径守卫输出解析退化：{one_line(actual_text)!r}")
        return 2
    calls, pairs, paths, ops = (int(g) for g in actual_match.groups())
    if calls < MIN_CALLS or pairs < MIN_PAIRS or paths < MIN_PATHS or ops < MIN_OPS:
        print(
            f"[FAIL] 路径守卫计数低于自证下限（{calls}/{pairs}/{paths}/{ops}，"
            f"下限 {MIN_CALLS}/{MIN_PAIRS}/{MIN_PATHS}/{MIN_OPS}）"
        )
        return 2

    problems: list[str] = []
    claim = single(CLAIM_OK, doc, "R1 整段 [OK] 引用", problems)
    if claim and strip_ws(claim.group(1)) != strip_ws(actual_text):
        problems.append(
            "R1 整段 [OK] 引用与实跑不一致：\n"
            f"    文档：{one_line(claim.group(1))}\n"
            f"    实跑：{one_line(actual_text)}"
        )
    bullet = single(CLAIM_OPS, doc, "R2 bullet 契约操作数", problems)
    if bullet and int(bullet.group(1)) != ops:
        problems.append(
            f"R2 bullet 契约操作数不一致：文档 {bullet.group(1)}，实跑 {ops}"
        )

    if problems:
        print("[FAIL] API 文档复述的控制台路径守卫输出与实跑不一致：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        "[OK] API 文档复述的控制台路径守卫输出与实跑一致："
        f"整段 [OK] + bullet 契约操作数 {ops}；{calls} 处调用 / {pairs} 个「方法 + 路径」 / "
        f"{paths} 个路径 / {ops} 个操作"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())